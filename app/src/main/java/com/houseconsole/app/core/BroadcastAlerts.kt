package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * #5 Local Broadcast / Parcel Alert Banners.
 * Fans out lightweight alerts (parcel box opened, washer finished, gate ajar, etc.)
 * across active tablets and phones via HA event `house_console_broadcast`.
 */
@Serializable
data class BroadcastAlert(
    val id: String,
    val title: String,
    val message: String,
    /** "parcel" | "appliance" | "security" | "general" */
    val category: String = CATEGORY_GENERAL,
    val icon: String = "bullhorn-outline",
    val ts: Long = System.currentTimeMillis(),
    val ttlSec: Int = 120,
    val speakTts: Boolean = false,
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        ttlSec > 0 && nowMs > ts + ttlSec * 1_000L

    companion object {
        const val HA_EVENT_TYPE = "house_console_broadcast"
        const val CATEGORY_PARCEL = "parcel"
        const val CATEGORY_APPLIANCE = "appliance"
        const val CATEGORY_SECURITY = "security"
        const val CATEGORY_GENERAL = "general"

        fun defaultIconFor(category: String): String = when (category.lowercase()) {
            CATEGORY_PARCEL -> "package-variant-closed"
            CATEGORY_APPLIANCE -> "washing-machine"
            CATEGORY_SECURITY -> "shield-alert-outline"
            else -> "bullhorn-outline"
        }
    }
}

object BroadcastAlertParser {
    fun parseEvent(data: JsonObject, nowMs: Long = System.currentTimeMillis()): BroadcastAlert? {
        fun str(key: String): String =
            (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
        fun num(key: String): Long? =
            (data[key] as? JsonPrimitive)?.content?.toLongOrNull()

        val title = str("title").ifBlank { str("heading") }
        val message = str("message").ifBlank { str("body") }
        if (title.isBlank() && message.isBlank()) return null

        val category = str("category").lowercase().ifBlank { BroadcastAlert.CATEGORY_GENERAL }
        val icon = str("icon").ifBlank { BroadcastAlert.defaultIconFor(category) }
        val ts = num("ts") ?: nowMs
        val ttlSec = (num("ttl_sec") ?: num("ttlSec") ?: 120L).toInt().coerceIn(5, 3600)
        val speakTts = (data["speak"] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) == true
        val id = str("id").ifBlank { "bc_${ts}_${(title + message).hashCode()}" }

        return BroadcastAlert(
            id = id,
            title = title.ifBlank { "Home Alert" },
            message = message,
            category = category,
            icon = icon,
            ts = ts,
            ttlSec = ttlSec,
            speakTts = speakTts,
        )
    }
}

/** In-memory deduplicating alert queue with automatic TTL pruning. */
class BroadcastAlertQueue(private val maxActive: Int = 6) {
    private val items = LinkedHashMap<String, BroadcastAlert>()

    @Synchronized
    fun offer(alert: BroadcastAlert, nowMs: Long = System.currentTimeMillis()): Boolean {
        prune(nowMs)
        if (alert.isExpired(nowMs) || items.containsKey(alert.id)) return false
        items[alert.id] = alert
        while (items.size > maxActive.coerceAtLeast(1)) {
            val oldestKey = items.keys.firstOrNull() ?: break
            items.remove(oldestKey)
        }
        return true
    }

    @Synchronized
    fun dismiss(id: String) {
        items.remove(id)
    }

    @Synchronized
    fun active(nowMs: Long = System.currentTimeMillis()): List<BroadcastAlert> {
        prune(nowMs)
        return items.values.sortedByDescending { it.ts }
    }

    @Synchronized
    private fun prune(nowMs: Long) {
        val it = items.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.isExpired(nowMs)) it.remove()
        }
    }
}
