package com.netbox.app.backend

import com.netbox.app.common.AppFile
import com.netbox.app.common.IosHostApi
import com.netbox.app.common.IosHostHooks
import com.netbox.app.common.TimeFormat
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
 * EasyTier is intentionally not implemented on iOS for now.
 */
class IosBackend : NetBoxBackend {
    private val host: IosHostApi? get() = IosHostHooks.api

    private fun useLocalTunnel(): Boolean = NetworkPrefs.isIosLocalTunnelEnabled() && host != null

    override val kind: BackendKind
        get() = if (useLocalTunnel()) BackendKind.IOS_LOCAL else BackendKind.IOS_REMOTE
    override val localCoreAvailable: Boolean get() = useLocalTunnel()
    override val capabilityNote: String
        get() = if (useLocalTunnel()) {
            "iOS Network Extension 内嵌 Mihomo 内核（gVisor TUN），接管设备流量；配置、订阅、备份、日志与 AI 助手可用。EasyTier 暂未实现。"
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
        val running = statusObj?.optBoolean("connected", false) == true || vpnStatus == "connected"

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

    override suspend fun getEasyTierStatus(): EasyTierStatus = EasyTierStatus(available = false)
    override suspend fun getEasyTierPeers(): List<EasyTierPeerInfo> = emptyList()
    override suspend fun getEasyTierRoutes(): List<EasyTierRouteInfo> = emptyList()

    override suspend fun getLogs(target: String, lines: Int): String = CommonStore.getLogs(target, lines)
    override suspend fun clearLogs(target: String): ShellResult =
        ShellResult(if (CommonStore.clearLogs(target)) 0 else 1, "已清空", "")
    override suspend fun exportLog(target: String, content: String): Result<String> = runCatching {
        val name = "netbox-${target}-${TimeFormat.format("yyyyMMdd-HHmmss", platformBridge().currentTimeMillis())}.log"
        val out = AppFile(platformBridge().defaultBackupDir(), name)
        out.writeText(content)
        out.absolutePath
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
                when (action) {
                    "start" -> {
                        val yaml = activeConfigYaml().getOrElse {
                            return@withContext ShellResult(1, "", it.message ?: "读取配置失败")
                        }
                        val err = runCatching { api.startTunnel(yaml) }
                            .getOrElse { it.message ?: "启动隧道失败" }
                        if (err.isBlank()) ShellResult(0, "Mihomo 隧道已启动", "")
                        else ShellResult(1, "", err)
                    }
                    "stop" -> {
                        val err = runCatching { api.stopTunnel() }
                            .getOrElse { it.message ?: "停止隧道失败" }
                        if (err.isBlank()) ShellResult(0, "Mihomo 隧道已停止", "")
                        else ShellResult(1, "", err)
                    }
                    "reload", "restart" -> {
                        val yaml = activeConfigYaml().getOrElse {
                            return@withContext ShellResult(1, "", it.message ?: "读取配置失败")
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

    override suspend fun easytierAction(action: String, name: String?): ShellResult =
        ShellResult(1, "", "iOS 端暂不包含 EasyTier 本地内核")
    override suspend fun syncEasyTierRoutes(): ShellResult =
        ShellResult(1, "", "iOS 端不支持本地路由表操作")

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
        passiveMode = NetworkPrefs.getBoolean("et_passive_mode", false),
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
    override suspend fun exportBackup(options: BackupOptions): Result<String> = CommonStore.exportBackup(options)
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
    override suspend fun readEasyTierRuntimeConfig(): String =
        CommonStore.easyTierDir().listFiles().firstOrNull { it.name.endsWith(".toml") }?.readText()
            ?: "(暂无 EasyTier 运行时配置)"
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
