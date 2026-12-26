package com.houseconsole.app.kiosk

import com.houseconsole.app.core.LanPeerCallProtocol
import com.houseconsole.app.core.Secrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * #1 Remote Web Setup & Admin (`http://<device-ip>:2324`) + #2 Fleet Management & Remote API.
 * Hardened with fail-closed bearer auth, Keystore token isolation, RFC1918 subnet checks,
 * per-IP rate limiting + lockout, optional nonce replay ledger, fleet allowlist, and audit log.
 */
@Serializable
data class RemoteAdminConfig(
    val enabled: Boolean = false,
    val port: Int = 2324,
    /** Legacy/test-only bearer token field (stripped on shared sync; runtime prefers [RemoteAdminSecretStore]). */
    val apiToken: String = "",
    val fleetGroup: String = "default",
    val allowWakeCommand: Boolean = true,
    val allowNavigateCommand: Boolean = true,
    /** Restrict API calls strictly to RFC1918/loopback/link-local addresses. */
    val requireLanSubnet: Boolean = true,
)

/** Keystore-backed isolation helper so `remoteAdmin.apiToken` never travels through shared HA sync. */
object RemoteAdminSecretStore {
    const val SECRET_KEY = "remote_admin_api_token"

    fun load(secrets: Secrets, legacyFallback: String = ""): String =
        secrets.get(SECRET_KEY)?.trim().orEmpty().ifEmpty { legacyFallback.trim() }

    fun save(secrets: Secrets, token: String) {
        val clean = token.trim()
        if (clean.isEmpty()) secrets.delete(SECRET_KEY) else secrets.put(SECRET_KEY, clean)
    }
}

@Serializable
data class FleetProfile(
    val group: String = "default",
    val theme: String = "auto",
    val brightnessPct: Int = 80,
    val idleTimeoutSec: Int = 180,
    val quietStartHour: Int = 20,
    val quietEndHour: Int = 7,
    val updatedAtMs: Long = 0L,
)

/** Explicit field allowlist & safe range clamps for `/api/fleet/profile` mutations. */
object FleetProfilePolicy {
    private val ALLOWED_THEMES = setOf("auto", "light", "dark", "dim")
    private val GROUP_REGEX = Regex("[^a-zA-Z0-9_-]")

    fun sanitize(profile: FleetProfile): FleetProfile {
        val safeGroup = profile.group.trim().replace(GROUP_REGEX, "").take(32).ifBlank { "default" }
        val safeTheme = profile.theme.trim().lowercase().takeIf { it in ALLOWED_THEMES } ?: "auto"
        return FleetProfile(
            group = safeGroup,
            theme = safeTheme,
            brightnessPct = profile.brightnessPct.coerceIn(5, 100),
            idleTimeoutSec = profile.idleTimeoutSec.coerceIn(30, 3_600),
            quietStartHour = profile.quietStartHour.coerceIn(0, 23),
            quietEndHour = profile.quietEndHour.coerceIn(0, 23),
            updatedAtMs = profile.updatedAtMs.coerceAtLeast(0L),
        )
    }
}

object FleetProfileMerger {
    /** Latest timestamp wins deterministically across fleet tablets (after allowlist sanitization). */
    fun merge(local: FleetProfile, remote: FleetProfile): FleetProfile {
        val safeRemote = FleetProfilePolicy.sanitize(remote)
        return if (safeRemote.updatedAtMs >= local.updatedAtMs) safeRemote else local
    }
}

/** Bounded TTL replay-nonce ledger rejecting reused `X-Request-Nonce` headers. */
class NonceLedger(
    private val ttlMs: Long = 5 * 60_000L,
    private val maxEntries: Int = 512,
) {
    private val seen = LinkedHashMap<String, Long>()

    @Synchronized
    fun recordIfFresh(nonce: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = nonce.trim()
        if (clean.isEmpty()) return true
        val iter = seen.entries.iterator()
        while (iter.hasNext()) {
            val e = iter.next()
            if (nowMs - e.value > ttlMs) iter.remove()
        }
        if (seen.containsKey(clean)) return false
        seen[clean] = nowMs
        while (seen.size > maxEntries) {
            val oldest = seen.keys.firstOrNull() ?: break
            seen.remove(oldest)
        }
        return true
    }
}

