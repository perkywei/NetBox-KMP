package com.netbox.app.backend

import com.netbox.app.common.AppFile
import com.netbox.app.common.json.JSONArray
import com.netbox.app.common.json.JSONObject
import com.netbox.app.common.platformBridge
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

data class MirrorItem(val url: String, val enabled: Boolean = true)

object NetworkPrefs {
    private const val KEY_USE_PROXY = "core_use_proxy"
    private const val KEY_USE_MIRROR = "core_use_mirror"
    private const val KEY_MIRRORS_V2_JSON = "core_mirrors_v2_json"
    private const val KEY_MIRRORS_JSON = "core_mirrors_json"
    private const val KEY_BACKUP_DIR = "backup_dir"
    private const val KEY_APP_LOG_LEVEL = "app_log_level"
    private const val KEY_LOG_MAX_KB = "log_max_kb"
    private const val KEY_REMOTE_CONTROLLER = "remote_controller"
    private const val KEY_REMOTE_SECRET = "remote_secret"
    private const val KEY_IOS_LOCAL_TUNNEL = "ios_local_tunnel"

    const val DEFAULT_PROXY_PORT = 7890

    val APP_LOG_LEVELS = listOf(
        "debug" to "调试 (debug)",
        "info" to "信息 (info)",
        "warn" to "警告 (warn)",
        "error" to "仅错误 (error)",
        "silent" to "关闭 (silent)",
    )

    val LOG_MAX_KB_OPTIONS = listOf(
        256 to "256 KB",
        512 to "512 KB",
        1024 to "1 MB",
        2048 to "2 MB",
        5120 to "5 MB",
        0 to "不限制",
    )

    val DEFAULT_MIRRORS = listOf(
        "https://gh-proxy.com/",
        "https://ghfast.top/",
        "https://mirror.ghproxy.com/",
        "https://ghproxy.net/",
    )

    val DEFAULT_MIRROR_ITEMS: List<MirrorItem> = DEFAULT_MIRRORS.map { MirrorItem(it, enabled = true) }

    var lastResolvedProxyPort: Int = DEFAULT_PROXY_PORT

    // Lightweight key-value store backed by a JSON file in app-private storage.
    private val storeFile: AppFile get() = AppFile(platformBridge().filesDir(), "netbox_prefs.json")
    private val cache = LinkedHashMap<String, String>()
    private val lock = SynchronizedObject()

