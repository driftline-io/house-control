package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
 * Canonical Home Assistant `house_control` integration protocol constants, command builders,
 * delta-event parsers, and timer wire helpers shared across Android, Google TV, and Wear OS.
 */
object HouseControlProtocol {
    const val CMD_PING = "house_control/ping"
    const val CMD_GET_STATE = "house_control/get_state"
    const val CMD_SUBSCRIBE = "house_control/subscribe"
    const val CMD_UPDATE_CONFIG = "house_control/update_config"
    const val CMD_ACK_BATON = "house_control/ack_baton"
    const val CMD_CLAIM_APPLIANCE = "house_control/claim_appliance"
    const val CMD_ADD_PROMISE = "house_control/add_promise"
    const val CMD_DELETE_PROMISE = "house_control/delete_promise"
    const val CMD_SYNC_PROMISES = "house_control/sync_promises"
    const val CMD_SYNC_THERMOSTATS = "house_control/sync_thermostats"
    const val CMD_SYNC_LIGHT_SCHEDULES = "house_control/sync_light_schedules"
    const val CMD_SKIP_LIGHT_SCHEDULE = "house_control/skip_light_schedule"
    const val CMD_OVERRIDE_LIGHT_SCHEDULE = "house_control/override_light_schedule"
    const val CMD_TRIGGER_LIGHT_SCHEDULE = "house_control/trigger_light_schedule"
    const val CMD_CLEAR_RESCUE = "house_control/clear_rescue"
    const val CMD_SET_ENERGY_WATCH = "house_control/set_energy_watch"
    const val CMD_RECORD_KEPT_QUIET = "house_control/record_kept_quiet"
    const val CMD_SET_AUTOMATION_RESPECT = "house_control/set_automation_respect"
    const val CMD_REHEARSE_EMERGENCY = "house_control/rehearse_emergency"

    const val EVENT_CHANGED = "house_control_changed"
    const val HA_CONFIG_STORAGE_URL_PATH = "house-console-config"

    val TRACKED_SECTIONS = setOf(
        "shared_config",
        "batons",
        "appliance_claims",
        "promises",
        "thermostats",
        "light_schedules",
        "rescue_lamps",
        "energy_watch",
        "kept_quiet",
        "automation_respect",
    )

    val EXPECTED_CAPABILITIES = setOf(
        "promises",
        "thermostats",
        "batons",
        "claims",
        "subscribe",
        "light_schedules",
        "energy_watch",
        "emergency_safeties",
        "kept_quiet",
    )

    @Serializable
    data class BatonEntry(
        val id: String = "",
        val title: String = "",
        val doneAtMs: Long = 0L,
        val doneBy: String = "",
    )

    @Serializable
    data class ApplianceClaimEntry(
        val entityId: String = "",
        val applianceName: String = "",
        val claimedBy: String = "",
        val claimedAtMs: Long = 0L,
    )

    @Serializable
    data class DeltaEvent(
        val version: Long = 0L,
        val updatedAtMs: Long = 0L,
        val batonsUpdatedAtMs: Long? = null,
        val claimsUpdatedAtMs: Long? = null,
        val changed: List<String> = emptyList(),
        val batons: Map<String, BatonEntry>? = null,
        val applianceClaims: Map<String, ApplianceClaimEntry>? = null,
    )

    @Serializable
    data class StateSnapshot(
        val version: Long = 0L,
        val updatedAtMs: Long = 0L,
        val batonsUpdatedAtMs: Long? = null,
        val claimsUpdatedAtMs: Long? = null,
        val batons: Map<String, BatonEntry> = emptyMap(),
        val applianceClaims: Map<String, ApplianceClaimEntry> = emptyMap(),
        val promiseCount: Int = 0,
        val thermostatCount: Int = 0,
        val lightScheduleCount: Int = 0,
        val rescueCount: Int = 0,
    )

    @Serializable
    data class PromiseSyncSpec(
        val id: String = "",
        val label: String = "",
        val entityId: String = "",
        val domain: String = "",
        val service: String = "",
        val serviceDataJson: String = "",
        val triggerKind: String = "",
        val triggerAtMs: Long = 0L,
        val triggerConditionEntity: String = "",
        val triggerConditionState: String = "",
        val notifyOnly: Boolean = false,
        val createdAt: Long = 0L,
    )

