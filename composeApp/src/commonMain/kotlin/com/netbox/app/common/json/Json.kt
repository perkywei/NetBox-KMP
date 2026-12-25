package com.netbox.app.common.json

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray as KJsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject as KJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Minimal org.json-compatible API implemented with kotlinx.serialization,
 * usable from commonMain on both Android (JVM) and iOS (Kotlin/Native).
 */
class JSONObject(private val map: MutableMap<String, Any?> = LinkedHashMap()) {

    constructor(raw: String) : this(parseObject(raw))

    fun put(key: String, value: Any?): JSONObject {
        map[key] = value
        return this
    }

    fun remove(key: String): Any? = map.remove(key)
    fun has(key: String): Boolean = map.containsKey(key) && map[key] != null
    fun isNull(key: String): Boolean = map[key] == null
    fun length(): Int = map.size
    fun keys(): Iterator<String> = map.keys.iterator()

    fun opt(key: String): Any? = map[key]

    fun optString(key: String, fallback: String = ""): String {
        val v = map[key] ?: return fallback
        return when (v) {
            is String -> v
            is JsonPrimitive -> v.contentOrNull ?: fallback
            else -> v.toString()
        }
    }

    fun getString(key: String): String = optString(key)

    fun optInt(key: String, fallback: Int = 0): Int = optLong(key, fallback.toLong()).toInt()
    fun optLong(key: String, fallback: Long = 0L): Long {
        val v = map[key] ?: return fallback
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: fallback
            is JsonPrimitive -> v.longOrNull ?: v.content.toLongOrNull() ?: fallback
            else -> fallback
        }
    }

    fun optDouble(key: String, fallback: Double = 0.0): Double {
        val v = map[key] ?: return fallback
        return when (v) {
            is Number -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: fallback
            is JsonPrimitive -> v.doubleOrNull ?: fallback
            else -> fallback
        }
    }

    fun optBoolean(key: String, fallback: Boolean = false): Boolean {
        val v = map[key] ?: return fallback
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true) || (v == "1")
            is JsonPrimitive -> v.content.equals("true", ignoreCase = true) || v.content == "1"
            else -> fallback
        }
    }

    fun optJSONObject(key: String): JSONObject? = when (val v = map[key]) {
        is JSONObject -> v
        is KJsonObject -> fromKJsonObject(v)
        is String -> runCatching { JSONObject(v) }.getOrNull()
        else -> null
    }

    fun getJSONObject(key: String): JSONObject = optJSONObject(key) ?: JSONObject()

    fun optJSONArray(key: String): JSONArray? = when (val v = map[key]) {
        is JSONArray -> v
        is KJsonArray -> JSONArray.fromKJsonArray(v)
        is String -> runCatching { JSONArray(v) }.getOrNull()
        else -> null
    }

    fun getJSONArray(key: String): JSONArray = optJSONArray(key) ?: JSONArray()

    fun toKJsonElement(): JsonElement = buildJsonObject {
        map.forEach { (k, v) -> put(k, toElement(v)) }
    }

    override fun toString(): String = pretty(toKJsonElement(), 0)

    companion object {
        val NULL: Any? = null

        fun fromKJsonObject(obj: KJsonObject): JSONObject = JSONObject(
            obj.entries.associateTo(LinkedHashMap()) { (k, v) -> k to fromElement(v) },
        )

        private fun parseObject(raw: String): MutableMap<String, Any?> {
            val el = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return LinkedHashMap()
            if (el !is KJsonObject) return LinkedHashMap()
            return el.entries.associateTo(LinkedHashMap()) { (k, v) -> k to fromElement(v) }
        }
    }
}

class JSONArray(private val list: MutableList<Any?> = mutableListOf()) {

    constructor(raw: String) : this(parseArray(raw).toMutableList())
    constructor(items: Collection<Any?>) : this(items.toMutableList())

    fun put(value: Any?): JSONArray {
        list.add(value)
        return this
    }

    fun length(): Int = list.size
    fun opt(index: Int): Any? = list.getOrNull(index)

    fun optString(index: Int, fallback: String = ""): String {
        val v = list.getOrNull(index) ?: return fallback
        return when (v) {
            is String -> v
            is JsonPrimitive -> v.contentOrNull ?: fallback
            else -> v.toString()
        }
    }