    private fun load(): Map<String, String> = synchronized(lock) {
        if (cache.isEmpty() && storeFile.exists()) {
            runCatching {
                val o = JSONObject(storeFile.readText())
                val keys = o.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    cache[k] = o.optString(k)
                }
            }
        }
        cache.toMap()
    }

    fun getString(key: String, default: String = ""): String = load()[key] ?: default
    fun putString(key: String, value: String) = synchronized(lock) {
        cache[key] = value
        persist()
    }

    fun getBoolean(key: String, default: Boolean = false): Boolean =
        load()[key]?.lowercase()?.let { it == "true" || it == "1" } ?: default

    fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    fun getInt(key: String, default: Int = 0): Int = load()[key]?.toIntOrNull() ?: default
    fun putInt(key: String, value: Int) = putString(key, value.toString())

    private fun persist() = synchronized(lock) {
        val o = JSONObject()
        cache.forEach { (k, v) -> o.put(k, v) }
        runCatching { storeFile.writeText(o.toString()) }
    }

    fun isUseProxy(): Boolean = getBoolean(KEY_USE_PROXY)
    fun setUseProxy(enabled: Boolean) = putBoolean(KEY_USE_PROXY, enabled)
    fun isUseMirror(): Boolean = getBoolean(KEY_USE_MIRROR)
    fun setUseMirror(enabled: Boolean) = putBoolean(KEY_USE_MIRROR, enabled)

    fun getBackupDir(): String = getString(KEY_BACKUP_DIR)
    fun setBackupDir(path: String) = putString(KEY_BACKUP_DIR, path.trim())
    fun getBackupFolderLabel(): String = getBackupDir().ifBlank { "默认（应用备份目录）" }

    fun getRemoteController(): String = getString(KEY_REMOTE_CONTROLLER)
    fun setRemoteController(value: String) = putString(KEY_REMOTE_CONTROLLER, value.trim())
    fun getRemoteSecret(): String = getString(KEY_REMOTE_SECRET)
    fun setRemoteSecret(value: String) = putString(KEY_REMOTE_SECRET, value.trim())

    fun isIosLocalTunnelEnabled(): Boolean = getBoolean(KEY_IOS_LOCAL_TUNNEL, true)
    fun setIosLocalTunnelEnabled(enabled: Boolean) = putBoolean(KEY_IOS_LOCAL_TUNNEL, enabled)

    fun getAppLogLevel(): String = getString(KEY_APP_LOG_LEVEL, "info").ifBlank { "info" }
    fun setAppLogLevel(level: String) {
        val norm = level.trim().lowercase().takeIf { l -> APP_LOG_LEVELS.any { it.first == l } } ?: "info"
        putString(KEY_APP_LOG_LEVEL, norm)
    }

    fun getAppLogLevelLabel(level: String): String =
        APP_LOG_LEVELS.firstOrNull { it.first.equals(level, ignoreCase = true) }?.second ?: "信息 (info)"

    fun getLogMaxKb(): Int = getInt(KEY_LOG_MAX_KB, 1024)
    fun setLogMaxKb(kb: Int) = putInt(KEY_LOG_MAX_KB, kb.coerceAtLeast(0))

    fun getLogMaxKbLabel(kb: Int): String =
        LOG_MAX_KB_OPTIONS.firstOrNull { it.first == kb }?.second ?: if (kb <= 0) "不限制" else "$kb KB"

    fun shouldLog(msgLevel: String): Boolean {
        val cfg = when (getAppLogLevel()) {
            "debug" -> 0
            "warn" -> 2
            "error" -> 3
            "silent" -> 4
            else -> 1
        }
        if (cfg >= 4) return false
        val rank = when (msgLevel.lowercase()) {
            "debug" -> 0
            "warn", "warning" -> 2
            "error", "fatal" -> 3
            else -> 1
        }
        return rank >= cfg
    }

    fun trimLogFileIfNeeded(file: AppFile, maxKb: Int) {
        if (maxKb <= 0 || !file.exists()) return
        val maxBytes = maxKb * 1024L
        val len = file.length()
        if (len <= maxBytes) return
        val keepBytes = (maxBytes * 3L) / 4L
        runCatching {
            val bytes = file.readBytes()
            val startOffset = (len - keepBytes).coerceAtLeast(0).toInt()
            var start = startOffset
            val firstNl = bytes.copyOfRange(startOffset, bytes.size).indexOf('\n'.code.toByte()).let {
                if (it >= 0) startOffset + it else -1
            }
            if (firstNl >= 0 && firstNl + 1 < bytes.size) start = firstNl + 1
            val tmp = AppFile(file.parentFile, "${file.name}.trim.tmp")
            tmp.writeBytes(bytes.copyOfRange(start, bytes.size))
            if (!tmp.renameTo(file)) {
                file.writeBytes(tmp.readBytes())
                tmp.delete()
            }
        }
    }

    private fun normalizeMirrorUrl(raw: String): String {
        val t = raw.trim()
        return if (t.isBlank()) "" else if (t.endsWith("/")) t else "$t/"
    }

    fun loadMirrorItems(): List<MirrorItem> {
        val rawV2 = getString(KEY_MIRRORS_V2_JSON)
        if (rawV2.isNotBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(rawV2)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val url = normalizeMirrorUrl(o.optString("url"))
                        if (url.isNotBlank()) add(MirrorItem(url, o.optBoolean("enabled", true)))
                    }
                }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        val rawV1 = getString(KEY_MIRRORS_JSON)
        if (rawV1.isNotBlank()) {
            val migrated = runCatching {
                val arr = JSONArray(rawV1)
                List(arr.length()) { normalizeMirrorUrl(arr.optString(it)) }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .map { MirrorItem(it, enabled = true) }
            }.getOrNull()
            if (!migrated.isNullOrEmpty()) return migrated
        }
        return DEFAULT_MIRROR_ITEMS
    }

    fun saveMirrorItems(items: List<MirrorItem>) {
        val cleaned = items
            .mapNotNull { item ->
                val url = normalizeMirrorUrl(item.url)
                if (url.isBlank()) null else MirrorItem(url, item.enabled)
            }
            .distinctBy { it.url }
            .ifEmpty { DEFAULT_MIRROR_ITEMS }
        val v2 = JSONArray()
        val v1 = JSONArray()
        cleaned.forEach {
            v2.put(JSONObject().put("url", it.url).put("enabled", it.enabled))
            v1.put(it.url)
        }
        putString(KEY_MIRRORS_V2_JSON, v2.toString())
        putString(KEY_MIRRORS_JSON, v1.toString())
    }

    fun getEnabledMirrors(): List<String> = loadMirrorItems().filter { it.enabled }.map { it.url }
    fun loadMirrors(): List<String> = loadMirrorItems().map { it.url }
    fun getSelectedMirror(): String = getEnabledMirrors().firstOrNull().orEmpty()

    fun saveMirrors(mirrors: List<String>, selected: String) {
        val current = loadMirrorItems().associateBy { normalizeMirrorUrl(it.url) }
        val next = mirrors.mapNotNull { raw ->
            val u = normalizeMirrorUrl(raw)
            if (u.isBlank()) null else MirrorItem(u, current[u]?.enabled ?: true)
        }.distinctBy { it.url }
        saveMirrorItems(next.ifEmpty { DEFAULT_MIRROR_ITEMS })
    }

    fun extractMixedPortFromYaml(yaml: String): Int? {
        val re = Regex("""^mixed-port\s*:\s*['"]?(\d+)['"]?(?:\s+#.*)?$""")
        for (line in yaml.lineSequence()) {
            if (line.isEmpty() || line[0].isWhitespace() || line.startsWith('#')) continue
            val m = re.matchEntire(line.trimEnd('\r')) ?: continue
            return m.groupValues[1].toIntOrNull()?.takeIf { it in 1..65535 }
        }
        return null
    }

    fun extractProxyPortFromYaml(yaml: String): Int? {
        extractMixedPortFromYaml(yaml)?.let { return it }
        val re = Regex("""^port\s*:\s*['"]?(\d+)['"]?(?:\s+#.*)?$""")
        for (line in yaml.lineSequence()) {
            if (line.isEmpty() || line[0].isWhitespace() || line.startsWith('#')) continue
            val m = re.matchEntire(line.trimEnd('\r')) ?: continue
            return m.groupValues[1].toIntOrNull()?.takeIf { it in 1..65535 }
        }
        return null
    }
}
