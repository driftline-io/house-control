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
    const val PROTOCOL_VERSION = "2.1.0"
    const val MIN_CLIENT_PROTOCOL = "2.0.0"
    const val ERR_VERSION_CONFLICT = "version_conflict"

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
    const val CMD_REPORT_PANEL_STATE = "house_control/report_panel_state"
    const val CMD_SET_PANEL_OPTION = "house_control/set_panel_option"
    const val CMD_ACK_SENTINEL_INCIDENT = "house_control/ack_sentinel_incident"
    const val CMD_CONFIGURE_SENTINEL = "house_control/configure_sentinel"
    const val CMD_SET_ACTIVE_COMFORT_PROFILE = "house_control/set_active_comfort_profile"
    const val CMD_GET_LEDGER = "house_control/get_ledger"
    const val CMD_RECORD_RECEIPT = "house_control/record_receipt"

    val READ_ONLY_COMMANDS get() = ProtocolCompatibilityPolicy.READ_ONLY_COMMANDS
    fun checkProtocolCompatibility(serverVersion: String?, serverMinClient: String?, clientVersion: String = PROTOCOL_VERSION, clientMinServer: String = MIN_CLIENT_PROTOCOL) = ProtocolCompatibilityPolicy.checkProtocolCompatibility(serverVersion, serverMinClient, clientVersion, clientMinServer)
    fun checkPingCompatibility(pingResult: JsonObject?) = ProtocolCompatibilityPolicy.checkPingCompatibility(pingResult)
    fun isMutatingHouseControlCommand(type: String) = ProtocolCompatibilityPolicy.isMutatingHouseControlCommand(type)

    const val EVENT_CHANGED = "house_control_changed"
    const val HA_CONFIG_STORAGE_URL_PATH = "house-console-config"

    val TRACKED_SECTIONS = setOf(
        "shared_config", "batons", "appliance_claims", "promises",
        "thermostats", "light_schedules", "rescue_lamps", "energy_watch",
        "kept_quiet", "automation_respect", "wall_panels", "sentinel_incidents",
        "presence_state", "tv_rooms", "tv_sleep_timers", "surplus_arbiter",
        "pv_health", "timed_commands", "load_shedding", "comfort_profiles",
        "alert_calls", "home_dossier", "floorplan_meta", "attention_dismissals",
    )

    val EXPECTED_CAPABILITIES = setOf(
        "promises", "thermostats", "batons", "claims",
        "subscribe", "light_schedules", "energy_watch", "emergency_safeties",
        "kept_quiet", "wall_panels", "sentinel", "surplus_arbiter",
        "pv_health", "timed_commands", "load_shedding", "comfort_profiles", "event_ledger",
        "home_dossier", "floorplan_meta", "attention_dismissals",
    ) + HouseControlLatterProtocol.LATTER_CAPABILITIES + CoreTvAndMediaControl.TV_CAPABILITIES + CoreAlertCallsAndPairing.ALERT_CAPABILITIES

    @Serializable
    data class BatonEntry(
        val id: String = "",
        val title: String = "",
        val doneAtMs: Long = 0L,
        val doneBy: String = "",
        val status: String = "",
        val snoozeUntilMs: Long = 0L,
    )

    @Serializable
    data class ApplianceClaimEntry(
        val entityId: String = "",
        val applianceName: String = "",
        val claimedBy: String = "",
        val claimedAtMs: Long = 0L,
    )

    @Serializable
    data class WallPanelOptionsSnapshot(
        val slug: String = "",
        val name: String = "",
        val mode: String = "",
        val dark: Boolean = false,
        val photosAtNight: Boolean? = null,
        val knockAtNight: Boolean? = null,
        val reloadAfterRestart: Boolean? = null,
        val updatedAtMs: Long = 0L,
    )

    @Serializable
    data class SentinelRowSnapshot(
        val label: String = "",
        val value: String = "",
        val status: String = "unknown",
        val source: String = "",
    )

    @Serializable
    data class SentinelIncidentSnapshot(
        val id: String = "",
        val title: String = "",
        val status: String = "firing",
        val severity: String = "warning",
        val target: String = "",
        val summary: String = "",
        val updatedAtMs: Long = 0L,
        val resolvedAtMs: Long? = null,
        val acknowledged: Boolean = false,
        val rows: List<SentinelRowSnapshot> = emptyList(),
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
        val wallPanels: Map<String, WallPanelOptionsSnapshot>? = null,
        val sentinelIncidents: List<SentinelIncidentSnapshot>? = null,
        val sentinelConfigured: Boolean? = null,
        val presenceState: HouseControlLatterProtocol.PresenceStateSnapshot? = null,
        val tvRooms: CoreTvAndMediaControl.TvRoomsState? = null,
        val tvSleepTimers: Map<String, CoreTvAndMediaControl.TvSleepTimerState>? = null,
        val alertCalls: CoreAlertCallsAndPairing.AlertCallsStateSnapshot? = null,
        val attentionDismissals: Map<String, CoreAttentionDismissalSync.AttentionDismissalEntry>? = null,
    )

    @Serializable
    data class StateSnapshot(
        val version: Long = 0L, val updatedAtMs: Long = 0L,
        val batonsUpdatedAtMs: Long? = null, val claimsUpdatedAtMs: Long? = null,
        val batons: Map<String, BatonEntry> = emptyMap(),
        val applianceClaims: Map<String, ApplianceClaimEntry> = emptyMap(),
        val wallPanels: Map<String, WallPanelOptionsSnapshot> = emptyMap(),
        val sentinelIncidents: List<SentinelIncidentSnapshot> = emptyList(),
        val sentinelConfigured: Boolean = false,
        val presenceState: HouseControlLatterProtocol.PresenceStateSnapshot = HouseControlLatterProtocol.PresenceStateSnapshot(),
        val tvRooms: CoreTvAndMediaControl.TvRoomsState = CoreTvAndMediaControl.TvRoomsState(),
        val tvSleepTimers: Map<String, CoreTvAndMediaControl.TvSleepTimerState> = emptyMap(),
        val alertCalls: CoreAlertCallsAndPairing.AlertCallsStateSnapshot = CoreAlertCallsAndPairing.AlertCallsStateSnapshot(),
        val attentionDismissals: Map<String, CoreAttentionDismissalSync.AttentionDismissalEntry> = emptyMap(),
        val promiseCount: Int = 0, val thermostatCount: Int = 0, val lightScheduleCount: Int = 0, val rescueCount: Int = 0,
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

    fun ackBatonPayload(
        batonId: String,
        title: String,
        done: Boolean,
        actor: String,
        status: String = "done",
        snoozeUntilMs: Long = 0L,
    ): JsonObject =
        buildJsonObject {
            put("baton_id", batonId)
            put("title", title)
            put("done", done)
            put("actor", actor)
            if (status != "done" || snoozeUntilMs > 0L) {
                put("status", status)
                if (snoozeUntilMs > 0L) put("snooze_until_ms", snoozeUntilMs)
            }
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
        val panels = (obj["wall_panels"] as? JsonObject)?.let(::parseWallPanelsMap)
        val incidents = (obj["sentinel_incidents"] as? JsonArray)?.let(::parseSentinelList)
        val sConf = (obj["sentinel_configured"] as? JsonPrimitive)?.booleanOrNull
        val pState = (obj["presence_state"] as? JsonObject)?.let(HouseControlLatterProtocol::parsePresenceState)
        val tvR = (obj["tv_rooms"] as? JsonObject)?.let(CoreTvAndMediaControl::parseTvRoomsState)
        val tvTimers = (obj["tv_sleep_timers"] as? JsonObject)?.let(CoreTvAndMediaControl::parseTvSleepTimers)
        val alerts = (obj["alert_calls"] as? JsonObject)?.let(CoreAlertCallsAndPairing::parseAlertCallsState)
        val attnDismissals = (obj["attention_dismissals"] as? JsonObject)?.let(CoreAttentionDismissalSync::parseMap)
        return DeltaEvent(
            version, updatedAtMs, batonsUpdatedAtMs, claimsUpdatedAtMs, changed,
            batons, claims, panels, incidents, sConf, pState, tvR, tvTimers, alerts, attnDismissals,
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
            wallPanels = (stateObj["wall_panels"] as? JsonObject)?.let(::parseWallPanelsMap) ?: emptyMap(),
            sentinelIncidents = (stateObj["sentinel_incidents"] as? JsonArray)?.let(::parseSentinelList) ?: emptyList(),
            sentinelConfigured = (stateObj["sentinel_configured"] as? JsonPrimitive)?.booleanOrNull == true,
            presenceState = HouseControlLatterProtocol.parsePresenceState(stateObj["presence_state"] as? JsonObject),
            tvRooms = CoreTvAndMediaControl.parseTvRoomsState(stateObj["tv_rooms"] as? JsonObject),
            tvSleepTimers = CoreTvAndMediaControl.parseTvSleepTimers(stateObj["tv_sleep_timers"] as? JsonObject),
            alertCalls = CoreAlertCallsAndPairing.parseAlertCallsState(stateObj["alert_calls"] as? JsonObject),
            attentionDismissals = CoreAttentionDismissalSync.parseMap(stateObj["attention_dismissals"] as? JsonObject),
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
            wallPanels = delta.wallPanels ?: current.wallPanels,
            sentinelIncidents = delta.sentinelIncidents ?: current.sentinelIncidents,
            sentinelConfigured = delta.sentinelConfigured ?: current.sentinelConfigured,
            presenceState = delta.presenceState ?: current.presenceState,
            tvRooms = delta.tvRooms ?: current.tvRooms,
            tvSleepTimers = delta.tvSleepTimers ?: current.tvSleepTimers,
            alertCalls = delta.alertCalls ?: current.alertCalls,
            attentionDismissals = delta.attentionDismissals ?: current.attentionDismissals,
        )

    private fun parseSentinelList(arr: JsonArray): List<SentinelIncidentSnapshot> = arr.mapNotNull { el ->
        val item = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
        val rows = (item["rows"] as? JsonArray)?.mapNotNull { r ->
            val ro = runCatching { r.jsonObject }.getOrNull() ?: return@mapNotNull null
            SentinelRowSnapshot(
                label = strOrNull(ro, "label").orEmpty(),
                value = strOrNull(ro, "value").orEmpty(),
                status = strOrNull(ro, "status") ?: "unknown",
                source = strOrNull(ro, "source").orEmpty(),
            )
        }.orEmpty()
        SentinelIncidentSnapshot(
            id = strOrNull(item, "id").orEmpty(),
            title = strOrNull(item, "title").orEmpty(),
            status = strOrNull(item, "status") ?: "firing",
            severity = strOrNull(item, "severity") ?: "warning",
            target = strOrNull(item, "target").orEmpty(),
            summary = strOrNull(item, "summary").orEmpty(),
            updatedAtMs = (item["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            resolvedAtMs = (item["resolved_at_ms"] as? JsonPrimitive)?.longOrNull,
            acknowledged = (item["acknowledged"] as? JsonPrimitive)?.booleanOrNull == true,
            rows = rows,
        )
    }.filter { it.id.isNotEmpty() }

    private fun parseWallPanelsMap(obj: JsonObject): Map<String, WallPanelOptionsSnapshot> {
        val out = LinkedHashMap<String, WallPanelOptionsSnapshot>(obj.size)
        for ((k, v) in obj) {
            val item = runCatching { v.jsonObject }.getOrNull() ?: continue
            out[k] = WallPanelOptionsSnapshot(
                slug = (item["slug"] as? JsonPrimitive)?.content ?: k,
                name = (item["name"] as? JsonPrimitive)?.content ?: k,
                mode = (item["mode"] as? JsonPrimitive)?.content.orEmpty(),
                dark = (item["dark"] as? JsonPrimitive)?.booleanOrNull == true,
                photosAtNight = (item["photos_at_night"] as? JsonPrimitive)?.booleanOrNull,
                knockAtNight = (item["knock_at_night"] as? JsonPrimitive)?.booleanOrNull,
                reloadAfterRestart = (item["reload_after_restart"] as? JsonPrimitive)?.booleanOrNull,
                updatedAtMs = (item["updated_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }
        return out
    }

    private fun parseBatonsMap(obj: JsonObject): Map<String, BatonEntry> {
        val out = LinkedHashMap<String, BatonEntry>(obj.size)
        for ((k, v) in obj) {
            val item = runCatching { v.jsonObject }.getOrNull() ?: continue
            out[k] = BatonEntry(
                id = (item["id"] as? JsonPrimitive)?.content ?: k,
                title = (item["title"] as? JsonPrimitive)?.content ?: "",
                doneAtMs = (item["done_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                doneBy = (item["done_by"] as? JsonPrimitive)?.content ?: "",
                status = (item["status"] as? JsonPrimitive)?.content.orEmpty(),
                snoozeUntilMs = (item["snooze_until_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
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

    fun reportPanelStatePayload(
        slug: String,
        name: String,
        mode: String,
        dark: Boolean,
        lux: Double? = null,
        motion: Boolean? = null,
        face: Boolean? = null,
        screen: Boolean? = null,
        batteryPct: Int? = null,
        batteryTempC: Double? = null,
        photosAtNight: Boolean? = null,
        knockAtNight: Boolean? = null,
        reloadAfterRestart: Boolean? = null,
    ): JsonObject = buildJsonObject {
        put("slug", slug)
        put("name", name)
        put("mode", mode)
        put("dark", dark)
        lux?.takeIf { it.isFinite() }?.let { put("lux", it) }
        motion?.let { put("motion", it) }
        face?.let { put("face", it) }
        screen?.let { put("screen", it) }
        batteryPct?.let { put("battery_pct", it) }
        batteryTempC?.takeIf { it.isFinite() }?.let { put("battery_temp_c", it) }
        photosAtNight?.let { put("photos_at_night", it) }
        knockAtNight?.let { put("knock_at_night", it) }
        reloadAfterRestart?.let { put("reload_after_restart", it) }
    }

    fun setPanelOptionPayload(slug: String, option: String, value: Boolean): JsonObject = buildJsonObject {
        put("slug", slug)
        put("option", option)
        put("value", value)
    }

    fun ackSentinelIncidentPayload(incidentId: String = "", dismiss: Boolean = false, clearResolved: Boolean = false): JsonObject = buildJsonObject {
        if (incidentId.isNotEmpty()) put("incident_id", incidentId)
        put("dismiss", dismiss)
        put("clear_resolved", clearResolved)
    }

    fun configureSentinelPayload(action: String): JsonObject = buildJsonObject {
        put("action", action)
    }
}
