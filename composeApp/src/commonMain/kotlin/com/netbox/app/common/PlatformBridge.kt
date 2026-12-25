package com.netbox.app.common

import com.netbox.app.data.AppEntry

data class PickedFile(val name: String, val bytes: ByteArray)

interface PlatformBridge {
    /** App-private files directory. */
    fun filesDir(): AppFile

    /** App-private cache directory. */
    fun cacheDir(): AppFile

    /** Default directory used to export backups. */
    fun defaultBackupDir(): AppFile

    fun currentTimeMillis(): Long
    fun timezoneOffsetMinutes(): Long
    fun appVersion(): String
    fun platformLabel(): String
    fun backendLabel(): String

    fun copyToClipboard(text: String)
    fun openUrl(url: String)
    fun shareText(text: String)
    fun shareFile(file: AppFile, mime: String)

    /** Pick a UTF-8 text config file (yaml / toml / json). */
    fun pickTextFile(onPicked: (name: String, content: String) -> Unit)

    /** Pick one or more backup archive files to restore. */
    fun pickBackupFiles(onPicked: (List<PickedFile>) -> Unit)

    /** Pick a directory for backup export; result is a platform path/URI string. */
    fun pickBackupDirectory(onPicked: (String) -> Unit)

    fun backupDirLabel(): String

    /** Android: launch system VPN consent; iOS: no-op callback with true. */
    fun hasVpnPermission(): Boolean
    fun requestVpnPermission(onResult: (Boolean) -> Unit)

    /** Refresh Android quick settings tiles; no-op on iOS. */
    fun refreshQuickSettingsTiles()

    /** Observe foreground resume events; returns a dispose callback. */
    fun onAppResume(onResume: () -> Unit): () -> Unit

    fun isForeground(): Boolean
    fun exitApp()

    /** Installed app list for per-app routing (Android only, empty on iOS). */
    fun installedApps(forceRefresh: Boolean = false): List<AppEntry>
}

expect fun platformBridge(): PlatformBridge
