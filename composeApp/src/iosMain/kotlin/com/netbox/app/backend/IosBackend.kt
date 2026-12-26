package com.netbox.app.backend

import com.netbox.app.common.AppFile
import com.netbox.app.common.IosHostApi
import com.netbox.app.common.IosHostHooks
import com.netbox.app.common.TimeFormat
import com.netbox.app.common.json.JSONArray
import com.netbox.app.common.json.JSONObject
import com.netbox.app.common.platformBridge
import com.netbox.app.data.BackendKind
import com.netbox.app.data.BackupFileInfo
import com.netbox.app.data.BackupOptions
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * iOS backend.
 *
 * Local mode: a Network Extension (NEPacketTunnelProvider) embeds the Mihomo Go core
 * via the gomobile-built MihomoCore.xcframework. The extension creates the utun device,
 * passes its file descriptor to Mihomo, and runs the REST controller on 127.0.0.1:9090.
 *
 * Remote mode: connect to an already-running Mihomo external-controller over HTTP.
 *
 * EasyTier: the official iOS static library runs in-process inside the same extension in
 * no_tun mode and exposes a loopback SOCKS5 port; Mihomo's runtime config gets a
 * NetBox-EasyTier proxy plus CIDR rules injected by the Go bridge.
 */
class IosBackend : NetBoxBackend {
    private val host: IosHostApi? get() = IosHostHooks.api
    private var lastPeersReplyLog = ""
    private var lastRoutesReplyLog = ""

    private fun useLocalTunnel(): Boolean = NetworkPrefs.isIosLocalTunnelEnabled() && host != null

    override val kind: BackendKind
        get() = if (useLocalTunnel()) BackendKind.IOS_LOCAL else BackendKind.IOS_REMOTE
    override val localCoreAvailable: Boolean get() = useLocalTunnel()
    override val capabilityNote: String
        get() = if (useLocalTunnel()) {
            "iOS Network Extension 内嵌 Mihomo（gVisor TUN）与 EasyTier 内核：Mihomo 接管设备流量，EasyTier 以无 TUN + 本地 SOCKS5 方式并入 Mihomo 规则；配置、订阅、备份、日志与 AI 助手可用。"
        } else {
            "iOS 远程控制器模式：通过 Mihomo external-controller HTTP API 管理远端节点；配置、订阅、备份、日志与 AI 助手本地可用。"
        }

    private fun remoteClient(): RemoteMihomoClient? {
        val controller = NetworkPrefs.getRemoteController()
        return if (controller.isBlank()) null else RemoteMihomoClient(controller, NetworkPrefs.getRemoteSecret())
    }

    override suspend fun refresh(): BackendSnapshot = BackendSnapshot(
        mihomoStatus = getMihomoStatus(),
        easyTierStatus = getEasyTierStatus(),
        mihomoSettings = loadMihomoSettings(),
        easyTierSettings = loadEasyTierSettings(),
        profiles = listProfiles(),
        easyTierNetworks = listEasyTierNetworks(emptyList()),
        selectedPackages = getPackageList(),
    )

    override suspend fun getMihomoStatus(): MihomoStatus {
        if (useLocalTunnel()) {
            return getLocalTunnelStatus()
        }

        val controller = NetworkPrefs.getRemoteController()
        val secret = NetworkPrefs.getRemoteSecret()
        val c = remoteClient() ?: return MihomoStatus(
            moduleInstalled = false,
            running = false,
            controller = "127.0.0.1:9090",
            secret = secret,
            activeProfile = getActiveProfileName(),
            proxyMode = CommonStore.getProxyMode(),
        )
        val version = c.version().getOrNull().orEmpty()
        val conns = c.connectionCount()
        val configs = c.configs().getOrNull()
        c.close()
        val running = version.isNotBlank()
        return MihomoStatus(
            moduleInstalled = running,
            running = running,
            version = version,
            activeProfile = getActiveProfileName(),
            proxyMode = CommonStore.getProxyMode(),
            allowLan = configs?.optBoolean("allow-lan", false) ?: false,
            controller = controller,
            secret = secret,
            connectionsCount = conns,
        )
    }

    private suspend fun getLocalTunnelStatus(): MihomoStatus {
        val api = host
        val statusJson = runCatching { api?.tunnelStatus().orEmpty() }.getOrDefault("")
        val statusObj = runCatching { JSONObject(statusJson) }.getOrNull()
        val vpnStatus = statusObj?.optString("status", "disconnected") ?: "disconnected"
        val connected = statusObj?.optBoolean("connected", false) == true || vpnStatus == "connected"
        // In EasyTier-only mode the embedded Mihomo engine only acts as a TUN/rule front-end,
        // so the Mihomo card should still read as stopped.
        val running = connected && !isEasyTierOnlyTunnelActive()

        var version = ""
        var conns: Int? = null
        var configs: JSONObject? = null
        if (running) {
            val client = RemoteMihomoClient(LOCAL_CONTROLLER, "")
            version = client.version().getOrNull().orEmpty()
            conns = client.connectionCount()
            configs = client.configs().getOrNull()
            client.close()
        }
        return MihomoStatus(
            moduleInstalled = true,
            running = running,
            version = version,
            activeProfile = getActiveProfileName(),
            proxyMode = CommonStore.getProxyMode(),
            allowLan = configs?.optBoolean("allow-lan", false) ?: false,
            controller = LOCAL_CONTROLLER,
            secret = "",
            connectionsCount = conns,
        )
    }