/** Per-IP sliding-window rate limiter + auth-failure lockout. */
class RemoteAdminRateLimiter(
    private val maxRequestsPerWindow: Int = 60,
    private val maxAuthFailures: Int = 10,
    private val windowMs: Long = 60_000L,
    private val lockoutMs: Long = 60_000L,
) {
    private val hits = HashMap<String, ArrayDeque<Long>>()
    private val failures = HashMap<String, ArrayDeque<Long>>()
    private val lockedUntil = HashMap<String, Long>()

    @Synchronized
    fun allowRequest(ip: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val key = ip.ifBlank { "local" }
        val until = lockedUntil[key] ?: 0L
        if (nowMs < until) return false
        val q = hits.getOrPut(key) { ArrayDeque() }
        prune(q, nowMs)
        if (q.size >= maxRequestsPerWindow) return false
        q.addLast(nowMs)
        return true
    }

    @Synchronized
    fun recordAuthFailure(ip: String, nowMs: Long = System.currentTimeMillis()) {
        val key = ip.ifBlank { "local" }
        val q = failures.getOrPut(key) { ArrayDeque() }
        prune(q, nowMs)
        q.addLast(nowMs)
        if (q.size >= maxAuthFailures) {
            lockedUntil[key] = nowMs + lockoutMs
            q.clear()
        }
    }

    private fun prune(q: ArrayDeque<Long>, nowMs: Long) {
        while (q.isNotEmpty() && nowMs - q.first() > windowMs) q.removeFirst()
    }
}

data class RemoteAdminAuditEntry(
    val timestampMs: Long,
    val remoteIp: String,
    val method: String,
    val path: String,
    val statusCode: Int,
)

/** Ring-buffer audit log recording request metadata (never logs bearer tokens or raw payloads). */
class RemoteAdminAuditLog(private val capacity: Int = 100) {
    private val entries = ArrayDeque<RemoteAdminAuditEntry>()

    @Synchronized
    fun record(entry: RemoteAdminAuditEntry) {
        entries.addLast(entry)
        while (entries.size > capacity) entries.removeFirst()
    }

    @Synchronized
    fun snapshot(): List<RemoteAdminAuditEntry> = entries.toList()
}

data class RemoteAdminResponse(
    val statusCode: Int,
    val contentType: String,
    val body: String,
)

