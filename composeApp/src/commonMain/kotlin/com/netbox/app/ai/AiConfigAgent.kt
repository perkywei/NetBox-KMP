package com.netbox.app.ai

import com.netbox.app.backend.CommonStore
import com.netbox.app.backend.NetworkPrefs
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.MihomoSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.netbox.app.common.createPlatformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import com.netbox.app.common.TimeFormat
import com.netbox.app.common.platformBridge
import com.netbox.app.common.json.JSONArray
import com.netbox.app.common.json.JSONObject
import com.netbox.app.common.AppFile

enum class AiProtocol(val value: String, val label: String) {
    OPENAI("openai", "OpenAI 兼容"),
    ANTHROPIC("anthropic", "Anthropic");

    companion object {
        fun fromValue(raw: String?): AiProtocol =
            entries.firstOrNull { it.value.equals(raw?.trim(), ignoreCase = true) } ?: OPENAI
    }
}

data class AiProviderPreset(
    val name: String,
    val baseUrl: String,
    val defaultModel: String,
    val protocol: AiProtocol = AiProtocol.OPENAI,
)

data class AiApiConfig(
    val protocol: AiProtocol = AiProtocol.OPENAI,
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val useProxy: Boolean = false,
    val memoryEnabled: Boolean = true,
)

data class AiConfigProposal(
    val code: String,
    val lang: String, // "yaml" | "toml"
    val targetName: String,
    val preview: String? = null,
    val warnings: List<String> = emptyList(),
)

data class AiSettingsProposal(
    val rawJson: String,
    val summaryLines: List<String>,
)

data class AiRuntimeContext(
    val appVersion: String,
    val mihomoVersion: String,
    val easyTierVersion: String,
    val mihomoSettings: MihomoSettings,
    val easyTierSettings: EasyTierSettings,
)

data class AiChatReply(
    val reply: String,
    val configProposal: AiConfigProposal?,
    val settingsProposal: AiSettingsProposal?,
    val memoryUpdated: Boolean,
)

data class AiChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val proposal: AiConfigProposal? = null,
    val appliedState: String? = null,
    val previousConfigBackup: String? = null,
    val isError: Boolean = false,
    val memoryUpdated: Boolean = false,
    val settingsProposal: AiSettingsProposal? = null,
    val settingsAppliedState: String? = null,
    val previousSettingsJson: String? = null,
)

data class AiChatSession(
    val id: String,
    val title: String,
    val updatedAtMs: Long,
    val messages: List<AiChatMessage>,
)

object AiConfigAgent {
    private const val ANTHROPIC_VERSION = "2023-06-01"
    private const val MAX_TOOL_ROUNDS = 8
    private const val MAX_TOOL_CALLS_PER_ROUND = 6
    private const val MAX_LINES_PER_READ = 250
    private const val MAX_TOOL_OUTPUT_CHARS = 16_000
    private const val MAX_PATCH_OPERATIONS = 15
    private const val MAX_REPLACE_LINES_SPAN = 80
    private const val MAX_REMOVE_RULES_MATCH = 20

    private data class YamlSection(
        val key: String,
        val startLine: Int,
        val endLine: Int,
        val lines: List<String>,
    )

    private data class ToolCallRequest(
        val id: String,
        val name: String,
        val argumentsJson: String,
    )

    private data class ToolStepResult(
        val text: String,
        val reasoning: String,
        val toolCalls: List<ToolCallRequest>,
    )

    val PROVIDER_PRESETS = listOf(
        AiProviderPreset("自定义", "", "", AiProtocol.OPENAI),
        AiProviderPreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", AiProtocol.OPENAI),
        AiProviderPreset("Anthropic", "https://api.anthropic.com/v1", "claude-sonnet-4-5", AiProtocol.ANTHROPIC),
        AiProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", AiProtocol.OPENAI),
        AiProviderPreset("硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3", AiProtocol.OPENAI),
        AiProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "deepseek/deepseek-chat", AiProtocol.OPENAI),
        AiProviderPreset("阿里云百炼", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", AiProtocol.OPENAI),
        AiProviderPreset("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash", AiProtocol.OPENAI),
        AiProviderPreset("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5:7b", AiProtocol.OPENAI),
    )