    // ---- EasyTier (iOS: embedded Rust core inside NetBoxTunnel.appex) ----

    private fun isEasyTierOnlyTunnelActive(): Boolean {
        val m = IosEasyTier.readManifest() ?: return false
        return m.mode == IosEasyTier.MODE_EASYTIER_ONLY && m.instanceNames.isNotEmpty()
    }

    private fun tunnelState(): JSONObject? {
        val raw = runCatching { host?.tunnelStatus().orEmpty() }.getOrDefault("")
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun isTunnelUp(): Boolean {
        val o = tunnelState() ?: return false
        val st = o.optString("status", "disconnected")
        return o.optBoolean("connected", false) || st == "connected" || st == "connecting" || st == "reasserting"
    }

    private fun isTunnelConnected(): Boolean {
        val o = tunnelState() ?: return false
        return o.optBoolean("connected", false) || o.optString("status", "") == "connected"
    }

    /**
     * Waits for the freshly started tunnel to report "connected". The extension reports
     * errors asynchronously, so without this check a failed EasyTier start would look
     * like a success and the switch in the UI would silently fall back to off.
     * Returns "" when connected, otherwise a user-facing error.
     */
    private fun lastTunnelStartError(): String = runCatching {
        val f = AppFile(CommonStore.runDir(), "easytier_start_error.txt")
        if (f.exists()) f.readText().trim() else ""
    }.getOrDefault("")

    private fun easyTierStartFailed(): String {
        val detail = lastTunnelStartError()
        return if (detail.isNotBlank()) {
            "EasyTier 隧道启动失败: $detail"
        } else {
            "EasyTier 隧道启动失败：请确认已在系统弹窗允许 VPN 配置，并到「日志 → EasyTier / Mihomo」查看原因"
        }
    }

    private suspend fun awaitTunnelConnected(timeoutMs: Long = 6000L): String {
        val startedAt = platformBridge().currentTimeMillis()
        var sawConnecting = false
        while (platformBridge().currentTimeMillis() - startedAt < timeoutMs) {
            val o = tunnelState()
            val st = o?.optString("status", "disconnected") ?: "disconnected"
            if (o?.optBoolean("connected", false) == true || st == "connected") return ""
            if (st == "connecting" || st == "reasserting") {
                sawConnecting = true
            } else if (sawConnecting && (st == "disconnected" || st == "invalid")) {
                return easyTierStartFailed()
            }
            delay(200)
        }
        return if (isTunnelUp()) "" else easyTierStartFailed()
    }

    private suspend fun stopTunnelAndWait(): String {
        val api = host ?: return "iOS 宿主未初始化"
        val err = runCatching { api.stopTunnel() }.getOrElse { it.message ?: "停止隧道失败" }
        if (err.isNotBlank()) return err
        repeat(30) {
            if (!isTunnelUp()) return ""
            delay(150)
        }
        return ""
    }

    private suspend fun hostEasyTierMessage(block: IosHostApi.() -> String): String =
        withContext(Dispatchers.Default) {
            runCatching { host?.block().orEmpty() }.getOrDefault("")
        }

    private fun parseStringArray(raw: String): List<String> {
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { i -> arr.optString(i).trim() }.filter { it.isNotBlank() }
    }

    override suspend fun getEasyTierStatus(): EasyTierStatus {
        if (!useLocalTunnel()) return EasyTierStatus(available = false)
        val manifest = IosEasyTier.readManifest()
        val desired = manifest?.instanceNames.orEmpty()
        val connected = isTunnelConnected()
        var activeNames: List<String> = emptyList()
        if (connected) {
            val raw = hostEasyTierMessage { easyTierStatus() }
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            val parsed = raw.trimStart().startsWith("{") && obj != null
            if (parsed) {
                obj!!.optJSONArray("names")?.let { arr ->
                    activeNames = List(arr.length()) { i -> arr.optString(i) }
                        .filter { it.isNotBlank() }
                }
            } else {
                // Provider did not answer with JSON (tunnel starting): fall back to desired.
                activeNames = desired
            }
        }
        val running = connected && activeNames.isNotEmpty()
        val peers = if (running) getEasyTierPeers() else emptyList()
        val settings = loadEasyTierSettings()
        return EasyTierStatus(
            available = true,
            running = running,
            activeCount = activeNames.size,
            rssKb = 0L,
            passiveMode = settings.passiveMode,
            configServer = settings.configServer,
            version = IosEasyTier.VERSION,
            activeNetworks = activeNames.sorted(),
            peerCount = if (running) peers.size else null,
        )
    }

    /** Records unexpected provider replies (timeouts, empty replies) in easytier.log for diagnosis. */
    private fun noteProviderReply(tag: String, raw: String, last: String): String {
        if (raw.trimStart().startsWith("[")) return raw
        val brief = raw.trim().take(300).ifBlank { "(empty)" }
        if (brief != last) {
            CommonStore.appendLog("easytier", "[NetBox-RPC] $tag provider reply: $brief")
        }
        return brief
    }

    override suspend fun getEasyTierPeers(): List<EasyTierPeerInfo> {
        if (!useLocalTunnel()) return emptyList()
        val raw = hostEasyTierMessage { easyTierPeers() }
        lastPeersReplyLog = noteProviderReply("peers", raw, lastPeersReplyLog)
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: return@List null
            EasyTierPeerInfo(
                ipv4 = o.optString("ipv4", "-").ifBlank { "-" },
                hostname = o.optString("hostname", "-").ifBlank { "-" },
                cost = o.optString("cost", "-").ifBlank { "-" },
                latMs = o.optString("latMs", "-").ifBlank { "-" },
                tunnelProto = o.optString("tunnelProto"),
                natType = o.optString("natType"),
                version = o.optString("version"),
                lossRate = o.optString("lossRate"),
                rxBytes = o.optString("rxBytes"),
                txBytes = o.optString("txBytes"),
            )
        }.filterNotNull()
    }

