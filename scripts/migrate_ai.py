#!/usr/bin/env python3
"""Migrate AiConfigAgent.kt to commonMain (Ktor + Okio, no Root/Hotspot)."""
from pathlib import Path
import re

SRC = Path("E:/mihomo/NetBox-main/app/src/main/java/com/netbox/app/ai/AiConfigAgent.kt")
DST = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app/ai/AiConfigAgent.kt")

text = SRC.read_text(encoding="utf-8")

# 1. Imports
text = text.replace("import android.content.Context\n", "")
text = text.replace("import android.content.SharedPreferences\n", "")
text = text.replace("import com.netbox.app.backend.LocalBackend\n", "import com.netbox.app.backend.CommonStore\n")
text = text.replace("import com.netbox.app.backend.RootBackend\n", "")
text = text.replace("import com.netbox.app.data.HotspotSettings\n", "")
text = text.replace("import com.netbox.app.data.RootShell\n", "")
text = text.replace("import org.json.JSONArray\n", "import com.netbox.app.common.json.JSONArray\n")
text = text.replace("import org.json.JSONObject\n", "import com.netbox.app.common.json.JSONObject\n")
text = text.replace("import java.io.File\n", "import com.netbox.app.common.AppFile\n")
text = text.replace("import java.net.InetSocketAddress\n", "")
text = text.replace("import java.net.Proxy\n", "")
text = text.replace("import java.text.SimpleDateFormat\n", "")
text = text.replace("import java.util.Date\n", "")
text = text.replace("import java.util.Locale\n", "")
text = text.replace("import java.util.concurrent.TimeUnit\n", "")
text = text.replace("import okhttp3.MediaType.Companion.toMediaType\n", "")
text = text.replace("import okhttp3.OkHttpClient\n", "")
text = text.replace("import okhttp3.Request\n", "")
text = text.replace("import okhttp3.RequestBody.Companion.toRequestBody\n", "")
text = text.replace(
    "import kotlinx.coroutines.withContext\n",
    """import kotlinx.coroutines.withContext
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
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
""",
)

# 2. Context removal in signatures & calls
text = text.replace("context: Context,\n", "")
text = text.replace("context: Context", "")
text = text.replace("lastAppContext = context.applicationContext", "")
text = text.replace("val appCtx = context.applicationContext\n", "")
text = text.replace("appCtx: Context,\n", "")
text = text.replace("appCtx: Context", "")
text = text.replace("val ctx = lastAppContext", "val ctx = Unit")
text = text.replace("    @Volatile private var lastAppContext: Context? = null\n", "")
text = re.sub(r"\bloadMemory\(context\)", "loadMemory()", text)
text = re.sub(r"\bsaveMemory\(context,", "saveMemory(", text)
text = re.sub(r"\bloadKnowledgeBase\(context\)", "loadKnowledgeBase()", text)
text = re.sub(r"\bloadSessions\(context\)", "loadSessions()", text)
text = re.sub(r"\bsaveSessions\(context,", "saveSessions(", text)
text = re.sub(r"\bclearAllSessions\(context\)", "clearAllSessions()", text)
text = re.sub(r"\bhasCustomKnowledge\(context\)", "hasCustomKnowledge()", text)
text = re.sub(r"\bsaveCustomKnowledge\(context,", "saveCustomKnowledge(", text)
text = re.sub(r"\bresetKnowledgeBase\(context\)", "resetKnowledgeBase()", text)
text = re.sub(r"\bupdateKnowledgeBaseWithAi\(\s*apiConfig", "updateKnowledgeBaseWithAi(\n        apiConfig", text)
text = re.sub(r"\bensureLoaded\(context\)", "ensureLoaded()", text)
text = re.sub(r"\bupdateMessages\(context,", "updateMessages(", text)
text = re.sub(r"\bdeleteSession\(context,", "deleteSession(", text)
text = re.sub(r"\bclearAllHistory\(context\)", "clearAllHistory()", text)
text = re.sub(r"\bstartStreaming\(context,", "startStreaming(", text)
text = re.sub(r"\bstreamChat\(context,", "streamChat(", text)
text = re.sub(r"\bsendMessage\(context,", "sendMessage(", text)

