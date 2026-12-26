package com.netbox.app.backend

import android.content.Context
import com.netbox.app.common.AndroidPlatformBridge
import com.netbox.app.common.AppFile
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

/** Android implementation: local arm64 cores via VpnService, no Root, no hotspot. */
class AndroidBackend : NetBoxBackend {
    private val ctx: Context get() = (platformBridge() as AndroidPlatformBridge).appContext()

    override val kind = BackendKind.ANDROID_LOCAL
    override val localCoreAvailable: Boolean get() = AndroidLocalBackend.hasMihomoBinary(ctx)
    override val capabilityNote: String
        get() = if (localCoreAvailable) {
            "本地运行 Mihomo / EasyTier，通过 Android VpnService + hev-socks5-tunnel 转发；免 Root、无热点共享。"
        } else {
            "未检测到内置内核（libmihomo.so），请先运行 scripts/build-netbox.ps1 暂存二进制后重新编译。"
        }

    override suspend fun refresh(): BackendSnapshot = BackendSnapshot(
        mihomoStatus = getMihomoStatus(),
        easyTierStatus = getEasyTierStatus(),
        mihomoSettings = loadMihomoSettings(),
        easyTierSettings = loadEasyTierSettings(),
        profiles = listProfiles(),
        easyTierNetworks = listEasyTierNetworks(getEasyTierStatus().activeNetworks),
        selectedPackages = getPackageList(),
    )

    override suspend fun getMihomoStatus(): MihomoStatus = AndroidLocalBackend.getMihomoStatus(ctx)
    override suspend fun getEasyTierStatus(): EasyTierStatus = AndroidLocalBackend.getEasyTierStatus(ctx)
    override suspend fun getEasyTierPeers(): List<EasyTierPeerInfo> = AndroidLocalBackend.getEasyTierPeers(ctx)
    override suspend fun getEasyTierRoutes(): List<EasyTierRouteInfo> = AndroidLocalBackend.getEasyTierRoutes(ctx)

    override suspend fun getLogs(target: String, lines: Int): String = CommonStore.getLogs(target, lines)
    override suspend fun clearLogs(target: String): ShellResult =
        ShellResult(if (CommonStore.clearLogs(target)) 0 else 1, "已清空", "")
    override suspend fun exportLog(target: String, content: String): Result<String> = runCatching {
        val name = "netbox-${target}-${com.netbox.app.common.TimeFormat.format("yyyyMMdd-HHmmss", platformBridge().currentTimeMillis())}.log"
        val out = AppFile(platformBridge().defaultBackupDir(), name)
        out.writeText(content)
        "已导出至 ${out.absolutePath}"
    }

    override suspend fun mihomoAction(action: String): ShellResult = AndroidLocalBackend.mihomoAction(ctx, action)
    override suspend fun easytierAction(action: String, name: String?): ShellResult =
        AndroidLocalBackend.easytierAction(ctx, action, name.orEmpty())
    override suspend fun syncEasyTierRoutes(): ShellResult = AndroidLocalBackend.easytierAction(ctx, "sync-routes")

    override fun loadMihomoSettings(): MihomoSettings = AndroidLocalBackend.loadMihomoSettings(ctx)
    override fun saveMihomoSettings(settings: MihomoSettings) = AndroidLocalBackend.saveMihomoSettings(ctx, settings)
    override fun loadEasyTierSettings(): EasyTierSettings = AndroidLocalBackend.loadEasyTierSettings(ctx)
    override fun saveEasyTierSettings(settings: EasyTierSettings) = AndroidLocalBackend.saveEasyTierSettings(ctx, settings)

