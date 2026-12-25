package com.netbox.app.backend

import com.netbox.app.common.AppFile
import com.netbox.app.common.json.JSONArray
import com.netbox.app.common.json.JSONObject

/**
 * EasyTier runtime helpers for the iOS Network Extension path.
 *
 * On iOS there is no process spawning, so the embedded EasyTier Rust static library runs
 * inside NetBoxTunnel.appex in `no_tun` mode and exposes a loopback SOCKS5 port. The app
 * only prepares patched TOML configs plus a manifest that the extension reads, and Mihomo
 * (which owns the utun device) routes EasyTier subnets to that SOCKS5 proxy.
 */
object IosEasyTier {
    const val VERSION = "v2.7.2"
    const val PRIMARY_SOCKS_PORT = 15889
    private const val SOCKS_PORT_STEP = 2
    const val MANIFEST_NAME = "easytier_manifest.json"

    const val MODE_MIHOMO = "mihomo"
    const val MODE_EASYTIER_ONLY = "easytier_only"

    /** Minimal Mihomo config used when only EasyTier subnets are tunnelled. */
    const val MINIMAL_MIHOMO_YAML = """mixed-port: 7890
external-controller: 127.0.0.1:9090
mode: rule
log-level: info
proxies: []
rules:
  - MATCH,DIRECT
"""

    data class RuntimeInstance(
        val name: String,
        val toml: String,
        val socksPort: Int,
        val cidrs: List<String>,
    )

    data class RuntimeBuild(
        val instances: List<RuntimeInstance>,
        val socksPort: Int,
        val cidrs: List<String>,
    )

    data class Manifest(
        val mode: String,
        val instanceNames: List<String>,
        val socksPort: Int,
        val cidrs: List<String>,
    )

    fun manifestFile(): AppFile = AppFile(CommonStore.runDir(), MANIFEST_NAME)

