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

    const val EVENT_CHANGED = "house_control_changed"
    const val HA_CONFIG_STORAGE_URL_PATH = "house-console-config"

    val TRACKED_SECTIONS = setOf(
        "shared_config",
        "batons",
        "appliance_claims",
        "promises",
        "thermostats",
    )

    val EXPECTED_CAPABILITIES = setOf(
        "promises",
        "thermostats",
        "batons",
        "claims",
        "subscribe",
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
        val changed: List<String> = emptyList(),
        val batons: Map<String, BatonEntry>? = null,
        val applianceClaims: Map<String, ApplianceClaimEntry>? = null,
    )

    @Serializable
    data class StateSnapshot(
        val version: Long = 0L,
        val updatedAtMs: Long = 0L,
        val batons: Map<String, BatonEntry> = emptyMap(),
        val applianceClaims: Map<String, ApplianceClaimEntry> = emptyMap(),
        val promiseCount: Int = 0,
        val thermostatCount: Int = 0,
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

    fun deletePromisePayload(promiseId: String): JsonObject =
        buildJsonObject {
            put("promise_id", promiseId)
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
            batons = (stateObj["batons"] as? JsonObject)?.let(::parseBatonsMap) ?: emptyMap(),
            applianceClaims = (stateObj["appliance_claims"] as? JsonObject)?.let(::parseClaimsMap) ?: emptyMap(),
            promiseCount = (stateObj["promises"] as? JsonArray)?.size ?: 0,
            thermostatCount = (stateObj["thermostats"] as? JsonArray)?.size ?: 0,
        )
    }

    fun applyDelta(current: StateSnapshot, delta: DeltaEvent): StateSnapshot =
        current.copy(
            version = maxOf(current.version, delta.version),
            updatedAtMs = maxOf(current.updatedAtMs, delta.updatedAtMs),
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