# 3. File / prefs / time
text = text.replace("File(context.filesDir, ", "AppFile(platformBridge().filesDir(), ")
text = text.replace("File(appCtx.filesDir, ", "AppFile(platformBridge().filesDir(), ")
text = text.replace(".readText(Charsets.UTF_8)", ".readText()")
text = text.replace(".writeText(content.trimEnd(), Charsets.UTF_8)", ".writeText(content.trimEnd())")
text = text.replace(".writeText(content, Charsets.UTF_8)", ".writeText(content)")
text = text.replace(".writeText(arr.toString(), Charsets.UTF_8)", ".writeText(arr.toString())")
text = text.replace("System.currentTimeMillis()", "platformBridge().currentTimeMillis()")
text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(([^)]*)\)\)',
              r'TimeFormat.format("\1", \2)', text)
text = re.sub(r'SimpleDateFormat\("([^"]+)",\s*Locale\.getDefault\(\)\)\.format\(Date\(\)\)',
              r'TimeFormat.format("\1", platformBridge().currentTimeMillis())', text)

# 4. Config prefs
text = re.sub(
    r"fun loadConfig\(prefs: SharedPreferences\): AiApiConfig = AiApiConfig\(.*?\n    \)",
    """fun loadConfig(): AiApiConfig = AiApiConfig(
        protocol = AiProtocol.fromValue(NetworkPrefs.getString("ai_protocol", "openai")),
        baseUrl = NetworkPrefs.getString("ai_base_url"),
        apiKey = NetworkPrefs.getString("ai_api_key"),
        model = NetworkPrefs.getString("ai_model"),
        useProxy = NetworkPrefs.getBoolean("ai_use_proxy"),
        memoryEnabled = NetworkPrefs.getBoolean("ai_memory_enabled", true),
    )""",
    text,
    flags=re.S,
)
text = re.sub(
    r"fun saveConfig\(prefs: SharedPreferences, cfg: AiApiConfig\) \{.*?\n    \}",
    """fun saveConfig(cfg: AiApiConfig) {
        NetworkPrefs.putString("ai_protocol", cfg.protocol.value)
        NetworkPrefs.putString("ai_base_url", cfg.baseUrl.trim())
        NetworkPrefs.putString("ai_api_key", cfg.apiKey.trim())
        NetworkPrefs.putString("ai_model", cfg.model.trim())
        NetworkPrefs.putBoolean("ai_use_proxy", cfg.useProxy)
        NetworkPrefs.putBoolean("ai_memory_enabled", cfg.memoryEnabled)
    }""",
    text,
    flags=re.S,
)

# 5. Knowledge base bundled asset -> embedded default prompt
text = re.sub(
    r"return runCatching \{\s*context\.assets\.open\(\"ai_knowledge\.txt\"\)\.use \{ .*?\}\s*\}\.getOrDefault\(",
    "return DEFAULT_KNOWLEDGE_BASE.ifBlank { (",
    text,
    flags=re.S,
)
text = text.replace('DEFAULT_KNOWLEDGE_BASE.ifBlank { ("你是 NetBox 配置助手，精通 Mihomo YAML 与 EasyTier TOML。输出完整修改配置请使用 ```yaml:文件名 或 ```toml:文件名 代码块。")',
                    'DEFAULT_KNOWLEDGE_BASE.ifBlank { "你是 NetBox 配置助手，精通 Mihomo YAML 与 EasyTier TOML。输出完整修改配置请使用 ```yaml:文件名 或 ```toml:文件名 代码块。" }')
text = text.replace(
    "    private val baseClient = OkHttpClient.Builder()\n        .connectTimeout(20, TimeUnit.SECONDS)\n        .readTimeout(120, TimeUnit.SECONDS)\n        .build()\n\n"
    "    private suspend fun buildClient(useProxy: Boolean): OkHttpClient = if (useProxy) {\n"
    "        val proxyPort = NetworkPrefs.resolveLocalProxyPort()\n"
    "        baseClient.newBuilder()\n"
    "            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(\"127.0.0.1\", proxyPort)))\n"
    "            .build()\n"
    "    } else {\n"
    "        baseClient.newBuilder()\n"
    "            .proxy(Proxy.NO_PROXY)\n"
    "            .build()\n"
    "    }\n",
    "    private val baseClient = HttpClient(CIO) { engine { requestTimeout = 120_000 } }\n",
)

DST.write_text(text, encoding="utf-8")
print("wrote", DST)
