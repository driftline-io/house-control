package com.houseconsole.app.assistant

import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/* -------------------------------------------------------------------------- */
/* FEED MODEL                                                                 */
/* -------------------------------------------------------------------------- */

/** Every kind of thing the house can tell you, in rough order of urgency. */
enum class FeedKind(val label: String, val adultOnly: Boolean = false) {
    WELLBEING("Wellbeing"),
    RHYTHM("Family rhythm"),
    SEVERE_WEATHER("Weather"),
    SENTINEL("Something unusual"),
    OVERSIGHT("Second pair of eyes", adultOnly = true),
    ARRIVAL("Arriving"),
    LEAVING("Leaving soon"),
    FOLLOW_ME("Follow-me comfort", adultOnly = true),
    APPLIANCE("Appliances"),
    AUTO_DONE("Handled for you"),
    COMFORT("Comfort referee", adultOnly = true),
    BRIEF("Daily brief"),
    SLEEP("Sleep coach"),
    DIGEST("Weekly digest", adultOnly = true),
    MAINTENANCE("Home admin", adultOnly = true),
    BATTERY("Device batteries", adultOnly = true),
    ON_THIS_DAY("On this day"),
}

/**
 * One action on a feed item. Either service [calls] to run, or a [handler] string the UI resolves
 * ("maintenance_done:<id>", "open:rhythm", "open:digest", "open:admin",
 *  "message_person:<notifyService>|<message>", "announce_area:<areaId>|<message>").
 */
data class FeedAction(
    val label: String,
    val calls: List<ServiceCallSpec> = emptyList(),
    val autonomyKey: String? = null,
    val handler: String? = null,
)

data class FeedItem(
    val id: String,
    val kind: FeedKind,
    val title: String,
    val detail: String,
    val why: String,
    val priority: Int,
    val icon: String,
    val severity: String = "info", // "urgent", "warn", "info", "good"
    val actions: List<FeedAction> = emptyList(),
    val dismissible: Boolean = true,
    /** Set by the ranker when this item's action has earned an autonomy offer. */
    val autonomyOffer: String? = null,
    /** Send a push to family phones when the house brain sees this (deduped by id). */
    val notify: Boolean = false,
)

/* -------------------------------------------------------------------------- */
/* AUTONOMY LADDER                                                            */
/* -------------------------------------------------------------------------- */

object Autonomy {
    const val SUGGEST = 0
    const val AUTO = 1
    const val SILENT = 2

    /** Actions the house may ever be trusted to do on its own (never unlocking, never emergencies, never cooking). */
    val ELIGIBLE: Map<String, String> = linkedMapOf(
        "storm_secure" to "Close skylights & blinds before storms",
        "ac_skylight_close" to "Close skylights while the AC runs",
        "ac_open_off" to "Turn off AC fighting an open door/window",
        "heat_precool" to "Pre-cool & shade on heatwave days",
        "smoke_seal" to "Seal up & run purifiers when air quality is poor",
        "followme_setback" to "Set back AC in empty rooms",
        "followme_off" to "Turn off AC in long-empty rooms",
        "garage_close_night" to "Close the garage late at night",
        "sun_glare_lower" to "Lower blinds against afternoon sun",
        "away_sweep" to "Lock up & switch off when everyone's away",
        "evening_sweep" to "Evening lock-up & lights off",
        "plan_precool" to "Today's plan: pre-cool",
        "plan_preheat" to "Today's plan: pre-heat",
        "plan_shade" to "Today's plan: afternoon blind shade",
        "plan_arrival_lights" to "Today's plan: arrival lights",
        "plan_bedtime" to "Today's plan: bedtime sweep",
    )

    fun label(level: Int) = when (level) {
        AUTO -> "Auto + tell me"
        SILENT -> "Silent"
        else -> "Suggest"
    }

    fun isEligible(key: String?) = key != null && key in ELIGIBLE
}

/* -------------------------------------------------------------------------- */
/* FEEDBACK & RANKING                                                         */
/* -------------------------------------------------------------------------- */

@Serializable
data class FeedbackState(
    /** item id -> dismissed-at ms. */
    val dismissed: Map<String, Long> = emptyMap(),
    /** feed kind name -> "not useful" timestamps. */
    val notUseful: Map<String, List<Long>> = emptyMap(),
    /** autonomy key -> accepted-at timestamps. */
    val accepts: Map<String, List<Long>> = emptyMap(),
    /** autonomy key -> offer declined at. */
    val declinedOffers: Map<String, Long> = emptyMap(),
)

