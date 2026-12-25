package com.netbox.app.vpn

import android.content.Context
import com.netbox.app.backend.AndroidNetworkPrefs
import com.netbox.app.data.EasyTierPeerInfo
import com.netbox.app.data.EasyTierRouteInfo
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.EasyTierStatus
import com.netbox.app.data.ShellResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object LocalEasyTierManager {
    private data class RunningInstance(
        val name: String,
        val process: Process,
        val pid: Int?,
        val rpcPort: Int,
        val socksPort: Int,
        val runtimeTomlPath: String,
    )

    private val instances = ConcurrentHashMap<String, RunningInstance>()
    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var routeWatcherJob: Job? = null
    @Volatile private var lastSyncedCidrs: Set<String> = emptySet()
    @Volatile var passiveRunning = false
        private set

    fun baseDir(context: Context): File = File(com.netbox.app.backend.CommonStore.baseDir().absolutePath).apply { mkdirs() }
    fun networksDir(context: Context): File = File(baseDir(context), "easytier").apply { mkdirs() }
    fun runDir(context: Context): File = File(baseDir(context), "run").apply { mkdirs() }
    fun logsDir(context: Context): File = File(baseDir(context), "logs").apply { mkdirs() }
    fun logFile(context: Context): File = File(logsDir(context), "easytier.log")

    fun coreBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libeasytier.so")
    fun cliBinary(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libeasytier_cli.so")

    fun isAvailable(context: Context): Boolean = coreBinary(context).let { it.exists() && it.canExecute() }

    @Volatile private var cachedVersion: String? = null

    fun getVersion(context: Context): String {
        cachedVersion?.let { return it }
        val bin = coreBinary(context)
        if (!bin.exists()) return ""
        val ver = runCatching {
            val proc = ProcessBuilder(bin.absolutePath, "--version")
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(3, TimeUnit.SECONDS)
            proc.destroy()
            out.lineSequence().firstOrNull().orEmpty().trim()
        }.getOrDefault("")
        if (ver.isNotBlank()) cachedVersion = ver
        return ver
    }

    fun isRunning(): Boolean {
        pruneDead()
        return instances.isNotEmpty()
    }

    fun activeNetworkNames(): List<String> {
        pruneDead()
        return instances.keys().toList().sorted()
    }

    fun primarySocksPort(): Int? {
        pruneDead()
        return instances.values.minByOrNull { it.socksPort }?.socksPort
    }

    fun getRssKb(): Long {
        pruneDead()
        var total = 0L
        instances.values.forEach { inst ->
            total += readProcRssKb(inst.pid)
        }
        return total
    }

    fun readRuntimeConfig(): String {
        pruneDead()
        if (instances.isEmpty()) return ""
        return buildString {
            instances.values.sortedBy { it.name }.forEach { inst ->
                appendLine("# === EasyTier ($${inst.name}, --no-tun, rpc=${inst.rpcPort}, socks=${inst.socksPort}) ==="
                    .replace("$$", ""))
                val f = File(inst.runtimeTomlPath)
                if (f.exists()) appendLine(f.readText(Charsets.UTF_8).trimEnd())
                appendLine()
            }
        }.trimEnd()
    }

    private fun pruneDead() {
        val dead = instances.entries.filter { !it.value.process.isAlive }.map { it.key }
        dead.forEach { instances.remove(it) }
        if (instances.isEmpty()) passiveRunning = false
    }

    private fun extractPid(proc: Process): Int? {
        runCatching {
            val field = proc.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            return field.getInt(proc)
        }
        return Regex("""pid=(\d+)""").find(proc.toString())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun readProcRssKb(pid: Int?): Long {
        if (pid == null || pid <= 0) return 0L
        return runCatching {
            val statusFile = File("/proc/$pid/status")
            if (!statusFile.exists()) return 0L
            statusFile.useLines { lines ->
                val rssLine = lines.firstOrNull { it.startsWith("VmRSS:") } ?: return 0L
                Regex("""\d+""").find(rssLine)?.value?.toLongOrNull() ?: 0L
            }
        }.getOrDefault(0L)
    }

    private fun appendLog(context: Context, msg: String, level: String = "Info") {
        if (!AndroidNetworkPrefs.shouldLog(level)) return
        runCatching {
            val f = logFile(context)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            f.appendText("$ts [netbox/$level]: $msg\n", Charsets.UTF_8)
            AndroidNetworkPrefs.trimLogFileIfNeeded(f, AndroidNetworkPrefs.getLogMaxKb())
        }
    }

    private fun patchTomlForNoTun(rawToml: String, rpcPort: Int, socksPort: Int, lowPower: Boolean): String {
        var text = rawToml.replace("\r\n", "\n")
        fun upsertTopKey(key: String, valueLiteral: String) {
            val re = Regex("""(?m)^\s*${Regex.escape(key)}\s*=.*$""")
            if (re.containsMatchIn(text)) {
                text = text.replace(re, "$key = $valueLiteral")
            } else {
                val firstSectionIdx = Regex("""(?m)^\s*\[""").find(text)?.range?.first
                val line = "$key = $valueLiteral\n"
                text = if (firstSectionIdx != null) {
                    text.substring(0, firstSectionIdx) + line + text.substring(firstSectionIdx)
                } else {
                    line + text
                }
            }
        }
        upsertTopKey("rpc_portal", "\"127.0.0.1:$rpcPort\"")
        val flagsHeader = Regex("""(?m)^\s*\[flags\]\s*$""")
        val desiredFlags = buildList {
            add("no_tun = true")
            if (lowPower) {
                add("multi_thread = false")
                add("latency_first = false")
            }
        }
        if (flagsHeader.containsMatchIn(text)) {
            desiredFlags.forEach { kv ->
                val k = kv.substringBefore("=").trim()
                val re = Regex("""(?m)^\s*${Regex.escape(k)}\s*=.*$""")
                if (re.containsMatchIn(text)) {
                    text = text.replace(re, kv)
                } else {
                    val m = flagsHeader.find(text)!!
                    text = text.substring(0, m.range.last + 1) + "\n$kv" + text.substring(m.range.last + 1)
                }
            }
        } else {
            text = text.trimEnd() + "\n\n[flags]\n" + desiredFlags.joinToString("\n") + "\n"
        }
        return text
    }

    suspend fun startAll(context: Context, settings: EasyTierSettings, targetName: String = ""): ShellResult =
        withContext(Dispatchers.IO) {
            val bin = coreBinary(context)
            if (!bin.exists()) return@withContext ShellResult(1, "", "未找到内置 libeasytier.so")
            pruneDead()
            if (targetName.isNotBlank()) {
                return@withContext startSingleNetwork(context, bin, targetName, settings)
            }
            if (settings.passiveMode) {
                val url = settings.configServer.trim()
                if (url.isBlank()) return@withContext ShellResult(1, "", "被动模式需先配置 config-server 地址")
                stopAll(context)
                return@withContext runCatching {
                    AndroidNetworkPrefs.trimLogFileIfNeeded(logFile(context), AndroidNetworkPrefs.getLogMaxKb())
                    val pb = ProcessBuilder(
                        bin.absolutePath,
                        "--config-server", url,
                        "--no-tun",
                        "--rpc-portal", "127.0.0.1:15888",
                        "--socks5", "15889",
                    ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(logFile(context)))
                    if (settings.lowPower) pb.environment()["TOKIO_WORKER_THREADS"] = "1"
                    val proc = pb.start()
                    val pid = extractPid(proc)
                    instances["passive"] = RunningInstance("passive", proc, pid, 15888, 15889, "")
                    passiveRunning = true
                    appendLog(context, "EasyTier 被动模式已启动 (--no-tun, socks=15889)")
                    ShellResult(0, "已启动被动模式", "")
                }.getOrElse { e ->
                    ShellResult(1, "", "启动失败: ${e.message}")
                }
            }

            val files = networksDir(context).listFiles { f ->
                f.isFile && f.name.endsWith(".toml") && !f.name.endsWith(".disabled.toml")
            }?.sortedBy { it.name }.orEmpty()
            if (files.isEmpty()) return@withContext ShellResult(1, "", "暂无已启用的 EasyTier 网络配置")
            val errs = mutableListOf<String>()
            files.forEach { f ->
                val netName = f.name.removeSuffix(".toml")
                val res = startSingleNetwork(context, bin, netName, settings)
                if (!res.isSuccess) errs.add("$netName: ${res.err.ifBlank { res.out }}")
            }
            if (errs.isEmpty()) ShellResult(0, "已启动 ${instances.size} 个网络", "")
            else ShellResult(1, "", errs.joinToString("; "))
        }

    private fun startSingleNetwork(context: Context, bin: File, netName: String, settings: EasyTierSettings): ShellResult {
        val srcFile = File(networksDir(context), "$netName.toml")
        if (!srcFile.exists()) return ShellResult(1, "", "配置 $netName.toml 不存在")
        stopSingle(context, netName)
        val usedPorts = instances.values.map { it.rpcPort }.toSet()
        var rpcPort = 15888
        while (rpcPort in usedPorts) rpcPort += 2
        val socksPort = rpcPort + 1
        val runtimeFile = File(runDir(context), "easytier_$netName.toml")
        val patched = patchTomlForNoTun(srcFile.readText(Charsets.UTF_8), rpcPort, socksPort, settings.lowPower)
        runtimeFile.writeText(patched, Charsets.UTF_8)

        return runCatching {
            AndroidNetworkPrefs.trimLogFileIfNeeded(logFile(context), AndroidNetworkPrefs.getLogMaxKb())
            val pb = ProcessBuilder(
                bin.absolutePath,
                "-c", runtimeFile.absolutePath,
                "--no-tun",
                "--socks5", socksPort.toString(),
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(logFile(context)))
            if (settings.lowPower) pb.environment()["TOKIO_WORKER_THREADS"] = "1"
            val proc = pb.start()
            Thread.sleep(250)
            if (!proc.isAlive) {
                return ShellResult(1, "", "进程启动后立即退出，请查看 EasyTier 日志")
            }
            instances[netName] = RunningInstance(netName, proc, extractPid(proc), rpcPort, socksPort, runtimeFile.absolutePath)
            appendLog(context, "EasyTier 网络 $netName 已启动 (--no-tun, rpc=$rpcPort, socks=$socksPort)")
            ShellResult(0, "已启动 $netName", "")
        }.getOrElse { e ->
            ShellResult(1, "", "启动失败: ${e.message}")
        }
    }

    fun stopSingle(context: Context, netName: String): ShellResult {
        val inst = instances.remove(netName) ?: return ShellResult(0, "未运行", "")
        runCatching {
            inst.process.destroy()
            if (!inst.process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                inst.process.destroyForcibly()
            }
        }
        appendLog(context, "EasyTier 网络 $netName 已停止")
        if (instances.isEmpty()) passiveRunning = false
        return ShellResult(0, "已停止 $netName", "")
    }

    fun stopAll(context: Context): ShellResult {
        val keys = instances.keys().toList()
        keys.forEach { stopSingle(context, it) }
        passiveRunning = false
        return ShellResult(0, "已停止所有 EasyTier 网络", "")
    }

    suspend fun queryCli(context: Context, sub: String, port: Int = 15888): String = withContext(Dispatchers.IO) {
        val cli = cliBinary(context)
        if (!cli.exists()) return@withContext "[]"
        runCatching {
            val proc = ProcessBuilder(cli.absolutePath, "-p", "127.0.0.1:$port", "-o", "json", sub)
                .redirectErrorStream(false)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            val finished = proc.waitFor(3, TimeUnit.SECONDS)
            if (!finished) proc.destroyForcibly()
            if (proc.exitValue() == 0 && out.isNotBlank()) out else "[]"
        }.getOrDefault("[]")
    }

    suspend fun getPeers(context: Context, port: Int = 15888): List<EasyTierPeerInfo> {
        val raw = queryCli(context, "peer", port)
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.optJSONObject(i) ?: return@List null
                val clean = { k: String -> o.optString(k, "").trim().let { if (it == "-") "" else it } }
                EasyTierPeerInfo(
                    ipv4 = clean("ipv4"),
                    hostname = o.optString("hostname", "-").ifBlank { "-" },
                    cost = clean("cost"),
                    latMs = clean("lat_ms"),
                    tunnelProto = clean("tunnel_proto"),
                    natType = o.optString("nat_type", o.optString("nat", "")).trim().let {
                        if (it == "-" || it.equals("Unknown", ignoreCase = true)) "" else it
                    },
                    version = o.optString("version", "").trim(),
                )
            }.filterNotNull()
        }.getOrDefault(emptyList())
    }

    suspend fun getRoutes(context: Context, port: Int = 15888): List<EasyTierRouteInfo> {
        val raw = queryCli(context, "route", port)
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.optJSONObject(i) ?: return@List null
                EasyTierRouteInfo(
                    ipv4 = o.optString("ipv4", "-"),
                    hostname = o.optString("hostname", "-"),
                    proxyCidrs = o.optString("proxy_cidrs", ""),
                    nextHop = o.optString("next_hop_hostname", o.optString("next_hop_ipv4", "-")),
                )
            }.filterNotNull()
        }.getOrDefault(emptyList())
    }

    suspend fun getTotalDeviceCount(context: Context): Int? {
        pruneDead()
        if (instances.isEmpty()) return null
        var total = 0
        var anyOk = false
        instances.values.map { it.rpcPort }.distinct().forEach { port ->
            val raw = queryCli(context, "peer", port)
            val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return@forEach
            anyOk = true
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ipv4 = o.optString("ipv4", "").trim()
                val host = o.optString("hostname", "").trim()
                if ((ipv4.isNotBlank() && ipv4 != "-") || !host.startsWith("publicserver_", ignoreCase = true)) {
                    total++
                }
            }
        }
        return if (anyOk) total else null
    }

    suspend fun getStatus(context: Context, settings: EasyTierSettings): EasyTierStatus =
        withContext(Dispatchers.IO) {
            pruneDead()
            val avail = isAvailable(context)
            if (!avail) return@withContext EasyTierStatus(available = false)
            val names = activeNetworkNames()
            val running = names.isNotEmpty()
            EasyTierStatus(
                available = true,
                running = running,
                activeCount = names.size,
                rssKb = if (running) getRssKb() else 0L,
                passiveMode = settings.passiveMode || passiveRunning,
                configServer = settings.configServer,
                version = getVersion(context),
                activeNetworks = names,
                peerCount = if (running) getTotalDeviceCount(context) else null,
            )
        }

    fun normalizeIpv4Cidr(raw: String, defaultPrefix: Int = 24): Pair<String, Int>? {
        val trimmed = raw.trim().trim('"', '\'', '[', ']')
        if (trimmed.isBlank() || trimmed == "-") return null
        val parts = trimmed.split('/')
        if (parts.size > 2) return null
        val ipStr = parts[0].trim()
        val prefix = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else defaultPrefix
        if (prefix !in 1..32) return null
        val octets = ipStr.split('.')
        if (octets.size != 4) return null
        val nums = octets.map { it.toIntOrNull() ?: return null }
        if (nums.any { it !in 0..255 }) return null
        // Reject loopback and default route.
        if (nums[0] == 127) return null
        if (nums[0] == 0 && nums[1] == 0 && nums[2] == 0 && nums[3] == 0) return null
        val ipInt = (nums[0] shl 24) or (nums[1] shl 16) or (nums[2] shl 8) or nums[3]
        val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
        val netInt = ipInt and mask
        val netStr = "${(netInt ushr 24) and 0xFF}.${(netInt ushr 16) and 0xFF}.${(netInt ushr 8) and 0xFF}.${netInt and 0xFF}"
        return netStr to prefix
    }

    private fun queryCliSync(context: Context, sub: String, port: Int): String {
        val cli = cliBinary(context)
        if (!cli.exists()) return "[]"
        return runCatching {
            val proc = ProcessBuilder(cli.absolutePath, "-p", "127.0.0.1:$port", "-o", "json", sub)
                .redirectErrorStream(false)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            val finished = proc.waitFor(3, TimeUnit.SECONDS)
            if (!finished) proc.destroyForcibly()
            if (finished && proc.exitValue() == 0 && out.isNotBlank()) out else "[]"
        }.getOrDefault("[]")
    }

    fun collectDynamicCidrsSync(context: Context): List<String> {
        pruneDead()
        if (instances.isEmpty()) return emptyList()
        val cidrs = linkedSetOf<String>()

        // 1. Live route table from running EasyTier instances.
        instances.values.map { it.rpcPort }.distinct().forEach { port ->
            val raw = queryCliSync(context, "route", port)
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val ipv4 = o.optString("ipv4", "")
                    normalizeIpv4Cidr(ipv4, 24)?.let { (net, prefix) -> cidrs.add("$net/$prefix") }
                    val proxyRaw = o.opt("proxy_cidrs")
                    val proxyList = when (proxyRaw) {
                        is JSONArray -> List(proxyRaw.length()) { idx -> proxyRaw.optString(idx, "") }
                        else -> proxyRaw?.toString()
                            ?.replace("[", "")
                            ?.replace("]", "")
                            ?.replace("\"", "")
                            ?.replace("'", "")
                            ?.split(',', ';', ' ', '\t', '\n')
                            .orEmpty()
                    }
                    proxyList.forEach { entry ->
                        normalizeIpv4Cidr(entry, 24)?.let { (net, prefix) -> cidrs.add("$net/$prefix") }
                    }
                }
            }
        }

        // 2. Fallback from local runtime TOML configs so routes exist even before peers connect.
        runCatching {
            instances.values.forEach { inst ->
                if (inst.runtimeTomlPath.isBlank()) return@forEach
                val f = File(inst.runtimeTomlPath)
                if (!f.exists()) return@forEach
                val text = f.readText(Charsets.UTF_8)
                Regex("""(?m)^\s*ipv4\s*=\s*"([^"]+)"""").findAll(text).forEach { m ->
                    normalizeIpv4Cidr(m.groupValues[1], 24)?.let { (net, prefix) -> cidrs.add("$net/$prefix") }
                }
                Regex("""(?m)^\s*cidr\s*=\s*"([^"]+)"""").findAll(text).forEach { m ->
                    normalizeIpv4Cidr(m.groupValues[1], 24)?.let { (net, prefix) -> cidrs.add("$net/$prefix") }
                }
            }
        }
        return cidrs.toList().sorted()
    }

    fun updateLastSyncedCidrs(cidrs: List<String>) {
        lastSyncedCidrs = cidrs.toSet()
    }

    fun startRouteWatcher(context: Context, onChanged: (List<String>) -> Unit) {
        val appCtx = context.applicationContext
        routeWatcherJob?.cancel()
        routeWatcherJob = watcherScope.launch {
            val initialDelays = listOf(2000L, 4000L, 9000L)
            var step = 0
            while (isActive && isRunning()) {
                val waitMs = if (step < initialDelays.size) initialDelays[step++] else 30000L
                delay(waitMs)
                if (!isActive || !isRunning()) break
                val cidrs = collectDynamicCidrsSync(appCtx)
                val set = cidrs.toSet()
                if (set.isNotEmpty() && set != lastSyncedCidrs) {
                    lastSyncedCidrs = set
                    appendLog(appCtx, "检测到 EasyTier 路由变更 (${cidrs.size} 条): ${cidrs.joinToString(", ")}")
                    onChanged(cidrs)
                }
            }
        }
    }

    fun stopRouteWatcher() {
        routeWatcherJob?.cancel()
        routeWatcherJob = null
        lastSyncedCidrs = emptySet()
    }

    fun getAllProxyCidrs(context: Context): List<String> = collectDynamicCidrsSync(context)
}
