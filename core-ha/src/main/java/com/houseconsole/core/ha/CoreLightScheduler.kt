package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Clean-room lighting schedule, perceptual smooth-fade, brightness/colour rescue,
 * conflict-ring (`0..10079`), capability-routing, and deterministic vacation-jitter engine (#1–#7).
 *
 * Pure JVM Kotlin shared across `:app`, `:core-ha`, and mirrored to iOS `HouseCore` + Python `house_control`.
 */
@Serializable
enum class ScheduleTimeKind { FIXED, SUNRISE, SUNSET }

@Serializable
data class ScheduleTimeSpec(
    val kind: ScheduleTimeKind = ScheduleTimeKind.FIXED,
    val hour: Int = 19,
    val minute: Int = 0,
    /** Offset around sunrise/sunset clamped to [-180, +180] minutes. */
    val sunOffsetMin: Int = 0,
    /** Optional "Not before" clamp in minutes since midnight (`0..1439`). */
    val notBeforeMinutes: Int? = null,
    /** Optional "Not after" clamp in minutes since midnight (`0..1439`). */
    val notAfterMinutes: Int? = null,
)

@Serializable
data class ScheduleTransitionSpec(
    val smooth: Boolean = false,
    /** Fade duration in seconds (`15..3600`) when [smooth] is true; `0` = instant. */
    val durationSec: Int = 300,
    val gammaOn: Double = 1.8,
    val gammaOff: Double = 1.6,
)

@Serializable
data class LightScheduleRule(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    /** Days of week `0=Mon..6=Sun`. Empty = every day. */
    val days: List<Int> = listOf(0, 1, 2, 3, 4, 5, 6),
    val start: ScheduleTimeSpec = ScheduleTimeSpec(),
    /** Optional paired Auto-Off leg (supports overnight wrap when resolved Off <= Start). */
    val autoOff: ScheduleTimeSpec? = null,
    val floorIds: List<String> = emptyList(),
    val areaIds: List<String> = emptyList(),
    val entityIds: List<String> = emptyList(),
    val excludeEntityIds: List<String> = emptyList(),
    val brightnessPct: Int = 80,
    val colorTempKelvin: Int? = null,
    val rgbColor: List<Int>? = null,
    val transition: ScheduleTransitionSpec = ScheduleTransitionSpec(),
    val rescueEnabled: Boolean = true,
    /** Smart "Skip Next" mode: `"none" | "cycle" | "off_only"`. */
    val skipMode: String = SKIP_NONE,
    /** One-shot "Move Once" override start in epoch minutes (auto-cleared after trigger). */
    val overrideNextEpochMin: Long? = null,
    /** Shadow (dry-run) mode records what would have run without toggling real lights. */
    val shadowMode: Boolean = false,
    val lastRunEpochMs: Long = 0L,
    val lastRunSummary: String = "",
) {
    companion object {
        const val SKIP_NONE = "none"
        const val SKIP_CYCLE = "cycle"
        const val SKIP_OFF_ONLY = "off_only"
    }
}

@Serializable
data class LightRescueSnapshot(
    val entityId: String,
    val brightnessPct: Int,
    val colorMode: String = "",
    val colorTempKelvin: Int? = null,
    val rgbColor: List<Int>? = null,
    val rgbwColor: List<Int>? = null,
    val rgbwwColor: List<Int>? = null,
    val hsColor: List<Double>? = null,
    val xyColor: List<Double>? = null,
    val white: Int? = null,
    val capturedAtMs: Long = 0L,
    val offAtMs: Long = 0L,
    val expiredOrCancelled: Boolean = false,
)

@Serializable
data class LightScheduleLogEntry(
    val timestampMs: Long,
    val ruleId: String,
    val ruleName: String,
    val action: String,
    val entityIds: List<String> = emptyList(),
    val shadowOnly: Boolean = false,
    val detail: String = "",
)

data class ResolvedScheduleWindow(
    val startMin: Int,
    val offMin: Int?,
    val spansOvernight: Boolean,
)

data class LightingConflict(
    val ruleAId: String,
    val ruleBId: String,
    val ruleAName: String,
    val ruleBName: String,
    val sharedEntityCount: Int,
    val overlapMinutes: Int,
    val summary: String,
)

data class LightCapabilityCandidate(
    val entityId: String,
    val areaId: String? = null,
    val isGroupWrapper: Boolean = false,
    val isSwitchAsLight: Boolean = false,
    val supportedFeatures: Int = 0,
    val supportedColorModes: Set<String> = emptySet(),
    val minColorTempKelvin: Int? = null,
    val maxColorTempKelvin: Int? = null,
)

data class FadeStep(
    val stepIndex: Int,
    val offsetSec: Int,
    val targetBrightnessPct: Int,
    val omitTransitionOnFinalOff: Boolean,
)

object CoreLightScheduler {
    const val FEATURE_TRANSITION_BIT = 32
    const val MINUTES_PER_DAY = 1440
    const val MINUTES_PER_WEEK = 10080
    const val MIN_OFF_DWELL_MS = 5_000L
    const val MAX_SUN_OFFSET_MIN = 180
    const val OVERRIDE_BRI_TOLERANCE_PCT = 15
    const val OVERRIDE_KELVIN_TOLERANCE = 250
    const val OVERRIDE_HS_TOLERANCE_DEG = 15.0

    private val EXPLICIT_LIGHT_SERVICE_KEYS = setOf(
        "brightness", "brightness_pct", "brightness_step", "brightness_step_pct",
        "color_temp", "color_temp_kelvin", "kelvin", "rgb_color", "rgbw_color",
        "rgbww_color", "hs_color", "xy_color", "white", "color_name", "effect", "profile",
    )

    /** #4 Resolves a fixed or sunrise/sunset (`±180m`) spec with optional Not Before / Not After clamps. */
    fun resolveMinuteOfDay(
        spec: ScheduleTimeSpec,
        sunriseMin: Int = 390,
        sunsetMin: Int = 1140,
    ): Int {
        val raw = when (spec.kind) {
            ScheduleTimeKind.FIXED -> (spec.hour.coerceIn(0, 23) * 60) + spec.minute.coerceIn(0, 59)
            ScheduleTimeKind.SUNRISE -> sunriseMin + spec.sunOffsetMin.coerceIn(-MAX_SUN_OFFSET_MIN, MAX_SUN_OFFSET_MIN)
            ScheduleTimeKind.SUNSET -> sunsetMin + spec.sunOffsetMin.coerceIn(-MAX_SUN_OFFSET_MIN, MAX_SUN_OFFSET_MIN)
        }.coerceIn(0, MINUTES_PER_DAY - 1)
        val lo = spec.notBeforeMinutes?.coerceIn(0, MINUTES_PER_DAY - 1)
        val hi = spec.notAfterMinutes?.coerceIn(0, MINUTES_PER_DAY - 1)
        var clamped = raw
        if (lo != null && hi != null && lo <= hi) {
            clamped = clamped.coerceIn(lo, hi)
        } else {
            if (lo != null && clamped < lo) clamped = lo
            if (hi != null && clamped > hi) clamped = hi
        }
        return clamped.coerceIn(0, MINUTES_PER_DAY - 1)
    }

    /** #4 Resolves paired Start -> Auto-Off window including overnight spans (`off <= start`). */
    fun resolveDailyWindow(
        rule: LightScheduleRule,
        sunriseMin: Int = 390,
        sunsetMin: Int = 1140,
    ): ResolvedScheduleWindow {
        val start = resolveMinuteOfDay(rule.start, sunriseMin, sunsetMin)
        val off = rule.autoOff?.let { resolveMinuteOfDay(it, sunriseMin, sunsetMin) }
        val overnight = off != null && off <= start
        return ResolvedScheduleWindow(start, off, overnight)
    }

    /** #3 Smart Skip Next: if currently inside a paired `On -> Off` span (including overnight), skip only the Off leg. */
    fun recommendedSkipMode(
        nowMinOfDay: Int,
        window: ResolvedScheduleWindow,
        isScheduledDayTodayOrYesterday: Boolean,
    ): String {
        val off = window.offMin ?: return LightScheduleRule.SKIP_CYCLE
        if (!isScheduledDayTodayOrYesterday) return LightScheduleRule.SKIP_CYCLE
        val m = ((nowMinOfDay % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
        val inCycle = if (window.spansOvernight) {
            m >= window.startMin || m < off
        } else {
            m in window.startMin until off
        }
        return if (inCycle) LightScheduleRule.SKIP_OFF_ONLY else LightScheduleRule.SKIP_CYCLE
    }

    /** #3 Applies Move Once or clears expired override, plus guards DST `fold == 1` repeated hour. */
    fun shouldSkipDstRepeatedHour(isRepeatedFold: Boolean, firedKeyAlreadySeen: Boolean): Boolean =
        isRepeatedFold && firedKeyAlreadySeen

    fun applySkipOnTrigger(rule: LightScheduleRule, phase: String): Pair<Boolean, LightScheduleRule> =
        when {
            phase == "on" && rule.skipMode == LightScheduleRule.SKIP_CYCLE ->
                false to rule.copy(skipMode = LightScheduleRule.SKIP_NONE)
            phase == "off" && rule.skipMode == LightScheduleRule.SKIP_OFF_ONLY ->
                false to rule.copy(skipMode = LightScheduleRule.SKIP_NONE)
            phase == "on" ->
                true to rule.copy(overrideNextEpochMin = null)
            else ->
                true to rule
        }

    /** #6 Dynamically expands HA floors & areas minus exclusions, dropping light groups & switch wrappers. */
    fun resolveTargetEntities(
        rule: LightScheduleRule,
        candidates: List<LightCapabilityCandidate>,
        floorByArea: Map<String, String>,
    ): List<LightCapabilityCandidate> {
        val floors = rule.floorIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val areas = rule.areaIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val explicit = rule.entityIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val excluded = rule.excludeEntityIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

        return candidates.filter { c ->
            val id = c.entityId.trim().lowercase()
            if (id in excluded) return@filter false
            if (c.isGroupWrapper || c.isSwitchAsLight) return@filter false
            val area = c.areaId?.trim()?.lowercase()
            val floor = area?.let { floorByArea[it]?.trim()?.lowercase() ?: floorByArea[c.areaId]?.trim()?.lowercase() }
            id in explicit || (area != null && area in areas) || (floor != null && floor in floors)
        }.sortedBy { it.entityId }
    }

    /** #6 Clamps Kelvin to real bulb hardware bounds and checks `LightEntityFeature.TRANSITION`. */
    fun clampColorTempForBulb(kelvin: Int, candidate: LightCapabilityCandidate): Int {
        val lo = (candidate.minColorTempKelvin ?: 2000).coerceIn(1500, 6500)
        val hi = (candidate.maxColorTempKelvin ?: 6500).coerceIn(lo, 9000)
        return kelvin.coerceIn(lo, hi)
    }

    fun supportsTransition(supportedFeatures: Int): Boolean =
        (supportedFeatures and FEATURE_TRANSITION_BIT) != 0

    /** #5 Weekly-ring (`0..10079`) overlap & self-conflict detector across resolved entities. */
    fun weeklySegments(
        rule: LightScheduleRule,
        sunriseMin: Int = 390,
        sunsetMin: Int = 1140,
    ): List<Pair<Int, Int>> {
        val win = resolveDailyWindow(rule, sunriseMin, sunsetMin)
        val off = win.offMin
        val dur = when {
            off == null -> 15
            off > win.startMin -> (off - win.startMin).coerceAtLeast(1)
            else -> ((MINUTES_PER_DAY - win.startMin) + off).coerceAtLeast(1)
        }
        val days = (if (rule.days.isEmpty()) listOf(0, 1, 2, 3, 4, 5, 6) else rule.days)
            .map { ((it % 7) + 7) % 7 }
            .distinct()
        val raw = mutableListOf<Pair<Int, Int>>()
        for (d in days) {
            val s = d * MINUTES_PER_DAY + win.startMin
            val e = s + dur
            if (e <= MINUTES_PER_WEEK) {
                raw += s to e
            } else {
                raw += s to MINUTES_PER_WEEK
                raw += 0 to (e - MINUTES_PER_WEEK)
            }
        }
        return raw.sortedBy { it.first }
    }

    fun detectConflicts(
        rules: List<LightScheduleRule>,
        candidates: List<LightCapabilityCandidate>,
        floorByArea: Map<String, String>,
        sunriseMin: Int = 390,
        sunsetMin: Int = 1140,
    ): List<LightingConflict> {
        val active = rules.filter { it.enabled }
        val resolvedTargets = active.associate { r ->
            r.id to resolveTargetEntities(r, candidates, floorByArea).map { it.entityId }.toSet()
        }
        val segsByRule = active.associate { r -> r.id to weeklySegments(r, sunriseMin, sunsetMin) }
        val out = mutableListOf<LightingConflict>()
        for (i in active.indices) {
            val a = active[i]
            val targetsA = resolvedTargets[a.id].orEmpty()
            if (targetsA.isEmpty()) continue
            val segsA = segsByRule[a.id].orEmpty()
            for (j in (i + 1) until active.size) {
                val b = active[j]
                val shared = targetsA intersect resolvedTargets[b.id].orEmpty()
                if (shared.isEmpty()) continue
                val segsB = segsByRule[b.id].orEmpty()
                var overlap = 0
                for ((sa, ea) in segsA) {
                    for ((sb, eb) in segsB) {
                        val o = minOf(ea, eb) - maxOf(sa, sb)
                        if (o > 0) overlap += o
                    }
                }
                if (overlap > 0) {
                    out += LightingConflict(
                        ruleAId = a.id,
                        ruleBId = b.id,
                        ruleAName = a.name,
                        ruleBName = b.name,
                        sharedEntityCount = shared.size,
                        overlapMinutes = overlap,
                        summary = "${a.name} & ${b.name} overlap ${overlap}m on ${shared.size} light${if (shared.size == 1) "" else "s"}",
                    )
                }
            }
        }
        return out
    }

    /** #2 Perceptual gamma brightness ramp (`1.8` fade-in, `1.6` fade-out) with LIFX/WiZ transition-free off step. */
    fun perceptualBrightnessPct(
        startPct: Int,
        targetPct: Int,
        fraction: Double,
        gammaOn: Double = 1.8,
        gammaOff: Double = 1.6,
    ): Int {
        val t = fraction.coerceIn(0.0, 1.0)
        val fadeIn = targetPct >= startPct
        val curved = if (fadeIn) {
            t.pow(gammaOn.coerceIn(1.0, 3.0))
        } else {
            1.0 - (1.0 - t).pow(gammaOff.coerceIn(1.0, 3.0))
        }
        return (startPct + (targetPct - startPct) * curved).roundToInt().coerceIn(0, 100)
    }

    fun buildFadeSteps(startPct: Int, targetPct: Int, durationSec: Int): List<FadeStep> {
        val safeDur = durationSec.coerceIn(15, 3600)
        val count = when {
            safeDur <= 30 -> 6
            safeDur <= 120 -> 12
            safeDur <= 600 -> 20
            else -> 30
        }
        return (1..count).map { idx ->
            val frac = idx.toDouble() / count.toDouble()
            val bri = perceptualBrightnessPct(startPct, targetPct, frac)
            FadeStep(
                stepIndex = idx,
                offsetSec = ((safeDur * idx).toDouble() / count.toDouble()).roundToInt(),
                targetBrightnessPct = bri,
                omitTransitionOnFinalOff = idx == count && targetPct == 0,
            )
        }
    }

    /** #2 Returns true if user manually intervened (turned off, moved bri >±15%, ±250K, or ±15° HS). */
    fun detectManualOverride(
        expectedPct: Int,
        observedIsOn: Boolean,
        observedPct: Int?,
        expectedKelvin: Int? = null,
        observedKelvin: Int? = null,
        expectedHueDeg: Double? = null,
        observedHueDeg: Double? = null,
        expectedFadeDown: Boolean = false,
    ): Boolean {
        if (!observedIsOn) return !expectedFadeDown || expectedPct > 3
        if (observedPct != null && abs(observedPct - expectedPct) > OVERRIDE_BRI_TOLERANCE_PCT) return true
        if (expectedKelvin != null && observedKelvin != null &&
            abs(observedKelvin - expectedKelvin) >= OVERRIDE_KELVIN_TOLERANCE
        ) return true
        if (expectedHueDeg != null && observedHueDeg != null) {
            val rawDiff = abs(observedHueDeg - expectedHueDeg) % 360.0
            val hueDelta = minOf(rawDiff, 360.0 - rawDiff)
            if (hueDelta >= OVERRIDE_HS_TOLERANCE_DEG) return true
        }
        return false
    }

    /** #1 Brightness & Colour Rescue: ignores < 5s bounce glitches & explicit service calls carrying lighting params. */
    fun shouldApplyRescue(snapshot: LightRescueSnapshot, turnedOnAtMs: Long, minDwellMs: Long = MIN_OFF_DWELL_MS): Boolean {
        if (snapshot.expiredOrCancelled) return false
        if (snapshot.brightnessPct !in 1..100) return false
        if (snapshot.offAtMs > 0L && (turnedOnAtMs - snapshot.offAtMs) < minDwellMs) return false
        return true
    }

    fun shouldCancelRescueForServiceCall(serviceDataKeys: Set<String>): Boolean =
        serviceDataKeys.any { it.lowercase() in EXPLICIT_LIGHT_SERVICE_KEYS }

    /** #7 Deterministic SHA-256 daily jitter (`±maxJitterMin`) with anti-inversion clamp for paired legs. */
    fun deterministicDailyJitterMin(seedKey: String, dateIso: String, maxJitterMin: Int): Int {
        val cap = maxJitterMin.coerceIn(0, 60)
        if (cap == 0) return 0
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$seedKey|$dateIso".toByteArray(Charsets.UTF_8))
        val raw = ((digest[0].toInt() and 0xFF) shl 8) or (digest[1].toInt() and 0xFF)
        val span = cap * 2 + 1
        return (raw % span) - cap
    }

    fun applyPairedVacationJitter(
        startMin: Int,
        endMin: Int,
        maxJitterMin: Int,
        seedKey: String,
        dateIso: String,
    ): Pair<Int, Int> {
        val cap = maxJitterMin.coerceIn(0, 60)
        if (cap == 0 || endMin <= startMin + 5) return startMin to endMin
        val jStart = deterministicDailyJitterMin("$seedKey:on", dateIso, cap)
        val jEnd = deterministicDailyJitterMin("$seedKey:off", dateIso, cap)
        val shiftedStart = (startMin + jStart).coerceIn(0, MINUTES_PER_DAY - 15)
        val shiftedEnd = (endMin + jEnd).coerceIn(shiftedStart + 10, MINUTES_PER_DAY - 1)
        return shiftedStart to shiftedEnd
    }
}