    override suspend fun getEasyTierRoutes(): List<EasyTierRouteInfo> {
        if (!useLocalTunnel()) return emptyList()
        val raw = hostEasyTierMessage { easyTierRoutes() }
        lastRoutesReplyLog = noteProviderReply("routes", raw, lastRoutesReplyLog)
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return List(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: return@List null
            EasyTierRouteInfo(
                ipv4 = o.optString("ipv4", "-").ifBlank { "-" },
                hostname = o.optString("hostname", "-").ifBlank { "-" },
                proxyCidrs = o.optString("proxyCidrs"),
                nextHop = o.optString("nextHop", "-").ifBlank { "-" },
            )
        }.filterNotNull()
    }

    override suspend fun getLogs(target: String, lines: Int): String = CommonStore.getLogs(target, lines)
    override suspend fun clearLogs(target: String): ShellResult =
        ShellResult(if (CommonStore.clearLogs(target)) 0 else 1, "已清空", "")
    override suspend fun exportLog(target: String, content: String): Result<String> = runCatching {
        val name = "netbox-${target}-${TimeFormat.format("yyyyMMdd-HHmmss", platformBridge().currentTimeMillis())}.log"
        val out = AppFile(platformBridge().defaultBackupDir(), name)
        out.writeText(content)
        // iOS sandbox paths are not reachable for the user; present the share sheet so the
        // file can be saved to Files / sent anywhere. The copy also stays in Documents/Backups,
        // which is visible in Files when UIFileSharingEnabled is on.
        platformBridge().shareFile(out, "text/plain")
        "已导出 $name（请在分享面板选择「存储到文件」等位置；也可在「文件」App → NetBox → Backups 找回）"
    }

    private fun activeProfileForTunnel(): String {
        val active = getActiveProfileName()
        if (active.isNotBlank() && CommonStore.readProfileRaw(active).isSuccess) return active
        val fallback = listProfiles().firstOrNull()?.name.orEmpty()
        if (fallback.isNotBlank()) CommonStore.setActiveProfileName(fallback)
        return fallback
    }

    private fun activeConfigYaml(): Result<String> {
        val name = activeProfileForTunnel()
        if (name.isBlank()) {
            return Result.failure(IllegalStateException("还没有 Mihomo 配置，请先导入订阅或 YAML"))
        }
        return CommonStore.readProfileRaw(name)
    }

