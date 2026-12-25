package com.netbox.app.data

enum class ProxyMode(val value: String, val label: String) {
    CORE("core", "全部代理"),
    WHITELIST("whitelist", "白名单"),
    BLACKLIST("blacklist", "黑名单");

    companion object {
        fun fromValue(raw: String): ProxyMode =
            entries.firstOrNull { it.value.equals(raw.trim(), ignoreCase = true) } ?: CORE
    }
}

enum class BackendKind(val label: String, val description: String) {
    ANDROID_LOCAL("Android 本地隧道", "VpnService + hev-socks5-tunnel，设备内运行 Mihomo / EasyTier"),
    IOS_LOCAL("iOS 本地隧道", "Network Extension + 内嵌 Mihomo（gVisor TUN）与 EasyTier（无 TUN + 本地 SOCKS5）"),
    IOS_REMOTE("iOS 远程控制", "通过 HTTP API 管理已运行的 Mihomo 节点"),
}

data class ShellResult(
    val code: Int = 0,
    val out: String = "",
    val err: String = "",
) {
    val isSuccess: Boolean get() = code == 0
}

data class MihomoStatus(
    val moduleInstalled: Boolean = false,
    val running: Boolean = false,
    val pid: Int? = null,
    val rssKb: Long = 0,
    val uptimeSec: Long = 0,
    val version: String = "",
    val backupVersion: String = "",
    val activeProfile: String = "",
    val proxyMode: ProxyMode = ProxyMode.CORE,
    val allowLan: Boolean = false,
    val tunDevice: String = "meta",
    val controller: String = "127.0.0.1:9090",
    val secret: String = "",
    val connectionsCount: Int? = null,
) {
    val host: String
        get() = controller.substringBeforeLast(":", "127.0.0.1").ifBlank { "127.0.0.1" }
    val port: String
        get() = controller.substringAfterLast(":", "9090").ifBlank { "9090" }
}

const val DEFAULT_LAN_ALLOWED_IPS =
    "127.0.0.1/8,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16,100.64.0.0/10,::1/128,fc00::/7,fe80::/10"

data class MihomoSettings(
    val bootAutoStart: Boolean = true,
    val allowLan: Boolean = false,
    val lanAllowedIps: String = DEFAULT_LAN_ALLOWED_IPS,
    val logLevel: String = "",
    val magicDnsLink: Boolean = true,
    val magicDnsSuffix: String = "et.net",
    val magicDnsServer: String = "100.100.100.101",
)

data class EasyTierStatus(
    val available: Boolean = false,
    val running: Boolean = false,
    val activeCount: Int = 0,
    val rssKb: Long = 0,
    val passiveMode: Boolean = false,
    val configServer: String = "",
    val version: String = "",
    val backupVersion: String = "",
    val activeNetworks: List<String> = emptyList(),
    val skippedRoutes: List<String> = emptyList(),
    val peerCount: Int? = null,
)

data class EasyTierSettings(
    val autoStart: Boolean = false,
    val passiveMode: Boolean = false,
    val configServer: String = "",
    val antiNesting: Boolean = false,
    val lowPower: Boolean = false,
    val screenOffSleep: Boolean = false,
)

data class EasyTierNetworkItem(
    val name: String,
    val enabled: Boolean,
    val sizeBytes: Long,
    val running: Boolean = false,
)

data class EasyTierPeerInfo(
    val ipv4: String,
    val hostname: String,
    val cost: String,
    val latMs: String,
    val tunnelProto: String,
    val natType: String,
    val version: String,
    val lossRate: String = "",
    val rxBytes: String = "",
    val txBytes: String = "",
)

data class EasyTierRouteInfo(
    val ipv4: String,
    val hostname: String,
    val proxyCidrs: String,
    val nextHop: String,
)

data class ProfileItem(
    val name: String,
    val sizeBytes: Long,
    val mtimeSec: Long,
    val active: Boolean,
    val subscriptionUrl: String = "",
    val useProxy: Boolean = false,
)

data class AppEntry(
    val label: String,
    val packageName: String,
    val uid: Int = 0,
    val isSystem: Boolean = false,
)

data class ImportResult(
    val success: Boolean,
    val message: String,
    val userInfo: String? = null,
)

data class BackupOptions(
    val includeMihomoProfiles: Boolean = true,
    val includeEasyTierNetworks: Boolean = true,
    val includePackageList: Boolean = true,
)

data class BackupFileInfo(
    val name: String,
    val fullPath: String,
    val sizeBytes: Long,
    val mtimeSec: Long,
)
