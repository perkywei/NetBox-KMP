#!/usr/bin/env python3
"""Second pass: Ktor networking + remove Root/Hotspot from commonMain AiConfigAgent."""
from pathlib import Path
import re

P = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app/ai/AiConfigAgent.kt")
t = P.read_text(encoding="utf-8")


def replace_once(old: str, new: str):
    global t
    if old not in t:
        raise SystemExit("NOT FOUND:\n" + old[:300])
    t = t.replace(old, new, 1)


# --- fix context leftovers / file types ---
t = t.replace("private fun memoryFile(): File", "private fun memoryFile(): AppFile")
t = t.replace("private fun customKnowledgeFile(): File", "private fun customKnowledgeFile(): AppFile")
t = t.replace("private fun sessionsFile(): File", "private fun sessionsFile(): AppFile")
t = re.sub(r"(memoryFile|customKnowledgeFile|sessionsFile)\(context\)", r"\1()", t)
t = re.sub(r"(memoryFile|customKnowledgeFile|sessionsFile)\(appCtx\)", r"\1()", t)
t = re.sub(r"(loadConfig|saveConfig|loadSessions|saveSessions|loadMemory|saveMemory|loadKnowledgeBase|"
           r"hasCustomKnowledge|saveCustomKnowledge|resetKnowledgeBase|clearAllSessions|ensureLoaded|"
           r"updateMessages|deleteSession|clearAllHistory|updateKnowledgeBaseWithAi)\(context[,)]",
           r"\1(", t)
t = t.replace(", Charsets.UTF_8", "")

# --- logAiError: common store only ---
start = t.index("    private suspend fun logAiError(message: String) {")
end = t.index("\n    }", start) + len("\n    }")
t = t[:start] + """    private suspend fun logAiError(message: String) {
        runCatching {
            if (!NetworkPrefs.shouldLog("error")) return@runCatching
            val sanitized = message.replace('\\n', ' ').replace('\\r', ' ').take(320)
            CommonStore.appendLog("service", "[ai/Error]: $sanitized")
        }
    }""" + t[end:]

# --- AiRuntimeContext: remove hotspot / useRoot ---
t = t.replace("    val hotspotSettings: HotspotSettings,\n    val useRoot: Boolean = true,\n", "")

# --- AiHttpRequest model ---
replace_once(
    "    private val baseClient = HttpClient(CIO) { engine { requestTimeout = 120_000 } }\n",
    """    private val baseClient = HttpClient(CIO) { engine { requestTimeout = 120_000 } }

    private data class AiHttpRequest(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val body: String = "",
    )
""",
)

# --- fetchModels -> Ktor ---
start = t.index("    suspend fun fetchModels(apiConfig: AiApiConfig): Result<List<String>>")
end = t.index("\n    }", t.index("            buildClient(apiConfig.useProxy)", start)) + len("\n    }")
t = t[:start] + """    suspend fun fetchModels(apiConfig: AiApiConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = apiConfig.baseUrl.trim()
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                error("Base URL 必须以 http:// 或 https:// 开头")
            }
            val url = resolveModelsUrl(base, apiConfig.protocol)
            val resp = baseClient.get(url) {
                header("Accept", "application/json")
                header("User-Agent", "NetBox-AI")
                if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
                    if (apiConfig.apiKey.isNotBlank()) header("x-api-key", apiConfig.apiKey.trim())
                    header("anthropic-version", ANTHROPIC_VERSION)
                } else if (apiConfig.apiKey.isNotBlank()) {
                    header("Authorization", "Bearer ${apiConfig.apiKey.trim()}")
                }
            }
            val rawBody = resp.bodyAsText()
            if (resp.status.value !in 200..299) {
                val errDetail = runCatching {
                    JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                }.getOrDefault("")
                error("HTTP ${resp.status.value}: ${errDetail.ifBlank { rawBody.take(140) }}")
            }
            val json = JSONObject(rawBody)
            val data = json.optJSONArray("data") ?: error("接口未返回模型列表 (data)")
            val models = List(data.length()) { i ->
                data.optJSONObject(i)?.optString("id").orEmpty().trim()
            }.filter { it.isNotBlank() }.distinct().sorted()
            if (models.isEmpty()) error("未找到可用模型")
            models
        }
    }""" + t[end:]