    override suspend fun mihomoAction(action: String): ShellResult {
        if (useLocalTunnel()) {
            return withContext(Dispatchers.Default) {
                val api = host ?: return@withContext ShellResult(1, "", "iOS 宿主未初始化")
                val mihomoSettings = loadMihomoSettings()
                val etSettings = loadEasyTierSettings()
                when (action) {
                    "start" -> {
                        val yaml = activeConfigYaml().getOrElse {
                            return@withContext ShellResult(1, "", it.message ?: "读取配置失败")
                        }
                        val manifest = IosEasyTier.readManifest()
                        val wasUp = isTunnelUp()
                        val wasEasyTierOnly = manifest?.mode == IosEasyTier.MODE_EASYTIER_ONLY
                        if (manifest != null && manifest.instanceNames.isNotEmpty()) {
                            val build = IosEasyTier.build(manifest.instanceNames.toSet(), etSettings.lowPower)
                            if (build.instances.isNotEmpty()) {
                                IosEasyTier.writeManifest(
                                    build,
                                    IosEasyTier.MODE_MIHOMO,
                                    mihomoSettings.magicDnsLink,
                                    mihomoSettings.magicDnsSuffix,
                                    manifest.cidrs,
                                )
                            } else {
                                IosEasyTier.clearManifest()
                            }
                        } else {
                            IosEasyTier.clearManifest()
                        }
                        val err = if (wasUp && wasEasyTierOnly) {
                            // Switching from EasyTier-only tunnel to Mihomo mode needs a full restart
                            // because the utun routes/DNS differ.
                            val stopErr = stopTunnelAndWait()
                            if (stopErr.isNotBlank()) {
                                stopErr
                            } else {
                                runCatching { api.startTunnel(yaml) }
                                    .getOrElse { it.message ?: "启动隧道失败" }
                            }
                        } else if (wasUp) {
                            runCatching { api.reloadTunnel(yaml) }
                                .getOrElse { it.message ?: "重载配置失败" }
                        } else {
                            runCatching { api.startTunnel(yaml) }
                                .getOrElse { it.message ?: "启动隧道失败" }
                        }
                        if (err.isBlank()) ShellResult(0, "Mihomo 隧道已启动", "")
                        else ShellResult(1, "", err)
                    }
                    "stop" -> {
                        val manifest = IosEasyTier.readManifest()
                        if (manifest != null && manifest.instanceNames.isNotEmpty()) {
                            // Keep EasyTier online: switch the same tunnel to EasyTier-only mode.
                            val build = IosEasyTier.build(manifest.instanceNames.toSet(), etSettings.lowPower)
                            if (build.instances.isNotEmpty()) {
                                IosEasyTier.writeManifest(
                                    build,
                                    IosEasyTier.MODE_EASYTIER_ONLY,
                                    mihomoSettings.magicDnsLink,
                                    mihomoSettings.magicDnsSuffix,
                                    manifest.cidrs,
                                )
                                val stopErr = stopTunnelAndWait()
                                if (stopErr.isNotBlank()) {
                                    return@withContext ShellResult(1, "", stopErr)
                                }
                                val startErr = runCatching { api.startTunnel(IosEasyTier.MINIMAL_MIHOMO_YAML) }
                                    .getOrElse { it.message ?: "启动 EasyTier 隧道失败" }
                                if (startErr.isBlank()) {
                                    ShellResult(0, "Mihomo 已停止，EasyTier 独立组网保持运行", "")
                                } else {
                                    ShellResult(1, "", startErr)
                                }
                            } else {
                                IosEasyTier.clearManifest()
                                val err = runCatching { api.stopTunnel() }
                                    .getOrElse { it.message ?: "停止隧道失败" }
                                if (err.isBlank()) ShellResult(0, "Mihomo 隧道已停止", "")
                                else ShellResult(1, "", err)
                            }
                        } else {
                            IosEasyTier.clearManifest()
                            val err = runCatching { api.stopTunnel() }
                                .getOrElse { it.message ?: "停止隧道失败" }
                            if (err.isBlank()) ShellResult(0, "Mihomo 隧道已停止", "")
                            else ShellResult(1, "", err)
                        }
                    }
                    "reload", "restart" -> {
                        val manifest = IosEasyTier.readManifest()
                        val mode = manifest?.mode ?: IosEasyTier.MODE_MIHOMO
                        var yaml: String
                        if (manifest != null && manifest.instanceNames.isNotEmpty()) {
                            val build = IosEasyTier.build(manifest.instanceNames.toSet(), etSettings.lowPower)
                            if (build.instances.isNotEmpty()) {
                                IosEasyTier.writeManifest(
                                    build,
                                    mode,
                                    mihomoSettings.magicDnsLink,
                                    mihomoSettings.magicDnsSuffix,
                                    manifest.cidrs,
                                )
                            } else {
                                IosEasyTier.clearManifest()
                            }
                            yaml = if (mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                                IosEasyTier.MINIMAL_MIHOMO_YAML
                            } else {
                                activeConfigYaml().getOrElse {
                                    return@withContext ShellResult(1, "", it.message ?: "读取配置失败")
                                }
                            }
                        } else {
                            yaml = activeConfigYaml().getOrElse {
                                return@withContext ShellResult(1, "", it.message ?: "读取配置失败")
                            }
                        }
                        val err = runCatching { api.reloadTunnel(yaml) }
                            .getOrElse { it.message ?: "重载配置失败" }
                        if (err.isBlank()) ShellResult(0, "已重载配置", "")
                        else ShellResult(1, "", err)
                    }
                    else -> ShellResult(1, "", "不支持的操作: $action")
                }
            }
        }

        val c = remoteClient() ?: return ShellResult(1, "", "请先在设置中配置远端 Mihomo 控制器")
        return when (action) {
            "reload" -> c.reload().fold(
                onSuccess = { ShellResult(0, it, "") },
                onFailure = { ShellResult(1, "", it.message ?: "重载失败") },
            )
            "start" -> c.version().fold(
                onSuccess = { ShellResult(0, "远端控制器已连接: $it", "") },
                onFailure = { ShellResult(1, "", "无法连接远端控制器: ${it.message}") },
            )
            "stop", "restart" -> ShellResult(1, "", "远程模式下无法停止或重启远端主机上的内核进程")
            else -> ShellResult(1, "", "不支持的操作: $action")
        }.also { c.close() }
    }