    fun getString(index: Int): String = optString(index)

    fun optInt(index: Int, fallback: Int = 0): Int = optLong(index, fallback.toLong()).toInt()
    fun optLong(index: Int, fallback: Long = 0L): Long {
        val v = list.getOrNull(index) ?: return fallback
        return when (v) {
            is Number -> v.toLong()
            is String -> v.toLongOrNull() ?: fallback
            is JsonPrimitive -> v.longOrNull ?: fallback
            else -> fallback
        }
    }

    fun optBoolean(index: Int, fallback: Boolean = false): Boolean {
        val v = list.getOrNull(index) ?: return fallback
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true)
            is JsonPrimitive -> v.content.equals("true", ignoreCase = true)
            else -> fallback
        }
    }

    fun optJSONObject(index: Int): JSONObject? = when (val v = list.getOrNull(index)) {
        is JSONObject -> v
        is KJsonObject -> JSONObject.fromKJsonObject(v)
        is String -> runCatching { JSONObject(v) }.getOrNull()
        else -> null
    }

    fun optJSONArray(index: Int): JSONArray? = when (val v = list.getOrNull(index)) {
        is JSONArray -> v
        is KJsonArray -> JSONArray.fromKJsonArray(v)
        else -> null
    }

    fun toKJsonElement(): JsonElement = buildJsonArray {
        list.forEach { add(toElement(it)) }
    }

    override fun toString(): String = pretty(toKJsonElement(), 0)

    companion object {
        fun fromKJsonArray(arr: KJsonArray): JSONArray =
            JSONArray(arr.map { fromElement(it) }.toMutableList())

        private fun parseArray(raw: String): List<Any?> {
            val el = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return emptyList()
            return if (el is KJsonArray) el.map { fromElement(it) } else emptyList()
        }
    }
}

internal fun fromElement(el: JsonElement): Any? = when (el) {
    JsonNull -> null
    is KJsonObject -> JSONObject.fromKJsonObject(el)
    is KJsonArray -> JSONArray.fromKJsonArray(el)
    is JsonPrimitive -> when {
        el.isString -> el.content
        el.content == "true" -> true
        el.content == "false" -> false
        el.longOrNull != null -> el.longOrNull
        else -> el.doubleOrNull
    }
}

internal fun toElement(value: Any?): JsonElement = when (value) {
    null -> JsonNull
    is JsonElement -> value
    is JSONObject -> value.toKJsonElement()
    is JSONArray -> value.toKJsonElement()
    is String -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is Int -> JsonPrimitive(value)
    is Long -> JsonPrimitive(value)
    is Float -> JsonPrimitive(value)
    is Double -> JsonPrimitive(value)
    is Number -> JsonPrimitive(value.toDouble())
    else -> JsonPrimitive(value.toString())
}

private fun pretty(el: JsonElement, indent: Int): String = when (el) {
    JsonNull -> "null"
    is JsonPrimitive -> if (el.isString) {
        buildString {
            append('"')
            el.content.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) {
                        append("\\u")
                        val hex = "0123456789abcdef"
                        append(hex[(ch.code shr 12) and 0xF])
                        append(hex[(ch.code shr 8) and 0xF])
                        append(hex[(ch.code shr 4) and 0xF])
                        append(hex[ch.code and 0xF])
                    } else append(ch)
                }
            }
            append('"')
        }
    } else el.content

    is KJsonArray -> buildString {
        if (el.isEmpty()) {
            append("[]")
        } else {
            append("[\n")
            el.forEachIndexed { idx, item ->
                append("  ".repeat(indent + 1))
                append(pretty(item, indent + 1))
                if (idx < el.lastIndex) append(',')
                append('\n')
            }
            append("  ".repeat(indent)).append(']')
        }
    }

    is KJsonObject -> buildString {
        if (el.isEmpty()) {
            append("{}")
        } else {
            append("{\n")
            el.entries.forEachIndexed { idx, (k, v) ->
                append("  ".repeat(indent + 1))
                append(pretty(JsonPrimitive(k), indent + 1))
                append(": ")
                append(pretty(v, indent + 1))
                if (idx < el.entries.size - 1) append(',')
                append('\n')
            }
            append("  ".repeat(indent)).append('}')
        }
    }
}