    /** Returns (name, rawToml) for every enabled EasyTier network, sorted by name. */
    fun enabledNetworks(): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        CommonStore.easyTierDir().listFiles()
            .filter { it.isFile() && it.name.endsWith(".toml") && !it.name.endsWith(".disabled.toml") }
            .sortedBy { it.name.lowercase() }
            .forEach { f ->
                val name = f.name.removeSuffix(".toml")
                if (name.isNotBlank()) {
                    val raw = runCatching { f.readText() }.getOrDefault("")
                    out.add(name to raw)
                }
            }
        return out
    }

    fun build(requestedNames: Collection<String>?, lowPower: Boolean): RuntimeBuild {
        val all = enabledNetworks()
        val wanted = requestedNames?.toSet()
        val selected = if (wanted == null) all else all.filter { wanted.contains(it.first) }
        val instances = mutableListOf<RuntimeInstance>()
        selected.forEachIndexed { idx, (name, raw) ->
            val socksPort = PRIMARY_SOCKS_PORT + idx * SOCKS_PORT_STEP
            val patched = patchToml(raw, name, socksPort, lowPower)
            instances.add(RuntimeInstance(name, patched, socksPort, extractCidrs(patched)))
        }
        val allCidrs = linkedSetOf<String>()
        instances.forEach { allCidrs.addAll(it.cidrs) }
        return RuntimeBuild(
            instances = instances,
            socksPort = if (instances.isEmpty()) 0 else instances.first().socksPort,
            cidrs = allCidrs.toList().sorted(),
        )
    }

    private fun tomlString(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }

    /**
     * Patches a user TOML for in-process, no-TUN embedding:
     * - unique `instance_name`
     * - loopback `socks5_proxy`
     * - `[flags] no_tun = true` (+ low-power thread/latency flags)
     */
    fun patchToml(rawToml: String, instanceName: String, socksPort: Int, lowPower: Boolean): String {
        var text = rawToml.replace("\r\n", "\n")
        text = upsertTopKey(text, "instance_name", tomlString(instanceName))
        text = upsertTopKey(text, "socks5_proxy", tomlString("socks5://127.0.0.1:$socksPort"))

        val flagsHeader = Regex("""(?m)^\s*\[flags]\s*$""")
        val desiredFlags = buildList {
            add("no_tun = true")
            if (lowPower) {
                add("multi_thread = false")
                add("latency_first = false")
            }
        }
        val dottedFlags = Regex("""(?m)^\s*flags\.[A-Za-z_]+\s*=""").containsMatchIn(text)
        if (dottedFlags && !flagsHeader.containsMatchIn(text)) {
            desiredFlags.forEach { kv ->
                val key = kv.substringBefore("=").trim()
                val value = kv.substringAfter("=").trim()
                text = upsertTopKey(text, "flags.$key", value)
            }
        } else if (flagsHeader.containsMatchIn(text)) {
            desiredFlags.forEach { kv ->
                val key = kv.substringBefore("=").trim()
                val re = Regex("""(?m)^\s*${Regex.escape(key)}\s*=.*$""")
                if (re.containsMatchIn(text)) {
                    text = text.replace(re, kv)
                } else {
                    val m = flagsHeader.find(text)!!
                    text = text.substring(0, m.range.last + 1) + "\n" + kv + text.substring(m.range.last + 1)
                }
            }
        } else {
            text = text.trimEnd() + "\n\n[flags]\n" + desiredFlags.joinToString("\n") + "\n"
        }
        return text
    }

    private fun upsertTopKey(text: String, key: String, valueLiteral: String): String {
        val sectionIdx = Regex("""(?m)^\s*\[""").find(text)?.range?.first ?: text.length
        val head = text.substring(0, sectionIdx)
        val tail = text.substring(sectionIdx)
        val re = Regex("""(?m)^\s*${Regex.escape(key)}\s*=.*$""")
        val updatedHead = if (re.containsMatchIn(head)) {
            re.replace(head) { "$key = $valueLiteral" }
        } else {
            val trimmed = head.trimEnd()
            if (trimmed.isEmpty()) "$key = $valueLiteral\n" else "$trimmed\n$key = $valueLiteral\n"
        }
        if (tail.isEmpty()) return updatedHead
        val sep = if (updatedHead.endsWith("\n")) "\n" else "\n\n"
        return updatedHead + sep + tail.trimStart('\n')
    }

    private val ipv4Regex = Regex("""(?m)^\s*ipv4\s*=\s*"([^"]+)"""")
    private val cidrRegex = Regex("""(?m)^\s*cidr\s*=\s*"([^"]+)"""")

    fun extractCidrs(toml: String): List<String> {
        val out = linkedSetOf<String>()
        ipv4Regex.findAll(toml).forEach { m -> normalizeIpv4Cidr(m.groupValues[1], 24)?.let { out.add(it) } }
        cidrRegex.findAll(toml).forEach { m -> normalizeIpv4Cidr(m.groupValues[1], 24)?.let { out.add(it) } }
        return out.toList()
    }

    /** Mirrors Android's LocalEasyTierManager.normalizeIpv4Cidr. */
    fun normalizeIpv4Cidr(raw: String, defaultPrefix: Int = 24): String? {
        val trimmed = raw.trim().trim('"', '\'', '[', ']')
        if (trimmed.isBlank() || trimmed == "-") return null
        val parts = trimmed.split('/')
        if (parts.size > 2) return null
        val ipStr = parts[0].trim()
        val prefix = if (parts.size == 2) parts[1].trim().toIntOrNull() ?: return null else defaultPrefix
        if (prefix !in 1..32) return null
        val octets = ipStr.split('.')
        if (octets.size != 4) return null
        val nums = octets.map { it.toIntOrNull() ?: return null }
        if (nums.any { it !in 0..255 }) return null
        if (nums[0] == 127) return null
        if (nums[0] == 0 && nums[1] == 0 && nums[2] == 0 && nums[3] == 0) return null
        val ipInt = (nums[0] shl 24) or (nums[1] shl 16) or (nums[2] shl 8) or nums[3]
        val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
        val netInt = ipInt and mask
        val netStr = "${(netInt ushr 24) and 0xFF}.${(netInt ushr 16) and 0xFF}.${(netInt ushr 8) and 0xFF}.${netInt and 0xFF}"
        return "$netStr/$prefix"
    }

    fun writeManifest(
        build: RuntimeBuild,
        mode: String,
        magicDnsLink: Boolean,
        magicDnsSuffix: String,
        extraCidrs: List<String> = emptyList(),
    ) {
        val cidrSet = linkedSetOf<String>()
        cidrSet.addAll(build.cidrs)
        extraCidrs.forEach { extra -> normalizeIpv4Cidr(extra, 24)?.let { cidrSet.add(it) } ?: cidrSet.add(extra) }

        val root = JSONObject()
            .put("mode", mode)
            .put("primarySocksPort", build.socksPort)
            .put("magicDnsLink", magicDnsLink)
            .put("magicDnsSuffix", magicDnsSuffix.trim().removePrefix(".").ifBlank { "et.net" })

        val cidrArr = JSONArray()
        cidrSet.forEach { cidrArr.put(it) }
        root.put("cidrs", cidrArr)

        val instArr = JSONArray()
        build.instances.forEach { inst ->
            instArr.put(JSONObject().put("name", inst.name).put("toml", inst.toml))
            runCatching {
                AppFile(CommonStore.runDir(), "easytier_${CommonStore.safeName(inst.name)}.toml").writeText(inst.toml)
            }
        }
        root.put("instances", instArr)

        manifestFile().writeText(root.toString())
    }

    fun clearManifest() {
        runCatching { manifestFile().delete() }
        runCatching {
            CommonStore.runDir().listFiles()
                .filter { it.isFile() && it.name.startsWith("easytier_") && it.name.endsWith(".toml") }
                .forEach { it.delete() }
        }
    }

    fun readManifest(): Manifest? = runCatching {
        val f = manifestFile()
        if (!f.exists()) return@runCatching null
        val o = JSONObject(f.readText())
        val names = o.optJSONArray("instances")?.let { arr ->
            List(arr.length()) { i -> arr.optJSONObject(i)?.optString("name").orEmpty() }
                .filter { it.isNotBlank() }
        }.orEmpty()
        val cidrs = o.optJSONArray("cidrs")?.let { arr ->
            List(arr.length()) { i -> arr.optString(i) }.filter { it.isNotBlank() }
        }.orEmpty()
        Manifest(
            mode = o.optString("mode", MODE_MIHOMO).ifBlank { MODE_MIHOMO },
            instanceNames = names,
            socksPort = o.optInt("primarySocksPort", 0),
            cidrs = cidrs,
        )
    }.getOrNull()
}
