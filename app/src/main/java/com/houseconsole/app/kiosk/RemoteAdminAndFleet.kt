package com.houseconsole.app.kiosk

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

/**
 * #1 Remote Web Setup & Admin (`http://<device-ip>:2324`) + #2 Fleet Management & Remote API.
 */
@Serializable
data class RemoteAdminConfig(
    val enabled: Boolean = false,
    val port: Int = 2324,
    /** Optional bearer token required for mutating REST commands (`Authorization: Bearer <token>`). */
    val apiToken: String = "",
    val fleetGroup: String = "default",
    val allowWakeCommand: Boolean = true,
    val allowNavigateCommand: Boolean = true,
)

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

object FleetProfileMerger {
    /** Latest timestamp wins deterministically across fleet tablets. */
    fun merge(local: FleetProfile, remote: FleetProfile): FleetProfile =
        if (remote.updatedAtMs >= local.updatedAtMs) remote else local
}

data class RemoteAdminResponse(
    val statusCode: Int,
    val contentType: String,
    val body: String,
)

object RemoteAdminRouter {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun isAuthorized(authHeader: String?, config: RemoteAdminConfig): Boolean {
        val required = config.apiToken.trim()
        if (required.isEmpty()) return true
        val provided = authHeader?.trim().orEmpty()
            .removePrefix("Bearer ")
            .removePrefix("bearer ")
            .trim()
        if (provided.isEmpty()) return false
        return MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), required.toByteArray(Charsets.UTF_8))
    }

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
        onAction: (action: String, arg: String) -> Unit = { _, _ -> },
    ): RemoteAdminResponse {
        val cleanPath = path.substringBefore('?')
        if (method == "GET" && (cleanPath == "/" || cleanPath == "/index.html")) {
            return RemoteAdminResponse(200, "text/html; charset=utf-8", renderSetupHtml(deviceName, batteryPct, config.fleetGroup))
        }
        if (method == "GET" && cleanPath == "/api/status") {
            val payload = buildJsonObject {
                put("device", deviceName)
                put("fleetGroup", config.fleetGroup)
                put("batteryPct", batteryPct)
                put("ambientActive", ambientActive)
                put("theme", currentFleet.theme)
            }.toString()
            return RemoteAdminResponse(200, "application/json", payload)
        }
        if (!isAuthorized(authHeader, config)) {
            return RemoteAdminResponse(401, "application/json", """{"error":"unauthorized"}""")
        }
        return when {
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
                RemoteAdminResponse(200, "application/json", """{"ok":true,"navigate":"$target"}""")
            }
            method == "POST" && cleanPath == "/api/fleet/profile" -> {
                val parsed = runCatching { json.decodeFromString<FleetProfile>(body) }.getOrNull()
                    ?: return RemoteAdminResponse(400, "application/json", """{"error":"invalid_profile"}""")
                val merged = FleetProfileMerger.merge(currentFleet, parsed)
                onAction("fleet_profile", json.encodeToString(FleetProfile.serializer(), merged))
                RemoteAdminResponse(200, "application/json", json.encodeToString(FleetProfile.serializer(), merged))
            }
            else -> RemoteAdminResponse(404, "application/json", """{"error":"not_found"}""")
        }
    }

    fun renderSetupHtml(deviceName: String, batteryPct: Int, fleetGroup: String): String {
        val safeName = deviceName.replace("<", "&lt;").replace(">", "&gt;")
        val safeGroup = fleetGroup.replace("<", "&lt;").replace(">", "&gt;")
        return """
            <!doctype html>
            <html><head><meta charset="utf-8"><title>$safeName — House Control Admin</title>
            <style>body{background:#0b1220;color:#e5e7eb;font-family:system-ui,sans-serif;max-width:640px;margin:40px auto;padding:0 16px}
            .card{background:#111a2e;border:1px solid #24324d;border-radius:14px;padding:18px;margin-bottom:14px}
            button{background:#3b82f6;color:#fff;border:0;border-radius:10px;padding:10px 14px;cursor:pointer;margin-right:8px}</style></head>
            <body><h2>$safeName</h2>
            <div class="card"><strong>Fleet:</strong> $safeGroup &nbsp;|&nbsp; <strong>Battery:</strong> $batteryPct%</div>
            <div class="card"><button onclick="fetch('/api/wake',{method:'POST'})">Wake Screen</button>
            <button onclick="fetch('/api/dim',{method:'POST',body:'15'})">Dim 15%</button>
            <button onclick="fetch('/api/navigate',{method:'POST',body:'overview'})">Go Home</button></div>
            </body></html>
        """.trimIndent()
    }
}
