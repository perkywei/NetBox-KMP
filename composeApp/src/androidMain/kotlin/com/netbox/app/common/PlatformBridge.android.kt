package com.netbox.app.common

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.netbox.app.data.AppEntry
import com.netbox.app.tile.EasyTierTileService
import com.netbox.app.tile.MihomoTileService
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class AndroidPlatformBridge : PlatformBridge {
    private var app: Application? = null
    private var activity: ComponentActivity? = null
    private var textPicker: ActivityResultLauncher<Array<String>>? = null
    private var filesPicker: ActivityResultLauncher<Array<String>>? = null
    private var dirPicker: ActivityResultLauncher<Uri?>? = null
    private var vpnLauncher: ActivityResultLauncher<Intent>? = null
    private var pendingText: ((String, String) -> Unit)? = null
    private var pendingFiles: ((List<PickedFile>) -> Unit)? = null
    private var pendingDir: ((String) -> Unit)? = null
    private var pendingVpn: ((Boolean) -> Unit)? = null
    private val resumeListeners = mutableListOf<() -> Unit>()
    private var foregroundCount = 0
    private var appsCache: List<AppEntry>? = null
    private val seq = AtomicInteger(0)

    fun attach(act: ComponentActivity) {
        app = act.application
        activity = act
        textPicker = act.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val uri = uri ?: return@registerForActivityResult
            pendingText?.let { cb ->
                val name = queryName(uri) ?: "import.yaml"
                val text = act.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }.orEmpty()
                cb(name, text)
            }
            pendingText = null
        }
        filesPicker = act.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            pendingFiles?.let { cb ->
                cb(uris.mapNotNull { uri ->
                    val bytes = act.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@mapNotNull null
                    PickedFile(queryName(uri) ?: "backup.json", bytes)
                })
            }
            pendingFiles = null
        }
        dirPicker = act.registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            pendingDir?.let { cb -> if (uri != null) cb(uri.toString()) }
            pendingDir = null
        }
        vpnLauncher = act.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            pendingVpn?.invoke(res.resultCode == Activity.RESULT_OK)
            pendingVpn = null
        }
        app?.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                foregroundCount++
                if (foregroundCount == 1) resumeListeners.toList().forEach { it() }
            }
            override fun onActivityStopped(a: Activity) { foregroundCount = (foregroundCount - 1).coerceAtLeast(0) }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityResumed(a: Activity) { resumeListeners.toList().forEach { it() } }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun queryName(uri: Uri): String? = app?.contentResolver?.query(
        uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
    )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun requireApp(): Context = app ?: error("PlatformBridge 尚未初始化")

    fun appContext(): Context = requireApp()

    override fun filesDir(): AppFile = AppFile(requireApp().filesDir.absolutePath)
    override fun cacheDir(): AppFile = AppFile(requireApp().cacheDir.absolutePath)
    override fun defaultBackupDir(): AppFile {
        val custom = com.netbox.app.backend.NetworkPrefs.getBackupDir()
        if (custom.isNotBlank()) {
            val f = AppFile(custom)
            if (f.exists() || f.mkdirs()) return f
        }
        val dir = AppFile(
            AppFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath),
            "NetBox",
        )
        dir.mkdirs()
        return dir
    }

    override fun currentTimeMillis(): Long = System.currentTimeMillis()
    override fun timezoneOffsetMinutes(): Long =
        java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000L
    override fun appVersion(): String = runCatching {
        requireApp().packageManager.getPackageInfo(requireApp().packageName, 0).versionName.orEmpty()
    }.getOrDefault("")
    override fun platformLabel(): String = "Android"
    override fun backendLabel(): String = "Android VpnService 本地隧道"

    override fun copyToClipboard(text: String) {
        val cm = requireApp().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("NetBox", text))
    }

    override fun openUrl(url: String) {
        runCatching {
            requireApp().startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun shareText(text: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            requireApp().startActivity(Intent.createChooser(intent, "NetBox").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun shareFile(file: AppFile, mime: String) {
        runCatching {
            val uri = FileProvider.getUriForFile(requireApp(), "${requireApp().packageName}.fileprovider", File(file.absolutePath))
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            requireApp().startActivity(Intent.createChooser(intent, "NetBox").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun pickTextFile(onPicked: (name: String, content: String) -> Unit) {
        pendingText = onPicked
        textPicker?.launch(arrayOf("*/*")) ?: run { pendingText = null; onPicked("", "") }
    }

    override fun pickBackupFiles(onPicked: (List<PickedFile>) -> Unit) {
        pendingFiles = onPicked
        filesPicker?.launch(arrayOf("*/*")) ?: run { pendingFiles = null; onPicked(emptyList()) }
    }

    override fun pickBackupDirectory(onPicked: (String) -> Unit) {
        pendingDir = onPicked
        dirPicker?.launch(null) ?: run { pendingDir = null }
    }

    override fun backupDirLabel(): String = com.netbox.app.backend.NetworkPrefs.getBackupFolderLabel()

    override fun hasVpnPermission(): Boolean =
        android.net.VpnService.prepare(requireApp()) == null

    override fun requestVpnPermission(onResult: (Boolean) -> Unit) {
        val intent = android.net.VpnService.prepare(requireApp())
        if (intent == null) { onResult(true); return }
        pendingVpn = onResult
        vpnLauncher?.launch(intent) ?: run { pendingVpn = null; onResult(false) }
    }

    override fun refreshQuickSettingsTiles() {
        runCatching {
            val ctx = requireApp()
            TileService.requestListeningState(ctx, ComponentName(ctx, MihomoTileService::class.java))
            TileService.requestListeningState(ctx, ComponentName(ctx, EasyTierTileService::class.java))
        }
    }

    override fun onAppResume(onResume: () -> Unit): () -> Unit {
        resumeListeners.add(onResume)
        return { resumeListeners.remove(onResume) }
    }

    override fun isForeground(): Boolean = foregroundCount > 0
    override fun exitApp() { activity?.finish() }

    override fun installedApps(forceRefresh: Boolean): List<AppEntry> {
        if (!forceRefresh) appsCache?.let { return it }
        val pm = requireApp().packageManager
        val list = pm.getInstalledApplications(PackageManager.GET_META_DATA).map { info ->
            AppEntry(
                label = info.loadLabel(pm)?.toString().orEmpty().ifBlank { info.packageName },
                packageName = info.packageName,
                uid = info.uid,
                isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            )
        }.sortedBy { it.label }
        appsCache = list
        return list
    }
}

private var androidBridgeInstance: AndroidPlatformBridge? = null

fun registerAndroidPlatformBridge(bridge: AndroidPlatformBridge) {
    androidBridgeInstance = bridge
}

actual fun platformBridge(): PlatformBridge =
    androidBridgeInstance ?: AndroidPlatformBridge().also { androidBridgeInstance = it }