    @Serializable
    data class ThermostatSyncSpec(
        val id: String = "",
        val name: String = "",
        val switchEntityId: String = "",
        val tempSensorEntityId: String = "",
        val mode: String = "heat",
        val targetTempC: Double = 21.0,
        val hysteresisC: Double = 0.5,
        val enabled: Boolean = true,
    )

    fun ackBatonPayload(batonId: String, title: String, done: Boolean, actor: String): JsonObject =
        buildJsonObject {
            put("baton_id", batonId)
            put("title", title)
            put("done", done)
            put("actor", actor)
        }

    fun claimAppliancePayload(entityId: String, applianceName: String, actor: String): JsonObject =
        buildJsonObject {
            put("entity_id", entityId)
            put("appliance_name", applianceName)
            put("actor", actor)
        }

    fun syncPromisesPayload(promises: List<PromiseSyncSpec>): JsonObject = buildJsonObject {
        put(
            "promises",
            JsonArray(
                promises.map { p ->
                    buildJsonObject {
                        put("id", p.id)
                        put("label", p.label)
                        put("entityId", p.entityId)
                        put("domain", p.domain)
                        put("service", p.service)
                        put("serviceDataJson", p.serviceDataJson)
                        put("triggerKind", p.triggerKind)
                        put("triggerAtMs", p.triggerAtMs)
                        put("triggerConditionEntity", p.triggerConditionEntity)
                        put("triggerConditionState", p.triggerConditionState)
                        put("notifyOnly", p.notifyOnly)
                        put("createdAt", p.createdAt)
                    }
                },
            ),
        )
    }

    fun syncThermostatsPayload(thermostats: List<ThermostatSyncSpec>): JsonObject = buildJsonObject {
        put(
            "thermostats",
            JsonArray(
                thermostats.map { vt ->
                    buildJsonObject {
                        put("id", vt.id)
                        put("name", vt.name)
                        put("switchEntityId", vt.switchEntityId)
                        put("tempSensorEntityId", vt.tempSensorEntityId)
                        put("mode", vt.mode)
                        put("targetTempC", vt.targetTempC)
                        put("hysteresisC", vt.hysteresisC)
                        put("enabled", vt.enabled)
                    }
                },
            ),
        )
    }

    /**
     * Merges a live HA Brain `batons` entry onto a locally-stored baton record without
     * clobbering a strictly newer optimistic local tap or re-enabling a remote undo.
     */
    fun mergeBatonState(
        batonId: String,
        localDoneAtMs: Long,
        localDoneBy: String,
        snapshot: StateSnapshot?,
    ): Pair<Long, String> {
        val entry = snapshot?.batons?.get(batonId) ?: return localDoneAtMs to localDoneBy
        val sectionTs = snapshot.batonsUpdatedAtMs ?: snapshot.updatedAtMs
        return when {
            entry.doneAtMs > 0L && entry.doneAtMs >= localDoneAtMs ->
                entry.doneAtMs to entry.doneBy.ifBlank { localDoneBy }
            entry.doneAtMs == 0L && sectionTs > localDoneAtMs ->
                0L to ""
            else -> localDoneAtMs to localDoneBy
        }
    }

    /**
     * Merges a live HA Brain `appliance_claims` entry onto a locally-stored claim.
     */
    fun mergeApplianceClaimState(
        entityId: String,
        localClaimedBy: String,
        localClaimedAtMs: Long,
        snapshot: StateSnapshot?,
    ): Pair<String, Long> {
        val entry = snapshot?.applianceClaims?.get(entityId) ?: return localClaimedBy to localClaimedAtMs
        val sectionTs = snapshot.claimsUpdatedAtMs ?: snapshot.updatedAtMs
        return when {
            entry.claimedAtMs > 0L && entry.claimedAtMs >= localClaimedAtMs ->
                entry.claimedBy.ifBlank { localClaimedBy } to entry.claimedAtMs
            entry.claimedAtMs == 0L && sectionTs > localClaimedAtMs ->
                "" to 0L
            else -> localClaimedBy to localClaimedAtMs
        }
    }

