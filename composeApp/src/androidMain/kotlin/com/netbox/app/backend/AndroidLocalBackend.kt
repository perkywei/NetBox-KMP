package com.netbox.app.backend

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.netbox.app.data.BackupFileInfo
import com.netbox.app.data.BackupOptions
import com.netbox.app.data.DEFAULT_LAN_ALLOWED_IPS
import com.netbox.app.data.EasyTierNetworkItem
import com.netbox.app.data.EasyTierPeerInfo
import com.netbox.app.data.EasyTierRouteInfo
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.EasyTierStatus
import com.netbox.app.data.ImportResult
import com.netbox.app.data.MihomoSettings
import com.netbox.app.data.MihomoStatus
import com.netbox.app.data.ProfileItem
import com.netbox.app.data.ProxyMode
import com.netbox.app.data.ShellResult
import com.netbox.app.vpn.LocalEasyTierManager
import com.netbox.app.vpn.NetBoxVpnService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

object AndroidLocalBackend {
    private const val PREFS_NAME = "netbox_local_prefs"
    private const val DASHBOARD_ASSET = "dashboard.zip"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val localApiClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .proxy(Proxy.NO_PROXY)
            .build()
    }

    fun baseDir(context: Context): File = File(CommonStore.baseDir().absolutePath).apply { mkdirs() }
    fun profilesDir(context: Context): File = File(baseDir(context), "profiles").apply { mkdirs() }
    fun profilesMetaFile(context: Context): File = File(profilesDir(context), "meta.json")
    fun mihomoDir(context: Context): File = File(baseDir(context), "mihomo").apply { mkdirs() }
    fun dashboardDir(context: Context): File = File(mihomoDir(context), "dashboard").apply { mkdirs() }
    fun runDir(context: Context): File = File(baseDir(context), "run").apply { mkdirs() }
    fun logsDir(context: Context): File = File(baseDir(context), "logs").apply { mkdirs() }
    fun mihomoRuntimeFile(context: Context): File = File(runDir(context), "runtime-config.yaml")
    fun mihomoLogFile(context: Context): File = File(logsDir(context), "mihomo.log")
    fun serviceLogFile(context: Context): File = File(logsDir(context), "service.log")

    fun trimAllLocalLogs(context: Context) {
        val maxKb = AndroidNetworkPrefs.getLogMaxKb()
        val dir = logsDir(context)
        listOf("mihomo.log", "easytier.log", "service.log", "hev.log").forEach { name ->
            AndroidNetworkPrefs.trimLogFileIfNeeded(File(dir, name), maxKb)
        }
    }

    private fun mihomoBin(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libmihomo.so")
    private fun yqBin(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libyq.so")

    fun hasMihomoBinary(context: Context): Boolean = mihomoBin(context).let { it.exists() && it.canExecute() }
    fun hasEasyTierBinary(context: Context): Boolean = LocalEasyTierManager.isAvailable(context)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile private var cachedMihomoVersion: String? = null

    fun getMihomoVersion(context: Context): String {
        cachedMihomoVersion?.let { return it }
        val bin = mihomoBin(context)
        if (!bin.exists()) return ""
        val ver = runCatching {
            val proc = ProcessBuilder(bin.absolutePath, "-v").redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(3, TimeUnit.SECONDS)
            proc.destroy()
            out.lineSequence().firstOrNull().orEmpty().trim()
        }.getOrDefault("")
        if (ver.isNotBlank()) cachedMihomoVersion = ver
        return ver
    }

    private fun ensureDashboardExtracted(context: Context) {
        val indexHtml = File(dashboardDir(context), "index.html")
        if (indexHtml.exists()) return
        runCatching {
            context.assets.open(DASHBOARD_ASSET).use { input ->
                ZipInputStream(input).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val norm = entry.name.replace('\\', '/')
                        val rel = when {
                            norm.startsWith("dashboard/") -> norm.removePrefix("dashboard/")
                            norm.startsWith("dashboard/zashboard/") -> norm.removePrefix("dashboard/zashboard/")
                            else -> norm
                        }
                        if (!entry.isDirectory && rel.isNotBlank() && rel != norm && !rel.contains("..")) {
                            val outFile = File(dashboardDir(context), rel)
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out -> zis.copyTo(out) }
                        }
                        entry = zis.nextEntry
                    }
                }
            }
        }
    }

    private fun readMeta(context: Context): JSONObject {
        val f = profilesMetaFile(context)
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrDefault(JSONObject())
    }

    private fun writeMeta(context: Context, meta: JSONObject) {
        profilesMetaFile(context).writeText(meta.toString(2), Charsets.UTF_8)
    }

    fun getActiveProfileName(context: Context): String = CommonStore.getActiveProfileName()

    private fun setActiveProfileName(context: Context, name: String) {
        CommonStore.setActiveProfileName(name)
    }

    fun getProxyModeSync(context: Context): ProxyMode = CommonStore.getProxyMode()

    fun getPackageListSync(context: Context): Set<String> = CommonStore.getPackageList()

    fun loadMihomoSettings(context: Context): MihomoSettings {
        val p = prefs(context)
        return MihomoSettings(
            bootAutoStart = p.getBoolean("boot_auto_start", false),
            allowLan = p.getBoolean("allow_lan", false),
            lanAllowedIps = p.getString("lan_allowed_ips", DEFAULT_LAN_ALLOWED_IPS) ?: DEFAULT_LAN_ALLOWED_IPS,
            logLevel = p.getString("mihomo_log_level", "").orEmpty(),
            magicDnsLink = p.getBoolean("easytier_magic_dns", true),
            magicDnsSuffix = p.getString("easytier_dns_suffix", "et.net").orEmpty().ifBlank { "et.net" },
            magicDnsServer = p.getString("easytier_dns_server", "100.100.100.101").orEmpty().ifBlank { "100.100.100.101" },
        )
    }

    fun saveMihomoSettings(context: Context, s: MihomoSettings) {
        val cleanLanIps = s.lanAllowedIps
            .split(',', '\n', '\r')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(",")
        prefs(context).edit()
            .putBoolean("boot_auto_start", s.bootAutoStart)
            .putBoolean("allow_lan", s.allowLan)
            .putString("lan_allowed_ips", cleanLanIps)
            .putString("mihomo_log_level", s.logLevel.trim().lowercase())
            .putBoolean("easytier_magic_dns", s.magicDnsLink)
            .putString("easytier_dns_suffix", s.magicDnsSuffix.trim().ifBlank { "et.net" })
            .putString("easytier_dns_server", s.magicDnsServer.trim().ifBlank { "100.100.100.101" })
            .apply()
    }

    fun loadEasyTierSettings(context: Context): EasyTierSettings {
        val p = prefs(context)
        return EasyTierSettings(
            autoStart = p.getBoolean("et_auto_start", false),
            passiveMode = p.getBoolean("et_passive_mode", false),
            configServer = p.getString("et_config_server", "").orEmpty(),
            antiNesting = false,
            lowPower = p.getBoolean("et_low_power", true),
            screenOffSleep = false,
        )
    }

    fun saveEasyTierSettings(context: Context, s: EasyTierSettings) {
        prefs(context).edit()
            .putBoolean("et_auto_start", s.autoStart)
            .putBoolean("et_passive_mode", s.passiveMode)
            .putString("et_config_server", s.configServer.trim())
            .putBoolean("et_low_power", s.lowPower)
            .apply()
    }

    private suspend fun fetchMihomoConnectionsCount(controller: String, secret: String): Int? =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = controller.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
                val port = raw.substringAfterLast(":", "9090").ifBlank { "9090" }
                val reqBuilder = Request.Builder()
                    .url("http://127.0.0.1:$port/connections")
                    .header("Accept", "application/json")
                if (secret.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${secret.trim()}")
                localApiClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching null
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank()) return@runCatching null
                    JSONObject(body).optJSONArray("connections")?.length()
                }
            }.getOrNull()
        }

    suspend fun getMihomoStatus(context: Context): MihomoStatus = withContext(Dispatchers.IO) {
        val installed = hasMihomoBinary(context)
        val running = NetBoxVpnService.runtimeRunning
        val controller = NetBoxVpnService.runtimeController
        val secret = NetBoxVpnService.runtimeSecret
        val connCount = if (running) fetchMihomoConnectionsCount(controller, secret) else null
        MihomoStatus(
            moduleInstalled = installed,
            running = running,
            pid = if (running) NetBoxVpnService.runtimePid else null,
            rssKb = if (running) NetBoxVpnService.getRssKb() else 0L,
            uptimeSec = if (running) NetBoxVpnService.getUptimeSec() else 0L,
            version = getMihomoVersion(context),
            activeProfile = getActiveProfileName(context),
            proxyMode = getProxyModeSync(context),
            allowLan = loadMihomoSettings(context).allowLan,
            tunDevice = "tun0",
            controller = controller,
            secret = secret,
            connectionsCount = connCount,
        )
    }

    suspend fun getEasyTierStatus(context: Context): EasyTierStatus =
        LocalEasyTierManager.getStatus(context, loadEasyTierSettings(context))

    private fun sendVpnAction(context: Context, act: String): ShellResult {
        val intent = Intent(context, NetBoxVpnService::class.java).setAction(act)
        runCatching {
            if (act == NetBoxVpnService.ACTION_START ||
                act == NetBoxVpnService.ACTION_RESTART ||
                act == NetBoxVpnService.ACTION_START_EASYTIER_VPN
            ) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } else {
                context.startService(intent)
            }
        }.onFailure { e ->
            return ShellResult(1, "", "操作 VPN 服务失败: ${e.message}")
        }
        return ShellResult(0, "ok", "")
    }

    fun onEasyTierRoutesChanged(context: Context) {
        if (NetBoxVpnService.runtimeRunning) {
            sendVpnAction(context, NetBoxVpnService.ACTION_RELOAD)
        } else if (NetBoxVpnService.easyTierVpnRunning) {
            sendVpnAction(context, NetBoxVpnService.ACTION_UPDATE_EASYTIER_ROUTES)
        }
    }

    fun mihomoAction(context: Context, action: String): ShellResult {
        if (!hasMihomoBinary(context)) return ShellResult(1, "", "未找到内置 libmihomo.so")
        val act = when (action) {
            "start" -> NetBoxVpnService.ACTION_START
            "stop" -> NetBoxVpnService.ACTION_STOP
            "reload" -> NetBoxVpnService.ACTION_RELOAD
            "restart" -> NetBoxVpnService.ACTION_RESTART
            else -> return ShellResult(1, "", "不支持的操作: $action")
        }
        return sendVpnAction(context, act)
    }

    suspend fun easytierAction(context: Context, action: String, networkName: String = ""): ShellResult {
        val settings = loadEasyTierSettings(context)
        val res = when (action) {
            "start" -> LocalEasyTierManager.startAll(context, settings, networkName)
            "stop" -> if (networkName.isNotBlank()) LocalEasyTierManager.stopSingle(context, networkName) else LocalEasyTierManager.stopAll(context)
            "restart" -> {
                if (networkName.isNotBlank()) {
                    LocalEasyTierManager.stopSingle(context, networkName)
                    LocalEasyTierManager.startAll(context, settings, networkName)
                } else {
                    LocalEasyTierManager.stopAll(context)
                    LocalEasyTierManager.startAll(context, settings)
                }
            }
            "sync-routes" -> {
                if (!LocalEasyTierManager.isRunning()) return ShellResult(1, "", "EasyTier 未运行")
                val cidrs = LocalEasyTierManager.collectDynamicCidrsSync(context)
                LocalEasyTierManager.updateLastSyncedCidrs(cidrs)
                if (NetBoxVpnService.runtimeRunning) {
                    sendVpnAction(context, NetBoxVpnService.ACTION_RELOAD)
                } else if (android.net.VpnService.prepare(context) == null) {
                    sendVpnAction(context, NetBoxVpnService.ACTION_START_EASYTIER_VPN)
                }
                return ShellResult(0, "已同步 ${cidrs.size} 条 EasyTier 路由", "")
            }
            else -> ShellResult(1, "", "不支持的操作: $action")
        }
        when (action) {
            "start", "restart" -> if (res.isSuccess) {
                LocalEasyTierManager.startRouteWatcher(context) { onEasyTierRoutesChanged(context) }
                if (NetBoxVpnService.runtimeRunning) {
                    mihomoAction(context, "reload")
                } else if (android.net.VpnService.prepare(context) == null) {
                    sendVpnAction(context, NetBoxVpnService.ACTION_START_EASYTIER_VPN)
                }
            }
            "stop" -> {
                if (!LocalEasyTierManager.isRunning()) {
                    LocalEasyTierManager.stopRouteWatcher()
                    sendVpnAction(context, NetBoxVpnService.ACTION_STOP_EASYTIER_VPN)
                } else if (NetBoxVpnService.runtimeRunning) {
                    mihomoAction(context, "reload")
                } else if (NetBoxVpnService.easyTierVpnRunning) {
                    sendVpnAction(context, NetBoxVpnService.ACTION_UPDATE_EASYTIER_ROUTES)
                }
            }
        }
        return res
    }

    internal fun isValidGeoFile(name: String, file: File): Boolean = when {
        name.endsWith(".dat", ignoreCase = true) -> isValidProtobufDat(file)
        name.endsWith(".mmdb", ignoreCase = true) || name.endsWith(".metadb", ignoreCase = true) -> isValidMmdb(file)
        else -> file.exists() && file.length() > 1024L
    }

    private fun isValidProtobufDat(file: File): Boolean {
        val size = file.length()
        if (!file.exists() || size < 64L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                var pos = 0L
                var count = 0
                while (pos < size) {
                    raf.seek(pos)
                    val tag = raf.read()
                    if (tag != 0x0A) return@use false
                    var length = 0L
                    var shift = 0
                    while (true) {
                        val b = raf.read()
                        if (b < 0 || shift > 35) return@use false
                        length = length or ((b and 0x7F).toLong() shl shift)
                        if ((b and 0x80) == 0) break
                        shift += 7
                    }
                    val nextPos = raf.filePointer + length
                    if (length < 0L || nextPos > size) return@use false
                    pos = nextPos
                    count++
                }
                pos == size && count > 0
            }
        }.getOrDefault(false)
    }

    private fun isValidMmdb(file: File): Boolean {
        val size = file.length()
        if (!file.exists() || size < 1024L) return false
        val marker = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(), 0xEF.toByte(),
            'M'.code.toByte(), 'a'.code.toByte(), 'x'.code.toByte(),
            'M'.code.toByte(), 'i'.code.toByte(), 'n'.code.toByte(),
            'd'.code.toByte(), '.'.code.toByte(), 'c'.code.toByte(),
            'o'.code.toByte(), 'm'.code.toByte(),
        )
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val tailLen = minOf(size, 131072L).toInt()
                raf.seek(size - tailLen)
                val buf = ByteArray(tailLen)
                raf.readFully(buf)
                var i = 0
                val limit = buf.size - marker.size
                while (i <= limit) {
                    var matched = true
                    var j = 0
                    while (j < marker.size) {
                        if (buf[i + j] != marker[j]) {
                            matched = false
                            break
                        }
                        j++
                    }
                    if (matched) return@use true
                    i++
                }
                false
            }
        }.getOrDefault(false)
    }

    private fun ensureGeoFilesExtracted(context: Context) {
        val geoNames = listOf("geoip.metadb", "geosite.dat", "geoip.dat", "country.mmdb")
        val targetDir = mihomoDir(context)
        if (geoNames.all { isValidGeoFile(it, File(targetDir, it)) }) return
        runCatching {
            geoNames.forEach { fname ->
                val outFile = File(targetDir, fname)
                if (!isValidGeoFile(fname, outFile)) {
                    val tmp = File(targetDir, "$fname.tmp")
                    context.assets.open(fname).use { input ->
                        FileOutputStream(tmp).use { out -> input.copyTo(out) }
                    }
                    if (isValidGeoFile(fname, tmp)) {
                        if (!tmp.renameTo(outFile)) {
                            tmp.copyTo(outFile, overwrite = true)
                        }
                    }
                    tmp.delete()
                }
            }
        }
    }

    suspend fun updateGeoData(
        context: Context,
        useProxy: Boolean,
        useMirror: Boolean,
        mirrorUrl: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val client = if (useProxy) {
                val proxyPort = AndroidNetworkPrefs.resolveLocalProxyPort(context)
                httpClient.newBuilder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))).build()
            } else {
                httpClient.newBuilder().proxy(Proxy.NO_PROXY).build()
            }
            val geoNames = listOf("geoip.metadb", "geosite.dat", "geoip.dat", "country.mmdb")
            val mirrorPrefixes = if (useMirror) {
                val list = AndroidNetworkPrefs.getEnabledMirrors()
                    .ifEmpty { if (mirrorUrl.isNotBlank()) listOf(mirrorUrl) else emptyList() }
                    .map { m -> val t = m.trim(); if (t.endsWith("/")) t else "$t/" }
                if (list.isNotEmpty()) list else listOf("")
            } else {
                listOf("")
            }
            val targetDir = mihomoDir(context)
            var updated = 0
            val fails = mutableListOf<String>()
            geoNames.forEach { name ->
                val rawUrl = "https://github.com/MetaCubeX/meta-rules-dat/releases/download/latest/$name"
                val tmp = File(context.cacheDir, "nb_geo_$name.tmp")
                var ok = false
                for (prefix in mirrorPrefixes) {
                    val finalUrl = if (prefix.isNotEmpty()) "$prefix$rawUrl" else rawUrl
                    val attempt = runCatching {
                        val req = Request.Builder().url(finalUrl).header("User-Agent", "NetBox").build()
                        client.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            val body = resp.body ?: error("empty")
                            body.byteStream().use { inp -> FileOutputStream(tmp).use { out -> inp.copyTo(out) } }
                        }
                        if (!isValidGeoFile(name, tmp)) error("文件校验失败（可能下载中断）")
                        val dst = File(targetDir, name)
                        tmp.copyTo(dst, overwrite = true)
                        true
                    }.getOrDefault(false)
                    if (attempt) {
                        ok = true
                        break
                    }
                }
                if (!ok) fails.add(name)
                tmp.delete()
                if (ok) updated++
            }
            if (updated == 0) error("全部 GEO 文件下载失败，请检查网络、代理或镜像源")
            if (NetBoxVpnService.runtimeRunning) mihomoAction(context, "reload")
            if (fails.isEmpty()) "已更新全部 $updated 个 GEO 数据文件"
            else "已更新 $updated 个，失败：${fails.joinToString(", ")}"
        }
    }

    fun prepareRuntimeMihomoConfigSync(context: Context): Boolean {
        ensureDashboardExtracted(context)
        ensureGeoFilesExtracted(context)
        val profiles = listProfilesSync(context)
        val activeName = getActiveProfileName(context).takeIf { n -> profiles.any { it.name == n } }
            ?: profiles.firstOrNull()?.name
            ?: return false
        setActiveProfileName(context, activeName)
        val src = File(profilesDir(context), activeName)
        if (!src.exists()) return false
        val dst = mihomoRuntimeFile(context)
        val tmp = File(dst.parentFile, "${dst.name}.tmp")
        src.copyTo(tmp, overwrite = true)

        val settings = loadMihomoSettings(context)
        val yq = yqBin(context)
        val allowLan = if (settings.allowLan) "true" else "false"
        val lanIps = settings.lanAllowedIps
            .split(',', '\n', '\r')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf("127.0.0.1/32", "::1/128") }
        val lanIpsYaml = lanIps.joinToString(",") { "\"$it\"" }
        val dashDir = dashboardDir(context).absolutePath

        val cfgMixedPort = runCatching { AndroidNetworkPrefs.extractMixedPortFromYaml(src.readText(Charsets.UTF_8)) }.getOrNull()
        val effectivePort = cfgMixedPort ?: NetBoxVpnService.LOCAL_MIXED_PORT
        NetBoxVpnService.activeMixedPort = effectivePort
        AndroidNetworkPrefs.lastResolvedProxyPort = effectivePort

        if (yq.exists() && yq.canExecute()) {
            val exprs = buildList {
                add(".tun.enable = false")
                if (cfgMixedPort == null) add(".mixed-port = $effectivePort")
                add(".external-controller = \"127.0.0.1:9090\"")
                add(".external-ui = \"$dashDir\"")
                add(".allow-lan = $allowLan")
                if (settings.allowLan) add(".lan-allowed-ips = [$lanIpsYaml]")
                if (settings.logLevel.isNotBlank()) add(".log-level = \"${settings.logLevel}\"")
                // Attach EasyTier SOCKS5 proxy when EasyTier is running in --no-tun mode.
                val socksPort = LocalEasyTierManager.primarySocksPort()
                if (socksPort != null) {
                    add(".proxies = ((.proxies // []) | map(select(.name != \"NetBox-EasyTier\")) + [{\"name\": \"NetBox-EasyTier\", \"type\": \"socks5\", \"server\": \"127.0.0.1\", \"port\": $socksPort, \"udp\": true}])")
                    val extraRules = mutableListOf<String>()
                    LocalEasyTierManager.getAllProxyCidrs(context).forEach { cidr ->
                        extraRules.add("\"IP-CIDR,$cidr,NetBox-EasyTier,no-resolve\"")
                    }
                    if (settings.magicDnsLink) {
                        val suffix = settings.magicDnsSuffix.trim().removePrefix(".").ifBlank { "et.net" }
                        add(".dns[\"fake-ip-filter\"] = ((.dns[\"fake-ip-filter\"] // []) + [\"+.$suffix\"] | unique)")
                        extraRules.add("\"DOMAIN-SUFFIX,$suffix,NetBox-EasyTier\"")
                    }
                    if (extraRules.isNotEmpty()) {
                        add(".rules = ([${extraRules.joinToString(",")}] + (.rules // []))")
                    }
                }
            }
            val expr = exprs.joinToString(" | ")
            val ok = runCatching {
                val proc = ProcessBuilder(yq.absolutePath, "eval", "-i", expr, tmp.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor(5, TimeUnit.SECONDS)
                proc.exitValue() == 0
            }.getOrDefault(false)
            if (!ok) {
                appendServiceLog(context, "libyq.so 覆写失败，尝试保留原配置启动")
            }
            val secret = runCatching {
                val proc = ProcessBuilder(yq.absolutePath, "eval", ".secret // \"\"", tmp.absolutePath)
                    .redirectErrorStream(false)
                    .start()
                val s = proc.inputStream.bufferedReader().readText().trim()
                proc.waitFor(3, TimeUnit.SECONDS)
                if (s == "null") "" else s
            }.getOrDefault("")
            NetBoxVpnService.runtimeSecret = secret
        }
        if (!tmp.renameTo(dst)) {
            tmp.copyTo(dst, overwrite = true)
            tmp.delete()
        }
        NetBoxVpnService.runtimeController = "127.0.0.1:9090"
        return true
    }

    private fun listProfilesSync(context: Context): List<ProfileItem> {
        val active = getActiveProfileName(context)
        val meta = readMeta(context)
        return profilesDir(context).listFiles { f ->
            f.isFile && (f.name.endsWith(".yaml") || f.name.endsWith(".yml"))
        }?.sortedBy { it.name.lowercase() }?.map { f ->
            val m = meta.optJSONObject(f.name)
            ProfileItem(
                name = f.name,
                sizeBytes = f.length(),
                mtimeSec = f.lastModified() / 1000L,
                active = f.name == active,
                subscriptionUrl = m?.optString("url", "").orEmpty(),
                useProxy = m?.optBoolean("use_proxy", false) ?: false,
            )
        }.orEmpty()
    }

    suspend fun listProfiles(context: Context): List<ProfileItem> = withContext(Dispatchers.IO) {
        listProfilesSync(context)
    }

    suspend fun useProfile(context: Context, name: String, coreRunning: Boolean): ShellResult = withContext(Dispatchers.IO) {
        val f = File(profilesDir(context), name)
        if (!f.exists()) return@withContext ShellResult(1, "", "配置不存在: $name")
        setActiveProfileName(context, name)
        if (coreRunning) mihomoAction(context, "reload") else ShellResult(0, "已切换", "")
    }

    suspend fun readProfileContent(context: Context, name: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(profilesDir(context), name)
            if (!f.exists()) error("配置不存在: $name")
            f.readText(Charsets.UTF_8)
        }
    }

    suspend fun readMihomoRuntimeConfig(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val f = mihomoRuntimeFile(context)
            if (!f.exists()) {
                if (!prepareRuntimeMihomoConfigSync(context)) error("暂无可用配置")
            }
            f.readText(Charsets.UTF_8)
        }
    }

    suspend fun readEasyTierRuntimeConfig(): Result<String> = withContext(Dispatchers.IO) {
        val raw = LocalEasyTierManager.readRuntimeConfig()
        if (raw.isBlank()) Result.failure(IllegalStateException("EasyTier 当前未运行，暂无运行时配置"))
        else Result.success(raw)
    }

    private fun validateMihomoYaml(context: Context, file: File): Pair<Boolean, String> {
        ensureGeoFilesExtracted(context)
        val bin = mihomoBin(context)
        if (!bin.exists()) return true to ""
        return runCatching {
            val proc = ProcessBuilder(bin.absolutePath, "-t", "-d", mihomoDir(context).absolutePath, "-f", file.absolutePath)
                .redirectErrorStream(true)
                .start()
            val out = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor(8, TimeUnit.SECONDS)
            (proc.exitValue() == 0) to out
        }.getOrElse { e -> false to (e.message ?: "校验异常") }
    }

    private fun sanitizeFileName(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .ifBlank { "profile" }
            .let { if (it.endsWith(".yaml") || it.endsWith(".yml")) it else "$it.yaml" }

    suspend fun saveProfileContent(
        context: Context,
        rawName: String,
        content: String,
        isActive: Boolean = false,
        coreRunning: Boolean = false,
        reloadIfActiveAndRunning: Boolean = false,
    ): ImportResult = withContext(Dispatchers.IO) {
        val cleanName = sanitizeFileName(rawName)
        val tmp = File(context.cacheDir, "nb_local_test.yaml")
        tmp.writeText(content, Charsets.UTF_8)
        val (ok, msg) = validateMihomoYaml(context, tmp)
        if (!ok) {
            tmp.delete()
            return@withContext ImportResult(false, "配置校验未通过: ${msg.take(180)}")
        }
        val dst = File(profilesDir(context), cleanName)
        tmp.copyTo(dst, overwrite = true)
        tmp.delete()
        if (getActiveProfileName(context).isBlank() || isActive) setActiveProfileName(context, cleanName)
        if (reloadIfActiveAndRunning && isActive && coreRunning) mihomoAction(context, "reload")
        ImportResult(true, "已保存 $cleanName")
    }

    suspend fun importProfileFromUrl(
        context: Context,
        rawName: String,
        url: String,
        useProxy: Boolean,
        reloadIfActiveAndRunning: Boolean = false,
        isActive: Boolean = false,
        coreRunning: Boolean = false,
    ): ImportResult = withContext(Dispatchers.IO) {
        val client = if (useProxy) {
            val proxyPort = AndroidNetworkPrefs.resolveLocalProxyPort(context)
            httpClient.newBuilder().proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", proxyPort))).build()
        } else {
            httpClient.newBuilder().proxy(Proxy.NO_PROXY).build()
        }
        runCatching {
            val req = Request.Builder().url(url.trim()).header("User-Agent", "clash-verge/v2.0.0 NetBox").build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) error("返回内容为空")
                val resolvedName = rawName.ifBlank {
                    runCatching {
                        val disp = resp.header("Content-Disposition").orEmpty()
                        Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)""").find(disp)?.groupValues?.get(1)
                            ?.let { URLDecoder.decode(it, "UTF-8") }
                            ?: URI(url.trim()).path.substringAfterLast('/').ifBlank { "sub" }
                    }.getOrDefault("sub")
                }
                val saved = saveProfileContent(context, resolvedName, body, isActive, coreRunning, reloadIfActiveAndRunning)
                if (saved.success) {
                    val clean = sanitizeFileName(resolvedName)
                    val meta = readMeta(context)
                    meta.put(clean, JSONObject().put("url", url.trim()).put("use_proxy", useProxy))
                    writeMeta(context, meta)
                }
                saved
            }
        }.getOrElse { e -> ImportResult(false, "下载失败: ${e.message}") }
    }

    suspend fun updateProfileMeta(context: Context, oldName: String, rawNewName: String, url: String, useProxy: Boolean): ShellResult =
        withContext(Dispatchers.IO) {
            val newName = sanitizeFileName(rawNewName)
            val oldFile = File(profilesDir(context), oldName)
            val newFile = File(profilesDir(context), newName)
            if (!oldFile.exists()) return@withContext ShellResult(1, "", "原配置不存在")
            if (oldName != newName) {
                oldFile.renameTo(newFile)
                if (getActiveProfileName(context) == oldName) setActiveProfileName(context, newName)
            }
            val meta = readMeta(context)
            meta.remove(oldName)
            meta.put(newName, JSONObject().put("url", url.trim()).put("use_proxy", useProxy))
            writeMeta(context, meta)
            ShellResult(0, "已更新", "")
        }

    suspend fun deleteProfile(context: Context, name: String): ShellResult = withContext(Dispatchers.IO) {
        val f = File(profilesDir(context), name)
        if (f.exists()) f.delete()
        val meta = readMeta(context)
        meta.remove(name)
        writeMeta(context, meta)
        if (getActiveProfileName(context) == name) {
            setActiveProfileName(context, listProfilesSync(context).firstOrNull()?.name.orEmpty())
        }
        ShellResult(0, "已删除", "")
    }

    // --- EasyTier Networks ---
    suspend fun listEasyTierNetworks(context: Context, activeNames: List<String> = emptyList()): List<EasyTierNetworkItem> =
        withContext(Dispatchers.IO) {
            val active = activeNames.toSet()
            LocalEasyTierManager.networksDir(context).listFiles { f ->
                f.isFile && f.name.endsWith(".toml")
            }?.sortedBy { it.name.lowercase() }?.map { f ->
                val enabled = !f.name.endsWith(".disabled.toml")
                val clean = f.name.removeSuffix(".disabled.toml").removeSuffix(".toml")
                EasyTierNetworkItem(
                    name = clean,
                    enabled = enabled,
                    running = clean in active,
                    sizeBytes = f.length(),
                )
            }.orEmpty()
        }

    suspend fun readEasyTierToml(context: Context, name: String, enabled: Boolean): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fn = if (enabled) "$name.toml" else "$name.disabled.toml"
            val f = File(LocalEasyTierManager.networksDir(context), fn)
            if (!f.exists()) error("配置不存在: $fn")
            f.readText(Charsets.UTF_8)
        }
    }

    suspend fun saveEasyTierToml(
        context: Context,
        name: String,
        enabled: Boolean,
        content: String,
        oldName: String = "",
        wasRunning: Boolean = false,
    ): ShellResult = withContext(Dispatchers.IO) {
        val clean = name.trim().replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_").ifBlank { "net" }
        val dir = LocalEasyTierManager.networksDir(context)
        if (oldName.isNotBlank() && oldName != clean) {
            File(dir, "$oldName.toml").delete()
            File(dir, "$oldName.disabled.toml").delete()
            if (wasRunning) LocalEasyTierManager.stopSingle(context, oldName)
        }
        val target = File(dir, if (enabled) "$clean.toml" else "$clean.disabled.toml")
        target.writeText(content.replace("\r\n", "\n"), Charsets.UTF_8)
        if (wasRunning && enabled) {
            LocalEasyTierManager.startAll(context, loadEasyTierSettings(context), clean)
            if (NetBoxVpnService.runtimeRunning) mihomoAction(context, "reload")
        }
        ShellResult(0, "已保存 $clean", "")
    }

    suspend fun deleteEasyTierNetwork(context: Context, name: String): ShellResult = withContext(Dispatchers.IO) {
        LocalEasyTierManager.stopSingle(context, name)
        val dir = LocalEasyTierManager.networksDir(context)
        File(dir, "$name.toml").delete()
        File(dir, "$name.disabled.toml").delete()
        if (NetBoxVpnService.runtimeRunning) mihomoAction(context, "reload")
        ShellResult(0, "已删除 $name", "")
    }

    suspend fun getEasyTierPeers(context: Context, port: Int = 15888): List<EasyTierPeerInfo> =
        LocalEasyTierManager.getPeers(context, port)

    suspend fun getEasyTierRoutes(context: Context, port: Int = 15888): List<EasyTierRouteInfo> =
        LocalEasyTierManager.getRoutes(context, port)

    // --- App Routing ---
    suspend fun savePackageConfig(context: Context, mode: ProxyMode, packages: Set<String>, applyImmediately: Boolean): ShellResult =
        withContext(Dispatchers.IO) {
            CommonStore.setProxyMode(mode)
            CommonStore.setPackageList(packages)
            if (applyImmediately && NetBoxVpnService.runtimeRunning) {
                mihomoAction(context, "restart")
            } else {
                ShellResult(0, "已保存分流配置", "")
            }
        }

    // --- Logs ---
    private fun logFileFor(context: Context, target: String): File = when (target) {
        "mihomo" -> mihomoLogFile(context)
        "easytier" -> LocalEasyTierManager.logFile(context)
        else -> serviceLogFile(context)
    }

    fun appendServiceLog(context: Context, msg: String, level: String = "Info") {
        if (!AndroidNetworkPrefs.shouldLog(level)) return
        runCatching {
            val f = serviceLogFile(context)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            f.appendText("$ts [local/$level]: $msg\n", Charsets.UTF_8)
            AndroidNetworkPrefs.trimLogFileIfNeeded(f, AndroidNetworkPrefs.getLogMaxKb())
        }
    }

    suspend fun getLogs(context: Context, target: String, lines: Int = 250): String = withContext(Dispatchers.IO) {
        val f = logFileFor(context, target)
        AndroidNetworkPrefs.trimLogFileIfNeeded(f, AndroidNetworkPrefs.getLogMaxKb())
        if (!f.exists() || f.length() == 0L) return@withContext "(暂无日志)"
        runCatching {
            f.readLines(Charsets.UTF_8).takeLast(lines).joinToString("\n").ifBlank { "(暂无日志)" }
        }.getOrDefault("(读取日志失败)")
    }

    suspend fun clearLogs(context: Context, target: String): ShellResult = withContext(Dispatchers.IO) {
        val f = logFileFor(context, target)
        runCatching {
            if (f.exists()) f.writeText("", Charsets.UTF_8)
            ShellResult(0, "已清空", "")
        }.getOrElse { e -> ShellResult(1, "", e.message ?: "清空失败") }
    }

    suspend fun exportLogToDownload(context: Context, tabKey: String, content: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "NetBox_${tabKey}_$ts.log"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("创建导出文件失败")
            context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: error("写入导出文件失败")
            "Download/$fileName"
        }
    }

    suspend fun probeCoreCapabilities(context: Context): String = withContext(Dispatchers.IO) {
        buildString {
            appendLine("=== Mihomo (Standard Mode) ===")
            appendLine(getMihomoVersion(context).ifBlank { "(未找到)" })
            appendLine("=== EasyTier (Standard Mode) ===")
            appendLine(LocalEasyTierManager.getVersion(context).ifBlank { "(未找到)" })
        }
    }

}
