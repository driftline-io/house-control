package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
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

    fun formatClockHm(epochMs: Long, zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault()): String =
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(zoneId)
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
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): SweepReceipt {
        val clock = formatClockHm(nowMs, zoneId)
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

    fun mergeSweepRetry(prev: SweepReceipt?, retry: SweepReceipt): SweepReceipt {
        val baseTitle = (prev?.title ?: retry.title).removeSuffix(" Retry").ifBlank { retry.title }
        return SweepReceipt(
            title = baseTitle,
            clock = retry.clock,
            succeeded = prev?.succeeded.orEmpty() + retry.succeeded,
            failed = retry.failed,
        )
    }

    suspend fun retrySweepWithReceipt(
        ha: HaSocket,
        prev: SweepReceipt?,
        entities: Map<String, Entity>,
        failedCalls: List<ServiceCallSpec>,
        zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): SweepReceipt {
        val next = executeSweepWithReceipt(ha, prev?.title ?: "Sweep", entities, failedCalls, zoneId = zoneId)
        return mergeSweepRetry(prev, next)
    }

    private val CAM_PROXY_REGEX = Regex("""/api/camera_proxy(?:_stream)?/(camera\.[a-zA-Z0-9_]+)""")
    private val RESTRICTED_PATH_MARKERS = listOf("/api/frigate/", "/api/hassio_ingress/", "/api/states", "/api/history", "/api/config")

    fun checkRestrictedHaImagePath(cleanPath: String, sameOrigin: Boolean, enforceCam: (String) -> Unit) {
        val trimmed = cleanPath.trim()
        if (trimmed.contains("%2e", ignoreCase = true) || trimmed.contains("..")) {
            throw SecurityException("Path traversal blocked: $trimmed")
        }
        val rawPath = runCatching { java.net.URI(trimmed).normalize().path }.getOrNull()?.takeIf { it.isNotBlank() } ?: trimmed
        if (rawPath.contains("..")) throw SecurityException("Path traversal blocked: $trimmed")
        val camMatch = CAM_PROXY_REGEX.find(rawPath)
        if (camMatch != null) {
            enforceCam(camMatch.groupValues[1])
            return
        }
        if (rawPath.contains("/api/camera_proxy", ignoreCase = true)) {
            throw SecurityException("Restricted session requires explicit camera entity: $rawPath")
        }
        if (RESTRICTED_PATH_MARKERS.any { rawPath.contains(it, ignoreCase = true) }) {
            throw SecurityException("Restricted session cannot access internal HA integration path: $rawPath")
        }
        if (sameOrigin && !rawPath.startsWith("/api/media_player_proxy/") && !rawPath.startsWith("/api/image_proxy/")) {
            throw SecurityException("Restricted session cannot access internal path: $rawPath")
        }
    }

    fun validateRestrictedHaRestPath(path: String) {
        val clean = path.trim().trimStart('/')
        if (clean == "calendars" || clean.startsWith("calendars/") || clean.startsWith("history/period")) return
        throw SecurityException("REST endpoint '$clean' is blocked under restricted access")
    }

    suspend fun setPersonRoleLabel(ha: HaSocket, personId: String, nextRole: PersonRole): Boolean = runCatching {
        val roleLabels = setOf("adult", "adults", "parent", "parents", "child", "children", "kid", "kids")
        val existingLabels = ha.call("config/label_registry/list")
        val arr = (existingLabels as? kotlinx.serialization.json.JsonArray).orEmpty()
        fun findLabelId(name: String): String? = arr.firstOrNull { el ->
            val obj = el as? kotlinx.serialization.json.JsonObject ?: return@firstOrNull false
            val lid = (obj["label_id"] as? JsonPrimitive)?.content.orEmpty()
            val lname = (obj["name"] as? JsonPrimitive)?.content.orEmpty()
            lid.equals(name, ignoreCase = true) || lname.equals(name, ignoreCase = true)
        }?.let { (it as? kotlinx.serialization.json.JsonObject)?.get("label_id")?.let { p -> (p as? JsonPrimitive)?.content } }

        val targetId = when (nextRole) {
            PersonRole.ADULT -> findLabelId("adult") ?: run {
                val created = ha.call("config/label_registry/create", buildJsonObject { put("name", "Adult") }) as? kotlinx.serialization.json.JsonObject
                (created?.get("label_id") as? JsonPrimitive)?.content ?: "adult"
            }
            PersonRole.CHILD -> findLabelId("child") ?: run {
                val created = ha.call("config/label_registry/create", buildJsonObject { put("name", "Child") }) as? kotlinx.serialization.json.JsonObject
                (created?.get("label_id") as? JsonPrimitive)?.content ?: "child"
            }
            PersonRole.UNSPECIFIED -> null
        }
        val entReg = ha.call("config/entity_registry/get", buildJsonObject { put("entity_id", personId) }) as? kotlinx.serialization.json.JsonObject
        val kept = ((entReg?.get("labels") as? kotlinx.serialization.json.JsonArray).orEmpty())
            .mapNotNull { (it as? JsonPrimitive)?.content }
            .filter { it.trim().lowercase() !in roleLabels }
        val updated = if (targetId != null) (kept + targetId).distinct() else kept
        ha.call("config/entity_registry/update", buildJsonObject {
            put("entity_id", personId)
            put("labels", JsonArray(updated.map { JsonPrimitive(it) }))
        })
        ha.refreshLabels()
        ha.recomputeAccessPolicy()
        true
    }.getOrDefault(false)

    fun emergencyDialNumber(countryCode: String = java.util.Locale.getDefault().country): String =
        when (countryCode.trim().uppercase(java.util.Locale.US)) {
            "AU" -> "000"
            "GB", "UK", "HK", "SG", "MY" -> "999"
            "NZ" -> "111"
            "US", "CA", "MX", "PH", "DO" -> "911"
            "JP", "KR", "TW" -> "119"
            else -> "112"
        }

    fun shouldUseHaBrain(haBrainPresent: Boolean, preferHaBrain: Boolean): Boolean =
        haBrainPresent && preferHaBrain

    fun haBrainAckBatonPayload(batonId: String, title: String, done: Boolean, actor: String): JsonObject =
        com.houseconsole.core.ha.HouseControlProtocol.ackBatonPayload(batonId, title, done, actor)

    fun haBrainClaimAppliancePayload(entityId: String, applianceName: String, actor: String): JsonObject =
        com.houseconsole.core.ha.HouseControlProtocol.claimAppliancePayload(entityId, applianceName, actor)

    fun haBrainSyncPromisesPayload(promises: List<HousePromise>): JsonObject =
        com.houseconsole.core.ha.HouseControlProtocol.syncPromisesPayload(
            promises.map { p ->
                com.houseconsole.core.ha.HouseControlProtocol.PromiseSyncSpec(
                    id = p.id,
                    label = p.label,
                    entityId = p.entityId,
                    domain = p.domain,
                    service = p.service,
                    serviceDataJson = p.serviceDataJson,
                    triggerKind = p.triggerKind,
                    triggerAtMs = p.triggerAtMs,
                    triggerConditionEntity = p.triggerConditionEntity,
                    triggerConditionState = p.triggerConditionState,
                    notifyOnly = p.notifyOnly,
                    createdAt = p.createdAt,
                )
            },
        )

    fun haBrainSyncThermostatsPayload(thermostats: List<VirtualThermostatConfig>): JsonObject =
        com.houseconsole.core.ha.HouseControlProtocol.syncThermostatsPayload(
            thermostats.map { vt ->
                com.houseconsole.core.ha.HouseControlProtocol.ThermostatSyncSpec(
                    id = vt.id,
                    name = vt.name,
                    switchEntityId = vt.switchEntityId,
                    tempSensorEntityId = vt.tempSensorEntityId,
                    mode = vt.mode,
                    targetTempC = vt.targetTempC,
                    hysteresisC = vt.hysteresisC,
                    enabled = vt.enabled,
                )
            },
        )

    suspend fun syncHaBrainRules(
        ha: HaSocket,
        promises: List<HousePromise>,
        thermostats: List<VirtualThermostatConfig>,
        lightSchedules: List<com.houseconsole.core.ha.LightScheduleRule> = emptyList(),
        energyWatch: EnergyWatchConfig = EnergyWatchConfig(),
        runtime: LightScheduleRuntime? = null,
    ) {
        runCatching { ha.callHaBrain("house_control/sync_promises", haBrainSyncPromisesPayload(promises)) }
        runCatching { ha.callHaBrain("house_control/sync_thermostats", haBrainSyncThermostatsPayload(thermostats)) }
        if (runtime != null) {
            runCatching { runtime.syncToHaBrain(lightSchedules, energyWatch) }
        }
    }

    fun relayApplianceClaimToHaBrain(
        scope: CoroutineScope,
        ha: HaSocket,
        useHaBrain: Boolean,
        asNext: Boolean,
        entityId: String,
        applianceName: String,
        actor: String,
    ) {
        if (!useHaBrain || asNext) return
        scope.launch {
            ha.callHaBrain("house_control/claim_appliance", haBrainClaimAppliancePayload(entityId, applianceName, actor))
        }
    }

    fun appendOfflineLockWarnings(
        config: AppConfig,
        entities: Map<String, Entity>,
        items: MutableList<HouseholdLivingEngine.PreFlightItem>,
        affectedIds: MutableSet<String>,
    ) {
        val offlineLocks = entities.values.filter { e ->
            e.domain == "lock" && !e.available && !EntityResolver.isEvEntity(config, e.id)
        }
        if (offlineLocks.isEmpty()) return
        offlineLocks.forEach { affectedIds += it.id }
        items += HouseholdLivingEngine.PreFlightItem(
            id = "pf_locks_offline",
            severity = "warn",
            icon = "lock-alert",
            title = "${offlineLocks.size} ${if (offlineLocks.size == 1) "lock" else "locks"} unreachable",
            detail = offlineLocks.joinToString(", ") { it.name },
        )
    }
}
