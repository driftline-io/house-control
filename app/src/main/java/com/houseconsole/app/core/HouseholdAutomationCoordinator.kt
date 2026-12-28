package com.houseconsole.app.core

import android.content.Context
import com.houseconsole.app.HouseApp
import com.houseconsole.app.assistant.BrainLogSync
import com.houseconsole.app.assistant.CallSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.kiosk.BoundedKeySet
import com.houseconsole.app.ui.VehicleDiscovery
import com.houseconsole.app.ui.activeApplianceCycles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * Coordinates foreground living-home evaluation cycles (Promises when HA Brain is absent,
 * room automation holds, tariff pre-conditioning, renter safety plugs, virtual thermostats,
 * pet guardian, guest guardrails, life-event restores, movie choreography, and arrival lighting).
 * Extracted from [com.houseconsole.app.MainActivity] so 24/7 automation logic is modular and testable.
 */
object HouseholdAutomationCoordinator {
    data class CycleCallbacks(
        val saveAndSyncEntityConfig: (EntityConfig) -> Unit,
        val executeServiceCalls: suspend (List<ServiceCallSpec>) -> Unit,
        val callService: suspend (String, String, List<String>) -> Unit,
        val callServiceRaw: suspend (String, String, String, String) -> Unit,
        val recordAction: (
            kind: String,
            title: String,
            reason: String,
            dedupeId: String,
            actions: List<String>,
            entityIds: List<String>,
            areaName: String,
            undo: List<CallSpec>,
        ) -> Unit,
        val evaluateExpiredClimateOverrides: suspend (Long) -> Unit,
        val postAlertNotification: (String, String) -> Unit,
        val updatePhoneLiveProgress: (title: String?, subtitle: String?, progressPct: Int?, route: String?) -> Unit,
    )

    suspend fun runForegroundCycle(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        homeZone: ZoneId,
        unitSystemIsFahrenheit: Boolean,
        unitPrefs: ResolvedUnitPrefs,
        useHaBrain: Boolean,
        isTabletMode: Boolean,
        localBrainActive: Boolean,
        homeName: String,
        firedLivingGuardKeys: BoundedKeySet,
        autoAppliedTariffWindows: BoundedKeySet,
        movieChoreoTracker: ChoreographyEngine.MovieChoreographyTracker,
        callbacks: CycleCallbacks,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val curCfg = config.entities

        // 1. Evaluate due promises locally only when HA Brain is not active
        val due = if (!useHaBrain) {
            curCfg.promises.filter { HouseIntelligence.isPromiseDue(it, entities, nowMs) }
        } else {
            emptyList()
        }
        if (due.isNotEmpty()) {
            val remaining = curCfg.promises.filterNot { p -> due.any { it.id == p.id } }
            callbacks.saveAndSyncEntityConfig(curCfg.copy(promises = remaining))
            val areasMap = areas.associate { it.id to it.name }
            for (p in due) {
                val triggerReason = when (p.triggerKind) {
                    "sunset" -> "One-off promise triggered at sunset."
                    "everyone_away" -> "One-off promise triggered because everyone left home."
                    "entity_state" -> {
                        val condName = entities[p.triggerConditionEntity]?.name ?: p.triggerConditionEntity
                        "One-off promise triggered when $condName reached \"${p.triggerConditionState}\"."
                    }
                    else -> "One-off scheduled promise reached its target time."
                }
                val targetEntity = entities[p.entityId]
                val undoCalls = if (!p.notifyOnly && targetEntity != null) {
                    SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(listOf(targetEntity)))
                        .map { CallSpec.from(it) }
                } else {
                    emptyList()
                }
                if (p.notifyOnly) {
                    callbacks.postAlertNotification("House Control", p.label)
                } else {
                    runCatching { callbacks.callServiceRaw(p.domain, p.service, p.entityId, p.serviceDataJson) }
                }
                val actionDesc = if (p.notifyOnly) {
                    listOf("Alert: ${p.label}")
                } else {
                    val parsedData = runCatching {
                        Json.parseToJsonElement(p.serviceDataJson) as JsonObject
                    }.getOrDefault(JsonObject(emptyMap()))
                    BrainLogSync.describeServiceCalls(
                        listOf(ServiceCallSpec(p.domain, p.service, p.entityId, parsedData)),
                        entities,
                    )
                }
                callbacks.recordAction(
                    "promise",
                    p.label,
                    triggerReason,
                    "promise:${p.id}:$nowMs",
                    actionDesc,
                    listOfNotNull(p.entityId.takeIf { it.isNotBlank() }),
                    areaOf[p.entityId]?.let { areasMap[it] }.orEmpty(),
                    undoCalls,
                )
            }
        }