    override suspend fun easytierAction(action: String, name: String?): ShellResult {
        if (!useLocalTunnel()) return ShellResult(1, "", "iOS 远程控制器模式下无法使用 EasyTier")
        val api = host ?: return ShellResult(1, "", "iOS 宿主未初始化")
        return withContext(Dispatchers.Default) {
            val settings = loadEasyTierSettings()
            val mihomoSettings = loadMihomoSettings()
            val allNames = IosEasyTier.enabledNetworks().map { it.first }
            val current = IosEasyTier.readManifest()
            val currentNames = current?.instanceNames.orEmpty().filter { allNames.contains(it) }
            when (action) {
                "sync-routes" -> syncEasyTierRoutes()
                "start", "restart" -> {
                    if (settings.passiveMode) {
                        return@withContext ShellResult(1, "", "iOS 暂不支持 EasyTier 被动模式（config-server）")
                    }
                    val targetNames: List<String> = if (name.isNullOrBlank()) {
                        allNames
                    } else {
                        val base = if (action == "start") currentNames else currentNames
                        (base + name).filter { allNames.contains(it) }.distinct()
                    }
                    if (targetNames.isEmpty()) {
                        val msg = if (name.isNullOrBlank()) "暂无已启用的 EasyTier 网络配置" else "EasyTier 网络配置不存在: $name"
                        return@withContext ShellResult(1, "", msg)
                    }
                    startEasyTierRuntime(api, targetNames, settings, mihomoSettings, current)
                }
                "stop" -> {
                    val remaining = if (name.isNullOrBlank()) emptyList() else currentNames.filter { it != name }
                    if (remaining.isEmpty()) {
                        if (current == null || current.instanceNames.isEmpty()) {
                            IosEasyTier.clearManifest()
                            if (current?.mode == IosEasyTier.MODE_EASYTIER_ONLY && isTunnelUp()) {
                                val err = stopTunnelAndWait()
                                return@withContext ShellResult(if (err.isBlank()) 0 else 1, "已停止所有 EasyTier 网络", err)
                            }
                            return@withContext ShellResult(0, "已停止所有 EasyTier 网络", "")
                        }
                        if (current.mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                            val err = stopTunnelAndWait()
                            IosEasyTier.clearManifest()
                            return@withContext ShellResult(if (err.isBlank()) 0 else 1, "已停止所有 EasyTier 网络", err)
                        }
                        IosEasyTier.clearManifest()
                        if (isTunnelUp()) {
                            val yaml = activeConfigYaml().getOrElse { IosEasyTier.MINIMAL_MIHOMO_YAML }
                            val err = runCatching { api.reloadTunnel(yaml) }.getOrElse { it.message ?: "重载配置失败" }
                            return@withContext ShellResult(if (err.isBlank()) 0 else 1, "已停止所有 EasyTier 网络", err)
                        }
                        return@withContext ShellResult(0, "已停止所有 EasyTier 网络", "")
                    }
                    val build = IosEasyTier.build(remaining.toSet(), settings.lowPower)
                    val mode = current?.mode ?: IosEasyTier.MODE_MIHOMO
                    if (build.instances.isEmpty()) {
                        IosEasyTier.clearManifest()
                    } else {
                        IosEasyTier.writeManifest(
                            build,
                            mode,
                            mihomoSettings.magicDnsLink,
                            mihomoSettings.magicDnsSuffix,
                            current?.cidrs.orEmpty(),
                        )
                    }
                    if (isTunnelUp()) {
                        if (mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                            val stopErr = stopTunnelAndWait()
                            if (stopErr.isNotBlank()) {
                                return@withContext ShellResult(1, "", stopErr)
                            }
                            val err = runCatching { api.startTunnel(IosEasyTier.MINIMAL_MIHOMO_YAML) }
                                .getOrElse { it.message ?: "重启 EasyTier 隧道失败" }
                            if (err.isBlank()) ShellResult(0, "已停止 $name", "")
                            else ShellResult(1, "", err)
                        } else {
                            val yaml = activeConfigYaml().getOrElse { IosEasyTier.MINIMAL_MIHOMO_YAML }
                            val err = runCatching { api.reloadTunnel(yaml) }.getOrElse { it.message ?: "重载配置失败" }
                            ShellResult(if (err.isBlank()) 0 else 1, "已停止 $name", err)
                        }
                    } else {
                        ShellResult(0, "已停止 $name", "")
                    }
                }
                else -> ShellResult(1, "", "不支持的操作: $action")
            }
        }
    }

