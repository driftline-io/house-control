package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM contracts and helpers for coordinated full-screen alert calls (#1–#3),
 * one-time admin QR device pairing (#4), and NTP-anchored latency diagnostics (#5).
 */
object CoreAlertCallsAndPairing {
    val ALERT_CAPABILITIES: Set<String> = setOf(
        "alert_calls",
        "qr_device_pairing",
        "alert_latency_trace",
    )

    const val CMD_ALERT_ANSWER = "house_control/alert_answer"
    const val CMD_ALERT_DECLINE = "house_control/alert_decline"
    const val CMD_ALERT_HANGUP = "house_control/alert_hangup"
    const val CMD_ALERT_RUN_ACTION = "house_control/alert_run_action"

    val BLOCKED_ALERT_ACTION_DOMAINS: Set<String> = setOf(
        "homeassistant",
        "shell_command",
        "python_script",
        "hassio",
        "supervisor",
    )

    @Serializable
    enum class AlertCallState(val wire: String) {
        RINGING("ringing"),
        ANSWERED("answered"),
        DECLINED("declined"),
        MISSED("missed"),
        CANCELLED("cancelled"),
        ENDED("ended");

        val isActive: Boolean get() = this == RINGING || this == ANSWERED

        companion object {
            fun fromWire(raw: String?): AlertCallState =
                entries.firstOrNull { it.wire.equals(raw?.trim(), ignoreCase = true) } ?: ENDED
        }
    }

    @Serializable
    enum class AudioOutputRoute(val wire: String) {
        SPEAKER("speaker"),
        EARPIECE("earpiece");

        companion object {
            fun fromWire(raw: String?): AudioOutputRoute =
                if (raw.equals("earpiece", ignoreCase = true)) EARPIECE else SPEAKER
        }
    }

    data class AlertCallPreset(
        val id: String,
        val title: String,
        val icon: String,
        val accentHex: Long,
        val singleScreen: Boolean,
        val broadcast: Boolean,
        val audioOutput: AudioOutputRoute,
        val defaultBody: String,
    )

    val PRESETS: List<AlertCallPreset> = listOf(
        AlertCallPreset(
            id = "doorbell",
            title = "Doorbell",
            icon = "doorbell-video",
            accentHex = 0xFF3B82F6L,
            singleScreen = false,
            broadcast = false,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Someone is at the front door",
        ),
        AlertCallPreset(
            id = "gate",
            title = "Gate Entry",
            icon = "gate-open",
            accentHex = 0xFF14B8A6L,
            singleScreen = false,
            broadcast = false,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Visitor waiting at the gate",
        ),
        AlertCallPreset(
            id = "intrusion",
            title = "Intrusion Alert",
            icon = "shield-alert",
            accentHex = 0xFFEF4444L,
            singleScreen = false,
            broadcast = true,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Perimeter sensor triggered",
        ),
        AlertCallPreset(
            id = "water_leak",
            title = "Water Leak",
            icon = "water-alert",
            accentHex = 0xFF0EA5E9L,
            singleScreen = true,
            broadcast = true,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Moisture detected — shut off valve if needed",
        ),
        AlertCallPreset(
            id = "fire_gas",
            title = "Fire / Gas Hazard",
            icon = "fire",
            accentHex = 0xFFF97316L,
            singleScreen = true,
            broadcast = true,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Immediate safety check required",
        ),
        AlertCallPreset(
            id = "parcel",
            title = "Delivery",
            icon = "bell-ring-outline",
            accentHex = 0xFF10B981L,
            singleScreen = true,
            broadcast = false,
            audioOutput = AudioOutputRoute.SPEAKER,
            defaultBody = "Package detected at the entry",
        ),
    )

    fun presetById(id: String?): AlertCallPreset =
        PRESETS.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: PRESETS.first()

    @Serializable
    data class AlertCallAction(
        val id: String,
        val label: String,
        val kind: String,
        val icon: String = "check",
        val requiresUnlock: Boolean = false,
        val requiresCode: Boolean = false,
        val closeAfter: Boolean = false,
        val target: String = "",
    )

    @Serializable
    data class ActiveEntityChip(
        val entityId: String,
        val name: String,
        val state: String,
    )

    @Serializable
    data class AlertCallSnapshot(
        val callId: String,
        val preset: String,
        val state: AlertCallState,
        val title: String,
        val body: String,
        val cameraEntity: String = "",
        val snapshotUrl: String = "",
        val singleScreen: Boolean = false,
        val broadcast: Boolean = false,
        val audioOutput: AudioOutputRoute = AudioOutputRoute.SPEAKER,
        val answeredBy: String = "",
        val answeredByName: String = "",
        val escalated: Boolean = false,
        val activeEntities: List<ActiveEntityChip> = emptyList(),
        val actions: List<AlertCallAction> = emptyList(),
        val startedAtMs: Long = 0L,
        val traceEnabled: Boolean = false,
    )

    @Serializable
    data class AlertCallsStateSnapshot(
        val active: List<AlertCallSnapshot> = emptyList(),
        val recent: List<AlertCallSnapshot> = emptyList(),
        val updatedAtMs: Long = 0L,
    )

    fun isSensitiveAlertAction(action: AlertCallAction): Boolean {
        val k = action.kind.trim().lowercase()
        val aid = action.id.trim().lowercase()
        return action.requiresUnlock ||
            action.requiresCode ||
            k in setOf("unlock", "disarm", "open_cover", "open_garage", "garage", "lock.unlock", "alarm_control_panel.alarm_disarm", "cover.open_cover") ||
            aid in setOf("unlock", "disarm", "open_gate", "open_garage")
    }

    fun parseAlertCallsState(obj: JsonObject?): AlertCallsStateSnapshot {
        if (obj == null) return AlertCallsStateSnapshot()
        val active = (obj["active"] as? JsonArray)?.mapNotNull { el -> (el as? JsonObject)?.let(::parseAlertCallSnapshot) }.orEmpty()
        val recent = (obj["recent"] as? JsonArray)?.mapNotNull { el -> (el as? JsonObject)?.let(::parseAlertCallSnapshot) }.orEmpty()
        return AlertCallsStateSnapshot(
            active = active,
            recent = recent,
            updatedAtMs = (obj["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    data class UnifiedPushAlertEnvelope(
        val type: String,
        val callId: String = "",
        val preset: String = "doorbell",
        val title: String = "",
        val body: String = "",
        val cameraId: String = "",
        val singleScreen: Boolean = false,
        val broadcast: Boolean = false,
        val state: AlertCallState = AlertCallState.RINGING,
        val answeredByName: String = "",
        val trace: Boolean = false,
        val escalation: Boolean = false,
    )

    fun formatAnsweredElsewhereNotice(state: AlertCallState, answeredByName: String?): String = when (state) {
        AlertCallState.ANSWERED -> {
            val clean = answeredByName?.trim().orEmpty()
            if (clean.isNotEmpty()) "Answered by $clean" else "Answered on another device"
        }
        AlertCallState.DECLINED -> "Declined on all devices"
        AlertCallState.MISSED -> "Missed alert"
        AlertCallState.CANCELLED -> "Alert cancelled"
        AlertCallState.ENDED -> "Alert ended"
        AlertCallState.RINGING -> "Ringing"
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: (this[key] as? JsonPrimitive)?.content.orEmpty()

    fun parseAlertCallSnapshot(obj: JsonObject): AlertCallSnapshot? {
        val callId = obj.str("call_id").ifBlank { obj.str("id") }.trim()
        if (callId.isEmpty()) return null
        val presetId = obj.str("preset").ifBlank { "doorbell" }
        val preset = presetById(presetId)
        val activeEntities = (obj["active_entities"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val eid = o.str("entity_id").trim()
            if (eid.isEmpty()) null else ActiveEntityChip(eid, o.str("name").ifBlank { eid }, o.str("state"))
        }.orEmpty()
        val actions = (obj["actions"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val aid = o.str("id").trim()
            val label = o.str("label").trim()
            val kind = o.str("kind").trim().lowercase()
            if (aid.isEmpty() || label.isEmpty() || kind.isEmpty()) return@mapNotNull null
            AlertCallAction(
                id = aid,
                label = label,
                kind = kind,
                icon = o.str("icon").ifBlank { "check" },
                requiresUnlock = (o["requires_unlock"] as? JsonPrimitive)?.booleanOrNull == true,
                requiresCode = (o["requires_code"] as? JsonPrimitive)?.booleanOrNull == true,
                closeAfter = (o["close_after"] as? JsonPrimitive)?.booleanOrNull == true,
                target = o.str("target"),
            )
        }.orEmpty()
        return AlertCallSnapshot(
            callId = callId,
            preset = preset.id,
            state = AlertCallState.fromWire(obj.str("state").ifBlank { "ringing" }),
            title = obj.str("title").ifBlank { preset.title },
            body = obj.str("body").ifBlank { preset.defaultBody },
            cameraEntity = obj.str("camera_entity"),
            snapshotUrl = obj.str("snapshot_url"),
            singleScreen = (obj["single_screen"] as? JsonPrimitive)?.booleanOrNull ?: preset.singleScreen,
            broadcast = (obj["broadcast"] as? JsonPrimitive)?.booleanOrNull ?: preset.broadcast,
            audioOutput = AudioOutputRoute.fromWire(obj.str("audio_output").ifBlank { preset.audioOutput.wire }),
            answeredBy = obj.str("answered_by"),
            answeredByName = obj.str("answered_by_name"),
            escalated = (obj["escalated"] as? JsonPrimitive)?.booleanOrNull == true,
            activeEntities = activeEntities,
            actions = actions,
            startedAtMs = (obj["started_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            traceEnabled = (obj["trace"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    fun parseUnifiedPushEnvelope(obj: JsonObject): UnifiedPushAlertEnvelope? {
        val type = obj.str("type").trim().lowercase()
        if (type !in setOf("doorbell_ring", "alert_call", "alert_cancelled")) return null
        val presetId = obj.str("preset").ifBlank { "doorbell" }
        val preset = presetById(presetId)
        val rawState = obj.str("state").ifBlank {
            if (type == "alert_cancelled") "cancelled" else "ringing"
        }
        return UnifiedPushAlertEnvelope(
            type = type,
            callId = obj.str("call_id").trim(),
            preset = preset.id,
            title = obj.str("title").ifBlank { preset.title },
            body = obj.str("body").ifBlank { preset.defaultBody },
            cameraId = obj.str("camera_id").trim(),
            singleScreen = (obj["single_screen"] as? JsonPrimitive)?.booleanOrNull ?: preset.singleScreen,
            broadcast = (obj["broadcast"] as? JsonPrimitive)?.booleanOrNull ?: preset.broadcast,
            state = AlertCallState.fromWire(rawState),
            answeredByName = obj.str("answered_by_name").trim(),
            trace = (obj["trace"] as? JsonPrimitive)?.booleanOrNull == true,
            escalation = (obj["escalation"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    object QrDevicePairingContract {
        data class ParsedPairingUri(val baseUrl: String, val code: String)

        private val ALLOWED_SCHEMES = setOf("housecontrol", "housecontrol-debug")
        private val CODE_REGEX = Regex("^[A-Za-z0-9_-]{16,128}$")

        fun isAllowedPairingBaseUrl(raw: String): Boolean {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty() || trimmed.length > 512) return false
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (uri.userInfo != null || uri.host.isNullOrBlank()) return false
            return when (scheme) {
                "https" -> true
                "http" -> isStrictPrivateOrLocalHost(uri.host)
                else -> false
            }
        }

        private fun isStrictPrivateOrLocalHost(hostRaw: String): Boolean {
            val host = hostRaw.trim().lowercase().trim('[', ']')
            if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan")) return true
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { p ->
                if (p.isEmpty() || p.length > 3 || (p.length > 1 && p.startsWith('0'))) return false
                p.toIntOrNull()?.takeIf { it in 0..255 } ?: return false
            }
            val a = octets[0]
            val b = octets[1]
            return when {
                a == 10 -> true
                a == 172 && b in 16..31 -> true
                a == 192 && b == 168 -> true
                else -> false // Blocks loopback 127/8, link-local 169.254/16, CGNAT 100.64/10, and public IPs.
            }
        }

        fun parsePairingUri(raw: String): ParsedPairingUri? {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme !in ALLOWED_SCHEMES || !uri.host.equals("pair", ignoreCase = true)) return null
            val params = uri.rawQuery?.split('&')?.mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                val v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                k to v
            }?.toMap().orEmpty()
            val url = params["url"]?.trim()?.trimEnd('/').orEmpty()
            val code = params["code"]?.trim().orEmpty()
            if (!isAllowedPairingBaseUrl(url) || !CODE_REGEX.matches(code)) return null
            return ParsedPairingUri(baseUrl = url, code = code)
        }
    }

    object AlertLatencyMath {
        data class ClockSync(val offsetMs: Double, val syncErrorMs: Double)

        data class HopSummary(
            val totalMs: Long? = null,
            val haMs: Long? = null,
            val pushMs: Long? = null,
            val deliveryMs: Long? = null,
            val phoneMs: Long? = null,
            val openMs: Long? = null,
            val loadMs: Long? = null,
            val syncErrorMs: Long = 0L,
        )

        fun computeClockOffset(sentMonoMs: Long, receivedMonoMs: Long, serverTimeMs: Long): ClockSync {
            val safeRecv = maxOf(receivedMonoMs, sentMonoMs)
            val midpoint = (sentMonoMs + safeRecv) / 2.0
            val err = (safeRecv - sentMonoMs) / 2.0
            return ClockSync(offsetMs = serverTimeMs.toDouble() - midpoint, syncErrorMs = err)
        }

        private fun span(start: Double?, end: Double?): Long? =
            if (start != null && end != null) Math.round(end - start) else null

        fun summarizeHops(
            triggerAtMs: Long,
            pushSentAtMs: Long?,
            pushDoneAtMs: Long?,
            marksMonoMs: Map<String, Long>,
            sync: ClockSync,
        ): HopSummary {
            val anchored = marksMonoMs.mapValues { it.value.toDouble() + sync.offsetMs }
            val t0 = triggerAtMs.toDouble()
            val sent = pushSentAtMs?.toDouble()
            val done = pushDoneAtMs?.toDouble()
            val received = anchored["received"]
            val notified = anchored["notified"]
            val screen = anchored["screen"]
            val loaded = anchored["loaded"]
            return HopSummary(
                totalMs = span(t0, notified),
                haMs = span(t0, sent),
                pushMs = span(sent, done),
                deliveryMs = span(done, received),
                phoneMs = span(received, notified),
                openMs = span(notified, screen),
                loadMs = span(screen, loaded),
                syncErrorMs = Math.round(sync.syncErrorMs),
            )
        }
    }
}