    override fun getActiveProfileName(): String = CommonStore.getActiveProfileName()
    override fun listProfiles(): List<ProfileItem> = CommonStore.listProfiles()
    override fun readProfileContent(name: String): Result<String> = CommonStore.readProfileRaw(name)
    override suspend fun saveProfileContent(name: String, content: String, active: Boolean, reload: Boolean): ImportResult {
        val safe = CommonStore.ensureYamlExt(CommonStore.safeName(name))
        CommonStore.saveProfileRaw(safe, content)
        if (active) CommonStore.setActiveProfileName(safe)
        if (reload) AndroidLocalBackend.mihomoAction(ctx, "reload")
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
        val result = CommonStore.importProfileFromUrl(name, url, useProxy, AndroidNetworkPrefs.resolveLocalProxyPort(ctx))
        if (result.success && reloadIfActiveAndRunning && coreRunning && isActive) {
            AndroidLocalBackend.mihomoAction(ctx, "reload")
        }
        return result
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
        if (!CommonStore.readProfileRaw(safe).isSuccess) return ShellResult(1, "", "配置不存在: $safe")
        CommonStore.setActiveProfileName(safe)
        return if (coreRunning) AndroidLocalBackend.mihomoAction(ctx, "reload")
        else ShellResult(0, "已切换", "")
    }

    override suspend fun updateGeoData(useProxy: Boolean, useMirror: Boolean, mirrorUrl: String): Result<String> =
        runCatching { "GEO 数据随应用内置，可在设置中管理镜像源" }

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
        return if (res.isSuccess) {
            if (wasRunning) AndroidLocalBackend.easytierAction(ctx, "restart", res.getOrThrow())
            ShellResult(0, "已保存", "")
        } else ShellResult(1, "", res.exceptionOrNull()?.message ?: "保存失败")
    }
    override suspend fun deleteEasyTierNetwork(name: String) = CommonStore.deleteEasyTierNetworkRaw(name)

    override fun getProxyMode(): ProxyMode = CommonStore.getProxyMode()
    override fun getPackageList(): Set<String> = CommonStore.getPackageList()
    override suspend fun savePackageConfig(mode: ProxyMode, packages: Set<String>, coreRunning: Boolean): ShellResult =
        AndroidLocalBackend.savePackageConfig(ctx, mode, packages, coreRunning)

    override fun listLocalBackups(): List<BackupFileInfo> = CommonStore.listLocalBackups()
    override suspend fun exportBackup(options: BackupOptions): Result<String> = CommonStore.exportBackup(options)
    override suspend fun restoreBackup(bytes: ByteArray, fileName: String, mihomoRunning: Boolean, easyTierRunning: Boolean): ShellResult =
        CommonStore.restoreBackup(bytes).fold(
            onSuccess = {
                if (mihomoRunning) AndroidLocalBackend.mihomoAction(ctx, "reload")
                ShellResult(0, "已恢复", "")
            },
            onFailure = { ShellResult(1, "", it.message ?: "恢复失败") },
        )
    override suspend fun deleteBackup(fullPath: String): ShellResult =
        ShellResult(if (CommonStore.deleteBackup(fullPath)) 0 else 1, "已删除", "")

    override suspend fun readMihomoRuntimeConfig(): String = runCatching {
        val f = AndroidLocalBackend.mihomoRuntimeFile(ctx)
        if (f.exists()) f.readText(Charsets.UTF_8) else "(尚未生成运行时配置)"
    }.getOrDefault("(读取失败)")
    override suspend fun readEasyTierRuntimeConfig(): String = runCatching {
        val f = CommonStore.easyTierDir().listFiles().firstOrNull { it.name.endsWith(".toml") }
        f?.readText() ?: "(暂无 EasyTier 运行时配置)"
    }.getOrDefault("(读取失败)")
    override fun dashboardUrl(): String? = null

    override suspend fun probeCoreCapabilities(): String = AndroidLocalBackend.probeCoreCapabilities(ctx)
    override fun settingsKeys(): List<Pair<String, String>> = listOf(
        "运行后端" to "Android 本地隧道",
        "内置内核" to if (localCoreAvailable) "已就绪" else "未暂存",
    )
}

actual fun createNetBoxBackend(): NetBoxBackend = AndroidBackend()
