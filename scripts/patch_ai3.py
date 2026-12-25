#!/usr/bin/env python3
"""Third pass: finish Ktor streaming + strip remaining Context/useRoot args."""
from pathlib import Path
import re

P = Path("E:/mihomo/NetBox-KMP/composeApp/src/commonMain/kotlin/com/netbox/app/ai/AiConfigAgent.kt")
t = P.read_text(encoding="utf-8")

# Streaming call -> Ktor prepareRequest
old_head = """                val call = buildClient(apiConfig.useProxy).newCall(req)
                val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                    if (cause != null) call.cancel()
                }
                return try {
                    call.execute().use { resp ->
                        val contentType = resp.header("Content-Type").orEmpty()
                        if (!resp.isSuccessful) {
                            val rawBody = resp.body?.string().orEmpty()
                            val errDetail = runCatching {
                                JSONObject(rawBody).optJSONObject("error")?.optString("message").orEmpty()
                            }.getOrDefault("")
                            throw HttpApiException(resp.code, "HTTP ${resp.code}: ${errDetail.ifBlank { rawBody.take(180) }}")
                        }
"""
new_head = """                return try {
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
"""
assert old_head in t
t = t.replace(old_head, new_head, 1)

t = t.replace("                            val rawBody = resp.body?.string().orEmpty()\n                            sampleBuf.append(rawBody.take(240))",
              "                            val rawBody = resp.bodyAsText()\n                            sampleBuf.append(rawBody.take(240))", 1)
t = t.replace("""                            val reader = resp.body?.charStream()?.buffered()
                            var firstNonBlankChecked = false
                            var lastEmitMs = 0L
                            var pendingEmit = false
                            if (reader != null) {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val line = reader.readLine() ?: break""",
              """                            val reader = resp.bodyAsChannel()
                            var firstNonBlankChecked = false
                            var lastEmitMs = 0L
                            var pendingEmit = false
                            run {
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val line = reader.readUTF8Line() ?: break""", 1)
t = t.replace("                                            val rest = reader.readText()",
              "                                            val rest = buildString { while (true) append(reader.readUTF8Line() ?: break) }", 1)

# Remove context / useRoot named arguments and stray arguments
t = t.replace("        context = context,\n", "")
t = t.replace("                            context = context,\n", "")
t = t.replace("                            useRoot = runtimeContext.useRoot,\n", "")
t = t.replace("                useRoot: Boolean,\n", "")
t = re.sub(r"saveSessions\(appCtx,", "saveSessions(", t)
t = re.sub(r"loadSessions\(context\.applicationContext\)", "loadSessions()", t)
t = t.replace("AiConfigAgent.loadSessions()", "AiConfigAgent.loadSessions()")
t = t.replace("replaceSessionMessages(appCtx, sid, next, persist = true)", "replaceSessionMessages(sid, next, persist = true)")
t = re.sub(r"fun (updateMessages|replaceSessionMessages|deleteSession|clearAllHistory|startStreaming)\(,\s*", r"fun \1(", t)
t = re.sub(r"\(`?appCtx`?\)", "()", t)
t = re.sub(r"context = appCtx,\n", "", t)
t = t.replace("val appCtx: AiSessionStore", "val appCtx: AiSessionStore")
# fix malformed blank/indent lines from argument removal
t = re.sub(r"\n\s{12,}\n", "\n", t)
t = t.replace("                apiConfig: AiApiConfig,", "        apiConfig: AiApiConfig,")

P.write_text(t, encoding="utf-8")
print("patched3", P)