# --- buildChatRequest / buildChatRequestWithRaw -> AiHttpRequest ---
start = t.index("    private fun buildChatRequest(")
end = t.index("    private fun extractContentField(", start)
t = t[:start] + """    private fun buildChatRequest(
        apiConfig: AiApiConfig,
        systemText: String,
        messagesList: List<Pair<String, String>>,
        stream: Boolean = false,
    ): AiHttpRequest {
        val rawMessages = JSONArray()
        messagesList.forEach { (role, content) ->
            rawMessages.put(JSONObject().put("role", role).put("content", content))
        }
        return buildChatRequestWithRaw(apiConfig, systemText, rawMessages, tools = null, stream = stream)
    }

    private fun buildChatRequestWithRaw(
        apiConfig: AiApiConfig,
        systemText: String,
        rawMessages: JSONArray,
        tools: JSONArray? = null,
        stream: Boolean = false,
    ): AiHttpRequest {
        val normBase = normalizeBaseUrl(apiConfig.baseUrl.trim().trimEnd('/'), apiConfig.protocol)
        return if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
            val payload = JSONObject()
                .put("model", apiConfig.model.trim())
                .put("max_tokens", 8192)
                .put("system", systemText)
                .put("messages", rawMessages)
                .apply {
                    if (tools != null && tools.length() > 0) put("tools", tools)
                    if (stream) put("stream", true)
                }
                .toString()
            AiHttpRequest(
                url = "$normBase/messages",
                headers = buildMap {
                    put("x-api-key", apiConfig.apiKey.trim())
                    put("anthropic-version", ANTHROPIC_VERSION)
                    put("Content-Type", "application/json")
                    put("User-Agent", "NetBox-AI")
                    if (stream) put("Accept", "text/event-stream")
                },
                body = payload,
            )
        } else {
            val messages = JSONArray()
            messages.put(JSONObject().put("role", "system").put("content", systemText))
            for (i in 0 until rawMessages.length()) {
                messages.put(rawMessages.opt(i))
            }
            val payload = JSONObject()
                .put("model", apiConfig.model.trim())
                .put("messages", messages)
                .put("temperature", 0.2)
                .apply {
                    if (tools != null && tools.length() > 0) {
                        put("tools", tools)
                        put("tool_choice", "auto")
                    }
                    if (stream) put("stream", true)
                }
                .toString()
            AiHttpRequest(
                url = "$normBase/chat/completions",
                headers = buildMap {
                    put("Authorization", "Bearer ${apiConfig.apiKey.trim()}")
                    put("Content-Type", "application/json")
                    put("User-Agent", "NetBox-AI")
                    if (stream) put("Accept", "text/event-stream")
                },
                body = payload,
            )
        }
    }

""" + t[end:]

# --- updateKnowledgeBaseWithAi: Ktor ---
replace_once(
    """            val req = buildChatRequest(apiConfig, systemText, listOf("user" to userText))
            buildClient(apiConfig.useProxy).newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errDetail = runCatching {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    error("HTTP ${resp.code}: ${errDetail.ifBlank { rawBody.take(180) }}")
                }
                val updated = extractReplyText(apiConfig, rawBody).trim()
                if (updated.length < 120) error("AI 返回资料库内容过短，已放弃覆盖")
                saveCustomKnowledge( updated)
                updated.length
            }""",
    """            val req = buildChatRequest(apiConfig, systemText, listOf("user" to userText))
            baseClient.prepareRequest(req.url) {
                method = HttpMethod.Post
                req.headers.forEach { (k, v) -> header(k, v) }
                setBody(req.body)
            }.execute { resp ->
                val rawBody = resp.bodyAsText()
                if (resp.status.value !in 200..299) {
                    val errDetail = runCatching {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("")
                    error("HTTP ${resp.status.value}: ${errDetail.ifBlank { rawBody.take(180) }}")
                }
                val updated = extractReplyText(apiConfig, rawBody).trim()
                if (updated.length < 120) error("AI 返回资料库内容过短，已放弃覆盖")
                saveCustomKnowledge( updated)
                updated.length
            }""",
)

