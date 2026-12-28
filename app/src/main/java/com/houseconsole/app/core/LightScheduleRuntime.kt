package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreLightScheduler
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.core.ha.LightCapabilityCandidate
import com.houseconsole.core.ha.LightRescueSnapshot
import com.houseconsole.core.ha.LightScheduleLogEntry
import com.houseconsole.core.ha.LightScheduleRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import java.time.ZonedDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Device-side coordinator for Schedule-Studio-inspired lighting (#1–#7):
 * - Smooth perceptual gamma ramps (`15s..60m`) with manual override step-aside + LIFX transition-free off
 * - Brightness & Colour Rescue with <5s off-dwell bounce guard + explicit service call cancellation
 * - Smart Skip Next / Move Once / DST fold guard / Shadow Dry-Run log
 * - Vacation pre-simulation state snapshot & baseline restore (#7)
 */
class LightScheduleRuntime(
    private val ha: HaSocket,
    private val scope: CoroutineScope,
    private val onPersistScheduleState: ((LightScheduleRule) -> Unit)? = null,
) {
    private val activeRamps = ConcurrentHashMap<String, Job>()
    private val expectedLevels = ConcurrentHashMap<String, ExpectedLevel>()
    private val rescueSnapshots = ConcurrentHashMap<String, LightRescueSnapshot>()
    private val preSimVacSnapshots = ConcurrentHashMap<String, SavedEntityBaseline>()
    private val firedKeys = ConcurrentHashMap<String, Long>()
    private val rampSeq = AtomicLong(0L)
    private val _logs = MutableStateFlow<List<LightScheduleLogEntry>>(emptyList())
    val logs: StateFlow<List<LightScheduleLogEntry>> = _logs

    data class ExpectedLevel(
        val brightnessPct: Int,
        val kelvin: Int? = null,
        val fadeDown: Boolean = false,
        val writtenAtMs: Long = 0L,
        val rampToken: Long = 0L,
    )

    data class SavedEntityBaseline(
        val entityId: String,
        val wasOn: Boolean,
        val brightnessPct: Int? = null,
        val colorTempKelvin: Int? = null,
    )

    /** Builds HA light candidates filtered for hardware lights (no LightGroups / switch_as_x wrappers). */
    fun buildCandidates(entities: Map<String, Entity>, areaOf: Map<String, String>): List<LightCapabilityCandidate> =
        entities.values.filter { it.domain == "light" }.map { e ->
            val isGroup = e.attrs["entity_id"] is JsonArray
            val isSwitchWrap = (e.str("platform")?.equals("switch_as_x", ignoreCase = true) == true) ||
                e.attrs["entity_id"]?.let { false } == true
            val minK = e.double("min_color_temp_kelvin")?.roundToInt()
            val maxK = e.double("max_color_temp_kelvin")?.roundToInt()
            val feats = e.double("supported_features")?.roundToInt() ?: 0
            val modes = (e.attrs["supported_color_modes"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content }
                ?.toSet()
                .orEmpty()
            LightCapabilityCandidate(
                entityId = e.id,
                areaId = areaOf[e.id],
                isGroupWrapper = isGroup,
                isSwitchAsLight = isSwitchWrap,
                supportedFeatures = feats,
                supportedColorModes = modes,
                minColorTempKelvin = minK,
                maxColorTempKelvin = maxK,
            )
        }

    fun floorMapFromAreas(areas: List<Area>): Map<String, String> =
        areas.mapNotNull { a -> a.floor?.takeIf { it.isNotBlank() }?.let { a.id to it } }.toMap()

    fun sunMinutes(entities: Map<String, Entity>, zone: java.time.ZoneId): Pair<Int, Int> {
        val sun = entities["sun.sun"] ?: return 390 to 1140
        fun parseAttr(key: String, fallback: Int): Int {
            val raw = sun.str(key) ?: return fallback
            return runCatching {
                val zdt = java.time.Instant.parse(raw).atZone(zone)
                zdt.hour * 60 + zdt.minute
            }.getOrDefault(fallback)
        }
        return parseAttr("next_rising", 390) to parseAttr("next_setting", 1140)
    }

    /** Called when an explicit light service is sent so pending Rescue snapshots clear automatically (#1). */
    fun onOutgoingLightService(domain: String, service: String, entityIds: List<String>, dataKeys: Set<String>) {
        if (domain != "light" || service !in setOf("turn_on", "toggle")) return
        if (!CoreLightScheduler.shouldCancelRescueForServiceCall(dataKeys)) return
        entityIds.forEach { eid -> rescueSnapshots[eid]?.let { rescueSnapshots[eid] = it.copy(expiredOrCancelled = true) } }
    }

    /** Observes HA light state updates for manual override step-aside (#2) and off->on Rescue (#1). */
    fun onEntityStateTransition(entity: Entity, prev: Entity?, nowMs: Long = System.currentTimeMillis()) {
        if (entity.domain != "light" || prev == null) return
        // #2 Manual override step-aside
        val exp = expectedLevels[entity.id]
        if (exp != null && (nowMs - exp.writtenAtMs) > 900L) {
            val briPct = entity.double("brightness")?.let { ((it * 100.0) / 255.0).roundToInt() }
            val obsK = entity.double("color_temp_kelvin")?.roundToInt()
            val obsHue = (entity.attrs["hs_color"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.doubleOrNull }
            if (CoreLightScheduler.detectManualOverride(
                    expectedPct = exp.brightnessPct,
                    observedIsOn = entity.on,
                    observedPct = briPct,
                    expectedKelvin = exp.kelvin,
                    observedKelvin = obsK,
                    observedHueDeg = obsHue,
                    expectedFadeDown = exp.fadeDown,
                )
            ) {
                activeRamps.remove(entity.id)?.cancel()
                expectedLevels.remove(entity.id)
            }
        }
        // #1 Brightness & Colour Rescue
        val snap = rescueSnapshots[entity.id] ?: return
        if (prev.on && !entity.on) {
            rescueSnapshots[entity.id] = snap.copy(offAtMs = nowMs)
        } else if (!prev.on && entity.on && CoreLightScheduler.shouldApplyRescue(snap, nowMs)) {
            rescueSnapshots.remove(entity.id)
            val restorePayload = buildJsonObject {
                put("brightness_pct", snap.brightnessPct)
                snap.colorTempKelvin?.let { put("color_temp_kelvin", it) }
                snap.rgbColor?.let { putJsonArray("rgb_color", it) }
            }
            scope.launch { runCatching { ha.callService("light", "turn_on", entity.id, restorePayload) } }
        }
    }

    /** Executes or dry-runs one lighting schedule phase ("on" or "off") locally on the device. */
    suspend fun executeSchedule(
        rule: LightScheduleRule,
        phase: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        forceShadow: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val candidates = buildCandidates(entities, areaOf)
        val targets = CoreLightScheduler.resolveTargetEntities(rule, candidates, floorMapFromAreas(areas))
        val shadow = forceShadow || rule.shadowMode
        appendLog(
            LightScheduleLogEntry(
                timestampMs = nowMs,
                ruleId = rule.id,
                ruleName = rule.name,
                action = phase,
                entityIds = targets.map { it.entityId },
                shadowOnly = shadow,
                detail = "${if (shadow) "Shadow" else "Executed"} $phase (${targets.size} light${if (targets.size == 1) "" else "s"})",
            ),
        )
        if (shadow || targets.isEmpty()) return

        val targetPct = if (phase == "off") 0 else rule.brightnessPct.coerceIn(1, 100)
        for (cand in targets) {
            val e = entities[cand.entityId]
            val startPct = e?.let {
                if (it.on) it.double("brightness")?.let { b -> ((b * 100.0) / 255.0).roundToInt() } ?: 100 else 0
            } ?: 0
            if (phase == "off" && rule.rescueEnabled && e?.on == true) {
                captureRescue(e, nowMs)
            }
            // Cancel prior active ramp for clean per-lamp handoff (#2)
            activeRamps.remove(cand.entityId)?.cancel()
            val clampedK = rule.colorTempKelvin?.let { CoreLightScheduler.clampColorTempForBulb(it, cand) }
            val allowTrans = CoreLightScheduler.supportsTransition(cand.supportedFeatures)
            if (rule.transition.smooth && rule.transition.durationSec >= 15) {
                val token = rampSeq.incrementAndGet()
                val job = scope.launch {
                    runGammaRamp(cand.entityId, startPct, targetPct, rule.transition.durationSec, clampedK, rule.rgbColor, allowTrans, token)
                }
                activeRamps[cand.entityId] = job
            } else if (targetPct <= 0) {
                runCatching { ha.callService("light", "turn_off", cand.entityId, JsonObject(emptyMap())) }
            } else {
                val data = buildJsonObject {
                    put("brightness_pct", targetPct)
                    clampedK?.let { put("color_temp_kelvin", it) }
                    rule.rgbColor?.let { putJsonArray("rgb_color", it) }
                    if (allowTrans && rule.transition.durationSec > 0) {
                        put("transition", rule.transition.durationSec.coerceIn(1, 60))
                    }
                }
                runCatching { ha.callService("light", "turn_on", cand.entityId, data) }
            }
        }
    }

    /** #2 Executes perceptual gamma ramp; omits `transition` on final `1% -> turn_off`. */
    suspend fun runGammaRamp(
        entityId: String,
        startPct: Int,
        targetPct: Int,
        durationSec: Int,
        kelvin: Int?,
        rgb: List<Int>?,
        allowTransition: Boolean,
        rampToken: Long = rampSeq.incrementAndGet(),
    ) {
        val steps = CoreLightScheduler.buildFadeSteps(startPct, targetPct, durationSec)
        var prevOffset = 0
        val fadeDown = targetPct < startPct
        val selfJob = kotlin.coroutines.coroutineContext[Job]
        try {
            for (s in steps) {
                val waitSec = (s.offsetSec - prevOffset).coerceAtLeast(1)
                prevOffset = s.offsetSec
                delay(waitSec * 1000L)
                val nowMs = System.currentTimeMillis()
                if (s.omitTransitionOnFinalOff || s.targetBrightnessPct <= 0) {
                    expectedLevels.remove(entityId)
                    com.houseconsole.core.ha.suspendRunCatching {
                        ha.callService("light", "turn_off", entityId, JsonObject(emptyMap()))
                    }
                } else {
                    expectedLevels[entityId] = ExpectedLevel(s.targetBrightnessPct, kelvin, fadeDown, nowMs, rampToken)
                    val payload = buildJsonObject {
                        put("brightness_pct", s.targetBrightnessPct)
                        if (s.stepIndex == 1) {
                            kelvin?.let { put("color_temp_kelvin", it) }
                            rgb?.let { putJsonArray("rgb_color", it) }
                        }
                        if (allowTransition) put("transition", waitSec.coerceIn(1, 10))
                    }
                    com.houseconsole.core.ha.suspendRunCatching {
                        ha.callService("light", "turn_on", entityId, payload)
                    }
                }
            }
        } finally {
            if (selfJob != null) {
                activeRamps.remove(entityId, selfJob)
            }
            val exp = expectedLevels[entityId]
            if (exp != null && exp.rampToken == rampToken) {
                expectedLevels.remove(entityId, exp)
            }
        }
    }

    /** Evaluates due rules at current wall-clock minute with DST `fold` repeat guard (#3). */
    suspend fun evaluateTick(
        rules: List<LightScheduleRule>,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        now: ZonedDateTime,
        useHaBrain: Boolean,
    ) {
        if (useHaBrain) return // HA brain owns schedule execution when active
        val (riseMin, setMin) = sunMinutes(entities, now.zone)
        val curMin = now.hour * 60 + now.minute
        val dow = (now.dayOfWeek.value - 1) % 7
        val epochMin = now.toEpochSecond() / 60L
        val slotStamp = "%04d%02d%02d%02d%02d".format(now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute)
        val repeatedFold = isRepeatedLocalHour(now)

        for (rule in rules.filter { it.enabled }) {
            val win = CoreLightScheduler.resolveDailyWindow(rule, riseMin, setMin)
            val scheduledDay = rule.days.isEmpty() || dow in rule.days
            val onDue = when {
                rule.overrideNextEpochMin != null -> epochMin == rule.overrideNextEpochMin
                scheduledDay -> curMin == win.startMin
                else -> false
            }
            val offDue = win.offMin != null && scheduledDay && curMin == win.offMin
            for ((phase, due) in listOf("on" to onDue, "off" to offDue)) {
                if (!due) continue
                val key = "${rule.id}:$phase:$slotStamp"
                val prevFired = firedKeys[key]
                if (CoreLightScheduler.shouldSkipDstRepeatedHour(repeatedFold, prevFired != null) || prevFired != null) {
                    continue
                }
                firedKeys[key] = epochMin
                if (firedKeys.size > 400) {
                    val cutoff = epochMin - 120L
                    firedKeys.entries.removeIf { it.value < cutoff }
                }
                val (shouldRun, updated) = CoreLightScheduler.applySkipOnTrigger(rule, phase)
                if (updated != rule) onPersistScheduleState?.invoke(updated)
                if (shouldRun) {
                    executeSchedule(updated, phase, entities, areas, areaOf, nowMs = now.toInstant().toEpochMilli())
                }
            }
        }
    }

    /** #7 Snapshots pre-vacation state before away lighting starts and restores true baseline on return. */
    fun captureVacationBaseline(lightIds: Collection<String>, entities: Map<String, Entity>) {
        for (eid in lightIds) {
            if (preSimVacSnapshots.containsKey(eid)) continue
            val e = entities[eid] ?: continue
            preSimVacSnapshots[eid] = SavedEntityBaseline(
                entityId = eid,
                wasOn = e.on,
                brightnessPct = e.double("brightness")?.let { ((it * 100.0) / 255.0).roundToInt() },
                colorTempKelvin = e.double("color_temp_kelvin")?.roundToInt(),
            )
        }
    }

    fun restoreVacationBaselineCalls(): List<ServiceCallSpec> {
        val calls = mutableListOf<ServiceCallSpec>()
        for ((eid, snap) in preSimVacSnapshots) {
            if (!snap.wasOn) {
                calls += ServiceCallSpec("light", "turn_off", eid)
            } else {
                val payload = buildJsonObject {
                    snap.brightnessPct?.let { put("brightness_pct", it.coerceIn(1, 100)) }
                    snap.colorTempKelvin?.let { put("color_temp_kelvin", it) }
                }
                calls += ServiceCallSpec("light", "turn_on", eid, payload)
            }
        }
        preSimVacSnapshots.clear()
        return calls
    }

    /** Syncs rules to HA `house_control` when present. */
    suspend fun syncToHaBrain(rules: List<LightScheduleRule>, ew: EnergyWatchConfig) {
        val schedJson = buildJsonObject {
            put(
                "schedules",
                JsonArray(
                    rules.map { r ->
                        buildJsonObject {
                            put("id", r.id); put("name", r.name); put("enabled", r.enabled)
                            putJsonArray("days", r.days)
                            put("start", timeJson(r.start))
                            r.autoOff?.let { put("autoOff", timeJson(it)) }
                            putJsonStrArray("floorIds", r.floorIds)
                            putJsonStrArray("areaIds", r.areaIds)
                            putJsonStrArray("entityIds", r.entityIds)
                            putJsonStrArray("excludeEntityIds", r.excludeEntityIds)
                            put("brightnessPct", r.brightnessPct)
                            r.colorTempKelvin?.let { put("colorTempKelvin", it) }
                            put("rescueEnabled", r.rescueEnabled)
                            put("skipMode", r.skipMode)
                            r.overrideNextEpochMin?.let { put("overrideNextEpochMin", it) }
                            put("shadowMode", r.shadowMode)
                            put("transition", buildJsonObject {
                                put("smooth", r.transition.smooth)
                                put("durationSec", r.transition.durationSec)
                            })
                        }
                    },
                ),
            )
        }
        runCatching { ha.callHaBrain(HouseControlProtocol.CMD_SYNC_LIGHT_SCHEDULES, schedJson) }
        val ewJson = buildJsonObject {
            put("config", buildJsonObject {
                put("fuse_amps", ew.mainFuseAmps)
                ew.limitAmps?.let { put("limit_amps", it) }
                put("cheap_threshold", ew.cheapThresholdPerKwh)
                put("car_threshold", ew.carChargeThresholdPerKwh)
                put("gas_price", ew.gasPricePerUnit)
                if (ew.gasMeterEntity.isNotBlank()) put("gas_sensor", ew.gasMeterEntity)
                if (ew.spotPriceEntity.isNotBlank()) put("spot_sensor", ew.spotPriceEntity)
            })
        }
        runCatching { ha.callHaBrain(HouseControlProtocol.CMD_SET_ENERGY_WATCH, ewJson) }
    }

    private fun captureRescue(e: Entity, nowMs: Long) {
        val briPct = e.double("brightness")?.let { ((it * 100.0) / 255.0).roundToInt() } ?: 100
        val cmode = e.str("color_mode").orEmpty().lowercase()
        val k = e.double("color_temp_kelvin")?.roundToInt()
        val rgb = (e.attrs["rgb_color"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }?.takeIf { it.size >= 3 }
        rescueSnapshots[e.id] = LightRescueSnapshot(
            entityId = e.id,
            brightnessPct = briPct.coerceIn(1, 100),
            colorMode = cmode,
            colorTempKelvin = k,
            rgbColor = rgb,
            capturedAtMs = nowMs,
        )
    }

    private fun appendLog(entry: LightScheduleLogEntry) {
        _logs.value = (listOf(entry) + _logs.value).take(40)
    }

    private fun isRepeatedLocalHour(now: ZonedDateTime): Boolean {
        val hourEarlier = now.minusHours(1)
        return hourEarlier.hour == now.hour && hourEarlier.offset != now.offset
    }

    private fun timeJson(t: com.houseconsole.core.ha.ScheduleTimeSpec): JsonObject = buildJsonObject {
        put("kind", t.kind.name); put("hour", t.hour); put("minute", t.minute)
        put("sunOffsetMin", t.sunOffsetMin)
        t.notBeforeMinutes?.let { put("notBeforeMinutes", it) }
        t.notAfterMinutes?.let { put("notAfterMinutes", it) }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putJsonArray(k: String, vals: List<Int>) {
        put(k, JsonArray(vals.map { JsonPrimitive(it) }))
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putJsonStrArray(k: String, vals: List<String>) {
        put(k, JsonArray(vals.map { JsonPrimitive(it) }))
    }
}
