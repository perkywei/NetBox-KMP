package com.netbox.app.common

import com.netbox.app.data.AppEntry
import platform.Foundation.NSDate
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSTimeZone
import platform.Foundation.defaultTimeZone
import platform.Foundation.timeIntervalSince1970

class IosPlatformBridge : PlatformBridge {
    private val api: IosHostApi? get() = IosHostHooks.api

    private fun documentsDir(): AppFile = AppFile(NSHomeDirectory() + "/Documents")
    private fun cachesDir(): AppFile = AppFile(NSHomeDirectory() + "/Library/Caches")

    override fun filesDir(): AppFile {
        val group = api?.appGroupContainerPath()
        val dir = if (!group.isNullOrBlank()) AppFile(group) else documentsDir()
        return dir.apply { mkdirs() }
    }
    override fun cacheDir(): AppFile = cachesDir().apply { mkdirs() }
    override fun defaultBackupDir(): AppFile = AppFile(documentsDir(), "Backups").apply { mkdirs() }

    override fun currentTimeMillis(): Long =
        api?.currentTimeMillis() ?: (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    override fun timezoneOffsetMinutes(): Long =
        NSTimeZone.defaultTimeZone.secondsFromGMTForDate(NSDate()).toLong() / 60L

    override fun appVersion(): String = api?.appVersion() ?: "2.0.0"
    override fun platformLabel(): String = "iOS"
    override fun backendLabel(): String = "iOS Mihomo 隧道"

    override fun copyToClipboard(text: String) {
        val hook = api
        if (hook != null) hook.copyToClipboard(text)
        else runCatching {
            platform.UIKit.UIPasteboard.generalPasteboard.string = text
        }
    }

    override fun openUrl(url: String) {
        val hook = api
        if (hook != null) hook.openUrl(url)
        else runCatching {
            platform.Foundation.NSURL(string = url)?.let {
                platform.UIKit.UIApplication.sharedApplication.openURL(it, options = emptyMap<Any?, Any?>(), completionHandler = null)
            }
        }
    }

    override fun shareText(text: String) = api?.shareText(text) ?: Unit
    override fun shareFile(file: AppFile, mime: String) = api?.shareFile(file.absolutePath, mime) ?: Unit

    override fun pickTextFile(onPicked: (name: String, content: String) -> Unit) {
        val hook = api
        if (hook != null) hook.pickTextFile(onPicked)
        else onPicked("", "")
    }

    override fun pickBackupFiles(onPicked: (List<PickedFile>) -> Unit) {
        val hook = api
        if (hook != null) hook.pickBackupFiles(onPicked)
        else onPicked(emptyList())
    }

    override fun pickBackupDirectory(onPicked: (String) -> Unit) {
        val hook = api
        if (hook != null) hook.pickBackupDirectory(onPicked)
        else onPicked(defaultBackupDir().absolutePath)
    }

    override fun backupDirLabel(): String = "文稿/Backups"
    override fun hasVpnPermission(): Boolean = true
    override fun requestVpnPermission(onResult: (Boolean) -> Unit) = onResult(true)
    override fun refreshQuickSettingsTiles() = Unit
    override fun onAppResume(onResume: () -> Unit): () -> Unit = {
        // iOS Compose view lifecycle is managed by SwiftUI wrapper; no-op registration.
    }
    override fun isForeground(): Boolean = true
    override fun exitApp() = Unit
    override fun installedApps(forceRefresh: Boolean): List<AppEntry> = emptyList()
}

actual fun platformBridge(): PlatformBridge = IosPlatformBridge()