    fun deletePromisePayload(promiseId: String): JsonObject =
        buildJsonObject {
            put("promise_id", promiseId)
        }

    fun recordKeptQuietPayload(entry: KeptQuietEntry): JsonObject =
        buildJsonObject {
            put("id", entry.id)
            put("rule_id", entry.ruleId)
            put("rule_title", entry.ruleTitle)
            put("reason_code", entry.reasonCode)
            put("reason_text", entry.reasonText)
            put("timestamp_ms", entry.timestampMs)
        }

    fun setAutomationRespectPayload(ruleKey: String, ruleTitle: String, paused: Boolean): JsonObject =
        buildJsonObject {
            put("rule_key", ruleKey)
            put("rule_title", ruleTitle)
            put("paused", paused)
        }

    fun rehearseEmergencyPayload(roomSpeakerCount: Int, phoneTargetCount: Int, valveEntityIds: List<String>): JsonObject =
        buildJsonObject {
            put("room_speaker_count", roomSpeakerCount)
            put("phone_target_count", phoneTargetCount)
            put("valve_entity_ids", JsonArray(valveEntityIds.map { JsonPrimitive(it) }))
        }

    fun subscribeFrame(id: Int): String =
        buildJsonObject {
            put("id", id)
            put("type", CMD_SUBSCRIBE)
        }.toString()