        // 2. Auto-resume expired room automation holds
        val expiredHolds = curCfg.roomHolds.filter { it.untilMs in 1..nowMs }
        if (expiredHolds.isNotEmpty()) {
            val keptHolds = curCfg.roomHolds.filterNot { h -> expiredHolds.any { it.areaId == h.areaId } }
            callbacks.saveAndSyncEntityConfig(config.entities.copy(roomHolds = keptHolds))
            for (h in expiredHolds) {
                if (h.automationIds.isNotEmpty()) {
                    runCatching { callbacks.callService("automation", "turn_on", h.automationIds) }
                    val autoNames = h.automationIds.map { id -> "Resume ${entities[id]?.name ?: id}" }
                    callbacks.recordAction(
                        "hold",
                        "Resumed ${h.areaName} automations",
                        "Temporary automation pause for ${h.areaName} expired.",
                        "hold_exp:${h.areaId}:${h.untilMs}",
                        autoNames,
                        h.automationIds,
                        h.areaName,
                        emptyList(),
                    )
                }
            }
        }

        // 2b. Auto-revert expired timed climate overrides
        callbacks.evaluateExpiredClimateOverrides(nowMs)

        // 2c. Opt-in Wall Tablet Brain auto Peak Shift & Pre-Conditioning
        val tcCfg = config.entities.tariffClimate
        if (isTabletMode && entities.isNotEmpty() && (tcCfg.autoPeakShift || tcCfg.autoPrecondition)) {
            val advice = ClimateIntelligence.evaluateTariffClimateAdvice(
                config = config,
                entities = entities,
                overrides = config.entities.climateOverrides,
                nowMs = nowMs,
                zone = homeZone,
                unitPrefs = unitPrefs,
            )
            if (advice != null && !advice.alreadyApplied && advice.plans.isNotEmpty() && advice.windowKey !in autoAppliedTariffWindows) {
                val allow = (advice.isPeakShift && tcCfg.autoPeakShift) || (advice.isPrecondition && tcCfg.autoPrecondition)
                if (allow && LenaSafetiesRuntime.isRuleSuppressed("tariff_climate", nowMs)) {
                    LenaSafetiesRuntime.recordKeptQuiet("tariff_climate", advice.title, "respect_manual_undo_14d", "Paused 14 days after manual undo.", nowMs)
                } else if (allow) {
                    autoAppliedTariffWindows += advice.windowKey
                    val before = advice.plans.mapNotNull { entities[it.override.entityId] }
                    val undoCalls = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(before))
                        .map { CallSpec.from(it) }
                    val newById = advice.plans.associate { it.override.entityId to it.override }
                    val kept = config.entities.climateOverrides.filter { it.untilMs > nowMs && it.entityId !in newById }
                    callbacks.saveAndSyncEntityConfig(config.entities.copy(climateOverrides = kept + advice.plans.map { it.override }))
                    val applyCalls = advice.plans.flatMap { it.calls }
                    if (applyCalls.isNotEmpty()) runCatching { callbacks.executeServiceCalls(applyCalls) }
                    callbacks.recordAction(
                        "climate_tariff",
                        advice.title,
                        advice.detail,
                        "tariff_climate:${advice.windowKey}",
                        advice.plans.map { it.summary },
                        advice.plans.map { it.override.entityId },
                        "",
                        undoCalls,
                    )
                }
            }
        }

        // 2d. Renter Safety Plug Auto-Shutoff
        val plugAlerts = HousingModesEngine.evaluateSafetyPlugs(config, entities, nowMs)
        for (al in plugAlerts) {
            if (al.shouldAutoShutoff) {
                val key = "safety_plug:${al.rule.entityId}:${nowMs / 300_000L}"
                if (firedLivingGuardKeys.add(key)) {
                    runCatching { callbacks.executeServiceCalls(listOf(al.shutoffCall)) }
                    callbacks.recordAction(
                        "safety_plug",
                        "Safety shutoff: ${al.displayName}",
                        al.reason,
                        key,
                        listOf("Turned off ${al.displayName}"),
                        listOf(al.rule.entityId),
                        "",
                        emptyList(),
                    )
                }
            }
        }

        // 2e. Virtual Thermostats hysteresis control (Wall Tablet Brain only when HA Brain isn't owning it)
        val vts = HousingModesEngine.evaluateVirtualThermostats(config.entities.renter.virtualThermostats, entities)
        if (isTabletMode && !useHaBrain) {
            for (vt in vts) {
                val call = vt.pendingCall ?: continue
                val key = "vt:${vt.config.id}:${call.service}:${nowMs / 120_000L}"
                if (firedLivingGuardKeys.add(key)) {
                    runCatching { callbacks.executeServiceCalls(listOf(call)) }
                }
            }
        }

        // 2f. Pet Guardian thermal recovery & sunset lamp (Wall Tablet Brain only)
        if (isTabletMode && config.entities.petGuardian.enabled) {
            val pg = HouseholdLivingEngine.evaluatePetGuardian(
                config = config,
                entities = entities,
                areas = areas,
                areaOf = areaOf,
            )
            if (pg != null) {
                val isAlert = pg.alertState == HouseholdLivingEngine.PetAlertState.TOO_HOT ||
                    pg.alertState == HouseholdLivingEngine.PetAlertState.TOO_COLD
                if (isAlert && config.entities.petGuardian.autoRecoverClimate && pg.recoveryCalls.isNotEmpty()) {
                    val key = "pet_recover:${pg.recoveryCalls.first().entityId}:${nowMs / 1_800_000L}"
                    if (firedLivingGuardKeys.add(key)) {
                        runCatching { callbacks.executeServiceCalls(pg.recoveryCalls) }
                        callbacks.recordAction(
                            "pet_guardian",
                            "Pet Guardian climate recovery",
                            pg.detail,
                            key,
                            listOf(pg.recoveryLabel ?: "Adjusted climate for pets"),
                            pg.recoveryCalls.map { it.entityId }.distinct(),
                            "",
                            emptyList(),
                        )
                    }
                }
                val lampCall = pg.sunsetLightCall
                if (lampCall != null) {
                    val dayKey = "pet_lamp:${LocalDate.now(homeZone)}:${lampCall.entityId}"
                    if (firedLivingGuardKeys.add(dayKey)) {
                        runCatching { callbacks.executeServiceCalls(listOf(lampCall)) }
                        callbacks.recordAction(
                            "pet_guardian",
                            "Turned on pet comfort lamp at sunset",
                            "Everyone is still away after sunset while Pet Guardian is armed.",
                            dayKey,
                            listOf("Turned on ${entities[lampCall.entityId]?.name ?: lampCall.entityId}"),
                            listOf(lampCall.entityId),
                            "",
                            emptyList(),
                        )
                    }
                }
            }
        }

        // 2g. Guest Stay auto-expiry & climate min/max guardrails
        val gsCfg = config.entities.guestStay
        if (gsCfg.enabled) {
            val climates = entities.values.filter { it.domain == "climate" && it.available }
            val gsEval = HousingModesEngine.evaluateGuestStayGuardrails(gsCfg, climates, nowMs)
            if (gsEval.isExpired) {
                callbacks.saveAndSyncEntityConfig(config.entities.copy(guestStay = gsCfg.copy(enabled = false)))
            } else if (isTabletMode && gsEval.clampCalls.isNotEmpty()) {
                val key = "guest_clamp:${nowMs / 300_000L}"
                if (firedLivingGuardKeys.add(key)) {
                    runCatching { callbacks.executeServiceCalls(gsEval.clampCalls) }
                }
            }
        }

        // 2h. Life-Event Modes auto-expiry + pre-mode snapshot restore
        val expiredLifeModes = LifeEventModesEngine.expiredModes(config, nowMs)
        if (expiredLifeModes.isNotEmpty()) {
            val expiredIds = expiredLifeModes.map { it.id }.toSet()
            val keptModes = config.entities.lifeEventModes.activeModes.filterNot { it.id in expiredIds }
            callbacks.saveAndSyncEntityConfig(
                config.entities.copy(lifeEventModes = config.entities.lifeEventModes.copy(activeModes = keptModes)),
            )
            if (isTabletMode) {
                val restoreCalls = expiredLifeModes.flatMap { LifeEventModesEngine.buildRestoreCalls(it) }
                if (restoreCalls.isNotEmpty()) runCatching { callbacks.executeServiceCalls(restoreCalls) }
            }
        }

        // 2i. Movie Dim & Pause-to-Pathway Glow Choreography
        if (isTabletMode && !localBrainActive && entities.isNotEmpty() && config.entities.choreography.movieDimEnabled) {
            val step = movieChoreoTracker.step(
                config = config,
                entities = entities,
                areas = areas,
                areaOf = areaOf,
                nowMs = nowMs,
                zoneId = homeZone,
            )
            if (step != null && step.calls.isNotEmpty()) {
                runCatching { callbacks.executeServiceCalls(step.calls) }
                callbacks.recordAction(
                    "movie_choreography",
                    step.actionTitle,
                    "Automatic theater choreography while watching TV after dusk.",
                    "movie_choreo:${step.actionTitle}:${nowMs / 60_000L}",
                    listOf(step.actionTitle),
                    step.calls.map { it.entityId }.distinct(),
                    "",
                    emptyList(),
                )
            }
        }

        // 3. Quiet ongoing lock-screen progress notification on phones
        if (!isTabletMode) {
            val chargingEv = VehicleDiscovery.discover(config, entities).firstOrNull { it.isCharging }
            val activeCycles = activeApplianceCycles(entities)
            val activeOv = ClimateIntelligence.activeOverrides(curCfg.climateOverrides, nowMs).firstOrNull()
            val nextTimed = curCfg.promises.filter { it.triggerKind == "at_time" && it.triggerAtMs > nowMs }.minByOrNull { it.triggerAtMs }
            when {
                chargingEv != null -> {
                    val pctText = chargingEv.batteryPct?.let { "$it%" } ?: "Charging"
                    val kwText = chargingEv.chargePowerKw?.let { " · ${String.format(Locale.US, "%.1f", it)} kW" }.orEmpty()
                    val rangeText = chargingEv.rangeKm?.let { " · $it ${chargingEv.rangeUnit}" }.orEmpty()
                    callbacks.updatePhoneLiveProgress("${chargingEv.name}: $pctText$kwText", "EV charging$rangeText", chargingEv.batteryPct, "cars")
                }
                activeCycles.isNotEmpty() -> {
                    val c = activeCycles.first()
                    callbacks.updatePhoneLiveProgress("${c.name}: ${c.status}", "Active in $homeName", null, "devices")
                }
                activeOv != null -> {
                    val remMins = ((activeOv.untilMs - nowMs) / 60_000L).coerceAtLeast(1L)
                    callbacks.updatePhoneLiveProgress("${activeOv.zoneName}: ${activeOv.label.ifBlank { activeOv.kind }}", "${remMins}m remaining", null, "climate")
                }
                nextTimed != null -> {
                    val mins = ((nextTimed.triggerAtMs - nowMs) / 60_000L).coerceAtLeast(1L)
                    callbacks.updatePhoneLiveProgress(nextTimed.label, "Scheduled in ${mins}m", null, "flows")
                }
                else -> callbacks.updatePhoneLiveProgress(null, null, null, null)
            }
        }
    }

    /** Convenience wrapper building Android [CycleCallbacks] wired to [HouseApp] and [Context]. */
    fun androidCallbacks(
        context: Context,
        app: HouseApp,
        saveAndSyncEntityConfig: (EntityConfig) -> Unit,
    ): CycleCallbacks = CycleCallbacks(
        saveAndSyncEntityConfig = saveAndSyncEntityConfig,
        executeServiceCalls = { calls -> app.ha.executeServiceCalls(calls) },
        callService = { domain, service, ids -> app.ha.callService(domain, service, ids) },
        callServiceRaw = { domain, service, entityId, data -> app.ha.callServiceRaw(domain, service, entityId, data) },
        recordAction = { kind, title, reason, dedupeId, actions, entityIds, areaName, undo ->
            app.assistant.recordAction(
                kind = kind,
                title = title,
                reason = reason,
                dedupeId = dedupeId,
                actions = actions,
                entityIds = entityIds,
                areaName = areaName,
                autonomous = true,
                undo = undo,
                mirrorLogbook = true,
            )
        },
        evaluateExpiredClimateOverrides = { nowMs -> app.assistant.evaluateExpiredClimateOverrides(nowMs) },
        postAlertNotification = { title, label -> LiveProgressNotifier.postAlert(context, title, label) },
        updatePhoneLiveProgress = { title, subtitle, progressPct, route ->
            if (title != null) LiveProgressNotifier.updateLiveStatus(context, title, subtitle, progressPct = progressPct, deepLinkRoute = route)
            else LiveProgressNotifier.updateLiveStatus(context, null, null)
        },
    )

    fun evaluateArrivalPlanIfEligible(
        personId: String,
        personName: String,
        config: AppConfig,
        entities: Map<String, Entity>,
        isTabletMode: Boolean,
        isHaAdmin: Boolean,
        previouslyHomeCount: Int,
        firedLivingGuardKeys: BoundedKeySet,
        homeZone: ZoneId,
        nowMs: Long = System.currentTimeMillis(),
    ): Pair<String, HouseholdLivingEngine.ArrivalPlan>? {
        if (!isTabletMode || !config.entities.departureArrival.autoLatePathway || !isHaAdmin) return null
        val key = "arrival:$personId:${nowMs / 300_000L}"
        if (!firedLivingGuardKeys.add(key)) return null
        val hr = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(nowMs), homeZone).hour
        val plan = HouseholdLivingEngine.buildArrivalChoreography(
            config = config,
            entities = entities,
            isFirstHome = previouslyHomeCount == 0,
            hourOfDay = hr,
        )
        return key to plan
    }
}
