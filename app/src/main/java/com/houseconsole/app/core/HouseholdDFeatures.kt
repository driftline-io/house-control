package com.houseconsole.app.core

import com.houseconsole.app.assistant.AssistantLogEntry
import com.houseconsole.app.assistant.FamilyRhythm
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Core engines for Part D features (#22–#30):
 * - #22 Call Family "Someone is coming" reply
 * - #23 "Why did this happen?" entity provenance
 * - #24 Care log & double-dose warning
 * - #25 "Someone took the washing" claim suppression
 * - #26 True Rewind real HA history interpolation
 * - #27 "Who can see me" privacy summary
 * - #28 Lost phone ring helper
 * - #30 Small wall moments
 */
object HouseholdDFeatures {

    /* ------------------------------------------------------------------ */
    /* #22 SOMEONE IS COMING (CALL FAMILY REPLY)                          */
    /* ------------------------------------------------------------------ */

    private const val CALL_FAMILY_MARKER = "pressed Call Family"
    private const val COMING_PREFIX = "I'm coming — "

    fun isCallFamilyAlert(msg: FamilyMessage): Boolean =
        msg.text.contains(CALL_FAMILY_MARKER, ignoreCase = true)

    fun buildComingReply(responderName: String): String =
        "$COMING_PREFIX${responderName.ifBlank { "Family" }}"

    fun activeResponderName(messages: List<FamilyMessage>, nowMs: Long = System.currentTimeMillis()): String? {
        val cutoff = nowMs - 15 * 60_000L
        val latest = messages
            .filter { it.ts >= cutoff && it.text.startsWith(COMING_PREFIX) }
            .maxByOrNull { it.ts }
            ?: return null
        return latest.text.removePrefix(COMING_PREFIX).trim().ifBlank { latest.senderName }
    }

    /* ------------------------------------------------------------------ */
    /* #23 WHY DID THIS HAPPEN?                                           */
    /* ------------------------------------------------------------------ */

    data class EntityExplanation(
        val entityId: String,
        val entityName: String,
        val summary: String,
        val stopFlowId: String? = null,
        val stopFlowName: String? = null,
    )

    fun explainEntityState(
        entityId: String,
        entities: Map<String, Entity>,
        brainLogs: List<AssistantLogEntry>,
        flows: List<HouseFlow>,
        nowMs: Long = System.currentTimeMillis(),
    ): EntityExplanation {
        val e = entities[entityId]
        val name = e?.name ?: entityId
        val state = e?.state ?: "unknown"
        val log = brainLogs
            .filter { entityId in it.entityIds && it.ts <= nowMs }
            .maxByOrNull { it.ts }
        if (log != null) {
            val clock = SafetyAndTruthHelpers.formatClockHm(log.ts)
            val matchingFlow = flows.firstOrNull { it.enabled && (it.actionEntityId == entityId || log.title.contains(it.name, ignoreCase = true)) }
            return EntityExplanation(
                entityId = entityId,
                entityName = name,
                summary = "$name is $state ($clock — ${log.title}).",
                stopFlowId = matchingFlow?.id,
                stopFlowName = matchingFlow?.name,
            )
        }
        val changedClock = e?.lastChanged?.takeIf { it > 1_000_000_000.0 }
            ?.let { SafetyAndTruthHelpers.formatClockHm((it * 1000.0).toLong()) }
        val whenText = changedClock?.let { " at $it" }.orEmpty()
        return EntityExplanation(
            entityId = entityId,
            entityName = name,
            summary = "$name changed to $state$whenText (manual or Home Assistant automation).",
        )
    }

    /* ------------------------------------------------------------------ */
    /* #24 CARE LOG & DOUBLE-DOSE WARNING                                 */
    /* ------------------------------------------------------------------ */

    data class CareLogEntry(
        val title: String,
        val actorName: String,
        val timestampMs: Long,
        val isDue: Boolean,
    )

    data class DoubleDoseWarning(
        val itemTitle: String,
        val lastActor: String,
        val minutesAgo: Int,
    )

    fun evaluateDoubleDose(
        baton: HouseholdBaton,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = 4L * 3_600_000L,
    ): DoubleDoseWarning? {
        val lastMs = baton.doneAtMs
        if (lastMs <= 0L) return null
        val elapsed = nowMs - lastMs
        if (elapsed !in 0L..windowMs) return null
        val actor = baton.doneBy.ifBlank { "Someone" }
        return DoubleDoseWarning(
            itemTitle = baton.title,
            lastActor = actor,
            minutesAgo = (elapsed / 60_000L).toInt().coerceAtLeast(1),
        )
    }

    fun buildCareLog(batons: List<HouseholdBaton>, nowMs: Long = System.currentTimeMillis()): List<CareLogEntry> =
        batons.map { b ->
            CareLogEntry(
                title = b.title,
                actorName = b.doneBy.ifBlank { "Not yet logged" },
                timestampMs = b.doneAtMs,
                isDue = b.doneAtMs <= 0L || (nowMs - b.doneAtMs) >= 12L * 3_600_000L,
            )
        }.sortedByDescending { it.timestampMs }

    /* ------------------------------------------------------------------ */
    /* #25 SOMEONE TOOK THE WASHING                                       */
    /* ------------------------------------------------------------------ */

    fun shouldSuppressApplianceAlert(
        entityId: String,
        claims: List<ApplianceClaim>,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = 4L * 3_600_000L,
    ): Boolean = claims.any { c ->
        c.entityId == entityId && c.claimedAtMs > 0L && (nowMs - c.claimedAtMs) in 0L..ttlMs
    }

    /* ------------------------------------------------------------------ */
    /* #26 TRUE REWIND (REAL HA HISTORY INTERPOLATION)                    */
    /* ------------------------------------------------------------------ */

    data class HistoryPoint(val epochMs: Long, val state: String, val numeric: Double? = state.toDoubleOrNull())

    fun parseHistoryResponse(raw: Map<String, List<kotlinx.serialization.json.JsonObject>>): Map<String, List<HistoryPoint>> =
        raw.mapValues { (_, list) ->
            list.mapNotNull { obj ->
                val state = (obj["s"] ?: obj["state"])?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
                    ?.takeIf { it.isNotBlank() && it !in setOf("unavailable", "unknown") } ?: return@mapNotNull null
                val luSec = (obj["lu"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                val lcIso = (obj["last_changed"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                val epochMs = when {
                    luSec != null && luSec > 1_000_000_000.0 -> (luSec * 1000.0).toLong()
                    !lcIso.isNullOrBlank() -> runCatching { java.time.Instant.parse(lcIso).toEpochMilli() }.getOrNull()
                    else -> null
                } ?: return@mapNotNull null
                HistoryPoint(epochMs, state, state.toDoubleOrNull())
            }.sortedBy { it.epochMs }
        }

    data class AreaRewindSnapshot(
        val areaId: String,
        val tempC: Double?,
        val lightsOn: Int,
        val occupied: Boolean,
    )

    fun sampleAreaFromHistory(
        areaId: String,
        targetMs: Long,
        historyByEntity: Map<String, List<HistoryPoint>>,
        areaOf: Map<String, String>,
    ): AreaRewindSnapshot {
        val areaEntities = areaOf.filterValues { it == areaId }.keys
        var tempSum = 0.0
        var tempCount = 0
        var lightsOn = 0
        var occupied = false
        for (eid in areaEntities) {
            val pts = historyByEntity[eid].orEmpty()
            val sample = pts.lastOrNull { it.epochMs <= targetMs } ?: continue
            val domain = eid.substringBefore('.')
            when (domain) {
                "light" -> if (sample.state == "on") {
                    lightsOn++
                    occupied = true
                }
                "binary_sensor" -> if (sample.state == "on") occupied = true
                "sensor", "climate" -> sample.numeric?.takeIf { it in 5.0..45.0 }?.let {
                    tempSum += it
                    tempCount++
                }
            }
        }
        return AreaRewindSnapshot(
            areaId = areaId,
            tempC = if (tempCount > 0) tempSum / tempCount else null,
            lightsOn = lightsOn,
            occupied = occupied,
        )
    }

    /* ------------------------------------------------------------------ */
    /* #27 WHO CAN SEE ME                                                 */
    /* ------------------------------------------------------------------ */

    data class PrivacyVisibilitySummary(
        val locationSharedWith: List<String>,
        val externalMapLookupsOn: Boolean,
        val isLocationPaused: Boolean,
        val aiGatewayOn: Boolean,
    )

    fun buildPrivacySummary(
        config: AppConfig,
        entities: Map<String, Entity>,
        selfPersonId: String?,
        nowMs: Long = System.currentTimeMillis(),
        aiGatewayOn: Boolean = false,
    ): PrivacyVisibilitySummary {
        val fl = config.entities.familyLocator
        val pausedUntil = selfPersonId?.let { fl.pausedMembers[it] } ?: 0L
        val isPaused = pausedUntil > nowMs || (selfPersonId != null && selfPersonId in fl.hiddenPersonIds)
        val viewers = if (isPaused) emptyList() else EntityResolver.people(entities)
            .filter { it.id != selfPersonId }
            .map { it.name }
        return PrivacyVisibilitySummary(
            locationSharedWith = viewers,
            externalMapLookupsOn = fl.externalMapLookupsEnabled,
            isLocationPaused = isPaused,
            aiGatewayOn = aiGatewayOn,
        )
    }

    /* ------------------------------------------------------------------ */
    /* #28 LOST PHONE BUTTON                                              */
    /* ------------------------------------------------------------------ */

    fun findNotifyServiceForPerson(personId: String?, entities: Map<String, Entity>): String? {
        val person = personId?.let { entities[it] }
        if (person != null) return FamilyRhythm.notifyServiceFor(person, entities)
        return EntityResolver.people(entities).firstNotNullOfOrNull { FamilyRhythm.notifyServiceFor(it, entities) }
    }

    suspend fun ringLostPhone(ha: HaSocket, notifyService: String): Result<Unit> = runCatching {
        ha.service(
            "notify",
            notifyService,
            buildJsonObject {
                put("title", "Find My Phone")
                put("message", "House Control is ringing this phone.")
                put(
                    "data",
                    buildJsonObject {
                        put("ttl", 0)
                        put("priority", "high")
                        put("channel", "alarm_stream")
                        put("importance", "max")
                    },
                )
            },
        )
    }

    /* ------------------------------------------------------------------ */
    /* #30 SMALL WALL MOMENTS                                             */
    /* ------------------------------------------------------------------ */

    data class WallMoment(val id: String, val title: String, val subtitle: String, val icon: String)

    fun evaluateWallMoments(
        entities: Map<String, Entity>,
        config: AppConfig,
        nowMs: Long = System.currentTimeMillis(),
        hourOfDay: Int = java.time.ZonedDateTime.now().hour,
    ): List<WallMoment> {
        val moments = mutableListOf<WallMoment>()
        // 1. Welcome home (person arrived in last 3 min)
        EntityResolver.people(entities).firstOrNull { p ->
            p.state.equals("home", ignoreCase = true) &&
                p.lastChanged > 1_000_000_000.0 &&
                (nowMs - (p.lastChanged * 1000.0).toLong()) in 0L..180_000L
        }?.let { p ->
            moments += WallMoment("welcome_${p.id}", "Welcome home, ${p.name}", "Arrived just now", "home-heart")
        }
        // 2. Own car rolls in (EV arrived in last 3 min)
        config.entities.resolvedEvs().firstOrNull { ev ->
            val loc = ev.location.takeIf { it.isNotBlank() }?.let { entities[it] } ?: return@firstOrNull false
            loc.state.equals("home", ignoreCase = true) &&
                loc.lastChanged > 1_000_000_000.0 &&
                (nowMs - (loc.lastChanged * 1000.0).toLong()) in 0L..180_000L
        }?.let { ev ->
            val label = ev.name.ifBlank { "Your EV" }
            moments += WallMoment("ev_home_${ev.prefix.ifBlank { label }}", "$label is home", "Rolled into the driveway", "car-electric")
        }
        // 3. House goes dark at goodnight
        if (hourOfDay >= 21 || hourOfDay < 5) {
            val locks = EntityResolver.houseLocks(config, entities)
            val allLocked = locks.isNotEmpty() && locks.all { it.available && it.state == "locked" }
            val anyLightOn = entities.values.any { it.domain == "light" && it.on }
            if (allLocked && !anyLightOn) {
                moments += WallMoment("goodnight_dark", "House is settled for the night", "All locks locked · lights off", "weather-night")
            }
        }
        return moments
    }
}