    private val baseClient = createPlatformHttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 120_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 120_000
        }
    }

    private data class AiHttpRequest(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val body: String = "",
    )

    private fun normalizeBaseUrl(rawBase: String, protocol: AiProtocol): String {
        var clean = rawBase.trim().trimEnd('/')
            .removeSuffix("/chat/completions")
            .removeSuffix("/messages")
            .removeSuffix("/models")
        if (protocol == AiProtocol.ANTHROPIC && !clean.endsWith("/v1")) {
            clean = "$clean/v1"
        }
        return clean
    }

    private fun resolveModelsUrl(rawBase: String, protocol: AiProtocol): String =
        "${normalizeBaseUrl(rawBase, protocol)}/models"

    suspend fun fetchModels(apiConfig: AiApiConfig): Result<List<String>> = withContext(Dispatchers.Default) {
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
    }

    suspend fun testConnection(apiConfig: AiApiConfig): Result<Long> = withContext(Dispatchers.Default) {
        runCatching {
            val start = platformBridge().currentTimeMillis()
            fetchModels(apiConfig).getOrThrow()
            platformBridge().currentTimeMillis() - start
        }
    }

    fun loadConfig(): AiApiConfig = AiApiConfig(
        protocol = AiProtocol.fromValue(NetworkPrefs.getString("ai_protocol", "openai")),
        baseUrl = NetworkPrefs.getString("ai_base_url"),
        apiKey = NetworkPrefs.getString("ai_api_key"),
        model = NetworkPrefs.getString("ai_model"),
        useProxy = NetworkPrefs.getBoolean("ai_use_proxy"),
        memoryEnabled = NetworkPrefs.getBoolean("ai_memory_enabled", true),
    )

    fun saveConfig(cfg: AiApiConfig) {
        NetworkPrefs.putString("ai_protocol", cfg.protocol.value)
        NetworkPrefs.putString("ai_base_url", cfg.baseUrl.trim())
        NetworkPrefs.putString("ai_api_key", cfg.apiKey.trim())
        NetworkPrefs.putString("ai_model", cfg.model.trim())
        NetworkPrefs.putBoolean("ai_use_proxy", cfg.useProxy)
        NetworkPrefs.putBoolean("ai_memory_enabled", cfg.memoryEnabled)
    }

    private fun memoryFile(): AppFile = AppFile(platformBridge().filesDir(), "ai_memory.md")

    fun loadMemory(): String = runCatching {
        val f = memoryFile()
        if (f.exists()) f.readText() else ""
    }.getOrDefault("")

    fun saveMemory(content: String) {
        runCatching {
            memoryFile().writeText(content.trimEnd())
        }
    }

    private fun customKnowledgeFile(): AppFile = AppFile(platformBridge().filesDir(), "ai_knowledge.md")

    fun hasCustomKnowledge(): Boolean =
        runCatching { customKnowledgeFile().let { it.exists() && it.readText().isNotBlank() } }.getOrDefault(false)

    fun saveCustomKnowledge(content: String) {
        runCatching { customKnowledgeFile().writeText(content.trimEnd()) }
    }

    fun resetKnowledgeBase() {
        runCatching {
            val f = customKnowledgeFile()
            if (f.exists()) f.delete()
        }
    }

    fun loadKnowledgeBase(): String {
        val custom = runCatching {
            val f = customKnowledgeFile()
            if (f.exists()) f.readText().trim() else ""
        }.getOrDefault("")
        if (custom.isNotBlank()) return custom
        return "你是 NetBox 配置助手，精通 Mihomo YAML 与 EasyTier TOML。输出完整修改配置请使用 ```yaml:文件名 或 ```toml:文件名 代码块。"
    }

    private fun buildChatRequest(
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

    private fun extractContentField(obj: JSONObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return ""
        val raw = obj.opt(key) ?: return ""
        return when (raw) {
            is String -> raw
            is JSONArray -> buildString {
                for (i in 0 until raw.length()) {
                    when (val item = raw.opt(i)) {
                        is String -> append(item)
                        is JSONObject -> {
                            val type = item.optString("type")
                            if (type.isBlank() || type == "text" || type == "output_text") {
                                append(item.optString("text", item.optString("content", "")))
                            }
                        }
                    }
                }
            }
            else -> ""
        }
    }

    private fun extractReplyText(apiConfig: AiApiConfig, rawBody: String): String {
        val json = JSONObject(rawBody)
        return if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
            val contentArr = json.optJSONArray("content") ?: error("接口响应缺少 content")
            val textParts = (0 until contentArr.length())
                .mapNotNull { i ->
                    val block = contentArr.optJSONObject(i)
                    if (block?.optString("type") == "text") block.optString("text") else null
                }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (textParts.isNotBlank()) return textParts
            (0 until contentArr.length())
                .mapNotNull { i ->
                    val block = contentArr.optJSONObject(i)
                    if (block?.optString("type") == "thinking") block.optString("thinking") else null
                }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
        } else {
            val choices = json.optJSONArray("choices") ?: error("接口响应缺少 choices")
            val first = choices.optJSONObject(0) ?: return ""
            val message = first.optJSONObject("message")
            val delta = first.optJSONObject("delta")
            extractContentField(message, "content")
                .ifBlank { extractContentField(first, "text") }
                .ifBlank { extractContentField(delta, "content") }
                .ifBlank { extractContentField(message, "reasoning_content") }
                .ifBlank { extractContentField(message, "reasoning") }
        }
    }

    suspend fun updateKnowledgeBaseWithAi(
        apiConfig: AiApiConfig,
        capabilitiesSnapshot: String,
    ): Result<Int> = withContext(Dispatchers.Default) {
        val result = runCatching {
            val base = apiConfig.baseUrl.trim()
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                error("API Base URL 必须以 http:// 或 https:// 开头")
            }
            if (apiConfig.apiKey.isBlank()) error("请先填入 API Key")
            if (apiConfig.model.isBlank()) error("请先填入模型名称")
            val currentKb = loadKnowledgeBase()
            val systemText = "你是 NetBox 动态知识库维护助手。你的任务是根据设备实测内核版本与 --help 参数列表，更新精简、准确的 Markdown 系统提示词资料库。务必完整保留原有的回答原则、yaml:文件名/toml:文件名/memory/netbox-settings 代码块协议说明及敏感信息禁存规则，同时更新内核版本适配提示与最新支持的参数说明。只输出更新后的资料库 Markdown 正文，不要包裹外层代码块，不要附加额外闲聊。"
            val userText = buildString {
                appendLine("请根据以下当前设备实测版本与参数信息，生成适配当前内核版本的最新 NetBox AI 资料库：")
                appendLine()
                appendLine("### 设备实测内核与参数")
                appendLine(capabilitiesSnapshot.ifBlank { "(未采集到内核输出)" })
                appendLine()
                appendLine("### 现有资料库（请保留协议规则并按实测版本修正/补充）")
                appendLine(currentKb)
            }
            val req = buildChatRequest(apiConfig, systemText, listOf("user" to userText))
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
            }
        }
        result.fold(
            onSuccess = { Result.success(it) },
            onFailure = { e ->
                val detail = if (e is IllegalStateException && !e.message.isNullOrBlank()) {
                    e.message.orEmpty()
                } else {
                    "${e::class.simpleName}: ${e.message ?: "网络连接中断或超时"}"
                }
                logAiError("[kb-update] $detail")
                Result.failure(RuntimeException(detail, e))
            },
        )
    }

    private fun sessionsFile(): AppFile = AppFile(platformBridge().filesDir(), "ai_sessions.json")

    fun loadSessions(): List<AiChatSession> = runCatching {
        val f = sessionsFile()
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        List(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: return@List null
            val msgArr = o.optJSONArray("messages") ?: JSONArray()
            val msgs = List(msgArr.length()) { j ->
                val m = msgArr.optJSONObject(j) ?: return@List null
                val propObj = m.optJSONObject("proposal")
                val prop = if (propObj != null) {
                    val warnArr = propObj.optJSONArray("warnings") ?: JSONArray()
                    val warns = List(warnArr.length()) { k -> warnArr.optString(k) }.filter { it.isNotBlank() }
                    AiConfigProposal(
                        code = propObj.optString("code", ""),
                        lang = propObj.optString("lang", "yaml"),
                        targetName = propObj.optString("targetName", ""),
                        preview = propObj.optString("preview", "").takeIf { it.isNotBlank() },
                        warnings = warns,
                    ).takeIf { it.code.isNotBlank() && it.targetName.isNotBlank() }
                } else null
                val spObj = m.optJSONObject("settingsProposal")
                val sp = if (spObj != null) {
                    val sumArr = spObj.optJSONArray("summaryLines") ?: JSONArray()
                    val sums = List(sumArr.length()) { k -> sumArr.optString(k) }.filter { it.isNotBlank() }
                    AiSettingsProposal(
                        rawJson = spObj.optString("rawJson", ""),
                        summaryLines = sums,
                    ).takeIf { it.rawJson.isNotBlank() }
                } else null
                AiChatMessage(
                    id = m.optLong("id", (j + 1).toLong()),
                    isUser = m.optBoolean("isUser", false),
                    text = m.optString("text", ""),
                    proposal = prop,
                    appliedState = m.optString("appliedState", "").takeIf { it.isNotBlank() },
                    previousConfigBackup = m.optString("previousConfigBackup", "").takeIf { it.isNotBlank() },
                    isError = m.optBoolean("isError", false),
                    memoryUpdated = m.optBoolean("memoryUpdated", false),
                    settingsProposal = sp,
                    settingsAppliedState = m.optString("settingsAppliedState", "").takeIf { it.isNotBlank() },
                    previousSettingsJson = m.optString("previousSettingsJson", "").takeIf { it.isNotBlank() },
                )
            }.filterNotNull()
            AiChatSession(
                id = o.optString("id", "s_$i"),
                title = o.optString("title", "未命名会话").ifBlank { "未命名会话" },
                updatedAtMs = o.optLong("updatedAtMs", 0L),
                messages = msgs,
            )
        }.filterNotNull().sortedByDescending { it.updatedAtMs }
    }.getOrDefault(emptyList())

    fun saveSessions(sessions: List<AiChatSession>) {
        runCatching {
            val capped = sessions.filter { it.messages.isNotEmpty() }
                .sortedByDescending { it.updatedAtMs }
                .take(30)
            val arr = JSONArray()
            capped.forEach { s ->
                val msgArr = JSONArray()
                s.messages.forEach { m ->
                    val mo = JSONObject()
                        .put("id", m.id)
                        .put("isUser", m.isUser)
                        .put("text", m.text)
                        .put("isError", m.isError)
                        .put("memoryUpdated", m.memoryUpdated)
                    if (!m.appliedState.isNullOrBlank()) mo.put("appliedState", m.appliedState)
                    if (!m.previousConfigBackup.isNullOrBlank()) mo.put("previousConfigBackup", m.previousConfigBackup)
                    if (!m.settingsAppliedState.isNullOrBlank()) mo.put("settingsAppliedState", m.settingsAppliedState)
                    if (!m.previousSettingsJson.isNullOrBlank()) mo.put("previousSettingsJson", m.previousSettingsJson)
                    m.settingsProposal?.let { sp ->
                        mo.put(
                            "settingsProposal",
                            JSONObject()
                                .put("rawJson", sp.rawJson)
                                .put("summaryLines", JSONArray(sp.summaryLines)),
                        )
                    }
                    m.proposal?.let { p ->
                        val po = JSONObject()
                            .put("code", p.code)
                            .put("lang", p.lang)
                            .put("targetName", p.targetName)
                        if (!p.preview.isNullOrBlank()) po.put("preview", p.preview)
                        if (p.warnings.isNotEmpty()) po.put("warnings", JSONArray(p.warnings))
                        mo.put("proposal", po)
                    }
                    msgArr.put(mo)
                }
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("updatedAtMs", s.updatedAtMs)
                        .put("messages", msgArr),
                )
            }
            sessionsFile().writeText(arr.toString())
        }
    }

    fun clearAllSessions() {
        runCatching {
            val f = sessionsFile()
            if (f.exists()) f.delete()
        }
    }

    private suspend fun logAiError(message: String) {
        runCatching {
            if (!NetworkPrefs.shouldLog("error")) return@runCatching
            val sanitized = message.replace('\n', ' ').replace('\r', ' ').take(320)
            CommonStore.appendLog("service", "[ai/Error]: $sanitized")
        }
    }


    private fun sanitizeHistory(history: List<AiChatMessage>): List<AiChatMessage> {
        val valid = history.filter { !it.isError && it.text.isNotBlank() }
        val alternating = mutableListOf<AiChatMessage>()
        valid.forEach { msg ->
            if (alternating.isEmpty()) {
                if (msg.isUser) alternating.add(msg)
            } else if (alternating.last().isUser != msg.isUser) {
                alternating.add(msg)
            } else {
                alternating[alternating.lastIndex] = msg
            }
        }
        // Current turn is always a user message, so history must end on an assistant message.
        while (alternating.isNotEmpty() && alternating.last().isUser) {
            alternating.removeAt(alternating.lastIndex)
        }
        return alternating.takeLast(8)
    }

    suspend fun sendChat(
        apiConfig: AiApiConfig,
        runtimeContext: AiRuntimeContext,
        activeMihomoName: String?,
        activeMihomoContent: String,
        easyTierConfigs: Map<String, String>,
        history: List<AiChatMessage>,
        userPrompt: String,
    ): Result<AiChatReply> = sendChatStream(
        apiConfig = apiConfig,
        runtimeContext = runtimeContext,
        activeMihomoName = activeMihomoName,
        activeMihomoContent = activeMihomoContent,
        easyTierConfigs = easyTierConfigs,
        history = history,
        userPrompt = userPrompt,
        onDelta = {},
    )

    suspend fun sendChatStream(
        apiConfig: AiApiConfig,
        runtimeContext: AiRuntimeContext,
        activeMihomoName: String?,
        activeMihomoContent: String,
        easyTierConfigs: Map<String, String>,
        history: List<AiChatMessage>,
        userPrompt: String,
        onDelta: suspend (accumulatedText: String) -> Unit,
        onToolStatus: suspend (status: String?) -> Unit = {},
    ): Result<AiChatReply> = withContext(Dispatchers.Default) {
        
        try {
            val base = apiConfig.baseUrl.trim().trimEnd('/')
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                error("API Base URL 必须以 http:// 或 https:// 开头")
            }
            if (apiConfig.apiKey.isBlank()) error("请先在左上角「设置」中填入 API Key")
            if (apiConfig.model.isBlank()) error("请先在左上角「设置」中填入模型名称")

            val knowledge = loadKnowledgeBase()
            val memoryContent = if (apiConfig.memoryEnabled) loadMemory().trim().take(4000) else ""
            val settingsJson = serializeSettingsSnapshot(
                runtimeContext.mihomoSettings,
                runtimeContext.easyTierSettings,
            )

            // Strict in-memory allowlisted sandbox: AI tools never touch disk or system files.
            val originalFiles = linkedMapOf<String, String>()
            val safeMihomoKey = activeMihomoName?.trim()?.takeIf {
                it.isNotBlank() && !it.contains('/') && !it.contains('\\') && !it.contains("..") && it.none { c -> c.code < 0x20 }
            }
            if (safeMihomoKey != null && activeMihomoContent.isNotEmpty()) {
                originalFiles[safeMihomoKey] = activeMihomoContent
            }
            easyTierConfigs.forEach { (rawName, content) ->
                val cleanName = rawName.trim().removeSuffix(".toml").removeSuffix(".disabled")
                if (cleanName.isNotBlank() && !cleanName.contains('/') && !cleanName.contains('\\') && !cleanName.contains("..") && cleanName.none { c -> c.code < 0x20 }) {
                    originalFiles["$cleanName.toml"] = content
                }
            }
            val workingFiles = linkedMapOf<String, String>().apply { putAll(originalFiles) }
            val allowlist = workingFiles.keys.toSet()
            val proposalsByFile = linkedMapOf<String, AiConfigProposal>()
            var lastPatchedFile: String? = null

            val baseSystemContext = buildString {
                appendLine(knowledge)
                appendLine()
                appendLine("## 当前运行模式")
                appendLine("- **跨平台运行模式（${platformBridge().backendLabel()}）**：")
                appendLine("  - Android: `VpnService` + `hev-socks5-tunnel`（`mapdns`）接管流量，运行时 `tun.enable` 强制为 `false`——请勿建议开启 `tun.enable: true` 或修改内核路由表 / iptables；")
                appendLine("  - EasyTier 以 `--no-tun` + `--socks5` 运行，支持独立占用 VPN 或与 Mihomo 动态无缝切换；")
                appendLine("  - iOS: 通过外部控制器 HTTP API 管理远端 Mihomo，不支持本地内核 TUN 与热点共享。")
                appendLine()
                appendLine("## 当前设备内核版本")
                appendLine("- NetBox: ${runtimeContext.appVersion.ifBlank { "unknown" }}")
                appendLine("- Mihomo: ${runtimeContext.mihomoVersion.ifBlank { "未安装或未知" }}")
                appendLine("- EasyTier: ${runtimeContext.easyTierVersion.ifBlank { "未安装或未知" }}")
                appendLine()
                appendLine("## 当前 NetBox 覆写设置")
                appendLine("```json")
                appendLine(settingsJson)
                appendLine("```")
                if (apiConfig.memoryEnabled) {
                    appendLine()
                    appendLine("## 用户长期记忆（memory.md）")
                    if (memoryContent.isNotBlank()) {
                        appendLine(memoryContent)
                    } else {
                        appendLine("（当前记忆为空）")
                    }
                }
                appendLine()
                appendLine("## 当前设备配置文件索引（无大小限制，请按需调用工具读取）")
                if (safeMihomoKey != null && originalFiles.containsKey(safeMihomoKey)) {
                    val raw = originalFiles.getValue(safeMihomoKey)
                    val totalLines = raw.lines().size
                    appendLine("- **Mihomo 激活配置**: `$safeMihomoKey`（共 $totalLines 行，${raw.length} 字符）")
                    val sections = parseYamlSections(raw)
                    if (sections.isNotEmpty()) {
                        appendLine("  顶层区块索引：")
                        sections.forEach { sec ->
                            appendLine("  - `${sec.key}`: L${sec.startLine}-L${sec.endLine}（${sec.lines.size} 行）")
                        }
                    }
                } else {
                    appendLine("- **Mihomo 激活配置**: 暂无")
                }
                val etEntries = originalFiles.entries.filter { it.key.endsWith(".toml") }
                if (etEntries.isNotEmpty()) {
                    appendLine("- **EasyTier 本地网络配置**：")
                    etEntries.forEach { (fname, raw) ->
                        appendLine("  - `$fname`（共 ${raw.lines().size} 行，${raw.length} 字符）")
                    }
                } else {
                    appendLine("- **EasyTier 本地网络配置**: 暂无")
                }
                appendLine()
                appendLine("## 本地配置工具与安全规范（最高优先级）")
                appendLine("- 排查启动失败、代理/DNS 异常或 EasyTier 组网问题时，可调用只读工具 `read_logs(target, lines, query)` 查看最新日志（`target` 允许 `mihomo` / `easytier` / `service`；敏感信息已自动脱敏）。")
                appendLine("- 配置文件不再全量注入提示词。遇到大文件（如数千行 `rules` / `proxies`），**不要尝试一次性通读全文**，请优先使用 `list_yaml_sections`、`search_config`、`read_yaml_section(offset/limit)`、`read_config_lines` 按需查阅。")
                appendLine("- 修改**已存在**的配置时，请优先调用 `patch_config` 提交精确补丁（`replace_section` / `replace_lines` / `prepend_rules` / `append_rules` / `remove_rules`），不要在回复中重复输出数千行原文；仅在新建配置文件或工具不可用时才输出完整 `yaml:文件名` / `toml:文件名` 代码块。")
                appendLine("- 所有工具均运行在**纯内存沙箱**中，无 Shell/文件系统访问能力，敏感字段在返回时已自动脱敏为 `[REDACTED]`；切勿将 `[REDACTED]` 写回 `patch_config`。")
                appendLine("- `patch_config` 不会直接写入磁盘，只会生成变更建议供用户确认应用；禁止整段替换 `proxies` 或批量删除大量规则/配置行。")
                appendLine("- **手机端精简输出**：用户主要在手机小屏阅读，默认回复控制在 150~250 字以内（3~5 条短要点），先说结论再给下一步；勿一次性长篇大论或穷举所有细节，有需要用户会追问。调用 `patch_config` 后仅用 2~3 句话总结改动即可。")
            }

            val cleanHistory = sanitizeHistory(history)
            val rawMessages = JSONArray()
            cleanHistory.forEach { msg ->
                rawMessages.put(
                    JSONObject()
                        .put("role", if (msg.isUser) "user" else "assistant")
                        .put("content", msg.text),
                )
            }
            rawMessages.put(JSONObject().put("role", "user").put("content", userPrompt))

            val toolsSchema = buildToolSchemas(apiConfig.protocol)
            var useTools = true
            var systemContext = baseSystemContext
            val accumulatedText = StringBuilder()
            val accumulatedReasoning = StringBuilder()

            suspend fun executeSingleStep(stepSystem: String, stepTools: JSONArray?): ToolStepResult {
                val req = buildChatRequestWithRaw(apiConfig, stepSystem, rawMessages, tools = stepTools, stream = true)
                return try {
                    baseClient.prepareRequest(req.url) {
                        method = HttpMethod.Post
                        req.headers.forEach { (k, v) -> header(k, v) }
                        setBody(req.body)
                    }.execute { resp ->
                        val contentType = resp.headers["Content-Type"].orEmpty()
                        if (resp.status.value !in 200..299) {
                            val rawBody = resp.bodyAsText()
                            val errDetail = runCatching {
                                JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                            }.getOrDefault("")
                            throw HttpApiException(resp.status.value, "HTTP ${resp.status.value}: ${errDetail.ifBlank { rawBody.take(180) }}")
                        }

                        val contentBuf = StringBuilder()
                        val reasoningBuf = StringBuilder()
                        val sampleBuf = StringBuilder()
                        val isJsonResponse = contentType.contains("application/json", ignoreCase = true)
                        val oaiToolMap = linkedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>()
                        val antToolMap = linkedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>()
                        val antToolStartInputs = linkedMapOf<Int, String>()
                        val parsedToolCalls = mutableListOf<ToolCallRequest>()

                        if (isJsonResponse) {
                            val rawBody = resp.bodyAsText()
                            sampleBuf.append(rawBody.take(240))
                            val (t, r, calls) = parseNonStreamResponse(apiConfig, rawBody)
                            if (t.isNotEmpty()) {
                                contentBuf.append(t)
                                val display = if (accumulatedText.isNotEmpty()) "$accumulatedText\n\n$contentBuf" else contentBuf.toString()
                                onDelta(display)
                            }
                            if (r.isNotEmpty()) reasoningBuf.append(r)
                            parsedToolCalls.addAll(calls)
                        } else {
                            val reader = resp.bodyAsChannel()
                            var firstNonBlankChecked = false
                            var lastEmitMs = 0L
                            var pendingEmit = false
                            run {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val line = reader.readUTF8Line() ?: break
                                    if (sampleBuf.length < 240) {
                                        sampleBuf.append(line).append('\n')
                                    }
                                    val trimmed = line.trim()
                                    if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) {
                                        continue
                                    }
                                    if (!firstNonBlankChecked) {
                                        firstNonBlankChecked = true
                                        if (trimmed.startsWith("{")) {
                                            val rest = buildString { while (true) append(reader.readUTF8Line() ?: break) }
                                            val fullJson = trimmed + "\n" + rest
                                            val (t, r, calls) = parseNonStreamResponse(apiConfig, fullJson)
                                            if (t.isNotEmpty()) {
                                                contentBuf.append(t)
                                                val display = if (accumulatedText.isNotEmpty()) "$accumulatedText\n\n$contentBuf" else contentBuf.toString()
                                                onDelta(display)
                                            }
                                            if (r.isNotEmpty()) reasoningBuf.append(r)
                                            parsedToolCalls.addAll(calls)
                                            break
                                        }
                                    }
                                    if (!trimmed.startsWith("data:")) continue
                                    val data = trimmed.removePrefix("data:").trim()
                                    if (data.isEmpty()) continue
                                    if (data == "[DONE]") break

                                    val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue
                                    if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
                                        val type = chunk.optString("type")
                                        if (type == "error") {
                                            val msg = chunk.optJSONObject("error")?.optString("message").orEmpty()
                                            error(msg.ifBlank { data.take(180) })
                                        }
                                        when (type) {
                                            "content_block_start" -> {
                                                val idx = chunk.optInt("index", antToolMap.size)
                                                val cb = chunk.optJSONObject("content_block")
                                                if (cb?.optString("type") == "tool_use") {
                                                    val id = cb.optString("id", "tool_$idx")
                                                    val name = cb.optString("name", "")
                                                    antToolMap[idx] = Triple(StringBuilder(id), StringBuilder(name), StringBuilder())
                                                    val initInput = cb.optJSONObject("input")
                                                    if (initInput != null && initInput.length() > 0) {
                                                        antToolStartInputs[idx] = initInput.toString()
                                                    }
                                                }
                                            }
                                            "content_block_delta" -> {
                                                val idx = chunk.optInt("index", -1)
                                                val delta = chunk.optJSONObject("delta")
                                                when (delta?.optString("type").orEmpty()) {
                                                    "text_delta" -> {
                                                        val piece = delta?.optString("text").orEmpty()
                                                        if (piece.isNotEmpty()) {
                                                            contentBuf.append(piece)
                                                            pendingEmit = true
                                                        }
                                                    }
                                                    "thinking_delta" -> {
                                                        val piece = delta?.optString("thinking").orEmpty()
                                                        if (piece.isNotEmpty()) reasoningBuf.append(piece)
                                                    }
                                                    "input_json_delta" -> {
                                                        val partial = delta?.optString("partial_json").orEmpty()
                                                        if (partial.isNotEmpty() && idx >= 0) {
                                                            antToolMap.getOrPut(idx) {
                                                                Triple(StringBuilder("tool_$idx"), StringBuilder(), StringBuilder())
                                                            }.third.append(partial)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        val errObj = chunk.optJSONObject("error")
                                        if (errObj != null) {
                                            val msg = errObj.optString("message").ifBlank { errObj.toString().take(180) }
                                            error(msg)
                                        }
                                        val first = chunk.optJSONArray("choices")?.optJSONObject(0)
                                        if (first != null) {
                                            val delta = first.optJSONObject("delta")
                                            val message = first.optJSONObject("message")
                                            val piece = extractContentField(delta, "content")
                                                .ifEmpty { extractContentField(message, "content") }
                                                .ifEmpty { extractContentField(first, "text") }
                                            if (piece.isNotEmpty()) {
                                                contentBuf.append(piece)
                                                pendingEmit = true
                                            } else {
                                                val rPiece = extractContentField(delta, "reasoning_content")
                                                    .ifEmpty { extractContentField(delta, "reasoning") }
                                                    .ifEmpty { extractContentField(message, "reasoning_content") }
                                                    .ifEmpty { extractContentField(message, "reasoning") }
                                                if (rPiece.isNotEmpty()) reasoningBuf.append(rPiece)
                                            }
                                            val tcArr = delta?.optJSONArray("tool_calls") ?: message?.optJSONArray("tool_calls")
                                            if (tcArr != null) {
                                                for (i in 0 until tcArr.length()) {
                                                    val tc = tcArr.optJSONObject(i) ?: continue
                                                    val idx = tc.optInt("index", i)
                                                    val slot = oaiToolMap.getOrPut(idx) {
                                                        Triple(StringBuilder(), StringBuilder(), StringBuilder())
                                                    }
                                                    val idPart = tc.optString("id", "")
                                                    if (idPart.isNotEmpty() && slot.first.isEmpty()) slot.first.append(idPart)
                                                    val fn = tc.optJSONObject("function")
                                                    if (fn != null) {
                                                        val namePart = fn.optString("name", "")
                                                        if (namePart.isNotEmpty()) slot.second.append(namePart)
                                                        val argPart = fn.optString("arguments", "")
                                                        if (argPart.isNotEmpty()) slot.third.append(argPart)
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    if (pendingEmit) {
                                        val now = platformBridge().currentTimeMillis()
                                        if (now - lastEmitMs >= 40L) {
                                            lastEmitMs = now
                                            pendingEmit = false
                                            val display = if (accumulatedText.isNotEmpty()) "$accumulatedText\n\n$contentBuf" else contentBuf.toString()
                                            onDelta(display)
                                        }
                                    }
                                }
                            }
                            if (contentBuf.isNotEmpty() && pendingEmit) {
                                val display = if (accumulatedText.isNotEmpty()) "$accumulatedText\n\n$contentBuf" else contentBuf.toString()
                                onDelta(display)
                            }
                            if (oaiToolMap.isNotEmpty()) {
                                oaiToolMap.entries.sortedBy { it.key }.forEach { (idx, triple) ->
                                    val name = triple.second.toString().trim()
                                    if (name.isNotEmpty()) {
                                        parsedToolCalls.add(
                                            ToolCallRequest(
                                                id = triple.first.toString().ifBlank { "call_$idx" },
                                                name = name,
                                                argumentsJson = triple.third.toString().ifBlank { "{}" },
                                            ),
                                        )
                                    }
                                }
                            }
                            if (antToolMap.isNotEmpty()) {
                                antToolMap.entries.sortedBy { it.key }.forEach { (idx, triple) ->
                                    val name = triple.second.toString().trim()
                                    if (name.isNotEmpty()) {
                                        val args = triple.third.toString().ifBlank { antToolStartInputs[idx] ?: "{}" }
                                        parsedToolCalls.add(
                                            ToolCallRequest(
                                                id = triple.first.toString().ifBlank { "tool_$idx" },
                                                name = name,
                                                argumentsJson = args,
                                            ),
                                        )
                                    }
                                }
                            }
                        }

                        if (contentBuf.isEmpty() && reasoningBuf.isEmpty() && parsedToolCalls.isEmpty()) {
                            logAiError("[${apiConfig.protocol.value}/${apiConfig.model}] empty reply; contentType=$contentType; sample=${sampleBuf.toString().take(220)}")
                            error("AI 返回内容为空（模型未输出文本，请检查模型名称或查看运行日志）")
                        }
                        ToolStepResult(
                            text = contentBuf.toString(),
                            reasoning = reasoningBuf.toString(),
                            toolCalls = parsedToolCalls,
                        )
                    }
                } finally {
                    // Kotlin/Native 无 OkHttp Call 句柄；协程取消由当前协程上下文负责
                }
            }

            var round = 0
            while (round <= MAX_TOOL_ROUNDS) {
                currentCoroutineContext().ensureActive()
                val step = try {
                    executeSingleStep(systemContext, if (useTools) toolsSchema else null)
                } catch (e: HttpApiException) {
                    if (round == 0 && useTools && (e.code == 400 || e.code == 422)) {
                        logAiError("[${apiConfig.protocol.value}/${apiConfig.model}] tools rejected (HTTP ${e.code}), falling back without tools: ${e.message}")
                        useTools = false
                        systemContext = "$baseSystemContext\n\n（注意：当前上游接口不支持原生工具调用，已自动降级为纯文本对话模式。）"
                        executeSingleStep(systemContext, null)
                    } else {
                        throw e
                    }
                }

                if (step.text.isNotBlank()) {
                    if (accumulatedText.isNotEmpty()) accumulatedText.append("\n\n")
                    accumulatedText.append(step.text.trimEnd())
                }
                if (step.reasoning.isNotBlank()) {
                    if (accumulatedReasoning.isNotEmpty()) accumulatedReasoning.append("\n")
                    accumulatedReasoning.append(step.reasoning)
                }

                if (step.toolCalls.isEmpty() || !useTools || round == MAX_TOOL_ROUNDS) {
                    if (step.toolCalls.isNotEmpty() && round == MAX_TOOL_ROUNDS) {
                        logAiError("[${apiConfig.protocol.value}/${apiConfig.model}] reached MAX_TOOL_ROUNDS=$MAX_TOOL_ROUNDS")
                    }
                    onToolStatus(null)
                    break
                }

                val cappedCalls = step.toolCalls.take(MAX_TOOL_CALLS_PER_ROUND)
                if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
                    val assistantContent = JSONArray()
                    if (step.text.isNotBlank()) {
                        assistantContent.put(JSONObject().put("type", "text").put("text", step.text))
                    }
                    cappedCalls.forEach { tc ->
                        val inputObj = runCatching { JSONObject(tc.argumentsJson) }.getOrElse { JSONObject() }
                        assistantContent.put(
                            JSONObject()
                                .put("type", "tool_use")
                                .put("id", tc.id)
                                .put("name", tc.name)
                                .put("input", inputObj),
                        )
                    }
                    rawMessages.put(JSONObject().put("role", "assistant").put("content", assistantContent))

                    val toolResultsArr = JSONArray()
                    cappedCalls.forEach { tc ->
                        onToolStatus(formatToolStatusLabel(tc))
                        val toolOut = executeSandboxTool(
                            tc = tc,
                                                defaultMihomoFile = safeMihomoKey,
                            originalFiles = originalFiles,
                            workingFiles = workingFiles,
                            allowlist = allowlist,
                            proposalsByFile = proposalsByFile,
                            onPatchedFile = { lastPatchedFile = it },
                        ).take(MAX_TOOL_OUTPUT_CHARS)
                        toolResultsArr.put(
                            JSONObject()
                                .put("type", "tool_result")
                                .put("tool_use_id", tc.id)
                                .put("content", toolOut),
                        )
                    }
                    rawMessages.put(JSONObject().put("role", "user").put("content", toolResultsArr))
                } else {
                    val tcJsonArr = JSONArray()
                    cappedCalls.forEach { tc ->
                        tcJsonArr.put(
                            JSONObject()
                                .put("id", tc.id)
                                .put("type", "function")
                                .put(
                                    "function",
                                    JSONObject()
                                        .put("name", tc.name)
                                        .put("arguments", tc.argumentsJson.ifBlank { "{}" }),
                                ),
                        )
                    }
                    rawMessages.put(
                        JSONObject()
                            .put("role", "assistant")
                            .put("content", if (step.text.isBlank()) null else step.text)
                            .put("tool_calls", tcJsonArr),
                    )
                    cappedCalls.forEach { tc ->
                        onToolStatus(formatToolStatusLabel(tc))
                        val toolOut = executeSandboxTool(
                            tc = tc,
                                                defaultMihomoFile = safeMihomoKey,
                            originalFiles = originalFiles,
                            workingFiles = workingFiles,
                            allowlist = allowlist,
                            proposalsByFile = proposalsByFile,
                            onPatchedFile = { lastPatchedFile = it },
                        ).take(MAX_TOOL_OUTPUT_CHARS)
                        rawMessages.put(
                            JSONObject()
                                .put("role", "tool")
                                .put("tool_call_id", tc.id)
                                .put("content", toolOut),
                        )
                    }
                }
                onToolStatus("正在整理结果…")
                round++
            }

            val finalRaw = accumulatedText.toString().ifBlank { accumulatedReasoning.toString() }.trim()
            if (finalRaw.isBlank()) {
                if (lastPatchedFile != null) {
                    val fallbackReply = "已生成配置补丁建议，请查看下方卡片并确认后点击应用。"
                    return@withContext Result.success(
                        AiChatReply(
                            reply = fallbackReply,
                            configProposal = proposalsByFile[lastPatchedFile],
                            settingsProposal = null,
                            memoryUpdated = false,
                        ),
                    )
                }
                error("AI 返回内容为空（模型未输出文本，请检查模型名称或查看运行日志）")
            }

            val memoryBlockRegex = Regex("""```memory\s*\r?\n([\s\S]*?)```""", RegexOption.IGNORE_CASE)
            val memoryMatch = if (apiConfig.memoryEnabled) memoryBlockRegex.findAll(finalRaw).lastOrNull() else null
            val memoryUpdated = if (memoryMatch != null) {
                saveMemory( memoryMatch.groupValues[1].trim())
                true
            } else {
                false
            }
            val visibleReply = if (memoryMatch != null) {
                finalRaw.replace(memoryBlockRegex, "").trim().ifBlank { "已更新你的长期记忆（memory.md）。" }
            } else {
                finalRaw
            }
            val fallbackMihomo = safeMihomoKey ?: "ai_generated.yaml"
            val fallbackEt = easyTierConfigs.keys.firstOrNull() ?: "home"
            val patchedProposal = lastPatchedFile?.let { proposalsByFile[it] }
            val resolvedProposal = patchedProposal ?: extractProposal(
                text = visibleReply,
                fallbackMihomo = fallbackMihomo,
                fallbackEt = fallbackEt,
                originalFiles = originalFiles,
            )
            Result.success(
                AiChatReply(
                    reply = visibleReply,
                    configProposal = resolvedProposal,
                    settingsProposal = extractSettingsProposal(visibleReply),
                    memoryUpdated = memoryUpdated,
                ),
            )
        } catch (e: CancellationException) {
            onToolStatus(null)
            throw e
        } catch (e: Throwable) {
            onToolStatus(null)
            val detail = if ((e is IllegalStateException || e is HttpApiException) && !e.message.isNullOrBlank()) {
                e.message.orEmpty()
            } else {
                "${e::class.simpleName}: ${e.message ?: "网络连接中断或超时"}"
            }
            logAiError("[${apiConfig.protocol.value}/${apiConfig.model}] $detail")
            Result.failure(RuntimeException(detail, e))
        }
    }

    private class HttpApiException(val code: Int, message: String) : IllegalStateException(message)

    private fun parseNonStreamResponse(apiConfig: AiApiConfig, rawBody: String): Triple<String, String, List<ToolCallRequest>> {
        val json = JSONObject(rawBody)
        val calls = mutableListOf<ToolCallRequest>()
        if (apiConfig.protocol == AiProtocol.ANTHROPIC) {
            val contentArr = json.optJSONArray("content") ?: return Triple("", "", emptyList())
            val textParts = mutableListOf<String>()
            val thinkParts = mutableListOf<String>()
            for (i in 0 until contentArr.length()) {
                val block = contentArr.optJSONObject(i) ?: continue
                when (block.optString("type")) {
                    "text" -> block.optString("text").takeIf { it.isNotEmpty() }?.let { textParts.add(it) }
                    "thinking" -> block.optString("thinking").takeIf { it.isNotEmpty() }?.let { thinkParts.add(it) }
                    "tool_use" -> {
                        val id = block.optString("id", "tool_$i")
                        val name = block.optString("name", "")
                        val inputStr = block.optJSONObject("input")?.toString() ?: "{}"
                        if (name.isNotBlank()) calls.add(ToolCallRequest(id, name, inputStr))
                    }
                }
            }
            return Triple(textParts.joinToString("\n"), thinkParts.joinToString("\n"), calls)
        } else {
            val choices = json.optJSONArray("choices") ?: return Triple("", "", emptyList())
            val first = choices.optJSONObject(0) ?: return Triple("", "", emptyList())
            val message = first.optJSONObject("message")
            val delta = first.optJSONObject("delta")
            val text = extractContentField(message, "content")
                .ifBlank { extractContentField(first, "text") }
                .ifBlank { extractContentField(delta, "content") }
            val reasoning = extractContentField(message, "reasoning_content")
                .ifBlank { extractContentField(message, "reasoning") }
            val tcArr = message?.optJSONArray("tool_calls")
            if (tcArr != null) {
                for (i in 0 until tcArr.length()) {
                    val tc = tcArr.optJSONObject(i) ?: continue
                    val fn = tc.optJSONObject("function") ?: continue
                    val name = fn.optString("name", "")
                    if (name.isNotBlank()) {
                        calls.add(
                            ToolCallRequest(
                                id = tc.optString("id", "call_$i"),
                                name = name,
                                argumentsJson = fn.optString("arguments", "{}").ifBlank { "{}" },
                            ),
                        )
                    }
                }
            }
            return Triple(text, reasoning, calls)
        }
    }

    private fun buildToolSchemas(protocol: AiProtocol): JSONArray {
        fun prop(type: String, desc: String, extra: (JSONObject.() -> Unit)? = null): JSONObject =
            JSONObject().put("type", type).put("description", desc).apply { extra?.invoke(this) }

        fun makeTool(name: String, desc: String, props: JSONObject, required: List<String> = emptyList()): JSONObject {
            val schema = JSONObject()
                .put("type", "object")
                .put("properties", props)
            if (required.isNotEmpty()) schema.put("required", JSONArray(required))
            return if (protocol == AiProtocol.ANTHROPIC) {
                JSONObject()
                    .put("name", name)
                    .put("description", desc)
                    .put("input_schema", schema)
            } else {
                JSONObject()
                    .put("type", "function")
                    .put(
                        "function",
                        JSONObject()
                            .put("name", name)
                            .put("description", desc)
                            .put("parameters", schema),
                    )
            }
        }

        val patchOpSchema = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put(
                        "op",
                        prop("string", "操作类型：replace_section | replace_lines | prepend_rules | append_rules | remove_rules") {
                            put("enum", JSONArray(listOf("replace_section", "replace_lines", "prepend_rules", "append_rules", "remove_rules")))
                        },
                    )
                    .put("section", prop("string", "replace_section 时的 YAML 顶层区块名（禁止 proxies）"))
                    .put("content", prop("string", "replace_section 或 replace_lines 的替换文本；禁止包含 [REDACTED]"))
                    .put("start_line", prop("integer", "replace_lines 的起始行号（1-based）"))
                    .put("end_line", prop("integer", "replace_lines 的结束行号（1-based，单次跨度<=80 行）"))
                    .put(
                        "rules",
                        prop("array", "prepend_rules / append_rules 的规则列表，每项为一条规则文本") {
                            put("items", JSONObject().put("type", "string"))
                        },
                    )
                    .put("match", prop("string", "remove_rules 要删除规则的匹配子串（长度>=3，单次最多命中 20 行）")),
            )
            .put("required", JSONArray(listOf("op")))

        return JSONArray()
            .put(
                makeTool(
                    name = "list_yaml_sections",
                    desc = "列出指定 Mihomo YAML 配置文件的顶层区块及起止行号与行数。",
                    props = JSONObject().put("file", prop("string", "白名单文件名；留空表示当前激活 Mihomo 配置")),
                ),
            )
            .put(
                makeTool(
                    name = "read_yaml_section",
                    desc = "分页读取 Mihomo YAML 的某个顶层区块（单次最多 250 行，敏感字段自动脱敏）。",
                    props = JSONObject()
                        .put("section", prop("string", "顶层区块名，如 dns、tun、proxy-groups、rules"))
                        .put("offset", prop("integer", "区块内起始偏移行数（从 0 开始，默认 0）"))
                        .put("limit", prop("integer", "最多读取行数（默认 200，上限 250）"))
                        .put("file", prop("string", "白名单文件名；留空表示当前激活 Mihomo 配置")),
                    required = listOf("section"),
                ),
            )
            .put(
                makeTool(
                    name = "read_config_lines",
                    desc = "按 1-based 行号区间读取 Mihomo YAML 或 EasyTier TOML 配置（单次最多 250 行，敏感字段自动脱敏）。",
                    props = JSONObject()
                        .put("file", prop("string", "白名单文件名；留空表示当前激活 Mihomo 配置"))
                        .put("start_line", prop("integer", "起始行号（从 1 开始）"))
                        .put("end_line", prop("integer", "结束行号（含，单次最多 250 行）")),
                ),
            )
            .put(
                makeTool(
                    name = "search_config",
                    desc = "在完整配置文件中检索关键字或正则（无文件大小限制，大小写不敏感，敏感字段自动脱敏）。",
                    props = JSONObject()
                        .put("query", prop("string", "检索关键字或正则表达式"))
                        .put("file", prop("string", "白名单文件名；留空表示当前激活 Mihomo 配置"))
                        .put("regex", prop("boolean", "是否按正则匹配（默认 false）"))
                        .put("context_lines", prop("integer", "上下文行数（0..3，默认 1）"))
                        .put("max_matches", prop("integer", "最多返回命中数（默认 50，上限 100）")),
                    required = listOf("query"),
                ),
            )
            .put(
                makeTool(
                    name = "patch_config",
                    desc = "在纯内存沙箱中对目标配置应用精确补丁并生成待用户确认的变更建议（不会直接写入磁盘）。禁止整段替换 proxies 或批量删除大量行。",
                    props = JSONObject()
                        .put("file", prop("string", "白名单文件名；留空表示当前激活 Mihomo 配置"))
                        .put(
                            "operations",
                            prop("array", "按顺序执行的补丁操作列表（单次最多 15 项）") {
                                put("items", patchOpSchema)
                            },
                        ),
                    required = listOf("operations"),
                ),
            )
            .put(
                makeTool(
                    name = "read_logs",
                    desc = "只读查看 NetBox 运行日志以排查启动失败、代理/DNS 异常或 EasyTier 组网问题（敏感信息自动脱敏）。",
                    props = JSONObject()
                        .put(
                            "target",
                            prop("string", "日志来源：mihomo / easytier / service") {
                                put("enum", JSONArray(listOf("mihomo", "easytier", "service")))
                            },
                        )
                        .put("lines", prop("integer", "返回末尾行数（默认 80，上限 200）"))
                        .put("query", prop("string", "可选关键词过滤（不区分大小写，如 error、warning、dns）")),
                    required = listOf("target"),
                ),
            )
    }

    private fun formatToolStatusLabel(tc: ToolCallRequest): String {
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrNull()
        return when (tc.name) {
            "read_logs" -> "正在读取 ${args?.optString("target").orEmpty().ifBlank { "service" }} 日志…"
            "list_yaml_sections" -> "正在读取配置结构…"
            "read_yaml_section" -> "正在读取 ${args?.optString("section").orEmpty().ifBlank { "配置" }} 区块…"
            "read_config_lines" -> {
                val s = args?.optInt("start_line", 1) ?: 1
                val e = args?.optInt("end_line", s + 199) ?: (s + 199)
                "正在读取第 $s-$e 行…"
            }
            "search_config" -> {
                val q = args?.optString("query").orEmpty().take(24)
                "正在搜索配置：$q"
            }
            "patch_config" -> "正在生成配置补丁…"
            else -> "正在执行 ${tc.name}…"
        }
    }

    private fun isAllowlistedFilename(name: String, allowlist: Set<String>): Boolean {
        if (name.isBlank()) return false
        if (name.contains('/') || name.contains('\\') || name.contains("..")) return false
        if (name.any { it.code < 0x20 }) return false
        return name in allowlist
    }

    private val REDACT_YAML_RE = Regex(
        """^(\s*(?:-\s*)?(?:password|uuid|secret|private-key|public-key|preshared-key|token|auth-str|obfs-password|psk)\s*:\s*)(.+?)(\s+#.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val REDACT_TOML_RE = Regex(
        """^(\s*(?:network_secret|password|secret|token|private_key|public_key|preshared_key)\s*=\s*)(.+?)(\s+#.*)?$""",
        RegexOption.IGNORE_CASE,
    )
    private val REDACT_INLINE_KV_RE = Regex(
        """((?:password|uuid|secret|private-key|public-key|preshared-key|token|auth-str|obfs-password|psk|network_secret)\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s,}\]]+)""",
        RegexOption.IGNORE_CASE,
    )

    private fun redactLine(line: String, isToml: Boolean): String {
        val m = (if (isToml) REDACT_TOML_RE else REDACT_YAML_RE).find(line)
        if (m != null) {
            val valPart = m.groupValues[2].trim()
            if (valPart.isNotEmpty() && valPart != "\"\"" && valPart != "''" && valPart != "null" && valPart != "~") {
                val comment = m.groupValues[3]
                return "${m.groupValues[1]}[REDACTED]$comment"
            }
        }
        return REDACT_INLINE_KV_RE.replace(line) { mr ->
            val raw = mr.value.removePrefix(mr.groupValues[1]).trim()
            if (raw.isEmpty() || raw == "\"\"" || raw == "''" || raw == "null" || raw == "~") mr.value
            else "${mr.groupValues[1]}[REDACTED]"
        }
    }

    private suspend fun executeSandboxTool(
        tc: ToolCallRequest,
        defaultMihomoFile: String?,
        originalFiles: Map<String, String>,
        workingFiles: MutableMap<String, String>,
        allowlist: Set<String>,
        proposalsByFile: MutableMap<String, AiConfigProposal>,
        onPatchedFile: (String) -> Unit,
    ): String {
        val args = runCatching { JSONObject(tc.argumentsJson) }.getOrNull()
            ?: return "ERROR: 工具参数不是合法 JSON"
        if (tc.name == "read_logs") {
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
        val requestedFile = args.optString("file", "").trim()
        val targetFile = requestedFile.ifBlank { defaultMihomoFile.orEmpty() }
        if (!isAllowlistedFilename(targetFile, allowlist)) {
            return "ERROR: 目标文件不在白名单或包含非法路径字符（允许的文件：${allowlist.joinToString(", ")}）"
        }
        val content = workingFiles[targetFile] ?: return "ERROR: 文件不存在于内存沙箱"
        val isToml = targetFile.endsWith(".toml", ignoreCase = true)
        val lines = content.lines()

        return when (tc.name) {
            "list_yaml_sections" -> {
                if (isToml) {
                    "文件 `$targetFile` 是 TOML（共 ${lines.size} 行，${content.length} 字符），请使用 read_config_lines 或 search_config 查看。"
                } else {
                    val sections = parseYamlSections(content)
                    if (sections.isEmpty()) return "文件 `$targetFile` 未识别到顶层 YAML 区块（共 ${lines.size} 行）。"
                    buildString {
                        appendLine("文件 `$targetFile`（共 ${lines.size} 行，${content.length} 字符）：")
                        sections.forEach { s ->
                            val chars = s.lines.sumOf { it.length + 1 }
                            appendLine("- ${s.key}: L${s.startLine}-L${s.endLine}（${s.lines.size} 行，$chars 字符）")
                        }
                    }.trimEnd()
                }
            }

            "read_yaml_section" -> {
                if (isToml) return "ERROR: `$targetFile` 是 TOML 文件，请改用 read_config_lines。"
                val secName = args.optString("section", "").trim()
                if (secName.isBlank()) return "ERROR: 缺少 section 参数"
                val sec = parseYamlSections(content).firstOrNull { it.key.equals(secName, ignoreCase = true) }
                    ?: return "ERROR: 未找到顶层区块 `$secName`"
                val offset = args.optInt("offset", 0).coerceIn(0, sec.lines.size)
                val limit = args.optInt("limit", 200).coerceIn(1, MAX_LINES_PER_READ)
                val endIdx = (offset + limit).coerceAtMost(sec.lines.size)
                val remaining = sec.lines.size - endIdx
                buildString {
                    appendLine("[$targetFile / ${sec.key}] 总计 ${sec.lines.size} 行（原始行号 L${sec.startLine}-L${sec.endLine}），当前返回 offset=$offset..${endIdx - 1}（剩余 $remaining 行）：")
                    for (i in offset until endIdx) {
                        appendLine("L${sec.startLine + i}: ${redactLine(sec.lines[i], false)}")
                    }
                    if (remaining > 0) {
                        appendLine("... (后续还有 $remaining 行，可继续调用 read_yaml_section(section=\"${sec.key}\", offset=$endIdx))")
                    }
                }.trimEnd()
            }

            "read_config_lines" -> {
                val startLine = args.optInt("start_line", 1).coerceIn(1, lines.size.coerceAtLeast(1))
                val defaultEnd = (startLine + 199).coerceAtMost(lines.size)
                val requestedEnd = if (args.has("end_line")) args.optInt("end_line", defaultEnd) else defaultEnd
                val endLine = requestedEnd.coerceIn(startLine, (startLine + MAX_LINES_PER_READ - 1).coerceAtMost(lines.size))
                val remaining = lines.size - endLine
                buildString {
                    appendLine("[$targetFile] 共 ${lines.size} 行，当前返回 L$startLine-L$endLine（剩余 $remaining 行）：")
                    for (ln in startLine..endLine) {
                        appendLine("L$ln: ${redactLine(lines[ln - 1], isToml)}")
                    }
                }.trimEnd()
            }

            "search_config" -> {
                val query = args.optString("query", "")
                if (query.isBlank()) return "ERROR: query 不能为空"
                val useRegex = args.optBoolean("regex", false)
                val ctxLines = args.optInt("context_lines", 1).coerceIn(0, 3)
                val maxMatches = args.optInt("max_matches", 50).coerceIn(1, 100)
                val matcher: (String) -> Boolean = if (useRegex) {
                    val re = runCatching { Regex(query, RegexOption.IGNORE_CASE) }.getOrNull()
                        ?: return "ERROR: 正则表达式无效: $query"
                    { line -> re.containsMatchIn(line) }
                } else {
                    { line -> line.contains(query, ignoreCase = true) }
                }
                val hitIndices = mutableListOf<Int>()
                lines.forEachIndexed { idx, line ->
                    if (matcher(line)) hitIndices.add(idx)
                }
                if (hitIndices.isEmpty()) return "[$targetFile] 未找到匹配 `$query` 的行。"
                val shown = hitIndices.take(maxMatches)
                val printed = linkedSetOf<Int>()
                buildString {
                    appendLine("[$targetFile] 搜索 `$query` 共命中 ${hitIndices.size} 行（展示前 ${shown.size} 处）：")
                    shown.forEach { idx ->
                        val from = (idx - ctxLines).coerceAtLeast(0)
                        val to = (idx + ctxLines).coerceAtMost(lines.lastIndex)
                        if (printed.isNotEmpty() && from > (printed.last() + 1)) appendLine("---")
                        for (j in from..to) {
                            if (printed.add(j)) {
                                val mark = if (j == idx) ">" else " "
                                appendLine("$mark L${j + 1}: ${redactLine(lines[j], isToml)}")
                            }
                        }
                    }
                }.trimEnd()
            }

            "patch_config" -> applySandboxPatch(
                targetFile = targetFile,
                isToml = isToml,
                ops = args.optJSONArray("operations"),
                originalFiles = originalFiles,
                workingFiles = workingFiles,
                proposalsByFile = proposalsByFile,
                onPatchedFile = onPatchedFile,
            )

            else -> "ERROR: 未知工具 `${tc.name}`"
        }
    }

    private fun applySandboxPatch(
        targetFile: String,
        isToml: Boolean,
        ops: JSONArray?,
        originalFiles: Map<String, String>,
        workingFiles: MutableMap<String, String>,
        proposalsByFile: MutableMap<String, AiConfigProposal>,
        onPatchedFile: (String) -> Unit,
    ): String {
        if (ops == null || ops.length() == 0) return "ERROR: operations 不能为空"
        if (ops.length() > MAX_PATCH_OPERATIONS) {
            return "ERROR: 单次最多允许 $MAX_PATCH_OPERATIONS 项补丁操作（当前 ${ops.length()} 项）"
        }
        val currentText = workingFiles[targetFile] ?: return "ERROR: 文件不存在于内存沙箱"
        val workLines = currentText.lines().toMutableList()
        val summaryLines = mutableListOf<String>()
        val snippetBuf = StringBuilder()

        for (i in 0 until ops.length()) {
            val opObj = ops.optJSONObject(i) ?: return "ERROR: operations[$i] 不是对象"
            val op = opObj.optString("op", "").trim().lowercase()
            val opContent = opObj.optString("content", "")
            val opMatch = opObj.optString("match", "")
            if (opContent.contains("[REDACTED]") || opMatch.contains("[REDACTED]")) {
                return "ERROR: 禁止将脱敏占位符 `[REDACTED]` 写入配置，请保留原有敏感字段不变。"
            }
            val rulesArr = opObj.optJSONArray("rules")
            val ruleItems = if (rulesArr != null) {
                List(rulesArr.length()) { k -> rulesArr.optString(k, "").trim() }.filter { it.isNotEmpty() }
            } else {
                emptyList()
            }
            if (ruleItems.any { it.contains("[REDACTED]") }) {
                return "ERROR: 规则内容禁止包含 `[REDACTED]`。"
            }

            when (op) {
                "replace_section" -> {
                    if (isToml) return "ERROR: replace_section 仅支持 YAML 文件，TOML 请使用 replace_lines。"
                    val section = opObj.optString("section", "").trim()
                    if (section.isBlank()) return "ERROR: replace_section 缺少 section"
                    if (section.equals("proxies", ignoreCase = true)) {
                        return "ERROR: 安全策略禁止整段替换 `proxies` 区块，以防误删机场节点。"
                    }
                    if (opContent.isBlank()) return "ERROR: replace_section 缺少 content"
                    val repLines = opContent.trimEnd().lines()
                    val firstNonBlank = repLines.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                    if (!Regex("^${Regex.escape(section)}\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(firstNonBlank)) {
                        return "ERROR: replace_section 的 content 首行必须以 `$section:` 开头"
                    }
                    val existing = parseYamlSections(workLines.joinToString("\n"))
                        .firstOrNull { it.key.equals(section, ignoreCase = true) }
                    if (existing != null) {
                        val startIdx = existing.startLine - 1
                        val endIdx = existing.endLine - 1
                        workLines.subList(startIdx, endIdx + 1).clear()
                        workLines.addAll(startIdx, repLines)
                        summaryLines.add("• replace_section `$section`（原 ${existing.lines.size} 行 → 新 ${repLines.size} 行）")
                    } else {
                        if (workLines.isNotEmpty() && workLines.last().isNotBlank()) workLines.add("")
                        workLines.addAll(repLines)
                        summaryLines.add("• replace_section `$section`（新增区块，${repLines.size} 行）")
                    }
                    if (snippetBuf.length < 1500) {
                        snippetBuf.appendLine("# [replace_section: $section]").appendLine(opContent.trimEnd().take(1000))
                    }
                }

                "replace_lines" -> {
                    val startLine = opObj.optInt("start_line", -1)
                    val endLine = opObj.optInt("end_line", -1)
                    if (startLine < 1 || endLine < startLine || endLine > workLines.size) {
                        return "ERROR: replace_lines 行号无效（$startLine..$endLine，当前共 ${workLines.size} 行）"
                    }
                    val span = endLine - startLine + 1
                    if (span > MAX_REPLACE_LINES_SPAN) {
                        return "ERROR: 安全策略禁止单次替换超过 $MAX_REPLACE_LINES_SPAN 行（当前 $span 行）"
                    }
                    val repLines = if (opContent.isEmpty()) emptyList() else opContent.trimEnd('\r', '\n').lines()
                    workLines.subList(startLine - 1, endLine).clear()
                    workLines.addAll(startLine - 1, repLines)
                    summaryLines.add("• replace_lines L$startLine-L$endLine（原 $span 行 → 新 ${repLines.size} 行）")
                    if (snippetBuf.length < 1500) {
                        snippetBuf.appendLine("# [replace_lines: L$startLine-L$endLine]").appendLine(opContent.trimEnd().take(800))
                    }
                }

                "prepend_rules", "append_rules" -> {
                    if (isToml) return "ERROR: $op 仅支持 Mihomo YAML 文件。"
                    if (ruleItems.isEmpty()) return "ERROR: $op 的 rules 不能为空"
                    val normalized = ruleItems.map { r -> if (r.startsWith("- ")) "  $r" else "  - $r" }
                    val existing = parseYamlSections(workLines.joinToString("\n"))
                        .firstOrNull { it.key.equals("rules", ignoreCase = true) }
                    if (existing == null) {
                        if (workLines.isNotEmpty() && workLines.last().isNotBlank()) workLines.add("")
                        workLines.add("rules:")
                        workLines.addAll(normalized)
                    } else if (op == "prepend_rules") {
                        workLines.addAll(existing.startLine, normalized)
                    } else {
                        var insertIdx = existing.endLine
                        for (lnIdx in existing.startLine until existing.endLine) {
                            val t = workLines[lnIdx].trim()
                            if (t.startsWith("- MATCH,", ignoreCase = true) || t.startsWith("- \"MATCH,", ignoreCase = true) || t.startsWith("- 'MATCH,", ignoreCase = true)) {
                                insertIdx = lnIdx
                                break
                            }
                        }
                        workLines.addAll(insertIdx, normalized)
                    }
                    summaryLines.add("• $op（新增 ${normalized.size} 条规则）")
                    if (snippetBuf.length < 1500) {
                        snippetBuf.appendLine("# [$op]").appendLine(normalized.joinToString("\n").take(800))
                    }
                }

                "remove_rules" -> {
                    if (isToml) return "ERROR: remove_rules 仅支持 Mihomo YAML 文件。"
                    val needle = opMatch.trim()
                    if (needle.length < 3) {
                        return "ERROR: 安全策略要求 remove_rules 的 match 长度至少 3 个字符，以防误删大量规则。"
                    }
                    val existing = parseYamlSections(workLines.joinToString("\n"))
                        .firstOrNull { it.key.equals("rules", ignoreCase = true) }
                        ?: return "ERROR: 当前配置没有 `rules` 区块"
                    val toRemove = mutableListOf<Int>()
                    for (lnIdx in existing.startLine until existing.endLine) {
                        if (workLines[lnIdx].contains(needle, ignoreCase = true)) {
                            toRemove.add(lnIdx)
                        }
                    }
                    if (toRemove.isEmpty()) return "ERROR: 在 `rules` 中未找到匹配 `$needle` 的规则"
                    if (toRemove.size > MAX_REMOVE_RULES_MATCH) {
                        return "ERROR: 安全策略禁止单次删除超过 $MAX_REMOVE_RULES_MATCH 条规则（当前匹配 ${toRemove.size} 条），请缩小匹配范围。"
                    }
                    val removedSample = toRemove.take(5).map { workLines[it].trim() }
                    toRemove.asReversed().forEach { workLines.removeAt(it) }
                    summaryLines.add("• remove_rules `$needle`（移除 ${toRemove.size} 条）")
                    if (snippetBuf.length < 1500) {
                        snippetBuf.appendLine("# [remove_rules: $needle]").appendLine(removedSample.joinToString("\n") { "- $it" })
                    }
                }

                else -> return "ERROR: 不支持的补丁操作 `$op`"
            }
        }

        val newContent = workLines.joinToString("\n")
        workingFiles[targetFile] = newContent
        val lang = if (isToml) "toml" else "yaml"
        val targetName = if (isToml) targetFile.removeSuffix(".toml") else targetFile
        val origText = originalFiles[targetFile]
        val warnings = detectProposalWarnings(newContent, lang, origText)
        val previewText = buildString {
            appendLine("补丁操作（共 ${summaryLines.size} 项，结果共 ${workLines.size} 行）：")
            summaryLines.forEach { appendLine(it) }
            if (snippetBuf.isNotEmpty()) {
                appendLine()
                append(snippetBuf.toString().trimEnd().take(1500))
            }
        }.trimEnd()

        proposalsByFile[targetFile] = AiConfigProposal(
            code = newContent,
            lang = lang,
            targetName = targetName,
            preview = previewText,
            warnings = warnings,
        )
        onPatchedFile(targetFile)

        return buildString {
            appendLine("OK: 已在内存沙箱生成 `$targetFile` 补丁建议（用户点击「校验并应用」后才会写入）。")
            summaryLines.forEach { appendLine(it) }
            appendLine("补丁后总行数：${workLines.size}")
            if (warnings.isNotEmpty()) {
                appendLine("安全提醒：")
                warnings.forEach { appendLine("- $it") }
            }
        }.trimEnd()
    }

    private fun detectProposalWarnings(code: String, lang: String, originalContent: String?): List<String> {
        val warnings = mutableListOf<String>()
        val origLines = originalContent?.lines()
        val newLines = code.lines()

        if (Regex("""(?m)^[^\n#]*(?:0\.0\.0\.0)""").containsMatchIn(code)) {
            val origHas0000 = originalContent != null && Regex("""(?m)^[^\n#]*(?:0\.0\.0\.0)""").containsMatchIn(originalContent)
            if (!origHas0000) warnings.add("新增了监听所有网卡地址 `0.0.0.0`（存在局域网/公网暴露风险）")
        }
        if (lang == "yaml") {
            val allowLanOn = Regex("""(?im)^\s*allow-lan\s*:\s*true\b""").containsMatchIn(code)
            val origAllowLanOn = originalContent != null && Regex("""(?im)^\s*allow-lan\s*:\s*true\b""").containsMatchIn(originalContent)
            if (allowLanOn && !origAllowLanOn) {
                warnings.add("开启了 `allow-lan: true`（允许局域网设备访问代理端口）")
            }
            val ecMatch = Regex("""(?im)^\s*external-controller\s*:\s*['"]?([^\s'"#]+)""").find(code)
            if (ecMatch != null) {
                val host = ecMatch.groupValues[1]
                val isLoopback = host.startsWith("127.0.0.1") || host.startsWith("localhost") || host.startsWith("[::1]") || host.startsWith("::1")
                if (!isLoopback) {
                    warnings.add("`external-controller` 绑定了非回环地址（`$host`）")
                }
            }
        }

        if (originalContent != null) {
            val sensitiveKeys = if (lang == "yaml") {
                listOf("secret", "external-ui-url", "listeners")
            } else {
                listOf("port_forward", "listeners", "rpc_portal")
            }
            sensitiveKeys.forEach { key ->
                val oldVal = extractKeySignature(originalContent, key, lang == "toml")
                val newVal = extractKeySignature(code, key, lang == "toml")
                if (oldVal != newVal) {
                    warnings.add("修改或新增了敏感字段 `$key`")
                }
            }
            val netDrop = (origLines?.size ?: 0) - newLines.size
            if (netDrop > 30) {
                warnings.add("配置净减少 $netDrop 行，请确认未误删原有节点或规则")
            }
        }
        return warnings.distinct()
    }

    private fun extractKeySignature(text: String, key: String, isToml: Boolean): String {
        val re = if (isToml) {
            Regex("""(?im)^\s*(?:\[\[?${Regex.escape(key)}\]\]?|${Regex.escape(key)}\s*=).*$""")
        } else {
            Regex("""(?im)^${Regex.escape(key)}\s*:.*$""")
        }
        return re.findAll(text).joinToString("\n") { it.value.trim() }
    }

    fun serializeSettingsSnapshot(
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
        return root.toString()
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
        val regex = Regex("""```netbox-settings\s*\r?\n([\s\S]*?)```""", RegexOption.IGNORE_CASE)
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

    private fun parseYamlSections(rawYaml: String): List<YamlSection> {
        val lines = rawYaml.lines()
        val topKeyRegex = Regex("""^([A-Za-z0-9_-]+)\s*:""")
        val sections = mutableListOf<YamlSection>()
        var currentKey = ""
        var currentStart = 1
        var currentLines = mutableListOf<String>()

        lines.forEachIndexed { idx, line ->
            val lineNum = idx + 1
            val isTopKey = line.isNotEmpty() && !line.first().isWhitespace() && !line.startsWith("#") && topKeyRegex.containsMatchIn(line)
            if (isTopKey) {
                if (currentLines.isNotEmpty() && (currentKey.isNotBlank() || currentLines.any { it.isNotBlank() })) {
                    sections.add(
                        YamlSection(
                            key = currentKey.ifBlank { "(header)" },
                            startLine = currentStart,
                            endLine = lineNum - 1,
                            lines = currentLines,
                        ),
                    )
                }
                currentKey = topKeyRegex.find(line)!!.groupValues[1]
                currentStart = lineNum
                currentLines = mutableListOf(line)
            } else {
                if (currentLines.isEmpty()) currentStart = lineNum
                currentLines.add(line)
            }
        }
        if (currentLines.isNotEmpty() && (currentKey.isNotBlank() || currentLines.any { it.isNotBlank() })) {
            sections.add(
                YamlSection(
                    key = currentKey.ifBlank { "(header)" },
                    startLine = currentStart,
                    endLine = lines.size,
                    lines = currentLines,
                ),
            )
        }
        return sections
    }

    private fun sanitizeTargetName(raw: String, lang: String, fallback: String): String {
        val stripped = raw
            .replace('\r', ' ')
            .replace('\n', ' ')
            .replace(Regex("""[\x00-\x1F]"""), "")
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "")
            .trim()
        val base = stripped.ifBlank { fallback }
        return if (lang == "yaml") {
            if (base.endsWith(".yaml") || base.endsWith(".yml")) base else "$base.yaml"
        } else {
            base.removeSuffix(".toml").removeSuffix(".disabled")
        }
    }

    private fun extractProposal(
        text: String,
        fallbackMihomo: String,
        fallbackEt: String,
        originalFiles: Map<String, String> = emptyMap(),
    ): AiConfigProposal? {
        val regex = Regex("""```(yaml|yml|toml)(?::([^\r\n`]+))?\s*\r?\n([\s\S]*?)```""", RegexOption.IGNORE_CASE)
        val match = regex.findAll(text).lastOrNull() ?: return null
        val rawLang = match.groupValues[1].lowercase()
        val lang = if (rawLang == "toml") "toml" else "yaml"
        val explicitTarget = match.groupValues[2].trim()
        val code = match.groupValues[3].trim()
        if (code.isBlank()) return null

        val targetName = sanitizeTargetName(explicitTarget, lang, if (lang == "yaml") fallbackMihomo else fallbackEt)
        val lookupKey = if (lang == "toml") "$targetName.toml" else targetName
        val warnings = detectProposalWarnings(code, lang, originalFiles[lookupKey])
        return AiConfigProposal(code = code, lang = lang, targetName = targetName, warnings = warnings)
    }
}

object AiChatBackgroundController {
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var loaded = false
    private var activeJob: Job? = null

    private val _sessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val sessions: StateFlow<List<AiChatSession>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _messages = MutableStateFlow<List<AiChatMessage>>(emptyList())
    val messages: StateFlow<List<AiChatMessage>> = _messages.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    private val _sendingSessionId = MutableStateFlow<String?>(null)
    val sendingSessionId: StateFlow<String?> = _sendingSessionId.asStateFlow()

    private val _streamingMsgId = MutableStateFlow<Long?>(null)
    val streamingMsgId: StateFlow<Long?> = _streamingMsgId.asStateFlow()

    private val _streamingToolStatus = MutableStateFlow<String?>(null)
    val streamingToolStatus: StateFlow<String?> = _streamingToolStatus.asStateFlow()

    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val initial = AiConfigAgent.loadSessions()
        _sessions.value = initial
        val first = initial.firstOrNull()
        _activeSessionId.value = first?.id
        _messages.value = first?.messages.orEmpty()
    }

    private fun replaceSessionMessages(
                sessionId: String,
        next: List<AiChatMessage>,
        persist: Boolean,
    ) {
        val currentList = _sessions.value
        if (next.isEmpty()) {
            val updated = currentList.filterNot { it.id == sessionId }
            _sessions.value = updated
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = null
                _messages.value = emptyList()
            }
            if (persist) AiConfigAgent.saveSessions( updated)
            return
        }
        val existingTitle = currentList.firstOrNull { it.id == sessionId }?.title
        val derivedTitle = existingTitle?.takeIf { it.isNotBlank() }
            ?: next.firstOrNull { it.isUser }?.text?.trim()?.replace('\n', ' ')?.take(22)
            ?: "新对话"
        val sessionObj = AiChatSession(
            id = sessionId,
            title = derivedTitle,
            updatedAtMs = platformBridge().currentTimeMillis(),
            messages = next,
        )
        val updated = (listOf(sessionObj) + currentList.filterNot { it.id == sessionId })
            .sortedByDescending { it.updatedAtMs }
            .take(30)
        _sessions.value = updated
        if (_activeSessionId.value == sessionId) {
            _messages.value = next
        }
        if (persist) AiConfigAgent.saveSessions( updated)
    }

    fun updateMessages(next: List<AiChatMessage>) {
                val sid = _activeSessionId.value ?: if (next.isEmpty()) {
            _messages.value = emptyList()
            return
        } else {
            "s_${platformBridge().currentTimeMillis()}".also { _activeSessionId.value = it }
        }
        replaceSessionMessages(sid, next, persist = true)
    }

    fun startNewSession() {
        _activeSessionId.value = null
        _messages.value = emptyList()
    }

    fun switchToSession(s: AiChatSession) {
        _activeSessionId.value = s.id
        // Always read latest in-memory copy so background streaming progress stays visible.
        val latest = _sessions.value.firstOrNull { it.id == s.id } ?: s
        _messages.value = latest.messages
    }

    fun deleteSession(s: AiChatSession) {
                if (_sendingSessionId.value == s.id) {
            stopGeneration()
        }
        val updated = _sessions.value.filterNot { it.id == s.id }
        _sessions.value = updated
        AiConfigAgent.saveSessions( updated)
        if (_activeSessionId.value == s.id) {
            val fallback = updated.firstOrNull()
            if (fallback != null) switchToSession(fallback) else startNewSession()
        }
    }

    fun clearAllHistory() {
                stopGeneration()
        _sessions.value = emptyList()
        AiConfigAgent.clearAllSessions()
        startNewSession()
    }

    fun stopGeneration() {
        activeJob?.cancel()
        activeJob = null
        _streamingToolStatus.value = null
    }

    fun send(
        apiConfig: AiApiConfig,
        runtimeContext: AiRuntimeContext,
        activeMihomoName: String?,
        activeMihomoContentProvider: suspend () -> String,
        easyTierConfigsProvider: suspend () -> Map<String, String>,
        baseMessages: List<AiChatMessage>,
        userPrompt: String,
    ) {
        if (userPrompt.isBlank() || _sending.value) return
                val targetSessionId = _activeSessionId.value ?: "s_${platformBridge().currentTimeMillis()}".also {
            _activeSessionId.value = it
        }
        val nextIdBase = (baseMessages.maxOfOrNull { it.id } ?: 0L) + 1L
        val userMsg = AiChatMessage(id = nextIdBase, isUser = true, text = userPrompt)
        val aiPlaceholder = AiChatMessage(id = nextIdBase + 1L, isUser = false, text = "")
        val persistedList = baseMessages + userMsg
        val liveList = persistedList + aiPlaceholder

        replaceSessionMessages(targetSessionId, persistedList, persist = true)
        replaceSessionMessages(targetSessionId, liveList, persist = false)

        _sending.value = true
        _sendingSessionId.value = targetSessionId
        _streamingMsgId.value = aiPlaceholder.id
        _streamingToolStatus.value = null

        activeJob = bgScope.launch {
            try {
                val activeContent = activeMihomoContentProvider()
                val etMap = easyTierConfigsProvider()
                val res = AiConfigAgent.sendChatStream(
                                        apiConfig = apiConfig,
                    runtimeContext = runtimeContext,
                    activeMihomoName = activeMihomoName,
                    activeMihomoContent = activeContent,
                    easyTierConfigs = etMap,
                    history = baseMessages,
                    userPrompt = userPrompt,
                    onDelta = { partial ->
                        withContext(Dispatchers.Main.immediate) {
                            val current = _sessions.value.firstOrNull { it.id == targetSessionId }?.messages ?: liveList
                            val next = current.map {
                                if (it.id == aiPlaceholder.id) it.copy(text = partial) else it
                            }
                            replaceSessionMessages(targetSessionId, next, persist = false)
                        }
                    },
                    onToolStatus = { status ->
                        withContext(Dispatchers.Main.immediate) {
                            _streamingToolStatus.value = status
                        }
                    },
                )
                val finalMsg = res.fold(
                    onSuccess = { replyObj ->
                        AiChatMessage(
                            id = aiPlaceholder.id,
                            isUser = false,
                            text = replyObj.reply,
                            proposal = replyObj.configProposal,
                            settingsProposal = replyObj.settingsProposal,
                            memoryUpdated = replyObj.memoryUpdated,
                        )
                    },
                    onFailure = { err ->
                        AiChatMessage(
                            id = aiPlaceholder.id,
                            isUser = false,
                            text = "请求失败：${err.message ?: err::class.simpleName}",
                            isError = true,
                        )
                    },
                )
                val current = _sessions.value.firstOrNull { it.id == targetSessionId }?.messages ?: liveList
                replaceSessionMessages(
                    targetSessionId,
                    current.map { if (it.id == aiPlaceholder.id) finalMsg else it },
                    persist = true,
                )
            } catch (_: CancellationException) {
                val current = _sessions.value.firstOrNull { it.id == targetSessionId }?.messages ?: liveList
                val partialText = current.firstOrNull { it.id == aiPlaceholder.id }?.text.orEmpty()
                val next = if (partialText.isNotBlank()) {
                    val stoppedSuffix = "*（已停止生成）*"
                    val finalText = if (partialText.trimEnd().endsWith(stoppedSuffix)) {
                        partialText
                    } else {
                        "${partialText.trimEnd()}\n\n$stoppedSuffix"
                    }
                    current.map { if (it.id == aiPlaceholder.id) it.copy(text = finalText) else it }
                } else {
                    current.filterNot { it.id == aiPlaceholder.id }
                }
                replaceSessionMessages(targetSessionId, next, persist = true)
            } finally {
                _sending.value = false
                _sendingSessionId.value = null
                _streamingMsgId.value = null
                _streamingToolStatus.value = null
                activeJob = null
            }
        }
    }
}
