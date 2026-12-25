package com.netbox.app.backend

import com.netbox.app.common.createPlatformHttpClient
import com.netbox.app.common.json.JSONObject
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType

/** Lightweight Mihomo external-controller REST client (commonMain, platform HTTP engine). */
class RemoteMihomoClient(
    private val baseUrl: String,
    private val secret: String = "",
) {
    private val client = createPlatformHttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 5000
            connectTimeoutMillis = 3000
            socketTimeoutMillis = 5000
        }
    }

    val normalizedBase: String = normalizeBase(baseUrl)

    private fun normalizeBase(raw: String): String {
        val t = raw.trim().trimEnd('/')
        return when {
            t.isEmpty() -> "http://127.0.0.1:9090"
            t.startsWith("http://") || t.startsWith("https://") -> t
            else -> "http://$t"
        }
    }

    private suspend fun getJson(path: String): Result<JSONObject> = runCatching {
        val resp = client.get("$normalizedBase$path") {
            if (secret.isNotBlank()) header("Authorization", "Bearer ${secret.trim()}")
        }
        JSONObject(resp.bodyAsText())
    }

    suspend fun version(): Result<String> = runCatching {
        val resp = client.get("$normalizedBase/version") {
            if (secret.isNotBlank()) header("Authorization", "Bearer ${secret.trim()}")
        }
        val o = JSONObject(resp.bodyAsText())
        o.optString("version", resp.bodyAsText().trim())
    }

    suspend fun connectionCount(): Int? = runCatching {
        getJson("/connections").getOrNull()?.optJSONArray("connections")?.length()
    }.getOrNull()

    suspend fun configs(): Result<JSONObject> = getJson("/configs")

    suspend fun reload(path: String? = null): Result<String> = runCatching {
        val body = JSONObject().apply { if (path != null) put("path", path) }.toString()
        val resp = client.put("$normalizedBase/configs?force=true") {
            if (secret.isNotBlank()) header("Authorization", "Bearer ${secret.trim()}")
            contentType(ContentType.Application.Json)
            setBody(body)
        }
        if (resp.status.value !in 200..299) error("HTTP ${resp.status.value}")
        "已通知远端 Mihomo 重载配置"
    }

    fun close() = client.close()
}

fun mihomoBaseUrlFromController(controller: String): String {
    val raw = controller.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
    if (raw.isEmpty()) return "http://127.0.0.1:9090"
    return if (raw.contains(":")) "http://$raw" else "http://$raw:9090"
}
