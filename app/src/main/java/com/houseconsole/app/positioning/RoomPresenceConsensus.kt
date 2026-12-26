package com.houseconsole.app.positioning

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One smoothed RSSI observation reported by a wall tablet, phone, or stationary beacon node.
 */
@Serializable
data class StationRssiReading(
    val stationId: String,
    val roomId: String,
    val deviceId: String,
    val smoothedRssiDbm: Double,
    val tsMs: Long = System.currentTimeMillis(),
)

/**
 * Multi-station presence consensus, doorway hysteresis, thermal occupancy, and room-assistant
 * compatible publishing settings.
 */
@Serializable
data class PresenceConsensusConfig(
    /** #1 Enables quorum / strongest-RSSI voting across multiple stations. */
    val enabled: Boolean = true,
    /** #2 Minimum dBm advantage required before switching away from the current room. */
    val hysteresisDbm: Double = 6.0,
    /** #2 Minimum dwell time (seconds) before allowing a room switch. */
    val dwellSeconds: Int = 10,
    /** Readings older than this are discarded before voting. */
    val staleTimeoutSec: Int = 45,
    /** #3 Optional roomId -> HA entityId map for Grid-EYE / Omron D6T thermal occupancy sensors. */
    val thermalSensorsByRoom: Map<String, String> = emptyMap(),
    /** #5 Optional MQTT topic prefix (e.g. `room-assistant/person`) for drop-in compatibility. */
    val mqttTopicPrefix: String = "",
    /** #5 HA entity prefix used for standard `sensor.<person>_room` state payloads. */
    val haEntityPrefix: String = "room_presence",
)

data class ConsensusDecision(
    val deviceId: String,
    val electedRoomId: String?,
    val winningRssiDbm: Double?,
    val stationCount: Int,
    val switched: Boolean,
    val reason: String,
)

object RoomConsensusEngine {
    /**
     * #1 + #2 Elects the winning room for [deviceId] using freshest non-stale readings across
     * all stations, applying doorway hysteresis ([PresenceConsensusConfig.hysteresisDbm]) and
     * dwell stickiness ([PresenceConsensusConfig.dwellSeconds]).
     */
    fun electRoom(
        deviceId: String,
        readings: List<StationRssiReading>,
        currentRoomId: String?,
        currentRoomSinceMs: Long,
        config: PresenceConsensusConfig = PresenceConsensusConfig(),
        nowMs: Long = System.currentTimeMillis(),
    ): ConsensusDecision {
        val maxAgeMs = config.staleTimeoutSec.coerceAtLeast(5) * 1_000L
        val fresh = readings.filter {
            it.deviceId == deviceId && it.roomId.isNotBlank() && (nowMs - it.tsMs) in 0..maxAgeMs
        }
        if (fresh.isEmpty()) {
            return ConsensusDecision(
                deviceId = deviceId,
                electedRoomId = currentRoomId,
                winningRssiDbm = null,
                stationCount = 0,
                switched = false,
                reason = "no_fresh_readings",
            )
        }

        // Group by room and take the strongest smoothed RSSI per room (with station count tie-break)
        val byRoom = fresh.groupBy { it.roomId }
        val ranked = byRoom.entries
            .map { (room, list) ->
                val strongest = list.maxOf { it.smoothedRssiDbm }
                Triple(room, strongest, list.map { it.stationId }.distinct().size)
            }
            .sortedWith(compareByDescending<Triple<String, Double, Int>> { it.second }.thenByDescending { it.third })

        val (bestRoom, bestRssi, bestCount) = ranked.first()
        val curEntry = if (currentRoomId != null) ranked.firstOrNull { it.first == currentRoomId } else null

        if (currentRoomId == null) {
            return ConsensusDecision(deviceId, bestRoom, bestRssi, fresh.size, switched = true, reason = "initial_lock")
        }
        if (bestRoom == currentRoomId) {
            return ConsensusDecision(deviceId, currentRoomId, bestRssi, bestCount, switched = false, reason = "confirmed")
        }

        val dwellMs = config.dwellSeconds.coerceAtLeast(0) * 1_000L
        if (currentRoomSinceMs > 0L && (nowMs - currentRoomSinceMs) < dwellMs) {
            return ConsensusDecision(
                deviceId = deviceId,
                electedRoomId = currentRoomId,
                winningRssiDbm = curEntry?.second,
                stationCount = fresh.size,
                switched = false,
                reason = "dwell_hold",
            )
        }

        val currentRssi = curEntry?.second
        if (currentRssi != null && (bestRssi - currentRssi) < config.hysteresisDbm.coerceAtLeast(0.0)) {
            return ConsensusDecision(
                deviceId = deviceId,
                electedRoomId = currentRoomId,
                winningRssiDbm = currentRssi,
                stationCount = fresh.size,
                switched = false,
                reason = "hysteresis_hold",
            )
        }

        return ConsensusDecision(deviceId, bestRoom, bestRssi, fresh.size, switched = true, reason = "switched")
    }

    /**
     * #3 Returns true when a configured Grid-EYE / Omron D6T thermal presence sensor reports
     * seated/still occupancy for [roomId] (either binary `on` or numeric count > 0).
     */
    fun isRoomThermalOccupied(
        roomId: String,
        entityStates: Map<String, String>,
        config: PresenceConsensusConfig,
    ): Boolean {
        val entityId = config.thermalSensorsByRoom[roomId]?.trim().orEmpty()
        if (entityId.isEmpty()) return false
        val state = entityStates[entityId]?.trim()?.lowercase().orEmpty()
        if (state == "on" || state == "occupied" || state == "detected" || state == "home") return true
        val num = state.toDoubleOrNull()
        return num != null && num > 0.0
    }

    /** #5 Produces a standard `room-assistant`-style HA entity ID (`sensor.<slug>_room`). */
    fun haEntityId(deviceId: String): String {
        val slug = deviceId.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "device" }
        return "sensor.${slug}_room"
    }

    /** #5 Builds a standard MQTT JSON state payload compatible with room-assistant automations. */
    fun formatMqttPayload(
        decision: ConsensusDecision,
        nowMs: Long = System.currentTimeMillis(),
    ): String = buildJsonObject {
        put("device", decision.deviceId)
        put("room", decision.electedRoomId ?: "not_home")
        decision.winningRssiDbm?.let { put("rssi", it) }
        put("stations", decision.stationCount)
        put("reason", decision.reason)
        put("ts", nowMs)
    }.toString()
}