    fun parsePingCapabilities(pingResult: JsonObject): Set<String> =
        (pingResult["capabilities"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.toSet()
            ?: emptySet()

    fun parseDeltaEvent(obj: JsonObject): DeltaEvent {
        val version = (obj["version"] as? JsonPrimitive)?.longOrNull ?: 0L
        val updatedAtMs = (obj["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L
        val batonsUpdatedAtMs = (obj["batons_updated_at_ms"] as? JsonPrimitive)?.longOrNull
        val claimsUpdatedAtMs = (obj["claims_updated_at_ms"] as? JsonPrimitive)?.longOrNull
        val changed = (obj["changed"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.filter { it in TRACKED_SECTIONS }
            ?.distinct()
            ?: emptyList()
        val batons = (obj["batons"] as? JsonObject)?.let(::parseBatonsMap)
        val claims = (obj["appliance_claims"] as? JsonObject)?.let(::parseClaimsMap)
        return DeltaEvent(
            version = version,
            updatedAtMs = updatedAtMs,
            batonsUpdatedAtMs = batonsUpdatedAtMs,
            claimsUpdatedAtMs = claimsUpdatedAtMs,
            changed = changed,
            batons = batons,
            applianceClaims = claims,
        )
    }

    fun parseStateSnapshot(obj: JsonObject): StateSnapshot {
        val stateObj = (obj["state"] as? JsonObject) ?: obj
        return StateSnapshot(
            version = (stateObj["version"] as? JsonPrimitive)?.longOrNull ?: 0L,
            updatedAtMs = (stateObj["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            batonsUpdatedAtMs = (stateObj["batons_updated_at_ms"] as? JsonPrimitive)?.longOrNull,
            claimsUpdatedAtMs = (stateObj["claims_updated_at_ms"] as? JsonPrimitive)?.longOrNull,
            batons = (stateObj["batons"] as? JsonObject)?.let(::parseBatonsMap) ?: emptyMap(),
            applianceClaims = (stateObj["appliance_claims"] as? JsonObject)?.let(::parseClaimsMap) ?: emptyMap(),
            promiseCount = (stateObj["promises"] as? JsonArray)?.size ?: 0,
            thermostatCount = (stateObj["thermostats"] as? JsonArray)?.size ?: 0,
            lightScheduleCount = (stateObj["light_schedules"] as? JsonArray)?.size ?: 0,
            rescueCount = (stateObj["rescue_lamps"] as? JsonObject)?.size ?: 0,
        )
    }

    fun skipLightSchedulePayload(scheduleId: String, mode: String): JsonObject =
        buildJsonObject {
            put("schedule_id", scheduleId)
            put("mode", mode)
        }

    fun overrideLightSchedulePayload(scheduleId: String, overrideEpochMin: Long?): JsonObject =
        buildJsonObject {
            put("schedule_id", scheduleId)
            if (overrideEpochMin != null) put("override_next_epoch_min", overrideEpochMin)
        }

    fun triggerLightSchedulePayload(scheduleId: String, phase: String = "on", dryRunOnly: Boolean = false): JsonObject =
        buildJsonObject {
            put("schedule_id", scheduleId)
            put("phase", phase)
            put("dry_run", dryRunOnly)
        }

    private fun maxNullableLong(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }

    fun applyDelta(current: StateSnapshot, delta: DeltaEvent): StateSnapshot =
        current.copy(
            version = maxOf(current.version, delta.version),
            updatedAtMs = maxOf(current.updatedAtMs, delta.updatedAtMs),
            batonsUpdatedAtMs = maxNullableLong(current.batonsUpdatedAtMs, delta.batonsUpdatedAtMs),
            claimsUpdatedAtMs = maxNullableLong(current.claimsUpdatedAtMs, delta.claimsUpdatedAtMs),
            batons = delta.batons ?: current.batons,
            applianceClaims = delta.applianceClaims ?: current.applianceClaims,
        )

    private fun parseBatonsMap(obj: JsonObject): Map<String, BatonEntry> {
        val out = LinkedHashMap<String, BatonEntry>(obj.size)
        for ((k, v) in obj) {
            val item = runCatching { v.jsonObject }.getOrNull() ?: continue
            out[k] = BatonEntry(
                id = (item["id"] as? JsonPrimitive)?.content ?: k,
                title = (item["title"] as? JsonPrimitive)?.content ?: "",
                doneAtMs = (item["done_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                doneBy = (item["done_by"] as? JsonPrimitive)?.content ?: "",
            )
        }
        return out
    }

    private fun parseClaimsMap(obj: JsonObject): Map<String, ApplianceClaimEntry> {
        val out = LinkedHashMap<String, ApplianceClaimEntry>(obj.size)
        for ((k, v) in obj) {
            val item = runCatching { v.jsonObject }.getOrNull() ?: continue
            out[k] = ApplianceClaimEntry(
                entityId = (item["entity_id"] as? JsonPrimitive)?.content ?: k,
                applianceName = (item["appliance_name"] as? JsonPrimitive)?.content ?: "",
                claimedBy = (item["claimed_by"] as? JsonPrimitive)?.content ?: "",
                claimedAtMs = (item["claimed_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }
        return out
    }

    /**
     * Resolves a timer's epoch-millis deadline from either canonical `endEpochMs` or legacy
     * `endsAtMs` JSON fields so phone, tablet, iOS, and Wear OS stay wire-compatible.
     */
    fun resolveTimerEndEpochMs(obj: JsonObject): Long =
        (obj["endEpochMs"] as? JsonPrimitive)?.longOrNull
            ?: (obj["endsAtMs"] as? JsonPrimitive)?.longOrNull
            ?: 0L

    /** Builds a JSON-safe HA WebSocket service/RPC frame. */
    fun rpcFrame(id: Int, type: String, extra: JsonObject = JsonObject(emptyMap())): String =
        JsonObject(extra + mapOf("id" to JsonPrimitive(id), "type" to JsonPrimitive(type))).toString()

    fun lovelaceConfigQuery(urlPath: String = HA_CONFIG_STORAGE_URL_PATH): JsonObject =
        buildJsonObject { put("url_path", urlPath) }

    fun subscribeEventFrame(id: Int, eventType: String): String =
        buildJsonObject {
            put("id", id)
            put("type", "subscribe_events")
            put("event_type", eventType)
        }.toString()

    fun isTruthyFlag(el: JsonElement?): Boolean =
        (el as? JsonPrimitive)?.booleanOrNull == true || (el as? JsonPrimitive)?.content == "true"

    fun strOrNull(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }

    fun doubleOrNull(obj: JsonObject, key: String): Double? =
        (obj[key] as? JsonPrimitive)?.doubleOrNull

    fun intOrNull(obj: JsonObject, key: String): Int? =
        (obj[key] as? JsonPrimitive)?.intOrNull

    fun arrayOrEmpty(el: JsonElement?): JsonArray =
        runCatching { el?.jsonArray }.getOrNull() ?: JsonArray(emptyList())
}
