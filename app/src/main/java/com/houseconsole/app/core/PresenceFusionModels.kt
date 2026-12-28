package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class AreaFusionSpec(
    val areaId: String = "",
    val areaName: String = "",
    val floor: Int? = null,
    val mode: String = "weighted",
    val thresholdPct: Int = 50,
    val sensorEntityIds: List<String> = emptyList(),
    val spots: List<Map<String, Double>> = emptyList(),
)

@Serializable
data class TrackedPersonDeviceSpec(
    val deviceId: String = "",
    val personId: String = "",
    val personName: String = "",
    val deviceKind: String = "unplugged_phone",
    val irk: String = "",
    val txPowerPreset: String = "",
    val chargingEntityId: String = "",
)

@Serializable
data class ScannerNodeSpec(
    val scannerId: String = "",
    val areaId: String = "",
    val floor: Int? = null,
    val antennaTrimDb: Double = 0.0,
)

@Serializable
data class FollowMeAudioConfig(
    val enabled: Boolean = false,
    val dwellSec: Int = 8,
    val cooldownSec: Int = 45,
    val skipUnoccupiedAreas: Boolean = true,
    val preferMusicAssistantTransfer: Boolean = true,
    val trackPersonId: String = "",
)

/**
 * Household-level configuration for whole-home BLE occupancy fusion, multi-device carry priority
 * arbitration, scanner antenna trims, and dwell-gated Follow-Me Music Assistant area handoff.
 */
@Serializable
data class PresenceFusionConfig(
    val enabled: Boolean = false,
    val crossFloorPenaltyDb: Double = 6.0,
    val areas: List<AreaFusionSpec> = emptyList(),
    val devices: List<TrackedPersonDeviceSpec> = emptyList(),
    val scanners: List<ScannerNodeSpec> = emptyList(),
    val followMeAudio: FollowMeAudioConfig = FollowMeAudioConfig(),
) {
    /** Strips Private BLE IRKs before unprivileged shared Lovelace storage sync. */
    fun sanitizedForSharedSync(): PresenceFusionConfig = copy(
        devices = devices.map { it.copy(irk = "") },
    )

    fun toHaBrainPayload(): JsonObject = buildJsonObject {
        put("cross_floor_penalty_db", crossFloorPenaltyDb.coerceIn(0.0, 20.0))
        put(
            "areas",
            JsonArray(
                areas.take(64).map { a ->
                    buildJsonObject {
                        put("area_id", a.areaId)
                        put("area_name", a.areaName)
                        a.floor?.let { put("floor", it) }
                        put("mode", a.mode)
                        put("threshold_pct", a.thresholdPct.coerceIn(20, 95))
                        put("sensor_entity_ids", JsonArray(a.sensorEntityIds.map { JsonPrimitive(it) }))
                        put(
                            "spots",
                            JsonArray(
                                a.spots.take(6).map { sp ->
                                    buildJsonObject { sp.forEach { (k, v) -> if (v.isFinite()) put(k, v) } }
                                },
                            ),
                        )
                    }
                },
            ),
        )
        put(
            "devices",
            JsonArray(
                devices.take(64).map { d ->
                    buildJsonObject {
                        put("device_id", d.deviceId)
                        put("person_id", d.personId)
                        put("person_name", d.personName)
                        put("device_kind", d.deviceKind)
                        if (d.irk.isNotBlank()) put("irk", d.irk)
                        if (d.txPowerPreset.isNotBlank()) put("tx_power_preset", d.txPowerPreset)
                        if (d.chargingEntityId.isNotBlank()) put("charging_entity_id", d.chargingEntityId)
                    }
                },
            ),
        )
        put(
            "scanners",
            buildJsonObject {
                scanners.take(64).forEach { s ->
                    if (s.scannerId.isNotBlank()) {
                        put(
                            s.scannerId,
                            buildJsonObject {
                                put("area_id", s.areaId)
                                s.floor?.let { put("floor", it) }
                                put("antenna_trim_db", s.antennaTrimDb.coerceIn(-25.0, 25.0))
                            },
                        )
                    }
                }
            },
        )
    }
}
