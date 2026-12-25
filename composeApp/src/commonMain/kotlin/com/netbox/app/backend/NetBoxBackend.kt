package com.netbox.app.backend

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

data class BackendSnapshot(
    val mihomoStatus: MihomoStatus = MihomoStatus(),
    val easyTierStatus: EasyTierStatus = EasyTierStatus(),
    val mihomoSettings: MihomoSettings = MihomoSettings(),
    val easyTierSettings: EasyTierSettings = EasyTierSettings(),
    val profiles: List<ProfileItem> = emptyList(),
    val easyTierNetworks: List<EasyTierNetworkItem> = emptyList(),
    val selectedPackages: Set<String> = emptySet(),
)

/**
 * Common backend contract implemented by:
 *  - AndroidBackend: local VPN tunnel with bundled arm64 cores (no Root, no hotspot)
 *  - IosBackend: remote Mihomo controller + shared config/profile store
 */
interface NetBoxBackend {
    val kind: BackendKind
    val localCoreAvailable: Boolean
    val capabilityNote: String

    suspend fun refresh(): BackendSnapshot
    suspend fun getMihomoStatus(): MihomoStatus
    suspend fun getEasyTierStatus(): EasyTierStatus
    suspend fun getEasyTierPeers(): List<EasyTierPeerInfo>
    suspend fun getEasyTierRoutes(): List<EasyTierRouteInfo>

    suspend fun getLogs(target: String, lines: Int): String
    suspend fun clearLogs(target: String): ShellResult
    suspend fun exportLog(target: String, content: String): Result<String>

    suspend fun mihomoAction(action: String): ShellResult
    suspend fun easytierAction(action: String, name: String? = null): ShellResult
    suspend fun syncEasyTierRoutes(): ShellResult

    fun loadMihomoSettings(): MihomoSettings
    fun saveMihomoSettings(settings: MihomoSettings)
    fun loadEasyTierSettings(): EasyTierSettings
    fun saveEasyTierSettings(settings: EasyTierSettings)

    fun getActiveProfileName(): String
    fun listProfiles(): List<ProfileItem>
    fun readProfileContent(name: String): Result<String>
    suspend fun saveProfileContent(name: String, content: String, active: Boolean, reload: Boolean = false): ImportResult
    suspend fun importProfileFromUrl(
        name: String,
        url: String,
        useProxy: Boolean,
        reloadIfActiveAndRunning: Boolean = false,
        isActive: Boolean = false,
        coreRunning: Boolean = false,
    ): ImportResult

    suspend fun updateProfileMeta(oldName: String, newName: String, url: String, useProxy: Boolean): ImportResult
    suspend fun deleteProfile(name: String): ShellResult
    suspend fun useProfile(name: String, coreRunning: Boolean): ShellResult
    suspend fun updateGeoData(useProxy: Boolean, useMirror: Boolean, mirrorUrl: String): Result<String>

    fun listEasyTierNetworks(active: List<String>): List<EasyTierNetworkItem>
    fun readEasyTierToml(name: String, enabled: Boolean): Result<String>
    suspend fun saveEasyTierToml(
        name: String,
        enabled: Boolean,
        content: String,
        oldName: String? = null,
        wasRunning: Boolean = false,
    ): ShellResult
    suspend fun deleteEasyTierNetwork(name: String)

    fun getProxyMode(): ProxyMode
    fun getPackageList(): Set<String>
    suspend fun savePackageConfig(mode: ProxyMode, packages: Set<String>, coreRunning: Boolean): ShellResult

    fun listLocalBackups(): List<BackupFileInfo>
    suspend fun exportBackup(options: BackupOptions): Result<String>
    suspend fun restoreBackup(bytes: ByteArray, fileName: String, mihomoRunning: Boolean, easyTierRunning: Boolean): ShellResult
    suspend fun deleteBackup(fullPath: String): ShellResult

    suspend fun readMihomoRuntimeConfig(): String
    suspend fun readEasyTierRuntimeConfig(): String
    fun dashboardUrl(): String?

    suspend fun probeCoreCapabilities(): String
    fun settingsKeys(): List<Pair<String, String>>
}

expect fun createNetBoxBackend(): NetBoxBackend
