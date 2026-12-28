package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Companion protocol contracts for lux calibration, backup, repairs, and presence fusion in `house_control`:
 * 7-day lux calibration, native Repairs health audit, portable backup/restore,
 * and whole-home BLE occupancy fusion + carry arbitration.
 */
object HouseControlLatterProtocol {
    const val CMD_CALIBRATE_PANEL_LUX = "house_control/calibrate_panel_lux"
    const val CMD_EXPORT_BACKUP = "house_control/export_backup"
    const val CMD_RESTORE_BACKUP = "house_control/restore_backup"
    const val CMD_AUDIT_REPAIRS = "house_control/audit_repairs"
    const val CMD_CONFIGURE_PRESENCE = "house_control/configure_presence"
    const val CMD_RECORD_PRESENCE_SPOT = "house_control/record_presence_spot"
    const val CMD_INGEST_BLE_SIGHTINGS = "house_control/ingest_ble_sightings"

    val LATTER_CAPABILITIES = setOf(
        "portable_backup",
        "presence_fusion",
        "repairs_audit",
        "lux_calibration",
    )

    @Serializable
    data class PresenceAreaSnapshot(
        val areaId: String = "",
        val areaName: String = "",
        val occupied: Boolean = false,
        val confidencePct: Int = 0,
        val mode: String = "weighted",
        val bleScore: Double = 0.0,
        val sensorScore: Double = 0.0,
        val occupants: List<String> = emptyList(),
        val spotCount: Int = 0,
    )

    @Serializable
    data class PresencePersonSnapshot(
        val personId: String = "",
        val personName: String = "",
        val areaId: String = "",
        val areaName: String = "",
        val carriedDevice: String = "",
        val carryKind: String = "",
        val carryPriority: Int = 0,
        val confidencePct: Int = 0,
    )

    @Serializable
    data class PresenceStateSnapshot(
        val areas: Map<String, PresenceAreaSnapshot> = emptyMap(),
        val people: Map<String, PresencePersonSnapshot> = emptyMap(),
        val updatedAtMs: Long = 0L,
    )

    @Serializable
    data class RepairIssueSnapshot(
        val issueId: String = "",
        val translationKey: String = "",
        val severity: String = "warning",
        val summary: String = "",
    )

    fun parsePresenceState(obj: JsonObject?): PresenceStateSnapshot {
        if (obj == null) return PresenceStateSnapshot()
        val areasMap = LinkedHashMap<String, PresenceAreaSnapshot>()
        val areasObj = obj["areas"] as? JsonObject
        if (areasObj != null) {
            for ((k, v) in areasObj) {
                val item = runCatching { v.jsonObject }.getOrNull() ?: continue
                val aid = HouseControlProtocol.strOrNull(item, "area_id") ?: k
                val occList = (item["occupants"] as? JsonArray)?.mapNotNull {
                    (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                }.orEmpty()
                areasMap[aid] = PresenceAreaSnapshot(
                    areaId = aid,
                    areaName = HouseControlProtocol.strOrNull(item, "area_name") ?: aid,
                    occupied = (item["occupied"] as? JsonPrimitive)?.booleanOrNull == true,
                    confidencePct = (item["confidence_pct"] as? JsonPrimitive)?.intOrNull ?: 0,
                    mode = HouseControlProtocol.strOrNull(item, "mode") ?: "weighted",
                    bleScore = (item["ble_score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    sensorScore = (item["sensor_score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    occupants = occList,
                    spotCount = (item["spot_count"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }
        }
        val peopleMap = LinkedHashMap<String, PresencePersonSnapshot>()
        val peopleObj = obj["people"] as? JsonObject
        if (peopleObj != null) {
            for ((k, v) in peopleObj) {
                val item = runCatching { v.jsonObject }.getOrNull() ?: continue
                val pid = HouseControlProtocol.strOrNull(item, "person_id") ?: k
                peopleMap[pid] = PresencePersonSnapshot(
                    personId = pid,
                    personName = HouseControlProtocol.strOrNull(item, "person_name") ?: pid,
                    areaId = HouseControlProtocol.strOrNull(item, "area_id").orEmpty(),
                    areaName = HouseControlProtocol.strOrNull(item, "area_name").orEmpty(),
                    carriedDevice = HouseControlProtocol.strOrNull(item, "carried_device").orEmpty(),
                    carryKind = HouseControlProtocol.strOrNull(item, "carry_kind").orEmpty(),
                    carryPriority = (item["carry_priority"] as? JsonPrimitive)?.intOrNull ?: 0,
                    confidencePct = (item["confidence_pct"] as? JsonPrimitive)?.intOrNull ?: 0,
                )
            }
        }
        return PresenceStateSnapshot(
            areas = areasMap,
            people = peopleMap,
            updatedAtMs = (obj["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    fun parseRepairIssues(arr: JsonArray?): List<RepairIssueSnapshot> =
        arr?.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val id = HouseControlProtocol.strOrNull(obj, "issue_id") ?: return@mapNotNull null
            RepairIssueSnapshot(
                issueId = id,
                translationKey = HouseControlProtocol.strOrNull(obj, "translation_key").orEmpty(),
                severity = HouseControlProtocol.strOrNull(obj, "severity") ?: "warning",
                summary = HouseControlProtocol.strOrNull(obj, "summary").orEmpty(),
            )
        }.orEmpty()

    fun calibratePanelLuxPayload(entityId: String, days: Int = 7): JsonObject = buildJsonObject {
        put("entity_id", entityId)
        put("days", days.coerceIn(1, 30))
    }

    fun restoreBackupPayload(backup: JsonObject): JsonObject = buildJsonObject {
        put("backup", backup)
    }

    fun recordPresenceSpotPayload(
        areaId: String,
        readings: Map<String, Double>,
        spotIndex: Int? = null,
    ): JsonObject = buildJsonObject {
        put("area_id", areaId)
        put(
            "readings",
            buildJsonObject {
                readings.forEach { (k, v) ->
                    if (v.isFinite()) put(k, v)
                }
            },
        )
        if (spotIndex != null && spotIndex >= 0) put("spot_index", spotIndex)
    }
}