object RemoteAdminRouter {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun isAuthorized(authHeader: String?, config: RemoteAdminConfig, secretToken: String? = null): Boolean {
        val required = secretToken?.trim().orEmpty().ifEmpty { config.apiToken.trim() }
        // Fail closed: mutating/status API routes require a configured non-empty bearer token.
        if (required.isEmpty()) return false
        val provided = authHeader?.trim().orEmpty()
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .trim()
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), required.toByteArray(Charsets.UTF_8))
    }

    fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    fun handle(
        method: String,
        path: String,
        body: String,
        authHeader: String?,
        config: RemoteAdminConfig,
        deviceName: String,
        batteryPct: Int,
        ambientActive: Boolean,
        currentFleet: FleetProfile,
        remoteIp: String = "127.0.0.1",
        nonce: String? = null,
        secretToken: String? = null,
        nonceLedger: NonceLedger? = null,
        rateLimiter: RemoteAdminRateLimiter? = null,
        auditLog: RemoteAdminAuditLog? = null,
        nowMs: Long = System.currentTimeMillis(),
        onAction: (action: String, arg: String) -> Unit = { _, _ -> },
    ): RemoteAdminResponse {
        val cleanPath = path.substringBefore('?')
        fun finish(res: RemoteAdminResponse): RemoteAdminResponse {
            auditLog?.record(RemoteAdminAuditEntry(nowMs, remoteIp, method, cleanPath, res.statusCode))
            return res
        }

        if (config.requireLanSubnet && !LanPeerCallProtocol.isAllowedLanAddress(remoteIp)) {
            return finish(RemoteAdminResponse(403, "application/json", """{"error":"lan_only"}"""))
        }
        if (rateLimiter != null && !rateLimiter.allowRequest(remoteIp, nowMs)) {
            return finish(RemoteAdminResponse(429, "application/json", """{"error":"rate_limited"}"""))
        }
        if (method == "GET" && (cleanPath == "/" || cleanPath == "/index.html")) {
            return finish(RemoteAdminResponse(200, "text/html; charset=utf-8", renderSetupHtml(deviceName, batteryPct, config.fleetGroup)))
        }
        // Fail closed for ALL /api/* routes (including /api/status)
        if (!isAuthorized(authHeader, config, secretToken)) {
            rateLimiter?.recordAuthFailure(remoteIp, nowMs)
            return finish(RemoteAdminResponse(401, "application/json", """{"error":"unauthorized"}"""))
        }
        if (!nonce.isNullOrBlank() && nonceLedger != null && !nonceLedger.recordIfFresh(nonce, nowMs)) {
            return finish(RemoteAdminResponse(409, "application/json", """{"error":"replayed_nonce"}"""))
        }
        if (method == "GET" && cleanPath == "/api/status") {
            val payload = buildJsonObject {
                put("device", deviceName)
                put("fleetGroup", config.fleetGroup)
                put("batteryPct", batteryPct)
                put("ambientActive", ambientActive)
                put("theme", currentFleet.theme)
            }.toString()
            return finish(RemoteAdminResponse(200, "application/json", payload))
        }
        return finish(
            when {
                method == "POST" && cleanPath == "/api/wake" && config.allowWakeCommand -> {
                    onAction("wake", "")
                    RemoteAdminResponse(200, "application/json", """{"ok":true,"action":"wake"}""")
                }
                method == "POST" && cleanPath == "/api/dim" -> {
                    val pct = body.filter(Char::isDigit).toIntOrNull()?.coerceIn(1, 100) ?: 15
                    onAction("dim", pct.toString())
                    RemoteAdminResponse(200, "application/json", """{"ok":true,"brightnessPct":$pct}""")
                }
                method == "POST" && cleanPath == "/api/navigate" && config.allowNavigateCommand -> {
                    val target = body.trim().take(40).ifBlank { "overview" }
                    onAction("navigate", target)
                    val payload = buildJsonObject {
                        put("ok", true)
                        put("navigate", target)
                    }.toString()
                    RemoteAdminResponse(200, "application/json", payload)
                }
                method == "POST" && cleanPath == "/api/fleet/profile" -> {
                    val parsed = runCatching { json.decodeFromString<FleetProfile>(body) }.getOrNull()
                        ?: return finish(RemoteAdminResponse(400, "application/json", """{"error":"invalid_profile"}"""))
                    val merged = FleetProfileMerger.merge(currentFleet, parsed)
                    val encoded = json.encodeToString(FleetProfile.serializer(), merged)
                    onAction("fleet_profile", encoded)
                    RemoteAdminResponse(200, "application/json", encoded)
                }
                else -> RemoteAdminResponse(404, "application/json", """{"error":"not_found"}""")
            },
        )
    }

    fun renderSetupHtml(deviceName: String, batteryPct: Int, fleetGroup: String): String {
        val safeName = escapeHtml(deviceName)
        val safeGroup = escapeHtml(fleetGroup)
        return """
            <!doctype html>
            <html><head><meta charset="utf-8"><title>$safeName — House Control Admin</title>
            <style>body{background:#0b1220;color:#e5e7eb;font-family:system-ui,sans-serif;max-width:640px;margin:40px auto;padding:0 16px}
            .card{background:#111a2e;border:1px solid #24324d;border-radius:14px;padding:18px;margin-bottom:14px}
            button{background:#3b82f6;color:#fff;border:0;border-radius:10px;padding:10px 14px;cursor:pointer;margin-right:8px}</style></head>
            <body><h2>$safeName</h2>
            <div class="card"><strong>Fleet:</strong> $safeGroup &nbsp;|&nbsp; <strong>Battery:</strong> $batteryPct%</div>
            <div class="card"><input id="tok" type="password" placeholder="API token" style="padding:8px;border-radius:8px;border:1px solid #24324d;background:#0b1220;color:#fff;margin-right:8px"/>
            <button onclick="send('/api/wake')">Wake Screen</button>
            <button onclick="send('/api/dim','15')">Dim 15%</button>
            <button onclick="send('/api/navigate','overview')">Go Home</button></div>
            <script>function send(u,b){const t=document.getElementById('tok').value;fetch(u,{method:'POST',headers:{'Authorization':'Bearer '+t},body:b||''});}</script>
            </body></html>
        """.trimIndent()
    }
}
