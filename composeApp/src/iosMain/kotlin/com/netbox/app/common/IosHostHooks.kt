package com.netbox.app.common

/** Hooks implemented in Swift (iosApp/iosApp.swift) and injected at startup. */
interface IosHostApi {
    fun appVersion(): String
    fun currentTimeMillis(): Long
    fun openUrl(url: String)
    fun copyToClipboard(text: String)
    fun shareText(text: String)
    fun shareFile(path: String, mime: String)
    fun pickTextFile(onPicked: (String, String) -> Unit)
    fun pickBackupFiles(onPicked: (List<PickedFile>) -> Unit)
    fun pickBackupDirectory(onPicked: (String) -> Unit)

    /** App Group shared container path, used by the Network Extension and main app. */
    fun appGroupContainerPath(): String?

    /** Start the Mihomo PacketTunnel extension with the given profile YAML. Returns "" on success. */
    fun startTunnel(configYaml: String): String

    /** Stop the PacketTunnel extension. Returns "" on success. */
    fun stopTunnel(): String

    /** Rewrite the shared config.yaml and reload the running engine. Returns "" on success. */
    fun reloadTunnel(configYaml: String): String

    /** JSON: {"status":"connected|disconnected|...","connected":true|false,"raw":0} */
    fun tunnelStatus(): String

    /** JSON: {"running":true,"names":["net1"],"mode":"mihomo|easytier_only"} */
    fun easyTierStatus(): String

    /** JSON array of EasyTierPeerInfo-shaped objects (primary EasyTier instance). */
    fun easyTierPeers(): String

    /** JSON array of EasyTierRouteInfo-shaped objects (primary EasyTier instance). */
    fun easyTierRoutes(): String

    /** JSON array of CIDR strings currently routable through EasyTier. */
    fun easyTierCidrs(): String
}

object IosHostHooks {
    var api: IosHostApi? = null
}