    private suspend fun startEasyTierRuntime(
        api: IosHostApi,
        names: List<String>,
        settings: EasyTierSettings,
        mihomoSettings: MihomoSettings,
        current: IosEasyTier.Manifest?,
    ): ShellResult {
        val build = IosEasyTier.build(names.toSet(), settings.lowPower)
        if (build.instances.isEmpty()) return ShellResult(1, "", "暂无已启用的 EasyTier 网络配置")
        if (isTunnelUp()) {
            val mode = if (current?.mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                IosEasyTier.MODE_EASYTIER_ONLY
            } else {
                IosEasyTier.MODE_MIHOMO
            }
            IosEasyTier.writeManifest(
                build,
                mode,
                mihomoSettings.magicDnsLink,
                mihomoSettings.magicDnsSuffix,
                current?.cidrs.orEmpty(),
            )
            if (mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                // Included routes live in the tunnel settings, so a CIDR change requires a restart.
                val stopErr = stopTunnelAndWait()
                if (stopErr.isNotBlank()) return ShellResult(1, "", stopErr)
                val err = runCatching { api.startTunnel(IosEasyTier.MINIMAL_MIHOMO_YAML) }
                    .getOrElse { it.message ?: "启动 EasyTier 隧道失败" }
                if (err.isNotBlank()) return ShellResult(1, "", err)
                val upErr = awaitTunnelConnected()
                return if (upErr.isBlank()) ShellResult(0, "EasyTier 已启动", "") else ShellResult(1, "", upErr)
            }
            val yaml = activeConfigYaml().getOrElse {
                return ShellResult(1, "", it.message ?: "读取配置失败")
            }
            val err = runCatching { api.reloadTunnel(yaml) }.getOrElse { it.message ?: "重载配置失败" }
            return if (err.isBlank()) ShellResult(0, "EasyTier 已启动", "") else ShellResult(1, "", err)
        }
        IosEasyTier.writeManifest(
            build,
            IosEasyTier.MODE_EASYTIER_ONLY,
            mihomoSettings.magicDnsLink,
            mihomoSettings.magicDnsSuffix,
        )
        val err = runCatching { api.startTunnel(IosEasyTier.MINIMAL_MIHOMO_YAML) }
            .getOrElse { it.message ?: "启动 EasyTier 隧道失败" }
        if (err.isNotBlank()) return ShellResult(1, "", err)
        val upErr = awaitTunnelConnected()
        return if (upErr.isBlank()) ShellResult(0, "EasyTier 独立组网已启动", "") else ShellResult(1, "", upErr)
    }

    override suspend fun syncEasyTierRoutes(): ShellResult {
        if (!useLocalTunnel()) return ShellResult(1, "", "iOS 远程控制器模式下无法使用 EasyTier")
        val api = host ?: return ShellResult(1, "", "iOS 宿主未初始化")
        return withContext(Dispatchers.Default) {
            val manifest = IosEasyTier.readManifest()
            if (manifest == null || manifest.instanceNames.isEmpty()) {
                return@withContext ShellResult(1, "", "EasyTier 未运行")
            }
            val settings = loadEasyTierSettings()
            val mihomoSettings = loadMihomoSettings()
            val build = IosEasyTier.build(manifest.instanceNames.toSet(), settings.lowPower)
            if (build.instances.isEmpty()) return@withContext ShellResult(1, "", "EasyTier 未运行")
            val live = parseStringArray(hostEasyTierMessage { easyTierCidrs() })
            val merged = linkedSetOf<String>()
            merged.addAll(build.cidrs)
            merged.addAll(live)
            val cidrList = merged.toList().sorted()
            IosEasyTier.writeManifest(
                build,
                manifest.mode,
                mihomoSettings.magicDnsLink,
                mihomoSettings.magicDnsSuffix,
                cidrList,
            )
            if (!isTunnelUp()) {
                return@withContext ShellResult(0, "已更新 EasyTier 路由（${cidrList.size} 条）", "")
            }
            if (manifest.mode == IosEasyTier.MODE_EASYTIER_ONLY) {
                val stopErr = stopTunnelAndWait()
                if (stopErr.isNotBlank()) return@withContext ShellResult(1, "", stopErr)
                val err = runCatching { api.startTunnel(IosEasyTier.MINIMAL_MIHOMO_YAML) }
                    .getOrElse { it.message ?: "重启隧道失败" }
                if (err.isBlank()) ShellResult(0, "已同步 ${cidrList.size} 条 EasyTier 路由", "")
                else ShellResult(1, "", err)
            } else {
                val yaml = activeConfigYaml().getOrElse { IosEasyTier.MINIMAL_MIHOMO_YAML }
                val err = runCatching { api.reloadTunnel(yaml) }.getOrElse { it.message ?: "重载配置失败" }
                if (err.isBlank()) ShellResult(0, "已同步 ${cidrList.size} 条 EasyTier 路由", "")
                else ShellResult(1, "", err)
            }
        }
    }