object FeedRanker {
    private const val DAY = 24 * 3_600_000L
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** How long a kind is silenced after "Not useful": 1st → 3 days, 2nd → 14 days, 3rd+ → 60 days. */
    fun kindSnoozedUntil(kind: FeedKind, state: FeedbackState, nowMs: Long): Long {
        val recent = state.notUseful[kind.name].orEmpty().filter { nowMs - it < 90 * DAY }.sorted()
        if (recent.isEmpty()) return 0L
        val last = recent.last()
        val span = when (recent.size) { 1 -> 3 * DAY; 2 -> 14 * DAY; else -> 60 * DAY }
        return last + span
    }

    fun shouldOfferAutonomy(key: String?, state: FeedbackState, autonomy: Map<String, Int>, nowMs: Long): Boolean {
        if (!Autonomy.isEligible(key)) return false
        if ((autonomy[key] ?: Autonomy.SUGGEST) > Autonomy.SUGGEST) return false
        val declined = state.declinedOffers[key]
        if (declined != null && nowMs - declined < 30 * DAY) return false
        val accepts = state.accepts[key].orEmpty().count { nowMs - it < 30 * DAY }
        return accepts >= 3
    }

    /** How long an acknowledged ("Got it" / X) dismissal stays hidden without penalizing the category. */
    fun dismissWindowMs(kind: FeedKind): Long = when (kind) {
        FeedKind.SEVERE_WEATHER,
        FeedKind.BRIEF,
        FeedKind.DIGEST,
        FeedKind.BATTERY,
        FeedKind.ON_THIS_DAY,
        -> DAY
        else -> 12 * 3_600_000L
    }

    fun isDismissed(item: FeedItem, state: FeedbackState, nowMs: Long): Boolean {
        val ts = state.dismissed[item.id] ?: return false
        return nowMs - ts < dismissWindowMs(item.kind)
    }

    fun rank(
        items: List<FeedItem>,
        state: FeedbackState,
        autonomy: Map<String, Int>,
        nowMs: Long,
        kidMode: Boolean = false,
    ): List<FeedItem> = items
        .asSequence()
        .filter { item -> !isDismissed(item, state, nowMs) }
        .filter { !(kidMode && it.kind.adultOnly) }
        .filter { it.priority >= 90 || kindSnoozedUntil(it.kind, state, nowMs) <= nowMs }
        .distinctBy { it.id }
        .map { item ->
            val offerKey = item.actions.firstOrNull { shouldOfferAutonomy(it.autonomyKey, state, autonomy, nowMs) }?.autonomyKey
            item.copy(autonomyOffer = offerKey)
        }
        .sortedWith(compareByDescending<FeedItem> { score(it, state, nowMs) }.thenBy { it.id })
        .toList()

    private fun score(item: FeedItem, state: FeedbackState, nowMs: Long): Double {
        val noise = state.notUseful[item.kind.name].orEmpty().count { nowMs - it < 90 * DAY }
        val sev = when (item.severity) { "urgent" -> 30; "warn" -> 10; else -> 0 }
        return (item.priority + sev) / (1.0 + 0.35 * noise)
    }

    fun withDismiss(state: FeedbackState, id: String, nowMs: Long) = state.copy(
        dismissed = (state.dismissed + (id to nowMs)).filterValues { nowMs - it < 2 * DAY },
    )

    fun withNotUseful(state: FeedbackState, kind: FeedKind, id: String, nowMs: Long) = state.copy(
        notUseful = state.notUseful + (kind.name to (state.notUseful[kind.name].orEmpty() + nowMs).takeLast(10)),
        dismissed = state.dismissed + (id to nowMs),
    )

    fun withAccept(state: FeedbackState, key: String?, nowMs: Long): FeedbackState {
        if (key == null) return state
        return state.copy(accepts = state.accepts + (key to (state.accepts[key].orEmpty() + nowMs).filter { nowMs - it < 60 * DAY }.takeLast(20)))
    }

    fun withDeclinedOffer(state: FeedbackState, key: String, nowMs: Long) = state.copy(declinedOffers = state.declinedOffers + (key to nowMs))
}

/* -------------------------------------------------------------------------- */
/* SERIALIZABLE CALLS (for cross-device undo + widget one-button)             */
/* -------------------------------------------------------------------------- */

@Serializable
data class CallSpec(val domain: String, val service: String, val entityId: String, val dataJson: String = "{}") {
    fun toSpec(): ServiceCallSpec = ServiceCallSpec(
        domain,
        service,
        entityId,
        runCatching { Json.parseToJsonElement(dataJson) as JsonObject }.getOrDefault(JsonObject(emptyMap())),
    )

    companion object {
        fun from(s: ServiceCallSpec) = CallSpec(s.domain, s.service, s.entityId, s.data.toString())
    }
}

