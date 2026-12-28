package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean-room dynamic energy pricing, per-phase fuse headroom, gap-safe meter ledger,
 * and battery arbitrage plan models inspired by `ainnovatedev/fusewatch-homeassistant` (#1–#4).
 */
@Serializable
enum class PhaseLoadLevel { ROOM, TIGHT, FULL }

@Serializable
enum class BatteryPlanMode { NORMAL, HOLD, CHARGE, SELL, NONE }

@Serializable
data class PhaseLoadReading(
    val name: String,
    val amp: Double? = null,
    val watt: Double? = null,
    val feedingToGrid: Boolean = false,
    val level: PhaseLoadLevel = PhaseLoadLevel.ROOM,
    val entityId: String = "",
)

@Serializable
data class FuseHeadroomSnapshot(
    val phases: List<PhaseLoadReading> = emptyList(),
    val fuseAmps: Double = 25.0,
    val limitAmps: Double? = null,
    val guarded: Boolean = false,
    val measuredAtMs: Long = 0L,
    val stale: Boolean = false,
    val summary: String = "",
)

@Serializable
data class SpotPriceSlot(
    val startEpochSec: Long,
    val durationSec: Int = 900,
    val buyPerKwh: Double,
    val sellPerKwh: Double? = null,
    val isForecast: Boolean = false,
    val lowForecastPerKwh: Double? = null,
    val highForecastPerKwh: Double? = null,
    val solarBatteryShare: Double = 0.0,
    val solarHouseShare: Double = 0.0,
    val batteryMode: BatteryPlanMode = BatteryPlanMode.NONE,
    val expectedSocPct: Double? = null,
)

@Serializable
data class GoodMomentEvaluation(
    val isGoodNow: Boolean = false,
    val carChargeNow: Boolean = false,
    val available: Boolean = true,
    val currentPricePerKwh: Double? = null,
    val bestWindowStartSec: Long? = null,
    val bestWindowEndSec: Long? = null,
    val minutesUntilBest: Int? = null,
    /** Debounced edge event: true only on legitimate `off -> on` transition, never after `unavailable` reconnect. */
    val triggerRisingEdge: Boolean = false,
    val reason: String = "",
)

@Serializable
data class BatteryArbitrageSummary(
    val currentMode: BatteryPlanMode = BatteryPlanMode.NONE,
    val untilEpochSec: Long? = null,
    val nextMode: BatteryPlanMode? = null,
    val carriedOverValue: Double? = null,
    val todayGainValue: Double? = null,
    val provisional: Boolean = false,
    val statusText: String = "",
)

@Serializable
data class MeterSeriesState(
    val sensorId: String,
    val sinceSec: Long,
    val lastTsSec: Long,
    val lastValue: Double,
    val lastReportedSec: Long,
    val quarters: Map<Long, Double> = emptyMap(),
    val uncertainQuarters: Set<Long> = emptySet(),
    val returnedAtSec: Long? = null,
)

data class DayEnergyCostSummary(
    val electricityUsageCost: Double = 0.0,
    val feedInCredit: Double = 0.0,
    val gasCost: Double = 0.0,
    val fixedCosts: Double = 0.0,
    val totalCost: Double = 0.0,
    val approximate: Boolean = false,
    val uncertainReason: String = "",
)

object CoreEnergyInsights {
    const val QUARTER_SEC = 900L
    const val FUSE_MAX_AGE_MS = 5 * 60_000L
    const val ELECTRICITY_MAX_GAP_SEC = QUARTER_SEC + 30L
    const val GAS_MAX_GAP_SEC = 2 * 3600L
    const val ELECTRICITY_SILENCE_JUMP = 0.3
    const val GAS_SILENCE_JUMP = 3.0
    const val MAX_FIXED_JUMP = 5.0
    const val MAX_JUMP_PER_HOUR = 100.0
    const val KEPT_DAYS_SEC = 3 * 86_400L

    /** #1 Evaluates per-phase current, load tier, and enforces 5m staleness guard so stale sensors aren't "guarded". */
    fun evaluateFuseHeadroom(
        phases: List<PhaseLoadReading>,
        fuseAmps: Double,
        limitAmps: Double? = null,
        protectionActive: Boolean = false,
        measuredAtMs: Long,
        nowMs: Long,
    ): FuseHeadroomSnapshot {
        val safeFuse = fuseAmps.coerceIn(10.0, 400.0)
        val effLimit = (limitAmps ?: safeFuse).coerceIn(10.0, safeFuse)
        val stale = measuredAtMs <= 0L || (nowMs - measuredAtMs) > FUSE_MAX_AGE_MS
        val evaluated = phases.map { p ->
            val ampAbs = p.amp?.let { abs(it) }
            val watt = p.watt
            val feeding = (watt != null && watt < -1.0) || (p.amp != null && p.amp < -0.05)
            val ratio = if (ampAbs != null && effLimit > 0.0) ampAbs / effLimit else 0.0
            val lvl = when {
                ratio >= 0.90 -> PhaseLoadLevel.FULL
                ratio >= 0.70 -> PhaseLoadLevel.TIGHT
                else -> PhaseLoadLevel.ROOM
            }
            p.copy(amp = ampAbs, feedingToGrid = feeding, level = lvl)
        }
        val maxPhase = evaluated.maxByOrNull { it.amp ?: 0.0 }
        val guardedNow = !stale && protectionActive
        val summary = when {
            evaluated.isEmpty() -> ""
            stale -> "Phase telemetry stale (>5m)"
            guardedNow && maxPhase?.amp != null ->
                "Main fuse ${safeFuse.roundToInt()}A · Guarded to ${effLimit.roundToInt()}A (peak ${String.format(java.util.Locale.US, "%.1f", maxPhase.amp)}A)"
            else ->
                "Main fuse ${safeFuse.roundToInt()}A · Limit ${effLimit.roundToInt()}A"
        }
        return FuseHeadroomSnapshot(
            phases = evaluated,
            fuseAmps = safeFuse,
            limitAmps = limitAmps,
            guarded = guardedNow,
            measuredAtMs = measuredAtMs,
            stale = stale,
            summary = summary,
        )
    }

    /** #2 Evaluates dynamic spot prices + debounces `unavailable -> available` to prevent double automation triggers. */
    fun evaluateGoodMoment(
        slots: List<SpotPriceSlot>,
        nowSec: Long,
        cheapThresholdPerKwh: Double,
        carChargeThresholdPerKwh: Double = cheapThresholdPerKwh,
        previousWasGood: Boolean = false,
        previousWasAvailable: Boolean = true,
        sensorAvailableNow: Boolean = true,
    ): GoodMomentEvaluation {
        if (!sensorAvailableNow || slots.isEmpty()) {
            return GoodMomentEvaluation(
                isGoodNow = false,
                carChargeNow = false,
                available = false,
                triggerRisingEdge = false,
                reason = if (!sensorAvailableNow) "Spot price unavailable" else "No dynamic price slots",
            )
        }
        val sorted = slots.sortedBy { it.startEpochSec }
        val current = sorted.firstOrNull { nowSec in it.startEpochSec until (it.startEpochSec + it.durationSec.coerceAtLeast(60)) }
            ?: sorted.firstOrNull { it.startEpochSec >= nowSec }
            ?: sorted.last()
        val isGoodNow = current.buyPerKwh <= cheapThresholdPerKwh
        val isCarNow = current.buyPerKwh <= carChargeThresholdPerKwh
        val futureCheap = sorted.filter { (it.startEpochSec + it.durationSec) > nowSec && it.buyPerKwh <= cheapThresholdPerKwh }
        val bestStart = futureCheap.firstOrNull()?.startEpochSec
        val initBestEnd = futureCheap.firstOrNull()?.let { it.startEpochSec + it.durationSec }
        var bestEnd: Long? = null
        if (initBestEnd != null) {
            var endAcc: Long = initBestEnd
            for (s in futureCheap.drop(1)) {
                if (s.startEpochSec <= endAcc + 60L) {
                    endAcc = max(endAcc, s.startEpochSec + s.durationSec)
                } else {
                    break
                }
            }
            bestEnd = endAcc
        }
        val minsUntil = if (isGoodNow) 0 else bestStart?.let { ((it - nowSec) / 60L).toInt().coerceAtLeast(0) }
        // Only treat off -> on as a real rising edge; recovering from unavailable must NOT double-fire.
        val risingEdge = previousWasAvailable && !previousWasGood && isGoodNow
        val reason = when {
            current.buyPerKwh < 0.0 -> "Negative spot price (${formatRate(current.buyPerKwh)}/kWh)"
            isGoodNow -> "Cheap window active (${formatRate(current.buyPerKwh)}/kWh)"
            bestStart != null && minsUntil != null -> "Next cheap slot in ${minsUntil}m"
            else -> "Waiting for cheaper slot (${formatRate(current.buyPerKwh)}/kWh now)"
        }
        return GoodMomentEvaluation(
            isGoodNow = isGoodNow,
            carChargeNow = isCarNow,
            available = true,
            currentPricePerKwh = current.buyPerKwh,
            bestWindowStartSec = bestStart,
            bestWindowEndSec = bestEnd,
            minutesUntilBest = minsUntil,
            triggerRisingEdge = risingEdge,
            reason = reason,
        )
    }

    /** #3 Processes a cumulative meter reading with HA restart, silence, and counter-replacement guards. */
    fun recordMeterReading(
        prior: MeterSeriesState?,
        sensorId: String,
        tsSec: Long,
        value: Double,
        reportedSec: Long = tsSec,
        isGas: Boolean = false,
    ): MeterSeriesState {
        val safeReported = min(reportedSec, tsSec)
        if (prior == null) {
            return MeterSeriesState(
                sensorId = sensorId,
                sinceSec = tsSec,
                lastTsSec = tsSec,
                lastValue = value,
                lastReportedSec = safeReported,
            )
        }
        val silenceGap = if (isGas) GAS_MAX_GAP_SEC else ELECTRICITY_MAX_GAP_SEC
        val silenceJump = if (isGas) GAS_SILENCE_JUMP else ELECTRICITY_SILENCE_JUMP
        val used = value - prior.lastValue
        var startTs = prior.lastTsSec
        var returnedAt = prior.returnedAtSec

        if (abs(used) > 1e-9) {
            returnedAt = null
        } else if (tsSec - prior.lastTsSec > ELECTRICITY_MAX_GAP_SEC) {
            returnedAt = tsSec
        }
        if (returnedAt != null && (safeReported - returnedAt) <= silenceGap) {
            return prior.copy(lastTsSec = tsSec, returnedAtSec = returnedAt)
        }
        returnedAt = null

        if ((tsSec - prior.lastReportedSec) > silenceGap && used > silenceJump) {
            startTs = min(startTs, prior.lastReportedSec)
        }
        val elapsed = max(0L, tsSec - startTs)
        val maxJump = MAX_FIXED_JUMP + MAX_JUMP_PER_HOUR * (elapsed / 3600.0)
        val quarters = prior.quarters.toMutableMap()
        val uncertain = prior.uncertainQuarters.toMutableSet()

        if (used < -1e-6 || used > maxJump) {
            uncertain += quarterRange(startTs, tsSec)
            uncertain += floorQuarter(tsSec)
        } else if (used > 0.0) {
            if (elapsed <= 0L) {
                val q = floorQuarter(tsSec)
                quarters[q] = (quarters[q] ?: 0.0) + used
            } else {
                for (q in quarterRange(startTs, tsSec)) {
                    val overlap = min(q + QUARTER_SEC, tsSec) - max(q, startTs)
                    if (overlap > 0L) {
                        quarters[q] = (quarters[q] ?: 0.0) + used * (overlap.toDouble() / elapsed.toDouble())
                    }
                    if (elapsed > ELECTRICITY_MAX_GAP_SEC) {
                        uncertain += q
                    }
                }
            }
        }
        return MeterSeriesState(
            sensorId = sensorId,
            sinceSec = prior.sinceSec,
            lastTsSec = tsSec,
            lastValue = value,
            lastReportedSec = safeReported,
            quarters = quarters,
            uncertainQuarters = uncertain,
            returnedAtSec = returnedAt,
        )
    }

    /** #3 Summarizes day spend & flags `approximate = true` whenever gaps/uncertain quarters/missing prices occurred. */
    fun summarizeDayCost(
        usageMeters: List<MeterSeriesState>,
        feedInMeters: List<MeterSeriesState>,
        gasMeter: MeterSeriesState?,
        buyPricesByQuarter: Map<Long, Double>,
        sellPricesByQuarter: Map<Long, Double>,
        gasPricePerUnit: Double?,
        dayStartSec: Long,
        dayEndSec: Long,
        fixedDailyCost: Double = 0.0,
        nowSec: Long,
    ): DayEnergyCostSummary {
        var elecCost = 0.0
        var exportCredit = 0.0
        var gasCost = 0.0
        var approximate = false
        val reasons = mutableListOf<String>()

        fun checkCompleteness(m: MeterSeriesState) {
            val end = min(dayEndSec, nowSec)
            val incompleteStart = m.sinceSec > dayStartSec
            val incompleteEnd = m.lastTsSec < end - ELECTRICITY_MAX_GAP_SEC
            val hasUncertain = m.uncertainQuarters.any { it in dayStartSec until dayEndSec }
            if (incompleteStart || incompleteEnd || hasUncertain) {
                approximate = true
                if (hasUncertain && "meter gap/reset" !in reasons) reasons += "meter gap/reset"
                else if ((incompleteStart || incompleteEnd) && "partial day" !in reasons) reasons += "partial day"
            }
        }

        val fallbackBuy = buyPricesByQuarter.values.takeIf { it.isNotEmpty() }?.average()
        val fallbackSell = sellPricesByQuarter.values.takeIf { it.isNotEmpty() }?.average()

        for (m in usageMeters) {
            checkCompleteness(m)
            for ((q, kwh) in m.quarters) {
                if (q !in dayStartSec until dayEndSec) continue
                val rate = buyPricesByQuarter[q] ?: run {
                    approximate = true
                    if ("missing prices" !in reasons) reasons += "missing prices"
                    fallbackBuy
                } ?: continue
                elecCost += kwh * rate
            }
        }
        for (m in feedInMeters) {
            checkCompleteness(m)
            for ((q, kwh) in m.quarters) {
                if (q !in dayStartSec until dayEndSec) continue
                val rate = sellPricesByQuarter[q] ?: run {
                    approximate = true
                    if ("missing export rates" !in reasons) reasons += "missing export rates"
                    fallbackSell
                } ?: continue
                exportCredit += kwh * rate
            }
        }
        if (gasMeter != null && gasPricePerUnit != null) {
            checkCompleteness(gasMeter)
            for ((q, vol) in gasMeter.quarters) {
                if (q in dayStartSec until dayEndSec) gasCost += vol * gasPricePerUnit
            }
        }
        val total = elecCost - exportCredit + gasCost + fixedDailyCost
        return DayEnergyCostSummary(
            electricityUsageCost = elecCost,
            feedInCredit = exportCredit,
            gasCost = gasCost,
            fixedCosts = fixedDailyCost,
            totalCost = total,
            approximate = approximate,
            uncertainReason = reasons.joinToString(" · "),
        )
    }

    /** #4 Summarizes current battery arbitrage mode, next transition, and carried-over overnight charge value. */
    fun summarizeBatteryArbitrage(
        slots: List<SpotPriceSlot>,
        nowSec: Long,
        carriedOverValue: Double? = null,
        todayGainValue: Double? = null,
    ): BatteryArbitrageSummary {
        val currentQ = floorQuarter(nowSec)
        val sorted = slots.sortedBy { it.startEpochSec }
        val activeSlot = sorted.firstOrNull { floorQuarter(it.startEpochSec) == currentQ }
        val curMode = activeSlot?.batteryMode ?: BatteryPlanMode.NONE
        var untilSec: Long? = null
        var nextMode: BatteryPlanMode? = null
        if (curMode != BatteryPlanMode.NONE) {
            for (s in sorted.filter { it.startEpochSec >= currentQ }) {
                if (s.batteryMode != curMode) {
                    untilSec = s.startEpochSec
                    nextMode = s.batteryMode
                    break
                }
            }
        }
        val label = when (curMode) {
            BatteryPlanMode.NORMAL -> "Following house load"
            BatteryPlanMode.HOLD -> "Holding battery charge"
            BatteryPlanMode.CHARGE -> "Charging from grid"
            BatteryPlanMode.SELL -> "Exporting to grid"
            BatteryPlanMode.NONE -> "Not actively scheduled"
        }
        return BatteryArbitrageSummary(
            currentMode = curMode,
            untilEpochSec = untilSec,
            nextMode = nextMode,
            carriedOverValue = carriedOverValue,
            todayGainValue = todayGainValue,
            provisional = carriedOverValue != null,
            statusText = label,
        )
    }

    private fun floorQuarter(tsSec: Long): Long = (tsSec / QUARTER_SEC) * QUARTER_SEC

    private fun quarterRange(startSec: Long, endSec: Long): List<Long> {
        val first = max(floorQuarter(startSec), floorQuarter(endSec - KEPT_DAYS_SEC))
        val out = mutableListOf<Long>()
        var q = first
        while (q < endSec) {
            out += q
            q += QUARTER_SEC
        }
        if (out.isEmpty()) out += floorQuarter(endSec)
        return out
    }

    private fun formatRate(v: Double): String = String.format(java.util.Locale.US, "$%.2f", v)
}