# --- settings snapshot & parse: remove hotspot / useRoot ---
start = t.index("    fun serializeSettingsSnapshot(")
end = t.index("    private fun parseYamlSections(", start)
t = t[:start] + '''    fun serializeSettingsSnapshot(
        m: MihomoSettings,
        e: EasyTierSettings,
    ): String {
        val etObj = JSONObject()
            .put("autoStart", e.autoStart)
            .put("passiveMode", e.passiveMode)
            .put("configServer", e.configServer)
            .put("lowPower", e.lowPower)
        val root = JSONObject()
            .put(
                "mihomo",
                JSONObject()
                    .put("bootAutoStart", m.bootAutoStart)
                    .put("allowLan", m.allowLan)
                    .put("lanAllowedIps", m.lanAllowedIps)
                    .put("logLevel", m.logLevel)
                    .put("magicDnsLink", m.magicDnsLink)
                    .put("magicDnsSuffix", m.magicDnsSuffix)
                    .put("magicDnsServer", m.magicDnsServer),
            )
            .put("easytier", etObj)
        return root.toString(2)
    }

    fun parseSettingsPatch(
        rawJson: String,
        curM: MihomoSettings,
        curE: EasyTierSettings,
    ): Pair<MihomoSettings?, EasyTierSettings?> {
        val root = JSONObject(rawJson)
        val newM = root.optJSONObject("mihomo")?.let { o ->
            curM.copy(
                bootAutoStart = if (o.has("bootAutoStart")) o.optBoolean("bootAutoStart", curM.bootAutoStart) else curM.bootAutoStart,
                allowLan = if (o.has("allowLan")) o.optBoolean("allowLan", curM.allowLan) else curM.allowLan,
                lanAllowedIps = if (o.has("lanAllowedIps")) o.optString("lanAllowedIps", curM.lanAllowedIps) else curM.lanAllowedIps,
                logLevel = if (o.has("logLevel")) o.optString("logLevel", curM.logLevel).trim().lowercase() else curM.logLevel,
                magicDnsLink = if (o.has("magicDnsLink")) o.optBoolean("magicDnsLink", curM.magicDnsLink) else curM.magicDnsLink,
                magicDnsSuffix = if (o.has("magicDnsSuffix")) o.optString("magicDnsSuffix", curM.magicDnsSuffix) else curM.magicDnsSuffix,
                magicDnsServer = if (o.has("magicDnsServer")) o.optString("magicDnsServer", curM.magicDnsServer) else curM.magicDnsServer,
            )
        }
        val newE = root.optJSONObject("easytier")?.let { o ->
            curE.copy(
                autoStart = if (o.has("autoStart")) o.optBoolean("autoStart", curE.autoStart) else curE.autoStart,
                passiveMode = if (o.has("passiveMode")) o.optBoolean("passiveMode", curE.passiveMode) else curE.passiveMode,
                configServer = if (o.has("configServer")) o.optString("configServer", curE.configServer) else curE.configServer,
                lowPower = if (o.has("lowPower")) o.optBoolean("lowPower", curE.lowPower) else curE.lowPower,
            )
        }
        return newM to newE
    }

    private fun extractSettingsProposal(text: String): AiSettingsProposal? {
        val regex = Regex("""```netbox-settings\\s*\\r?\\n([\\s\\S]*?)```""", RegexOption.IGNORE_CASE)
        val match = regex.findAll(text).lastOrNull() ?: return null
        val raw = match.groupValues[1].trim()
        if (raw.isBlank()) return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val lines = mutableListOf<String>()
        json.optJSONObject("mihomo")?.let { o ->
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                lines.add("Mihomo.$k = ${o.opt(k)}")
            }
        }
        json.optJSONObject("easytier")?.let { o ->
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                lines.add("EasyTier.$k = ${o.opt(k)}")
            }
        }
        if (lines.isEmpty()) return null
        return AiSettingsProposal(rawJson = raw, summaryLines = lines)
    }

''' + t[end:]