@Serializable
data class AssistantLogEntry(
    val ts: Long,
    val kind: String, // "auto", "plan", "flow", "circadian", "vacation", "energy", "promise", "hold", "notify", "accepted", "anomaly", "emergency", "arrival", "appliance"
    val title: String,
    val savedDollars: Double = 0.0,
    /** Stable deduplication / cross-device sync identifier. */
    val id: String = "",
    /** Plain-English explanation of WHY the House Brain did this (trigger, sensor readings, rule, schedule). */
    val reason: String = "",
    /** Concise human-readable summary of exact device actions taken. */
    val actions: List<String> = emptyList(),
    /** HA entity IDs touched or observed, used for search, room lookup, and 3D jump. */
    val entityIds: List<String> = emptyList(),
    /** Optional area/room name where this happened. */
    val areaName: String = "",
    /** Device name that recorded/executed this action (e.g. "Wall Tablet"). */
    val device: String = "",
    /** True when the House Brain acted autonomously without a manual tap. */
    val autonomous: Boolean = false,
    /** Optional snapshot-restore calls allowing 1-tap Undo directly from the Brain Log. */
    val undo: List<CallSpec> = emptyList(),
) {
    /** Stable identity used for union-merging logs across devices and HA storage. */
    fun stableKey(): String = id.ifBlank { "${ts / 1000L}|$kind|$title" }
}

@Serializable
data class BrainLogDocument(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val entries: List<AssistantLogEntry> = emptyList(),
)

/**
 * Shared persistence, merging, and human-readable formatting helpers for the House Brain Activity Log.
 * Stored in Home Assistant's hidden Lovelace storage (`url_path = "house-console-brain-log"`,
 * `show_in_sidebar = false`, `require_admin = false`) so every Android tablet, Android phone,
 * and iOS device in the household sees when the House Brain acted and why — even after HA restarts.
 */
object BrainLogSync {
    const val HA_STORAGE_URL_PATH = "house-console-brain-log"
    const val HA_DOC_KEY = "house_console_brain_log"
    const val MAX_REMOTE_ENTRIES = 300
    private const val UNDO_KEEP_MS = 24 * 3_600_000L
    private const val MAX_UNDO_CALLS = 12

    val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun kindLabel(kind: String): String = when (kind) {
        "auto" -> "Auto"
        "plan" -> "Day plan"
        "flow" -> "Flow"
        "circadian" -> "Circadian"
        "vacation" -> "Vacation"
        "energy" -> "Energy"
        "promise" -> "Promise"
        "hold" -> "Hold"
        "notify" -> "Alert"
        "accepted" -> "Accepted"
        "anomaly" -> "Sentinel"
        "emergency" -> "Emergency"
        "arrival" -> "Arrival"
        "appliance" -> "Appliance"
        else -> kind.replaceFirstChar { it.uppercase() }
    }

    /** True when this entry represents the House Brain actively doing something (not a passive observation or manual tap). */
    fun isBrainAction(entry: AssistantLogEntry): Boolean =
        entry.autonomous || entry.kind in setOf("auto", "plan", "circadian", "vacation", "energy", "promise", "hold", "notify")

    fun mergeLogs(
        local: List<AssistantLogEntry>,
        remote: List<AssistantLogEntry>,
        maxKeep: Int = 3000,
    ): List<AssistantLogEntry> {
        val byKey = LinkedHashMap<String, AssistantLogEntry>()
        fun offer(e: AssistantLogEntry) {
            val k = e.stableKey()
            val cur = byKey[k]
            if (cur == null) {
                byKey[k] = e
            } else {
                // Keep whichever copy has richer metadata (reason / actions / undo / newer ts)
                val curScore = (if (cur.reason.isNotBlank()) 4 else 0) + cur.actions.size + cur.undo.size + (if (cur.device.isNotBlank()) 1 else 0)
                val newScore = (if (e.reason.isNotBlank()) 4 else 0) + e.actions.size + e.undo.size + (if (e.device.isNotBlank()) 1 else 0)
                if (newScore > curScore || (newScore == curScore && e.ts >= cur.ts)) {
                    byKey[k] = e
                }
            }
        }
        remote.forEach(::offer)
        local.forEach(::offer)
        return byKey.values
            .sortedBy { it.ts }
            .takeLast(maxKeep)
    }

    fun buildLovelaceDoc(
        entries: List<AssistantLogEntry>,
        updatedAt: Long = System.currentTimeMillis(),
    ): JsonObject {
        val compact = entries
            .sortedBy { it.ts }
            .takeLast(MAX_REMOTE_ENTRIES)
            .map { e ->
                val keepUndo = updatedAt - e.ts <= UNDO_KEEP_MS
                e.copy(
                    id = e.stableKey(),
                    actions = e.actions.take(16),
                    entityIds = e.entityIds.take(16),
                    undo = if (keepUndo) e.undo.take(MAX_UNDO_CALLS) else emptyList(),
                )
            }
        val payload = BrainLogDocument(version = 1, updatedAt = updatedAt, entries = compact)
        return buildJsonObject {
            put("title", "House Console Brain Log")
            put("views", JsonArray(emptyList()))
            put(HA_DOC_KEY, syncJson.encodeToJsonElement(payload))
        }
    }

