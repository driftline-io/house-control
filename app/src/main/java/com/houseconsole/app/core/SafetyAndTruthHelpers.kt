package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Shared safety, truth, and privacy helpers extracted for clean modularization.
 */
object SafetyAndTruthHelpers {

    fun emergencyPriority(e: Entity): Int {
        if (e.domain == "alarm_control_panel") return 3
        return when (e.str("device_class")?.lowercase()) {
            "smoke" -> 0
            "carbon_monoxide", "gas" -> 1
            "safety" -> 2
            "moisture" -> 4
            else -> 5
        }
    }

    fun isFreshDoorbellPress(e: Entity, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (e.lastChanged <= 1_000_000_000.0) return false
        val ageMs = nowMs - (e.lastChanged * 1000.0).toLong()
        return ageMs in -5_000L..90_000L
    }

    fun houseLocks(config: AppConfig, entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { it.domain == "lock" && !EntityResolver.isEvEntity(config, it.id) }
            .sortedWith(compareBy<Entity> { if (it.id.contains("front", ignoreCase = true)) 0 else 1 }.thenBy { it.name.lowercase() })

    fun isGarageOrGateCover(e: Entity): Boolean {
        if (e.domain != "cover") return false
        val dc = e.str("device_class")?.lowercase()
        if (dc == "garage" || dc == "gate") return true
        val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
        return hay.contains("garage") || hay.contains("gate")
    }

    fun emergencyPushData(id: String, isEmergency: Boolean): JsonObject = buildJsonObject {
        put("tag", id.take(64))
        put("group", "house-console")
        if (isEmergency) {
            put("ttl", 0)
            put("priority", "high")
            put("channel", "alarm_stream")
            put("importance", "max")
            put(
                "push",
                buildJsonObject {
                    put(
                        "sound",
                        buildJsonObject {
                            put("name", "default")
                            put("critical", 1)
                            put("volume", 1.0)
                        },
                    )
                },
            )
        }
    }

    suspend fun relayBatonToHa(
        ha: HaSocket,
        entities: Map<String, Entity>,
        title: String,
        statusLabel: String,
        senderId: String,
        senderName: String,
        deviceId: String,
    ): Boolean {
        val todoEntity = entities.values.firstOrNull { it.domain == "todo" && it.available }
        val syncedToTodo = if (todoEntity != null) {
            runCatching {
                ha.service(
                    "todo",
                    "add_item",
                    buildJsonObject {
                        put("entity_id", todoEntity.id)
                        put("item", "$title: $statusLabel by $senderName")
                    },
                )
            }.isSuccess
        } else false
        val notifiedFamily = runCatching {
            ha.sendFamilyMessage(
                senderPersonId = senderId,
                senderName = senderName,
                senderDeviceId = deviceId,
                recipientPersonId = com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID,
                recipientName = "Family Chat",
                text = "$title marked $statusLabel by $senderName",
            )
        }.isSuccess
        return syncedToTodo || notifiedFamily
    }

    fun formatClockHm(epochMs: Long): String =
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

    data class SweepReceipt(
        val title: String,
        val clock: String,
        val succeeded: List<String>,
        val failed: List<Pair<String, ServiceCallSpec>>,
    )

    suspend fun executeSweepWithReceipt(
        ha: HaSocket,
        title: String,
        entities: Map<String, Entity>,
        calls: List<ServiceCallSpec>,
        nowMs: Long = System.currentTimeMillis(),
    ): SweepReceipt {
        val clock = formatClockHm(nowMs)
        val ok = mutableListOf<String>()
        val fail = mutableListOf<Pair<String, ServiceCallSpec>>()
        for (c in calls) {
            val name = entities[c.entityId]?.name ?: c.entityId
            val verb = when (c.service) {
                "lock" -> "locked"
                "close_cover" -> "closed"
                "turn_off", "set_hvac_mode" -> "turned off"
                "media_pause" -> "paused"
                else -> "done"
            }
            val res = runCatching { ha.callService(c.domain, c.service, c.entityId, c.data) }
            if (res.isSuccess) ok += "$name $verb $clock"
            else fail += ("$name did not answer" to c)
        }
        return SweepReceipt(title = title, clock = clock, succeeded = ok, failed = fail)
    }

    fun shouldUseHaBrain(haBrainPresent: Boolean, preferHaBrain: Boolean): Boolean =
        haBrainPresent && preferHaBrain

    fun haBrainAckBatonPayload(batonId: String, title: String, done: Boolean, actor: String): JsonObject = buildJsonObject {
        put("baton_id", batonId)
        put("title", title)
        put("done", done)
        put("actor", actor)
    }
}