    override fun loadMihomoSettings(): MihomoSettings = MihomoSettings(
        bootAutoStart = NetworkPrefs.getBoolean("boot_auto_start", false),
        allowLan = NetworkPrefs.getBoolean("allow_lan", false),
        lanAllowedIps = NetworkPrefs.getString("lan_allowed_ips", com.netbox.app.data.DEFAULT_LAN_ALLOWED_IPS),
        logLevel = NetworkPrefs.getString("mihomo_log_level"),
        magicDnsLink = NetworkPrefs.getBoolean("easytier_magic_dns", true),
        magicDnsSuffix = NetworkPrefs.getString("easytier_dns_suffix", "et.net"),
        magicDnsServer = NetworkPrefs.getString("easytier_dns_server", "100.100.100.101"),
    )
    override fun saveMihomoSettings(settings: MihomoSettings) {
        NetworkPrefs.putBoolean("boot_auto_start", settings.bootAutoStart)
        NetworkPrefs.putBoolean("allow_lan", settings.allowLan)
        NetworkPrefs.putString("lan_allowed_ips", settings.lanAllowedIps)
        NetworkPrefs.putString("mihomo_log_level", settings.logLevel)
        NetworkPrefs.putBoolean("easytier_magic_dns", settings.magicDnsLink)
        NetworkPrefs.putString("easytier_dns_suffix", settings.magicDnsSuffix)
        NetworkPrefs.putString("easytier_dns_server", settings.magicDnsServer)
    }
    override fun loadEasyTierSettings(): EasyTierSettings = EasyTierSettings(
        autoStart = NetworkPrefs.getBoolean("et_auto_start", false),
        // The passive/config-server mode switch is hidden on iOS, so ignore any stale value
        // (e.g. restored from an Android backup) instead of failing every EasyTier start.
        passiveMode = false,
        configServer = NetworkPrefs.getString("et_config_server"),
        lowPower = NetworkPrefs.getBoolean("et_low_power", true),
    )
    override fun saveEasyTierSettings(settings: EasyTierSettings) {
        NetworkPrefs.putBoolean("et_auto_start", settings.autoStart)
        NetworkPrefs.putBoolean("et_passive_mode", settings.passiveMode)
        NetworkPrefs.putString("et_config_server", settings.configServer)
        NetworkPrefs.putBoolean("et_low_power", settings.lowPower)
    }

    override fun getActiveProfileName(): String = CommonStore.getActiveProfileName()
    override fun listProfiles(): List<ProfileItem> = CommonStore.listProfiles()
    override fun readProfileContent(name: String): Result<String> = CommonStore.readProfileRaw(name)
    override suspend fun saveProfileContent(name: String, content: String, active: Boolean, reload: Boolean): ImportResult {
        val safe = CommonStore.ensureYamlExt(CommonStore.safeName(name))
        CommonStore.saveProfileRaw(safe, content)
        if (active) CommonStore.setActiveProfileName(safe)
        if (reload) mihomoAction("reload")
        return ImportResult(true, "已保存配置: $safe")
    }
    override suspend fun importProfileFromUrl(
        name: String,
        url: String,
        useProxy: Boolean,
        reloadIfActiveAndRunning: Boolean,
        isActive: Boolean,
        coreRunning: Boolean,
    ): ImportResult {
        val res = CommonStore.importProfileFromUrl(name, url, useProxy)
        if (res.success) {
            if (isActive) {
                CommonStore.setActiveProfileName(CommonStore.ensureYamlExt(CommonStore.safeName(name)))
            }
            if (reloadIfActiveAndRunning && coreRunning && isActive) {
                mihomoAction("reload")
            }
        }
        return res
    }

    override suspend fun updateProfileMeta(oldName: String, newName: String, url: String, useProxy: Boolean): ImportResult =
        CommonStore.updateProfileMetaRaw(oldName, newName, url, useProxy).fold(
            onSuccess = { ImportResult(true, "已更新配置: $it") },
            onFailure = { ImportResult(false, it.message ?: "更新失败") },
        )
    override suspend fun deleteProfile(name: String): ShellResult =
        ShellResult(if (CommonStore.deleteProfileRaw(name)) 0 else 1, "已删除", "")
    override suspend fun useProfile(name: String, coreRunning: Boolean): ShellResult {
        val safe = CommonStore.ensureYamlExt(CommonStore.safeName(name))
        if (CommonStore.readProfileRaw(safe).isFailure) return ShellResult(1, "", "配置不存在: $safe")
        CommonStore.setActiveProfileName(safe)
        return if (coreRunning) mihomoAction("reload") else ShellResult(0, "已切换", "")
    }
    override suspend fun updateGeoData(useProxy: Boolean, useMirror: Boolean, mirrorUrl: String): Result<String> =
        runCatching { "GEO 数据随应用内置，暂不支持 iOS 在线更新" }

