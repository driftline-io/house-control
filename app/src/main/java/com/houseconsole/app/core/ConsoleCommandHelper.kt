package com.houseconsole.app.core

import com.houseconsole.app.HouseApp
import com.houseconsole.app.assistant.BrainLogSync
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.EntityRecencyStore
import com.houseconsole.app.ui.LightScenePreset
import com.houseconsole.app.ui.LightsModel
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import com.houseconsole.app.kiosk.BoundedKeySet
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZonedDateTime

/**
 * Coordinates imperative command actions invoked from [com.houseconsole.app.MainActivity]
 * (light groups, climate overrides, moods, concierge plans, and audio handoffs) cleanly
 * outside the top-level Compose tree.
 */
class ConsoleCommandHelper(
    private val app: HouseApp,
    private val homeZoneProvider: () -> java.time.ZoneId,
    private val familySenderNameProvider: () -> String,
    private val autoAppliedTariffWindows: BoundedKeySet,
    private val saveAndSyncEntityConfig: (EntityConfig) -> Unit,
    private val recordUndo: (String, Iterable<Entity>) -> Unit,
    private val runHa: (String, suspend () -> Unit) -> Unit,
    private val onActionInfo: (String) -> Unit,
    private val refreshFridgeTodos: () -> Unit,
) {
    fun applySavedMood(mood: SavedScene, entities: Map<String, Entity>) {
        val before = mood.states.mapNotNull { entities[it.entityId] }
        recordUndo("Applied ${mood.name}", before)
        val calls = SceneSnapshotter.buildRestoreCalls(mood.states)
        runHa("mood ${mood.name}") { app.ha.executeServiceCalls(calls) }
    }

    fun upsertSavedMood(scene: SavedScene) {
        val cur = app.config.current.entities.savedScenes
        val updated = if (cur.any { it.id == scene.id }) cur.map { if (it.id == scene.id) scene else it } else cur + scene
        saveAndSyncEntityConfig(app.config.current.entities.copy(savedScenes = updated))
    }

    fun deleteSavedMood(sceneId: String) {
        val cur = app.config.current.entities
        saveAndSyncEntityConfig(cur.copy(savedScenes = cur.savedScenes.filterNot { it.id == sceneId }))
    }

    private fun armServerTimedCommand(ov: ClimateOverride, nowMs: Long) {
        if (!app.ha.haBrainActive.value || app.ha.isRestrictedOrChildSession()) return
        val durSec = ((ov.untilMs - nowMs) / 1000L).coerceIn(10L, 86_400L).toInt()
        val isOff = ov.restoreMode.equals("off", ignoreCase = true)
        val cmdObj = buildJsonObject {
            put("entity_id", ov.entityId)
            put("duration_sec", durSec)
            put("action_service", if (isOff) "turn_on" else "set_hvac_mode")
            put("revert_service", if (isOff) "turn_off" else "set_hvac_mode")
            put("revert_data", buildJsonObject {
                put("hvac_mode", if (isOff) "off" else ov.restoreMode.lowercase())
                val rt = ov.restoreTemp
                if (!isOff && rt != null && ov.restoreMode.lowercase() !in setOf("dry", "fan_only")) put("temperature", rt)
            })
        }
        app.scope.launch {
            runCatching {
                app.ha.call(CoreEnergyArbiterAndPvHealth.CMD_ARM_TIMED_COMMAND, buildJsonObject { put("command", cmdObj) })
            }
        }
    }

    private fun cancelServerTimedCommand(entityId: String) {
        if (!app.ha.haBrainActive.value || app.ha.isRestrictedOrChildSession()) return
        app.scope.launch {
            runCatching {
                app.ha.call(CoreEnergyArbiterAndPvHealth.CMD_CANCEL_TIMED_COMMAND, buildJsonObject { put("entity_id", entityId) })
            }
        }
    }

    fun clearClimateOverrideEntry(entityId: String) {
        val cur = app.config.current.entities.climateOverrides
        if (cur.any { it.entityId == entityId }) {
            val next = cur.filterNot { it.entityId == entityId }
            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
            ClimateOverrideScheduler.sync(app, next)
            cancelServerTimedCommand(entityId)
        }
    }

    fun applyClimateOverridePlans(plans: List<ClimateIntelligence.OverridePlan>, undoLabel: String) {
        if (plans.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val curEnts = app.ha.entities.value
        val before = plans.mapNotNull { curEnts[it.override.entityId] }
        if (before.isNotEmpty()) recordUndo(undoLabel, before)
        val newById = plans.associate { it.override.entityId to it.override }
        val kept = app.config.current.entities.climateOverrides
            .filter { it.untilMs > nowMs && it.entityId !in newById }
        val next = kept + plans.map { it.override }
        saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
        ClimateOverrideScheduler.sync(app, next, nowMs)
        plans.forEach { armServerTimedCommand(it.override, nowMs) }
        val calls = plans.flatMap { it.calls }
        if (calls.isNotEmpty()) {
            runHa(undoLabel) { app.ha.executeServiceCalls(calls) }
        }
    }

    fun startClimateOverride(entity: Entity, kind: String, durationMinutes: Int) {
        val nowMs = System.currentTimeMillis()
        val curEnts = app.ha.entities.value
        val curHaF = app.ha.unitSystem.value.isFahrenheit
        val outTemp = EntityResolver.currentWeatherTempC(app.config.current, curEnts, curHaF)
        val existing = ClimateIntelligence.activeOverrideFor(entity.id, app.config.current.entities.climateOverrides, nowMs)
        val plan = ClimateIntelligence.buildOverridePlan(
            entity = entity,
            outsideTempC = outTemp,
            kind = kind,
            durationMinutes = durationMinutes,
            nowMs = nowMs,
            existingOverride = existing,
            haIsFahrenheit = curHaF,
            unitPrefs = ResolvedUnitPrefs.resolve(app.config.current, app.ha.unitSystem.value),
        ) ?: return
        EntityRecencyStore.record(entity.id)
        applyClimateOverridePlans(listOf(plan), plan.summary)
    }

    fun extendClimateOverride(entityId: String, addMinutes: Int) {
        val nowMs = System.currentTimeMillis()
        val cur = app.config.current.entities.climateOverrides
        val maxUntil = nowMs + 12L * 3_600_000L
        val updated = cur.map { ov ->
            if (ov.entityId == entityId && ov.untilMs > nowMs) {
                ov.copy(untilMs = (ov.untilMs + addMinutes * 60_000L).coerceAtMost(maxUntil))
            } else ov
        }
        if (updated != cur) {
            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = updated))
            ClimateOverrideScheduler.sync(app, updated, nowMs)
            updated.firstOrNull { it.entityId == entityId && it.untilMs > nowMs }?.let { armServerTimedCommand(it, nowMs) }
        }
    }

    fun cancelClimateOverride(entityId: String) {
        val cur = app.config.current.entities.climateOverrides
        val ov = cur.firstOrNull { it.entityId == entityId } ?: return
        val next = cur.filterNot { it.entityId == entityId }
        saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
        ClimateOverrideScheduler.sync(app, next)
        cancelServerTimedCommand(entityId)
        if (ov.kind != ClimateIntelligence.KIND_AUTO_OFF) {
            app.ha.entities.value[entityId]?.let { recordUndo("Reverted ${ov.zoneName}", listOf(it)) }
            val restoreCalls = ClimateIntelligence.buildRestoreCalls(ov)
            if (restoreCalls.isNotEmpty()) {
                runHa("revert ${ov.zoneName}") { app.ha.executeServiceCalls(restoreCalls) }
            }
        }
    }

    fun revertTariffClimateAdvice(advice: ClimateIntelligence.TariffClimateAdvice) {
        autoAppliedTariffWindows += advice.windowKey
        val targetKind = if (advice.isPeakShift) ClimateIntelligence.KIND_PEAK_SHIFT else ClimateIntelligence.KIND_PRECONDITION
        val cur = app.config.current.entities.climateOverrides
        val matching = cur.filter { it.kind == targetKind }
        if (matching.isEmpty()) return
        saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = cur.filterNot { it.kind == targetKind }))
        matching.forEach { cancelServerTimedCommand(it.entityId) }
        val curEnts = app.ha.entities.value
        val before = matching.mapNotNull { curEnts[it.entityId] }
        if (before.isNotEmpty()) recordUndo("Reverted ${advice.badge.lowercase()}", before)
        val restoreCalls = matching.flatMap { ClimateIntelligence.buildRestoreCalls(it) }
        if (restoreCalls.isNotEmpty()) {
            runHa("revert climate shift") { app.ha.executeServiceCalls(restoreCalls) }
        }
    }

    fun mitigateMouldRisk(risk: ClimateIntelligence.RoomMouldRisk, preferDry: Boolean) {
        val curEnts = app.ha.entities.value
        if (!preferDry && risk.exhaustEntityId != null) {
            val call = ClimateIntelligence.buildExhaustOnCall(risk) ?: return
            curEnts[call.entityId]?.let { recordUndo("${risk.areaName}: exhaust on", listOf(it)) }
            runHa("${risk.areaName} exhaust on") { app.ha.executeServiceCalls(listOf(call)) }
            return
        }
        val plan = ClimateIntelligence.buildDryOverrideForRisk(
            risk = risk,
            entities = curEnts,
            activeOverrides = app.config.current.entities.climateOverrides,
            durationMinutes = 60,
            haIsFahrenheit = app.ha.unitSystem.value.isFahrenheit,
        )
        if (plan != null) {
            applyClimateOverridePlans(listOf(plan), "${risk.areaName}: Dry 1h")
        } else {
            val call = ClimateIntelligence.buildExhaustOnCall(risk) ?: return
            curEnts[call.entityId]?.let { recordUndo("${risk.areaName}: exhaust on", listOf(it)) }
            runHa("${risk.areaName} exhaust on") { app.ha.executeServiceCalls(listOf(call)) }
        }
    }

    fun setGroupLightsPower(label: String, lights: List<Entity>, turnOn: Boolean) {
        val targets = if (turnOn) lights.filter { it.available } else lights.filter { it.on }
        if (targets.isEmpty()) return
        recordUndo("$label: lights ${if (turnOn) "on" else "off"}", targets)
        runHa("$label lights ${if (turnOn) "on" else "off"}") {
            app.ha.callService("light", if (turnOn) "turn_on" else "turn_off", targets.map { it.id })
        }
    }

    fun setGroupLightsBrightness(label: String, lights: List<Entity>, pct: Int) {
        val targets = LightsModel.groupBrightnessTargets(lights)
        if (targets.isEmpty()) return
        val clamped = pct.coerceIn(1, 100)
        recordUndo("$label: $clamped%", targets)
        val data = buildJsonObject { put("brightness_pct", clamped) }
        runHa("$label brightness $clamped%") {
            app.ha.callService("light", "turn_on", targets.map { it.id }, data)
        }
    }

    fun applyGroupLightPreset(
        label: String,
        lights: List<Entity>,
        preset: LightScenePreset,
        preferLitOnly: Boolean,
    ) {
        val targets = LightsModel.groupPresetTargets(lights, preferLitOnly)
        if (targets.isEmpty()) return
        val batches = LightsModel.batchPresetCalls(targets, preset)
        if (batches.isEmpty()) return
        val affectedIds = batches.flatMap { it.first }.toSet()
        recordUndo("$label · ${preset.label}", targets.filter { it.id in affectedIds })
        runHa("$label ${preset.label}") {
            batches.forEach { (ids, payload) ->
                app.ha.callService("light", "turn_on", ids, payload)
            }
        }
    }

    fun setGroupLightsKelvin(label: String, lights: List<Entity>, kelvin: Int) {
        val targets = LightsModel.groupPresetTargets(lights, preferLitOnly = true)
            .filter { LightsModel.hasKelvin(it) }
        if (targets.isEmpty()) return
        recordUndo("$label · ${kelvin}K", targets)
        val byKelvin = targets.groupBy { l ->
            val minK = l.int("min_color_temp_kelvin") ?: 2200
            val maxK = (l.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
            kelvin.coerceIn(minK, maxK)
        }
        runHa("$label warmth ${kelvin}K") {
            byKelvin.forEach { (clampedK, group) ->
                app.ha.callService(
                    "light",
                    "turn_on",
                    group.map { it.id },
                    buildJsonObject { put("color_temp_kelvin", clampedK) },
                )
            }
        }
    }

    fun setGroupLightsRgb(label: String, lights: List<Entity>, rgb: Triple<Int, Int, Int>) {
        val targets = LightsModel.groupPresetTargets(lights, preferLitOnly = true)
            .filter { LightsModel.hasColor(it) }
        if (targets.isEmpty()) return
        recordUndo("$label colour", targets)
        val payload = JsonObject(
            mapOf(
                "rgb_color" to JsonArray(
                    listOf(JsonPrimitive(rgb.first), JsonPrimitive(rgb.second), JsonPrimitive(rgb.third)),
                ),
            ),
        )
        runHa("$label colour") { app.ha.callService("light", "turn_on", targets.map { it.id }, payload) }
    }

    fun triggerSceneOrScriptWithUndo(
        e: Entity,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
    ) {
        if (e.domain == "scene") {
            val sceneArea = areaOf[e.id]
            val affected = if (sceneArea != null) {
                areaOf.filterValues { it == sceneArea }.keys.mapNotNull { entities[it] }.filter { it.domain in SceneSnapshotter.MOOD_DOMAINS }
            } else {
                entities.values.filter { it.domain == "light" && it.available }
            }
            recordUndo("Activated ${e.name}", affected)
        }
        runHa("run ${e.name}") { app.ha.callService(e.domain, "turn_on", e.id) }
    }

    fun handoffAudio(
        sourceSpeakerId: String,
        targetSpeakerId: String,
        entities: Map<String, Entity>,
        targetPlatform: String? = null,
    ) {
        val src = entities[sourceSpeakerId] ?: return
        val dst = entities[targetSpeakerId] ?: return
        val mediaTitle = src.str("media_title")?.takeIf { it.isNotBlank() } ?: src.name
        runHa("Throw audio to ${dst.name}") {
            MediaControlEngine.executeVerifiedAudioHandoff(app.ha, src, dst, targetPlatform).getOrThrow()
        }
        onActionInfo("Moved $mediaTitle to ${dst.name}")
    }

    fun executeCompoundPlan(plan: CompoundConciergeEngine.CompoundPlan, entities: Map<String, Entity>) {
        if (plan.steps.isEmpty()) return
        val directCalls = mutableListOf<ServiceCallSpec>()
        val newPromises = mutableListOf<HousePromise>()
        val newTimers = mutableListOf<SharedTimer>()
        val affectedIds = mutableSetOf<String>()
        var addedTodo = false
        val nowMs = System.currentTimeMillis()
        for (step in plan.steps) {
            when (step) {
                is CompoundConciergeEngine.ConciergeStep.ClimateOverrideStep ->
                    entities[step.entityId]?.let { ce -> startClimateOverride(ce, step.overrideKind, step.durationMinutes) }
                is CompoundConciergeEngine.ConciergeStep.TimedPromiseStep ->
                    newPromises += step.promise
                is CompoundConciergeEngine.ConciergeStep.ShoppingAddStep -> {
                    addedTodo = true
                    directCalls += ServiceCallSpec("todo", "add_item", step.todoEntityId, buildJsonObject { put("item", step.itemText) })
                }
                is CompoundConciergeEngine.ConciergeStep.TimerStep ->
                    newTimers += SharedTimer(
                        id = "tm_${nowMs}_${newTimers.size}",
                        label = step.label,
                        durationSec = step.durationSec,
                        endEpochMs = nowMs + step.durationSec * 1000L,
                        createdBy = familySenderNameProvider(),
                    )
                is CompoundConciergeEngine.ConciergeStep.MoodPaintStep -> {
                    directCalls += step.calls
                    affectedIds += step.calls.map { it.entityId }
                }
                is CompoundConciergeEngine.ConciergeStep.DirectServiceStep -> {
                    directCalls += step.calls
                    affectedIds += step.calls.map { it.entityId }
                }
                is CompoundConciergeEngine.ConciergeStep.TvVoiceStep -> {
                    val room = HaTvRoomClient.effectiveTvRooms(app.config.current, app.ha)
                        .rooms.firstOrNull { it.roomId == step.roomId }
                    if (room == null) {
                        onActionInfo(step.speech)
                    } else {
                        runHa("TV ${room.name}: ${step.action}") {
                            val paramEl: kotlinx.serialization.json.JsonElement? = when {
                                step.param.isBlank() -> null
                                step.action == "mute" -> JsonPrimitive(step.param.equals("true", ignoreCase = true))
                                else -> JsonPrimitive(step.param)
                            }
                            HaTvRoomClient.dispatchTvCommand(app.ha, room, step.action, paramEl).getOrThrow()
                        }
                    }
                }
            }
        }
        if (newPromises.isNotEmpty() || newTimers.isNotEmpty()) {
            val cur = app.config.current.entities
            saveAndSyncEntityConfig(cur.copy(promises = cur.promises + newPromises, sharedTimers = cur.sharedTimers + newTimers))
        }
        if (affectedIds.isNotEmpty()) {
            recordUndo("Concierge (${plan.steps.size} actions)", affectedIds.mapNotNull { entities[it] })
        }
        if (directCalls.isNotEmpty()) {
            runHa("concierge plan") {
                app.ha.executeServiceCalls(directCalls)
                if (addedTodo) {
                    delay(700L)
                    refreshFridgeTodos()
                }
            }
        }
    }
}
