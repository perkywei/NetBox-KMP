package com.netbox.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.netbox.app.MainActivity
import com.netbox.app.R
import com.netbox.app.backend.AndroidLocalBackend
import com.netbox.app.backend.AndroidNetworkPrefs
import com.netbox.app.data.ProxyMode
import hev.htproxy.TProxyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class NetBoxVpnService : VpnService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateMutex = Mutex()
    private var vpnPfd: ParcelFileDescriptor? = null
    private var mihomoProcess: Process? = null
    private var activeEasyTierCidrs: List<String> = emptyList()
    @Volatile private var stopping = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                starting = false
                serviceScope.launch {
                    stateMutex.withLock {
                        stopMihomoProcessBlocking()
                        stopTunnelOnlyBlocking()
                        if (LocalEasyTierManager.isRunning()) {
                            appendLog("Mihomo 已停止，检测到 EasyTier 运行中，自动切换为 EasyTier 独立组网 VPN")
                            startEasyTierOnlyVpnStack(forceRebuild = true)
                        } else {
                            vpnMode = VpnMode.NONE
                            easyTierVpnRunning = false
                            activeEasyTierCidrs = emptyList()
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
            ACTION_RELOAD -> {
                serviceScope.launch {
                    stateMutex.withLock {
                        if (vpnMode == VpnMode.MIHOMO) {
                            reloadMihomoConfig()
                        } else if (vpnMode == VpnMode.EASYTIER_ONLY) {
                            startEasyTierOnlyVpnStack(forceRebuild = false)
                        }
                    }
                }
            }
            ACTION_RESTART -> {
                lastErrorFlow.value = null
                starting = true
                startForeground(NOTIF_ID, buildNotification("正在重启 NetBox 标准模式…"))
                serviceScope.launch {
                    stateMutex.withLock {
                        stopMihomoProcessBlocking()
                        stopTunnelOnlyBlocking()
                        startVpnStack()
                    }
                }
            }
            ACTION_START_EASYTIER_VPN, ACTION_UPDATE_EASYTIER_ROUTES -> {
                if (vpnMode == VpnMode.NONE || intent.action == ACTION_START_EASYTIER_VPN) {
                    startForeground(NOTIF_ID, buildNotification("正在启动 EasyTier 独立组网…"))
                }
                val force = intent.action == ACTION_START_EASYTIER_VPN
                serviceScope.launch {
                    stateMutex.withLock {
                        if (vpnMode == VpnMode.MIHOMO) {
                            reloadMihomoConfig()
                        } else {
                            startEasyTierOnlyVpnStack(forceRebuild = force)
                        }
                    }
                }
            }
            ACTION_STOP_EASYTIER_VPN -> {
                serviceScope.launch {
                    stateMutex.withLock {
                        if (vpnMode == VpnMode.MIHOMO) {
                            reloadMihomoConfig()
                        } else if (vpnMode == VpnMode.EASYTIER_ONLY) {
                            stopVpnStackBlocking()
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
            null -> {
                // Android Always-on VPN launch.
                lastErrorFlow.value = null
                starting = true
                startForeground(NOTIF_ID, buildNotification("正在启动 NetBox 标准模式…"))
                serviceScope.launch {
                    stateMutex.withLock {
                        val mihomo = AndroidLocalBackend.loadMihomoSettings(this@NetBoxVpnService)
                        val et = AndroidLocalBackend.loadEasyTierSettings(this@NetBoxVpnService)
                        if (et.autoStart && !LocalEasyTierManager.isRunning()) {
                            val r = LocalEasyTierManager.startAll(this@NetBoxVpnService, et)
                            if (r.isSuccess) {
                                LocalEasyTierManager.startRouteWatcher(this@NetBoxVpnService) {
                                    AndroidLocalBackend.onEasyTierRoutesChanged(this@NetBoxVpnService)
                                }
                            }
                        }
                        if (!mihomo.bootAutoStart && et.autoStart && LocalEasyTierManager.isRunning()) {
                            appendLog("Always-on VPN 启动：按设置仅启动 EasyTier 独立组网")
                            startEasyTierOnlyVpnStack(forceRebuild = true)
                        } else {
                            if (vpnMode == VpnMode.EASYTIER_ONLY) {
                                appendLog("检测到 EasyTier 正在占用 VPN，自动切换为 Mihomo 全局模式（EasyTier 保持在线）")
                            }
                            stopMihomoProcessBlocking()
                            stopTunnelOnlyBlocking()
                            startVpnStack()
                        }
                    }
                }
            }
            else -> {
                lastErrorFlow.value = null
                starting = true
                startForeground(NOTIF_ID, buildNotification("正在启动 NetBox 标准模式…"))
                serviceScope.launch {
                    stateMutex.withLock {
                        if (vpnMode == VpnMode.EASYTIER_ONLY) {
                            appendLog("检测到 EasyTier 正在占用 VPN，自动切换为 Mihomo 全局模式（EasyTier 保持在线）")
                        }
                        stopMihomoProcessBlocking()
                        stopTunnelOnlyBlocking()
                        startVpnStack()
                    }
                }
            }
        }
        return START_STICKY
    }

    override fun onRevoke() {
        serviceScope.launch {
            stopVpnStack()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        super.onRevoke()
    }

    override fun onDestroy() {
        stopVpnStackBlocking()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun failStart(reason: String, cleanupStack: Boolean = false, allowFallbackToEasyTier: Boolean = true) {
        appendLog(reason, "Error")
        starting = false
        if (cleanupStack) {
            stopMihomoProcessBlocking()
            stopTunnelOnlyBlocking()
        }
        lastErrorFlow.value = reason
        if (allowFallbackToEasyTier && LocalEasyTierManager.isRunning()) {
            appendLog("Mihomo 启动失败，回退保持 EasyTier 独立组网 VPN")
            startEasyTierOnlyVpnStack(forceRebuild = true)
            return
        }
        vpnMode = VpnMode.NONE
        easyTierVpnRunning = false
        activeEasyTierCidrs = emptyList()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startEasyTierOnlyVpnStack(forceRebuild: Boolean = false) {
        val socksPort = LocalEasyTierManager.primarySocksPort()
        if (socksPort == null) {
            stopVpnStackBlocking()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val cidrs = LocalEasyTierManager.collectDynamicCidrsSync(this)
        LocalEasyTierManager.updateLastSyncedCidrs(cidrs)
        val tproxyRunning = runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
        if (!forceRebuild && vpnMode == VpnMode.EASYTIER_ONLY && cidrs == activeEasyTierCidrs && tproxyRunning) {
            return
        }

        stopTunnelOnlyBlocking()
        val builder = Builder()
            .setSession("NetBox EasyTier")
            .setMtu(VPN_MTU)
            .addAddress("172.19.0.1", 30)
        runCatching { builder.addDisallowedApplication(packageName) }

        var addedRoutes = 0
        cidrs.forEach { c ->
            LocalEasyTierManager.normalizeIpv4Cidr(c)?.let { (net, prefix) ->
                runCatching {
                    builder.addRoute(net, prefix)
                    addedRoutes++
                }
            }
        }
        if (addedRoutes == 0) {
            // Keep tunnel alive with a harmless placeholder route until EasyTier advertises routes.
            runCatching { builder.addRoute("172.19.0.0", 30) }
        }

        val pfd = runCatching { builder.establish() }.getOrNull()
        if (pfd == null) {
            failStart("EasyTier VPN 启动失败：未授予 VPN 权限", allowFallbackToEasyTier = false)
            return
        }
        vpnPfd = pfd

        val tproxyCfg = File(AndroidLocalBackend.runDir(this), "tproxy.yaml")
        val hevLog = File(AndroidLocalBackend.logsDir(this), "hev.log")
        AndroidLocalBackend.trimAllLocalLogs(this)
        val hevLogLevel = when (AndroidNetworkPrefs.getAppLogLevel()) {
            "debug" -> "debug"
            "info" -> "info"
            "warn" -> "warn"
            else -> "error"
        }
        tproxyCfg.writeText(
            """
            tunnel:
              name: tun0
              mtu: $VPN_MTU
              multi-queue: false
              ipv4: 172.19.0.1
            socks5:
              port: $socksPort
              address: 127.0.0.1
              udp: 'udp'
            misc:
              task-stack-size: 81920
              tcp-buffer-size: 65536
              max-session-count: 0
              log-file: ${hevLog.absolutePath}
              log-level: $hevLogLevel
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )

        val started = runCatching {
            TProxyService.TProxyStartService(tproxyCfg.absolutePath, pfd.fd)
        }.getOrDefault(false)
        if (!started) {
            failStart("EasyTier VPN 启动失败：hev-socks5-tunnel 启动失败", cleanupStack = true, allowFallbackToEasyTier = false)
            return
        }

        vpnMode = VpnMode.EASYTIER_ONLY
        easyTierVpnRunning = true
        runtimeRunning = false
        starting = false
        activeEasyTierCidrs = cidrs
        val desc = if (addedRoutes > 0) "NetBox EasyTier 独立组网运行中 ($addedRoutes 条路由)" else "NetBox EasyTier 独立组网运行中（等待路由同步）"
        updateNotification(desc)
        appendLog("EasyTier 独立组网 VPN 已启动/更新 (socks=$socksPort, routes=$addedRoutes: ${cidrs.joinToString(", ")})")
    }

    private fun readNewMihomoErrorHint(logFile: File, offset: Long): String? {
        if (!logFile.exists() || logFile.length() <= offset) return null
        return runCatching {
            val len = minOf(logFile.length() - offset, 16384L).toInt()
            val bytes = ByteArray(len)
            java.io.RandomAccessFile(logFile, "r").use { raf ->
                raf.seek(logFile.length() - len)
                raf.readFully(bytes)
            }
            val text = String(bytes, Charsets.UTF_8)
            val lines = text.lineSequence().filter {
                it.contains("level=fatal") || it.contains("level=error") || it.contains("level=warning")
            }.toList()
            val last = lines.lastOrNull() ?: return@runCatching null
            val msg = Regex("""msg="([^"]+)"""").find(last)?.groupValues?.getOrNull(1) ?: last.trim()
            msg.take(80)
        }.getOrNull()
    }

    private fun startVpnStack() {
        stopping = false
        starting = true
        lastErrorFlow.value = null
        val bin = File(applicationInfo.nativeLibraryDir, "libmihomo.so")
        if (!bin.exists()) {
            failStart("启动失败：未找到内置 libmihomo.so")
            return
        }

        val okBuilt = AndroidLocalBackend.prepareRuntimeMihomoConfigSync(this)
        if (!okBuilt) {
            failStart("启动失败：未找到可用 Mihomo 配置，请先在配置页导入并启用")
            return
        }

        val mihomoDir = AndroidLocalBackend.mihomoDir(this)
        val runtimeCfg = AndroidLocalBackend.mihomoRuntimeFile(this)
        val logFile = AndroidLocalBackend.mihomoLogFile(this)
        AndroidLocalBackend.trimAllLocalLogs(this)
        val logOffset = if (logFile.exists()) logFile.length() else 0L

        runCatching {
            val proc = ProcessBuilder(
                bin.absolutePath,
                "-d", mihomoDir.absolutePath,
                "-f", runtimeCfg.absolutePath,
            ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(logFile)).start()
            mihomoProcess = proc
            runtimePid = extractPid(proc)
            runtimeStartMs = System.currentTimeMillis()
            appendLog("libmihomo.so 已启动 (pid=$runtimePid)")
        }.onFailure { e ->
            failStart("启动失败：无法启动 Mihomo (${e.message})")
            return
        }

        // Wait up to 15 seconds for mixed-port to become ready.
        val mixedPort = activeMixedPort
        var ready = false
        val deadline = System.currentTimeMillis() + 15000L
        while (System.currentTimeMillis() < deadline && !stopping) {
            val p = mihomoProcess
            if (p == null || !p.isAlive) break
            val connected = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", mixedPort), 200)
                    true
                }
            }.getOrDefault(false)
            if (connected) {
                ready = true
                break
            }
            Thread.sleep(150)
        }
        if (!ready) {
            val processExited = mihomoProcess?.isAlive != true
            val hint = readNewMihomoErrorHint(logFile, logOffset)
            val reason = "Mihomo 启动失败：${if (processExited) "进程提前退出" else "端口 $mixedPort 超时未就绪"}${hint?.let { "（$it）" } ?: ""}，请查看日志"
            failStart(reason, cleanupStack = true)
            return
        }

        val builder = Builder()
            .setSession("NetBox")
            .setMtu(VPN_MTU)
            .addAddress("172.19.0.1", 30)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("172.19.0.2")

        val mode = AndroidLocalBackend.getProxyModeSync(this)
        val pkgs = AndroidLocalBackend.getPackageListSync(this)
        when (mode) {
            ProxyMode.WHITELIST -> {
                var added = 0
                pkgs.filter { it != packageName }.forEach { pkg ->
                    runCatching {
                        builder.addAllowedApplication(pkg)
                        added++
                    }
                }
                if (added == 0) {
                    runCatching { builder.addDisallowedApplication(packageName) }
                }
            }
            ProxyMode.BLACKLIST -> {
                runCatching { builder.addDisallowedApplication(packageName) }
                pkgs.filter { it != packageName }.forEach { pkg ->
                    runCatching { builder.addDisallowedApplication(pkg) }
                }
            }
            ProxyMode.CORE -> {
                // Exclude self UID so libmihomo.so and libeasytier.so never loop back through TUN.
                runCatching { builder.addDisallowedApplication(packageName) }
            }
        }

        val pfd = runCatching { builder.establish() }.getOrNull()
        if (pfd == null) {
            failStart("启动失败：建立 VPN 虚拟网卡失败，请确认已授予 VPN 权限", cleanupStack = true)
            return
        }
        vpnPfd = pfd

        val tproxyCfg = File(AndroidLocalBackend.runDir(this), "tproxy.yaml")
        val hevLog = File(AndroidLocalBackend.logsDir(this), "hev.log")
        val hevLogLevel = when (AndroidNetworkPrefs.getAppLogLevel()) {
            "debug" -> "debug"
            "info" -> "info"
            "warn" -> "warn"
            else -> "error"
        }
        tproxyCfg.writeText(
            """
            tunnel:
              name: tun0
              mtu: $VPN_MTU
              multi-queue: false
              ipv4: 172.19.0.1
            socks5:
              port: $mixedPort
              address: 127.0.0.1
              udp: 'udp'
            mapdns:
              address: 172.19.0.2
              port: 53
              network: 198.19.0.0
              netmask: 255.255.0.0
              cache-size: 10000
            misc:
              task-stack-size: 81920
              tcp-buffer-size: 65536
              max-session-count: 0
              log-file: ${hevLog.absolutePath}
              log-level: $hevLogLevel
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )

        val started = runCatching {
            TProxyService.TProxyStartService(tproxyCfg.absolutePath, pfd.fd)
        }.getOrDefault(false)
        if (!started) {
            failStart("启动失败：hev-socks5-tunnel 启动失败", cleanupStack = true)
            return
        }

        runtimeRunning = true
        vpnMode = VpnMode.MIHOMO
        easyTierVpnRunning = false
        activeEasyTierCidrs = emptyList()
        starting = false
        lastErrorFlow.value = null
        updateNotification("NetBox 标准模式运行中")
        appendLog("VpnService 与 hev-socks5-tunnel 已启动 (Mihomo 全局模式)")
    }

    private fun reloadMihomoConfig() {
        val okBuilt = AndroidLocalBackend.prepareRuntimeMihomoConfigSync(this)
        if (!okBuilt) {
            val msg = "重载失败：无法生成运行时配置"
            appendLog(msg)
            lastErrorFlow.value = msg
            return
        }
        val runtimeCfg = AndroidLocalBackend.mihomoRuntimeFile(this)
        val payload = runCatching { runtimeCfg.readText(Charsets.UTF_8) }.getOrNull()
        if (payload.isNullOrBlank()) {
            val msg = "重载失败：运行时配置为空"
            appendLog(msg, "Error")
            lastErrorFlow.value = msg
            return
        }
        val body = JSONObject().put("payload", payload).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url("http://127.0.0.1:9090/configs?force=true")
            .apply {
                val sec = runtimeSecret
                if (sec.isNotBlank()) header("Authorization", "Bearer $sec")
            }
            .put(body)
            .build()
        var errDetail = ""
        val ok = runCatching {
            localHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty().replace('\n', ' ').take(120)
                    errDetail = "HTTP ${resp.code}${if (errBody.isNotBlank()) ": $errBody" else ""}"
                }
                resp.isSuccessful
            }
        }.getOrElse { e ->
            errDetail = e.message ?: e.javaClass.simpleName
            false
        }
        if (!ok && runtimeRunning) {
            appendLog("热重载接口未成功 ($errDetail)，正在完整重启标准模式…", "Warn")
            stopVpnStackBlocking()
            startVpnStack()
        } else if (ok) {
            appendLog("Mihomo 配置已热重载")
        }
    }

    private fun stopVpnStack() {
        stopVpnStackBlocking()
    }

    private fun stopTunnelOnlyBlocking() {
        runCatching {
            if (TProxyService.TProxyIsRunning()) {
                TProxyService.TProxyStopService()
            }
        }
        runCatching { vpnPfd?.close() }
        vpnPfd = null
    }

    private fun stopMihomoProcessBlocking() {
        stopping = true
        runtimeRunning = false
        runtimePid = null
        runtimeStartMs = 0L
        mihomoProcess?.let { proc ->
            runCatching {
                proc.destroy()
                if (!proc.waitFor(1500, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        mihomoProcess = null
    }

    private fun stopVpnStackBlocking() {
        stopTunnelOnlyBlocking()
        stopMihomoProcessBlocking()
        vpnMode = VpnMode.NONE
        easyTierVpnRunning = false
        activeEasyTierCidrs = emptyList()
        appendLog("NetBox 标准模式已停止")
    }

    private fun extractPid(proc: Process): Int? {
        runCatching {
            val f = proc.javaClass.getDeclaredField("pid")
            f.isAccessible = true
            return f.getInt(proc)
        }
        return Regex("""pid=(\d+)""").find(proc.toString())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun appendLog(msg: String, level: String = "Info") {
        if (!AndroidNetworkPrefs.shouldLog(level)) return
        runCatching {
            val f = AndroidLocalBackend.serviceLogFile(this)
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
            f.appendText("$ts [vpn/$level]: $msg\n", Charsets.UTF_8)
            AndroidNetworkPrefs.trimLogFileIfNeeded(f, AndroidNetworkPrefs.getLogMaxKb())
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java) ?: return
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "NetBox 标准模式", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "显示免 Root VPN 运行状态"
                    },
                )
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NetBoxVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_mihomo)
            .setContentTitle("NetBox")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "停止", stopIntent).build())
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(text))
    }

    enum class VpnMode { NONE, MIHOMO, EASYTIER_ONLY }

    companion object {
        const val ACTION_START = "com.netbox.app.vpn.START"
        const val ACTION_STOP = "com.netbox.app.vpn.STOP"
        const val ACTION_RELOAD = "com.netbox.app.vpn.RELOAD"
        const val ACTION_RESTART = "com.netbox.app.vpn.RESTART"
        const val ACTION_START_EASYTIER_VPN = "com.netbox.app.vpn.START_ET"
        const val ACTION_UPDATE_EASYTIER_ROUTES = "com.netbox.app.vpn.UPDATE_ET_ROUTES"
        const val ACTION_STOP_EASYTIER_VPN = "com.netbox.app.vpn.STOP_ET"
        const val LOCAL_MIXED_PORT = 7890
        private const val VPN_MTU = 8500
        private const val CHANNEL_ID = "netbox_vpn"
        private const val NOTIF_ID = 1001

        @Volatile var vpnMode: VpnMode = VpnMode.NONE
        @Volatile var runtimeRunning: Boolean = false
        @Volatile var easyTierVpnRunning: Boolean = false
        @Volatile var starting: Boolean = false
        @Volatile var runtimePid: Int? = null
        @Volatile var runtimeStartMs: Long = 0L
        @Volatile var runtimeController: String = "127.0.0.1:9090"
        @Volatile var runtimeSecret: String = ""
        @Volatile var activeMixedPort: Int = LOCAL_MIXED_PORT
        val lastErrorFlow = MutableStateFlow<String?>(null)

        private val localHttp = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .proxy(Proxy.NO_PROXY)
            .build()

        fun getRssKb(): Long {
            val pid = runtimePid ?: return 0L
            if (pid <= 0) return 0L
            return runCatching {
                val f = File("/proc/$pid/status")
                if (!f.exists()) return 0L
                f.useLines { lines ->
                    val line = lines.firstOrNull { it.startsWith("VmRSS:") } ?: return 0L
                    Regex("""\d+""").find(line)?.value?.toLongOrNull() ?: 0L
                }
            }.getOrDefault(0L)
        }

        fun getUptimeSec(): Long {
            if (!runtimeRunning || runtimeStartMs <= 0L) return 0L
            return ((System.currentTimeMillis() - runtimeStartMs) / 1000L).coerceAtLeast(0L)
        }
    }
}