    fun parseFromLovelaceDoc(doc: JsonObject): List<AssistantLogEntry> {
        val raw = doc[HA_DOC_KEY] ?: return emptyList()
        val parsed = runCatching {
            when (raw) {
                is JsonObject -> syncJson.decodeFromString<BrainLogDocument>(raw.toString())
                is JsonPrimitive -> if (raw.isString && raw.content.isNotBlank()) {
                    syncJson.decodeFromString<BrainLogDocument>(raw.content)
                } else null
                else -> null
            }
        }.getOrNull() ?: return emptyList()
        return parsed.entries
    }

    /** Formats HA service calls into crisp, human-readable action summaries for the Brain Log. */
    fun describeServiceCalls(calls: List<ServiceCallSpec>, entities: Map<String, Entity>): List<String> {
        return calls.map { c ->
            val name = entities[c.entityId]?.name
                ?.takeIf { it.isNotBlank() }
                ?: c.entityId.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() }
            when (c.domain) {
                "light" -> when (c.service) {
                    "turn_off" -> "Turn off $name"
                    "turn_on" -> {
                        val k = (c.data["color_temp_kelvin"] as? JsonPrimitive)?.intOrNull
                        val bri255 = (c.data["brightness"] as? JsonPrimitive)?.intOrNull
                        val briPct = (c.data["brightness_pct"] as? JsonPrimitive)?.intOrNull
                            ?: bri255?.let { ((it / 255.0) * 100.0).roundToInt().coerceIn(1, 100) }
                        val details = listOfNotNull(k?.let { "${it}K" }, briPct?.let { "${it}%" })
                        if (details.isNotEmpty()) "$name → ${details.joinToString(" · ")}" else "Turn on $name"
                    }
                    else -> "${c.service.replace('_', ' ').replaceFirstChar { it.uppercase() }} $name"
                }
                "climate" -> when (c.service) {
                    "turn_off" -> "Turn off $name"
                    "set_temperature" -> {
                        val mode = (c.data["hvac_mode"] as? JsonPrimitive)?.content
                        val temp = (c.data["temperature"] as? JsonPrimitive)?.doubleOrNull
                        val unit = if (temp != null && temp >= 45.0) "°F" else "°C"
                        val parts = listOfNotNull(mode, temp?.let { "${it.roundToInt()}$unit" })
                        if (parts.isNotEmpty()) "Set $name → ${parts.joinToString(" ")}" else "Adjust $name"
                    }
                    "set_hvac_mode" -> {
                        val mode = (c.data["hvac_mode"] as? JsonPrimitive)?.content ?: "mode"
                        if (mode == "off") "Turn off $name" else "Set $name → $mode"
                    }
                    else -> "${c.service.replace('_', ' ').replaceFirstChar { it.uppercase() }} $name"
                }
                "cover" -> when (c.service) {
                    "close_cover" -> "Close $name"
                    "open_cover" -> "Open $name"
                    "set_cover_position" -> {
                        val pos = (c.data["position"] as? JsonPrimitive)?.intOrNull
                        if (pos != null) "Set $name → ${pos}%" else "Move $name"
                    }
                    else -> "${c.service.replace('_', ' ').replaceFirstChar { it.uppercase() }} $name"
                }
                "lock" -> when (c.service) {
                    "lock" -> "Lock $name"
                    "unlock" -> "Unlock $name"
                    else -> "${c.service.replace('_', ' ').replaceFirstChar { it.uppercase() }} $name"
                }
                else -> when (c.service) {
                    "turn_on" -> "Turn on $name"
                    "turn_off" -> "Turn off $name"
                    "toggle" -> "Toggle $name"
                    else -> "${c.service.replace('_', ' ').replaceFirstChar { it.uppercase() }} $name"
                }
            }
        }.distinct()
    }
}

@Serializable
data class AutoDoneRecord(
    val id: String,
    val title: String,
    val ts: Long,
    val undo: List<CallSpec> = emptyList(),
    val reason: String = "",
)

/* -------------------------------------------------------------------------- */
/* ONE BUTTON                                                                 */
/* -------------------------------------------------------------------------- */

data class OneButtonSuggestion(
    val key: String,
    val label: String,
    val icon: String,
    val calls: List<ServiceCallSpec>,
    val confidence: Double,
    val reason: String,
    /** Explicit per-device actions shown when expanded (e.g. every light/lock/blind Goodnight will touch). */
    val details: List<String> = emptyList(),
)

@Serializable
data class StoredOneButton(val label: String, val calls: List<CallSpec>)
