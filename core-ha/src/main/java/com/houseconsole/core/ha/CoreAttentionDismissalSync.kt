package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Shared household-wide tab attention dismissal protocol and matching logic.
 *
 * When any member dismisses ("Got it") a non-sticky alert (such as "Washer finished" or
 * "Front door unlocked"), the dismissal syncs via Home Assistant's `house_control` hub to
 * every device in the home, while automatically re-appearing if the underlying entity enters
 * a new cycle/occurrence after dismissal.
 */
object CoreAttentionDismissalSync {
    const val CMD_DISMISS_ATTENTION = "house_control/dismiss_attention"
    const val TTL_DEFAULT_MS = 12L * 3_600_000L
    const val TTL_REMINDER_MS = 24L * 3_600_000L
    const val CLOCK_SKEW_TOLERANCE_MS = 2_000L

    @Serializable
    data class AttentionDismissalEntry(
        val id: String = "",
        val dismissedAtMs: Long = 0L,
        val dismissedBy: String = "",
        val entityChangedMs: Long = 0L,
    )

    /** Device-local connectivity notices (`wan:offline`) stay local; all other alerts sync across the home. */
    fun isHouseholdSyncable(attentionId: String): Boolean =
        attentionId.isNotBlank() && attentionId != "wan:offline"

    fun dismissAttentionPayload(
        attentionId: String,
        actor: String,
        entityChangedMs: Long = 0L,
        undismiss: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("attention_id", attentionId)
        put("actor", actor)
        if (entityChangedMs > 0L) put("entity_changed_ms", entityChangedMs)
        if (undismiss) put("undismiss", true)
    }

    fun parseMap(obj: JsonObject?): Map<String, AttentionDismissalEntry> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, AttentionDismissalEntry>(obj.size)
        for ((k, v) in obj) {
            val item = runCatching { v.jsonObject }.getOrNull() ?: continue
            val id = (item["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: k
            out[id] = AttentionDismissalEntry(
                id = id,
                dismissedAtMs = (item["dismissed_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                dismissedBy = (item["dismissed_by"] as? JsonPrimitive)?.content.orEmpty(),
                entityChangedMs = (item["entity_changed_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }
        return out
    }

    /**
     * Returns true when [id] should stay hidden on this device because it was dismissed locally
     * or by another device in the same household for the current occurrence/cycle.
     */
    fun isDismissed(
        id: String,
        occurredAtMs: Long,
        stickyUntilResolved: Boolean,
        localDismissedIds: Set<String>,
        householdDismissals: Map<String, AttentionDismissalEntry>,
        nowMs: Long,
    ): Boolean {
        if (stickyUntilResolved) return false
        if (id in localDismissedIds) return true
        if (!isHouseholdSyncable(id)) return false
        val rec = householdDismissals[id] ?: return false
        if (rec.dismissedAtMs <= 0L) return false
        return if (occurredAtMs > 0L) {
            (rec.entityChangedMs > 0L && occurredAtMs <= rec.entityChangedMs + CLOCK_SKEW_TOLERANCE_MS) ||
                (rec.dismissedAtMs + CLOCK_SKEW_TOLERANCE_MS >= occurredAtMs)
        } else {
            val ttl = if (id.startsWith("car_rem:")) TTL_REMINDER_MS else TTL_DEFAULT_MS
            nowMs - rec.dismissedAtMs < ttl
        }
    }
}
