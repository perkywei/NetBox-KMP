package com.netbox.app.backend

import com.netbox.app.vpn.NetBoxVpnService

/** Android-side compatibility bridge for AndroidLocalBackend's NetworkPrefs calls. */
object AndroidNetworkPrefs {
    @Volatile
    var lastResolvedProxyPort: Int = NetworkPrefs.DEFAULT_PROXY_PORT

    fun resolveLocalProxyPort(context: android.content.Context? = null): Int {
        val resolved = if (NetBoxVpnService.runtimeRunning && NetBoxVpnService.activeMixedPort in 1..65535) {
            NetBoxVpnService.activeMixedPort
        } else {
            val ctx = context ?: return NetworkPrefs.DEFAULT_PROXY_PORT
            val runtime = AndroidLocalBackend.mihomoRuntimeFile(ctx)
            val fromRuntime = runCatching {
                if (runtime.exists()) NetworkPrefs.extractProxyPortFromYaml(runtime.readText(Charsets.UTF_8)) else null
            }.getOrNull()
            val active = AndroidLocalBackend.getActiveProfileName(ctx)
            val fromProfile = if (active.isNotBlank()) runCatching {
                val f = java.io.File(AndroidLocalBackend.profilesDir(ctx), active)
                if (f.exists()) NetworkPrefs.extractProxyPortFromYaml(f.readText(Charsets.UTF_8)) else null
            }.getOrNull() else null
            fromRuntime ?: fromProfile ?: NetworkPrefs.DEFAULT_PROXY_PORT
        }
        lastResolvedProxyPort = resolved
        return resolved
    }

    fun getEnabledMirrors(): List<String> = NetworkPrefs.getEnabledMirrors()
    fun extractMixedPortFromYaml(yaml: String): Int? = NetworkPrefs.extractMixedPortFromYaml(yaml)
    fun shouldLog(level: String): Boolean = NetworkPrefs.shouldLog(level)
    fun getAppLogLevel(): String = NetworkPrefs.getAppLogLevel()
    fun getLogMaxKb(): Int = NetworkPrefs.getLogMaxKb()
    fun trimLogFileIfNeeded(file: java.io.File, maxKb: Int) {
        if (maxKb <= 0 || !file.exists()) return
        val maxBytes = maxKb * 1024L
        val len = file.length()
        if (len <= maxBytes) return
        runCatching {
            val keepBytes = (maxBytes * 3L) / 4L
            val bytes = java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(len - keepBytes)
                val buf = ByteArray(keepBytes.toInt())
                raf.readFully(buf)
                buf
            }
            val firstNl = bytes.indexOf('\n'.code.toByte())
            val start = if (firstNl >= 0 && firstNl + 1 < bytes.size) firstNl + 1 else 0
            val tmp = java.io.File(file.parentFile, "${file.name}.trim.tmp")
            tmp.outputStream().use { it.write(bytes, start, bytes.size - start) }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun getBackupTreeUri(): String = NetworkPrefs.getBackupDir()
    fun getBackupFolderLabel(): String = NetworkPrefs.getBackupFolderLabel()
}