# --- system prompt / read_logs tool schema / runReadLogs ---
replace_once(
    """            val settingsJson = serializeSettingsSnapshot(
                runtimeContext.mihomoSettings,
                runtimeContext.easyTierSettings,
                runtimeContext.hotspotSettings,
                useRoot = runtimeContext.useRoot,
            )""",
    """            val settingsJson = serializeSettingsSnapshot(
                runtimeContext.mihomoSettings,
                runtimeContext.easyTierSettings,
            )""",
)
replace_once(
    """                if (runtimeContext.useRoot) {
                    appendLine("- **高级模式（Root 系统模块）**：Mihomo 与 EasyTier 使用原生独立 TUN 网卡与内核策略路由表（`table 2030`），支持同 Wi-Fi 自动防套娃、息屏休眠、TunHotspot 内核态热点共享及在线切换内核。")
                } else {
                    appendLine("- **标准模式（免 Root VpnService）**：")
                    appendLine("  - Mihomo 通过 Android `VpnService` + `hev-socks5-tunnel`（`mapdns`）接管流量，运行时 `tun.enable` 会被强制覆写为 `false`——**请勿建议开启 `tun.enable: true` 或修改内核路由表 / iptables**；")
                    appendLine("  - EasyTier 以 `--no-tun` + `--socks5` 运行，支持独立占用 VPN 或与 Mihomo 动态无缝切换，并自动同步虚拟网段与远端转发子网；")
                    appendLine("  - TunHotspot、同 Wi-Fi 自动防套娃、息屏休眠与在线更新内核仅高级模式可用——**请勿修改 `hotspot` 或 Root 专属覆写字段**。")
                }""",
    """                appendLine("- **跨平台运行模式（${platformBridge().backendLabel()}）**：")
                appendLine("  - Android: `VpnService` + `hev-socks5-tunnel`（`mapdns`）接管流量，运行时 `tun.enable` 强制为 `false`——请勿建议开启 `tun.enable: true` 或修改内核路由表 / iptables；")
                appendLine("  - EasyTier 以 `--no-tun` + `--socks5` 运行，支持独立占用 VPN 或与 Mihomo 动态无缝切换；")
                appendLine("  - iOS: 通过外部控制器 HTTP API 管理远端 Mihomo，不支持本地内核 TUN 与热点共享。")""",
)
t = t.replace("（`target` 允许 `mihomo` / `easytier` / `service`，高级模式另有 `hotspot`；敏感信息已自动脱敏）",
              "（`target` 允许 `mihomo` / `easytier` / `service`；敏感信息已自动脱敏）")
t = t.replace("无 Root/Shell/文件系统访问能力", "无 Shell/文件系统访问能力")
t = t.replace('prop("string", "日志来源：mihomo / easytier / service / hotspot") {\n                                put("enum", JSONArray(listOf("mihomo", "easytier", "service", "hotspot")))',
              'prop("string", "日志来源：mihomo / easytier / service") {\n                                put("enum", JSONArray(listOf("mihomo", "easytier", "service")))')

# inline read_logs handler
start = t.index('        if (tc.name == "read_logs") {')
end = t.index('        val requestedFile = args.optString("file", "").trim()', start)
t = t[:start] + """        if (tc.name == "read_logs") {
            val target = args.optString("target", "").trim().lowercase()
            if (target !in setOf("mihomo", "easytier", "service")) {
                return "ERROR: 无效日志类型 `$target`（仅支持 mihomo / easytier / service）"
            }
            val maxLines = args.optInt("lines", 80).coerceIn(1, 200)
            val query = args.optString("query", "").trim()
            val fetchCount = if (query.isNotEmpty()) 400 else maxLines
            val raw = runCatching { CommonStore.getLogs(target, fetchCount) }
                .getOrElse { e -> return "ERROR: 读取日志失败（${e.message}）" }
            val allLines = raw.lines()
            val filtered = if (query.isNotEmpty()) {
                allLines.filter { it.contains(query, ignoreCase = true) }
            } else {
                allLines
            }
            if (query.isNotEmpty() && filtered.isEmpty()) {
                return "日志 `$target` 最近 $fetchCount 行中未匹配到包含 \"$query\" 的记录。"
            }
            val tail = filtered.takeLast(maxLines).map { redactLine(it, isToml = false) }
            val body = tail.joinToString("\n").take(12000)
            val filterHint = if (query.isNotEmpty()) "，关键词 \"$query\" 命中 ${filtered.size} 行" else ""
            return "日志 `$target`（返回末尾 ${tail.size} 行$filterHint，已自动脱敏）：\n$body"
        }
""" + t[end:]

P.write_text(t, encoding="utf-8")
print("patched", P)
