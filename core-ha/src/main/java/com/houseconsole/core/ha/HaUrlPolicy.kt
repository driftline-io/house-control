package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/**
 * Shared Home Assistant URL normalization, RFC1918/ULA LAN detection, strict origin equality
 * (rejecting embedded userinfo spoofing), and HA `/manifest.json` verification used across
 * Android phone/tablet (`:app`), Google TV (`:tv`), and Wear OS (`:wear`).
 */
object HaUrlPolicy {
    fun normalizeUrl(raw: String, defaultHttps: Boolean): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        if ("://" in trimmed &&
            !trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return ""
        }
        val withScheme = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            val scheme = if (defaultHttps && !isLocalHost(trimmed.substringBefore('/').substringBefore(':'))) {
                "https"
            } else {
                "http"
            }
            "$scheme://$trimmed"
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return ""
        val scheme = uri.scheme?.lowercase() ?: return ""
        if (scheme != "http" && scheme != "https") return ""
        val host = uri.host?.lowercase() ?: return ""
        if (scheme == "http" && !isLocalHost(host)) {
            return withScheme.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")
        }
        return withScheme
    }

    fun isLocalAddress(urlOrHost: String): Boolean {
        val trimmed = urlOrHost.trim()
        if (trimmed.isBlank() || trimmed.any { it.isWhitespace() }) return false
        val host = runCatching {
            val candidate = if ("://" in trimmed) trimmed else "http://$trimmed"
            val uri = URI(candidate)
            if (!uri.userInfo.isNullOrEmpty()) return false
            uri.host
        }.getOrNull() ?: return false
        return isLocalHost(host)
    }

    fun isLocalHost(hostRaw: String): Boolean {
        val clean = hostRaw.trim().trim('[', ']').lowercase()
        val h = if (clean.startsWith("::ffff:") && '.' in clean) clean.removePrefix("::ffff:") else clean
        if (h.isBlank() || h.any { it.isWhitespace() }) return false
        if (h == "localhost" || h == "::1" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal")) {
            return true
        }
        if ('.' !in h && ':' !in h) return true
        if (isLocalIpv6Host(h)) return true
        val parts = h.split('.')
        if (parts.size == 4) {
            val octets = parts.map { p ->
                if (p.isEmpty() || p.length > 3 || (p.length > 1 && p.startsWith('0'))) return@map null
                p.toIntOrNull()
            }
            if (octets.all { it != null && it in 0..255 }) {
                val a = octets[0]!!
                val b = octets[1]!!
                if (a == 10 || a == 127) return true
                if (a == 192 && b == 168) return true
                if (a == 172 && b in 16..31) return true
                if (a == 169 && b == 254) return true
            }
        }
        return false
    }

    fun originKey(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            scheme == "http" -> 80
            else -> return null
        }
        return "$scheme://$host:$port"
    }

    fun isSameOrigin(a: String, b: String): Boolean {
        val oa = originKey(a) ?: return false
        val ob = originKey(b) ?: return false
        return oa == ob
    }

    fun toWebSocketUrl(baseUrl: String): String {
        val clean = baseUrl.trimEnd('/')
        val wsBase = when {
            clean.startsWith("https://", ignoreCase = true) -> "wss://" + clean.drop(8)
            clean.startsWith("http://", ignoreCase = true) -> "ws://" + clean.drop(7)
            else -> "wss://$clean"
        }
        return "$wsBase/api/websocket"
    }

    /** Validates that `/manifest.json` belongs to Home Assistant before sending credentials. */
    fun isValidHaManifest(contentType: String?, body: String): Boolean {
        if (body.isBlank() || body.length > 64_000) return false
        if (contentType != null && !contentType.contains("json", ignoreCase = true) && !contentType.contains("manifest", ignoreCase = true)) {
            return false
        }
        val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return false
        val name = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
        val shortName = (obj["short_name"] as? JsonPrimitive)?.content.orEmpty()
        val startUrl = (obj["start_url"] as? JsonPrimitive)?.content.orEmpty()
        val isHa = name.contains("Home Assistant", ignoreCase = true) || shortName.equals("Assistant", ignoreCase = true)
        return isHa && startUrl.isNotBlank()
    }

    /** Matches IPv6 ULA (`fc00::/7`) and link-local (`fe80::/10`) literals without misclassifying DNS hostnames. */
    private fun isLocalIpv6Host(raw: String): Boolean {
        val clean = raw.substringBefore('%').lowercase()
        if (':' !in clean) return false
        if (!clean.all { it in "0123456789abcdef:" }) return false
        val firstHextet = clean.substringBefore(':')
        if (firstHextet.isEmpty() || firstHextet.length > 4) return false
        val value = firstHextet.toIntOrNull(16) ?: return false
        return (value in 0xFC00..0xFDFF) || ((value and 0xFFC0) == 0xFE80)
    }
}
