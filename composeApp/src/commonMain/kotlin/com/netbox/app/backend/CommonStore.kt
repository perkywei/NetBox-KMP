package com.netbox.app.backend

import com.netbox.app.common.AppFile
import com.netbox.app.common.TimeFormat
import com.netbox.app.common.json.JSONArray
import com.netbox.app.common.json.JSONObject
import com.netbox.app.common.createPlatformHttpClient
import com.netbox.app.common.platformBridge
import com.netbox.app.data.BackupFileInfo
import com.netbox.app.data.BackupOptions
import com.netbox.app.data.EasyTierNetworkItem
import com.netbox.app.data.ImportResult
import com.netbox.app.data.ProfileItem
import com.netbox.app.data.ProxyMode
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shared file-backed configuration store used by both Android and iOS backends.
 * All IO is pure Kotlin / Okio so it works identically on JVM and Kotlin/Native.
 */
object CommonStore {
    val httpClient: HttpClient = createPlatformHttpClient {
        followRedirects = true
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 60_000
        }
    }

    fun baseDir(): AppFile = AppFile(platformBridge().filesDir(), "netbox").apply { mkdirs() }
    fun profilesDir(): AppFile = AppFile(baseDir(), "profiles").apply { mkdirs() }
    fun profilesMetaFile(): AppFile = AppFile(profilesDir(), "meta.json")
    fun easyTierDir(): AppFile = AppFile(baseDir(), "easytier").apply { mkdirs() }
    fun mihomoDir(): AppFile = AppFile(baseDir(), "mihomo").apply { mkdirs() }
    fun dashboardDir(): AppFile = AppFile(mihomoDir(), "dashboard").apply { mkdirs() }
    fun runDir(): AppFile = AppFile(baseDir(), "run").apply { mkdirs() }
    fun logsDir(): AppFile = AppFile(baseDir(), "logs").apply { mkdirs() }
    fun geoDir(): AppFile = AppFile(baseDir(), "geo").apply { mkdirs() }
    fun backupsDir(): AppFile = AppFile(baseDir(), "backups").apply { mkdirs() }

    fun mihomoRuntimeFile(): AppFile = AppFile(runDir(), "runtime-config.yaml")
    fun mihomoLogFile(): AppFile = AppFile(logsDir(), "mihomo.log")
    fun easyTierLogFile(): AppFile = AppFile(logsDir(), "easytier.log")
    fun serviceLogFile(): AppFile = AppFile(logsDir(), "service.log")

    fun logFile(target: String): AppFile = when (target) {
        "mihomo" -> mihomoLogFile()
        "easytier" -> easyTierLogFile()
        else -> serviceLogFile()
    }

    fun readMeta(): JSONObject {
        val f = profilesMetaFile()
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
    }

    fun writeMeta(meta: JSONObject) {
        profilesMetaFile().writeText(meta.toString())
    }

    fun getActiveProfileName(): String = NetworkPrefs.getString("active_profile")

    fun setActiveProfileName(name: String) = NetworkPrefs.putString("active_profile", name)

    fun getProxyMode() = com.netbox.app.data.ProxyMode.fromValue(NetworkPrefs.getString("proxy_mode", "core"))

    fun setProxyMode(mode: com.netbox.app.data.ProxyMode) = NetworkPrefs.putString("proxy_mode", mode.value)

    fun getPackageList(): Set<String> = runCatching {
        val raw = NetworkPrefs.getString("package_list")
        if (raw.isBlank()) emptySet()
        else JSONArray(raw).let { arr -> List(arr.length()) { arr.optString(it) }.toSet() }
    }.getOrDefault(emptySet())

    fun setPackageList(pkgs: Set<String>) {
        val arr = JSONArray()
        pkgs.forEach { arr.put(it) }
        NetworkPrefs.putString("package_list", arr.toString())
    }

    fun listProfiles(): List<ProfileItem> {
        val meta = readMeta()
        return profilesDir().listFiles()
            .filter { it.isFile() && (it.name.endsWith(".yaml") || it.name.endsWith(".yml")) }
            .map { f ->
                val m = meta.optJSONObject(f.name)
                ProfileItem(
                    name = f.name,
                    sizeBytes = f.length(),
                    mtimeSec = f.length().let { _ ->
                        // Last modification is not tracked by Okio metadata on all targets;
                        // fall back to meta timestamp when present.
                        m?.optLong("mtimeSec", 0L) ?: 0L
                    },
                    active = f.name == getActiveProfileName(),
                    subscriptionUrl = m?.optString("subscriptionUrl").orEmpty(),
                    useProxy = m?.optBoolean("useProxy", false) ?: false,
                )
            }
            .sortedByDescending { it.active }
    }

    fun saveProfileRaw(name: String, content: String, subscriptionUrl: String = "", useProxy: Boolean = false) {
        val safe = safeName(name)
        val file = AppFile(profilesDir(), ensureYamlExt(safe))
        file.writeText(content)
        val meta = readMeta()
        meta.put(
            file.name,
            JSONObject()
                .put("mtimeSec", platformBridge().currentTimeMillis() / 1000L)
                .put("subscriptionUrl", subscriptionUrl)
                .put("useProxy", useProxy),
        )
        writeMeta(meta)
    }

    fun readProfileRaw(name: String): Result<String> = runCatching {
        AppFile(profilesDir(), safeName(name)).readText()
    }

    fun deleteProfileRaw(name: String): Boolean {
        val safe = safeName(name)
        val ok = AppFile(profilesDir(), safe).delete()
        val meta = readMeta()
        meta.remove(safe)
        writeMeta(meta)
        if (getActiveProfileName() == safe) setActiveProfileName("")
        return ok
    }

    fun updateProfileMetaRaw(oldName: String, newName: String, url: String, useProxy: Boolean): Result<String> {
        val oldSafe = safeName(oldName)
        val newSafe = ensureYamlExt(safeName(newName))
        val f = AppFile(profilesDir(), oldSafe)
        if (!f.exists()) return Result.failure(IllegalArgumentException("配置不存在: $oldName"))
        if (oldSafe != newSafe && AppFile(profilesDir(), newSafe).exists()) {
            return Result.failure(IllegalArgumentException("同名配置已存在: $newSafe"))
        }
        val content = f.readText()
        if (oldSafe != newSafe) {
            f.renameTo(AppFile(profilesDir(), newSafe))
        }
        val meta = readMeta()
        meta.remove(oldSafe)
        meta.put(
            newSafe,
            JSONObject()
                .put("mtimeSec", platformBridge().currentTimeMillis() / 1000L)
                .put("subscriptionUrl", url.trim())
                .put("useProxy", useProxy),
        )
        writeMeta(meta)
        if (getActiveProfileName() == oldSafe) setActiveProfileName(newSafe)
        return Result.success(newSafe)
    }

    fun listEasyTierNetworks(active: List<String> = emptyList()): List<EasyTierNetworkItem> =
        easyTierDir().listFiles()
            .filter { it.isFile() && it.name.endsWith(".toml") }
            .map { f ->
                EasyTierNetworkItem(
                    name = f.name.removeSuffix(".toml"),
                    enabled = true,
                    sizeBytes = f.length(),
                    running = active.contains(f.name.removeSuffix(".toml")) || active.contains(f.name),
                )
            }
            .sortedBy { it.name }

    fun readEasyTierTomlRaw(name: String): Result<String> = runCatching {
        AppFile(easyTierDir(), ensureExt(safeName(name), ".toml")).readText()
    }

    fun saveEasyTierTomlRaw(name: String, content: String, oldName: String? = null): Result<String> {
        val newFile = AppFile(easyTierDir(), ensureExt(safeName(name), ".toml"))
        if (oldName != null && oldName != name) {
            AppFile(easyTierDir(), ensureExt(safeName(oldName), ".toml")).delete()
        }
        newFile.writeText(content)
        return Result.success(newFile.name.removeSuffix(".toml"))
    }

    fun deleteEasyTierNetworkRaw(name: String) {
        AppFile(easyTierDir(), ensureExt(safeName(name), ".toml")).delete()
    }

    fun getLogs(target: String, lines: Int): String = runCatching {
        val f = logFile(target)
        if (!f.exists()) return ""
        val all = f.readText().lineSequence().toList()
        if (lines <= 0 || all.size <= lines) all.joinToString("\n") else all.takeLast(lines).joinToString("\n")
    }.getOrDefault("")

    fun clearLogs(target: String): Boolean = runCatching {
        val f = logFile(target)
        if (f.exists()) {
            f.writeText("")
            true
        } else true
    }.getOrDefault(false)

    fun appendLog(target: String, line: String) {
        runCatching {
            val f = logFile(target)
            f.appendText("${TimeFormat.format("yyyy-MM-dd HH:mm:ss", platformBridge().currentTimeMillis())} $line\n")
            NetworkPrefs.trimLogFileIfNeeded(f, NetworkPrefs.getLogMaxKb())
        }
    }

    suspend fun downloadText(
        url: String,
        useProxy: Boolean = false,
        proxyPort: Int = NetworkPrefs.DEFAULT_PROXY_PORT,
    ): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val resp = httpClient.get(url) {
                // Providers usually return Clash YAML only for Clash-like clients;
                // otherwise they fall back to base64 share links.
                header("User-Agent", "clash-verge/v2.0.0 NetBox")
                header("Accept", "*/*")
            }
            if (resp.status != HttpStatusCode.OK) error("HTTP ${resp.status.value}")
            val body = resp.bodyAsText()
            if (body.isBlank()) error("响应内容为空")
            body
        }
    }

    suspend fun importProfileFromUrl(
        name: String,
        url: String,
        useProxy: Boolean,
        proxyPort: Int = NetworkPrefs.DEFAULT_PROXY_PORT,
    ): ImportResult {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return ImportResult(false, "订阅地址不能为空")
        val content = downloadText(cleanUrl, useProxy, proxyPort).getOrElse {
            return ImportResult(false, "下载失败: ${it.message ?: "未知错误"}")
        }
        val body = content.removePrefix("\uFEFF")
        if (!looksLikeYaml(body)) return ImportResult(false, "订阅无法导入：${diagnoseNotYaml(body)}")
        val safe = ensureYamlExt(safeName(name))
        saveProfileRaw(safe, body, cleanUrl, useProxy)
        return ImportResult(true, "已导入配置: $safe")
    }

    private val yamlTopLevelKey =
        Regex("^(proxies|proxy-providers|proxy-groups|rules|rule-providers|sub-rules|mixed-port|port):", RegexOption.MULTILINE)

    fun looksLikeYaml(content: String): Boolean {
        val clean = content.removePrefix("\uFEFF").trimStart()
        if (clean.isEmpty() || clean.startsWith("<")) return false
        val head = clean.lineSequence().take(400).joinToString("\n")
        return yamlTopLevelKey.containsMatchIn(head)
    }

    private fun diagnoseNotYaml(content: String): String {
        val clean = content.removePrefix("\uFEFF").trim()
        val lower = clean.take(512).lowercase()
        if (lower.startsWith("<!doctype") || lower.startsWith("<html") ||
            lower.contains("<head") || lower.contains("<body")
        ) {
            return "订阅返回的是网页（HTML），链接可能已失效、需要登录，或当前网络无法访问该地址"
        }
        val compact = clean.filterNot { it.isWhitespace() }
        val looksBase64 = compact.length >= 120 && compact.all {
            it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' || it == '-' || it == '_'
        }
        if (looksBase64) {
            return "订阅返回的是 base64 通用节点列表，不是 Clash YAML。请到机场后台复制 Clash/Mihomo 订阅链接，或确认该订阅支持 Clash 格式"
        }
        return "下载内容不是有效的 Clash YAML 配置（缺少 proxies / proxy-groups / rules 等字段）"
    }

    fun safeName(raw: String): String =
        raw.trim().replace('\\', '/').substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._\\-一-龥]"), "_")
            .trim('.').ifBlank { "profile" }

    fun ensureYamlExt(name: String): String =
        if (name.endsWith(".yaml", ignoreCase = true) || name.endsWith(".yml", ignoreCase = true)) name else "$name.yaml"

    fun ensureExt(name: String, ext: String): String =
        if (name.endsWith(ext, ignoreCase = true)) name else "$name$ext"

    // ---- Backups stored as self-contained JSON archives (no java.util.zip dependency) ----

    private fun backupPayload(options: BackupOptions): JSONObject {
        val root = JSONObject()
            .put("format", "netbox-backup-v2")
            .put("createdAt", platformBridge().currentTimeMillis())
            .put("activeProfile", getActiveProfileName())
            .put("proxyMode", getProxyMode().value)
        if (options.includeMihomoProfiles) {
            val arr = JSONArray()
            profilesDir().listFiles().filter { it.isFile() }.forEach { f ->
                arr.put(JSONObject().put("name", f.name).put("content", f.readText()))
            }
            root.put("profiles", arr)
            root.put("meta", readMeta().toString())
        }
        if (options.includeEasyTierNetworks) {
            val arr = JSONArray()
            easyTierDir().listFiles().filter { it.isFile() }.forEach { f ->
                arr.put(JSONObject().put("name", f.name).put("content", f.readText()))
            }
            root.put("easyTier", arr)
        }
        if (options.includePackageList) {
            val arr = JSONArray()
            getPackageList().forEach { arr.put(it) }
            root.put("packages", arr)
        }
        return root
    }

    suspend fun exportBackup(options: BackupOptions): Result<String> = withContext(Dispatchers.Default) {
        runCatching {
            val name = "netbox-backup-${TimeFormat.format("yyyyMMdd-HHmmss", platformBridge().currentTimeMillis())}.json"
            val payload = backupPayload(options).toString()
            val customDir = NetworkPrefs.getBackupDir()
            val out = if (customDir.isNotBlank()) {
                AppFile(AppFile(customDir), name)
            } else {
                AppFile(backupsDir(), name)
            }
            out.parentFile?.mkdirs()
            out.writeText(payload)
            out.absolutePath
        }
    }

    fun listLocalBackups(): List<BackupFileInfo> {
        val dirs = listOf(backupsDir()).plus(
            NetworkPrefs.getBackupDir().takeIf { it.isNotBlank() }?.let { listOf(AppFile(it)) } ?: emptyList(),
        ).distinctBy { it.absolutePath }
        return dirs.flatMap { dir ->
            dir.listFiles()
                .filter { it.isFile() && it.name.startsWith("netbox-backup-") && it.name.endsWith(".json") }
                .map {
                    BackupFileInfo(
                        name = it.name,
                        fullPath = it.absolutePath,
                        sizeBytes = it.length(),
                        mtimeSec = 0L,
                    )
                }
        }.sortedByDescending { it.name }
    }

    suspend fun restoreBackup(bytes: ByteArray): Result<Unit> = withContext(Dispatchers.Default) {
        runCatching {
            val o = JSONObject(bytes.decodeToString())
            if (o.optString("format") != "netbox-backup-v2") error("不支持的备份格式")
            if (o.has("meta")) {
                profilesMetaFile().writeText(o.optString("meta"))
            }
            o.optJSONArray("profiles")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val n = item.optString("name")
                    if (n.isNotBlank()) AppFile(profilesDir(), safeName(n)).writeText(item.optString("content"))
                }
            }
            o.optJSONArray("easyTier")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val n = item.optString("name")
                    if (n.isNotBlank()) AppFile(easyTierDir(), safeName(n)).writeText(item.optString("content"))
                }
            }
            o.optJSONArray("packages")?.let { arr ->
                setPackageList(List(arr.length()) { arr.optString(it) }.toSet())
            }
            o.optString("activeProfile").takeIf { it.isNotBlank() }?.let(::setActiveProfileName)
            ProxyMode.fromValue(o.optString("proxyMode")).let(::setProxyMode)
            Unit
        }
    }

    fun deleteBackup(fullPath: String): Boolean = runCatching {
        AppFile(fullPath).delete()
    }.getOrDefault(false)
}