    override fun listEasyTierNetworks(active: List<String>): List<EasyTierNetworkItem> = CommonStore.listEasyTierNetworks(active)
    override fun readEasyTierToml(name: String, enabled: Boolean): Result<String> = CommonStore.readEasyTierTomlRaw(name)
    override suspend fun saveEasyTierToml(
        name: String,
        enabled: Boolean,
        content: String,
        oldName: String?,
        wasRunning: Boolean,
    ): ShellResult {
        val res = CommonStore.saveEasyTierTomlRaw(name, content, oldName)
        return if (res.isSuccess) ShellResult(0, "已保存", "") else ShellResult(1, "", res.exceptionOrNull()?.message ?: "保存失败")
    }
    override suspend fun deleteEasyTierNetwork(name: String) = CommonStore.deleteEasyTierNetworkRaw(name)

    override fun getProxyMode(): ProxyMode = CommonStore.getProxyMode()
    override fun getPackageList(): Set<String> = CommonStore.getPackageList()
    override suspend fun savePackageConfig(mode: ProxyMode, packages: Set<String>, coreRunning: Boolean): ShellResult {
        CommonStore.setProxyMode(mode)
        CommonStore.setPackageList(packages)
        val note = if (useLocalTunnel()) "已保存分流配置（iOS 暂不支持按应用分流）" else "已保存分流配置（远程模式仅保存偏好）"
        return ShellResult(0, note, "")
    }

    override fun listLocalBackups(): List<BackupFileInfo> = CommonStore.listLocalBackups()
    override suspend fun exportBackup(options: BackupOptions): Result<String> =
        CommonStore.exportBackup(options).map { path ->
            val file = AppFile(path)
            platformBridge().shareFile(file, "application/json")
            "${file.name}（请在分享面板选择保存位置）"
        }
    override suspend fun restoreBackup(bytes: ByteArray, fileName: String, mihomoRunning: Boolean, easyTierRunning: Boolean): ShellResult =
        CommonStore.restoreBackup(bytes).fold(
            onSuccess = {
                if (mihomoRunning) mihomoAction("reload")
                ShellResult(0, "已恢复", "")
            },
            onFailure = { ShellResult(1, "", it.message ?: "恢复失败") },
        )
    override suspend fun deleteBackup(fullPath: String): ShellResult =
        ShellResult(if (CommonStore.deleteBackup(fullPath)) 0 else 1, "已删除", "")

    override suspend fun readMihomoRuntimeConfig(): String = runCatching {
        val base = AppFile(platformBridge().filesDir(), "mihomo")
        val runtime = AppFile(base, "runtime.yaml")
        val config = AppFile(base, "config.yaml")
        when {
            runtime.exists() -> runtime.readText()
            config.exists() -> config.readText()
            else -> "(iOS 端尚未生成 Mihomo 运行配置)"
        }
    }.getOrDefault("(读取失败)")
    override suspend fun readEasyTierRuntimeConfig(): String = runCatching {
        val files = CommonStore.runDir().listFiles()
            .filter { it.isFile() && it.name.startsWith("easytier_") && it.name.endsWith(".toml") }
            .sortedBy { it.name }
        if (files.isEmpty()) {
            "(暂无 EasyTier 运行时配置)"
        } else {
            files.joinToString("\n\n") { f ->
                val name = f.name.removePrefix("easytier_").removeSuffix(".toml")
                "# === EasyTier ($name, no_tun, local socks5) ===\n" + f.readText().trimEnd()
            }
        }
    }.getOrDefault("(暂无 EasyTier 运行时配置)")
    override fun dashboardUrl(): String? = if (useLocalTunnel()) "http://$LOCAL_CONTROLLER/ui/" else null

    override suspend fun probeCoreCapabilities(): String = if (useLocalTunnel()) {
        val status = runCatching { host?.tunnelStatus().orEmpty() }.getOrDefault("")
        "iOS 本地 Mihomo 隧道：Network Extension + gVisor TUN\n状态: $status"
    } else {
        "iOS 远程控制器模式，无本地内核"
    }
    override fun settingsKeys(): List<Pair<String, String>> = listOf(
        "运行后端" to kind.label,
        "本地隧道" to if (useLocalTunnel()) "已启用" else "未启用",
        "远端地址" to NetworkPrefs.getRemoteController().ifBlank { "未配置" },
    )

    companion object {
        private const val LOCAL_CONTROLLER = "127.0.0.1:9090"
    }
}

actual fun createNetBoxBackend(): NetBoxBackend = IosBackend()
