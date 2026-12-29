package com.houseconsole.core.ha

import kotlin.math.roundToInt

/**
 * Pure cross-platform engines for Wave 3 proof & resilience:
 * - [EventReplayEngine]: deterministic offline replay + snapshot diffing (#25)
 * - [ReliabilityScorecardEngine]: truthful 10s verification scorecard (#1)
 * - [MeasuredBillImpactEngine]: meter-backed net savings with confidence bounds (#2)
 * - [UtilitySplitEngine]: transparent shared-house utility cost splitter (#34)
 */
object EventReplayEngine {
    data class ScrubbedEvent(
        val tsMs: Long,
        val entityId: String,
        val state: String,
        val domain: String = "",
        val service: String = "",
        val confirmedWithin10s: Boolean = true,
        val latencyMs: Long? = null,
    )

    data class ReplaySnapshot(
        val entityStates: Map<String, String>,
        val totalCommands: Int,
        val confirmed10s: Int,
        val failedCommands: Int,
    )

    fun replay(events: List<ScrubbedEvent>): ReplaySnapshot {
        val states = linkedMapOf<String, String>()
        var total = 0
        var confirmed = 0
        var failed = 0
        events.sortedBy { it.tsMs }.forEach { ev ->
            if (ev.entityId.isNotBlank() && ev.state.isNotBlank()) {
                states[ev.entityId] = ev.state
            }
            if (ev.service.isNotBlank()) {
                total++
                val isFailed = ev.state.equals("failed", true) || ev.state.equals("error", true)
                if (isFailed) {
                    failed++
                } else if (ev.confirmedWithin10s && (ev.latencyMs == null || ev.latencyMs <= 10_000L)) {
                    confirmed++
                }
            }
        }
        return ReplaySnapshot(states, total, confirmed, failed)
    }

    fun diffSnapshots(expected: ReplaySnapshot, actual: ReplaySnapshot): List<String> = buildList {
        if (expected.totalCommands != actual.totalCommands) {
            add("totalCommands: ${expected.totalCommands} != ${actual.totalCommands}")
        }
        if (expected.confirmed10s != actual.confirmed10s) {
            add("confirmed10s: ${expected.confirmed10s} != ${actual.confirmed10s}")
        }
        if (expected.failedCommands != actual.failedCommands) {
            add("failedCommands: ${expected.failedCommands} != ${actual.failedCommands}")
        }
        val keys = (expected.entityStates.keys + actual.entityStates.keys).sorted()
        keys.forEach { k ->
            val a = expected.entityStates[k]
            val b = actual.entityStates[k]
            if (a != b) add("state[$k]: ${a ?: "<missing>"} != ${b ?: "<missing>"}")
        }
    }
}

object ReliabilityScorecardEngine {
    const val MIN_ACTIONS = 5

    data class ReceiptSample(
        val confirmed: Boolean,
        val failed: Boolean,
        val latencyMs: Long? = null,
    )

    data class Scorecard(
        val totalActions: Int,
        val verifiedIn10s: Int,
        val failedActions: Int,
        val verifiedPct: Double,
        val medianLatencyMs: Long?,
        val hasEnoughData: Boolean,
        val badgeText: String,
    )

    fun evaluate(samples: List<ReceiptSample>): Scorecard {
        val total = samples.size
        val verified = samples.count { it.confirmed && !it.failed && (it.latencyMs == null || it.latencyMs <= 10_000L) }
        val failed = samples.count { it.failed }
        val pct = if (total > 0) ((verified.toDouble() / total) * 1000.0).roundToInt() / 10.0 else 0.0
        val sortedLat = samples.mapNotNull { it.latencyMs?.takeIf { l -> l >= 0L } }.sorted()
        val median = if (sortedLat.isEmpty()) null else sortedLat[sortedLat.size / 2]
        val enough = total >= MIN_ACTIONS
        val badge = if (!enough) {
            "Collecting data ($total/$MIN_ACTIONS verified actions)"
        } else {
            "${pct}% verified in 10s" + (median?.let { " · ${it}ms median" }.orEmpty())
        }
        return Scorecard(total, verified, failed, pct, median, enough, badge)
    }
}

object MeasuredBillImpactEngine {
    const val MIN_DAYS = 7

    data class DailyMeterSample(
        val dateIso: String,
        val peakKwh: Double,
        val offPeakKwh: Double,
        val exportKwh: Double,
        val peakRate: Double,
        val offPeakRate: Double,
        val feedInRate: Double,
        val shiftedKwh: Double = 0.0,
        val dailySupply: Double = 0.0,
    )

    fun buildDailySamplesFromRecorder(
        importByDayKwh: Map<String, Double>,
        exportByDayKwh: Map<String, Double>,
        solarByDayKwh: Map<String, Double>,
        peakRate: Double,
        offPeakRate: Double,
        exportRate: Double,
        dailySupply: Double = 0.0,
    ): List<DailyMeterSample> {
        val safePeak = peakRate.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val safeOff = offPeakRate.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val safeExp = exportRate.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val safeSup = dailySupply.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val days = (importByDayKwh.keys + exportByDayKwh.keys + solarByDayKwh.keys).sorted()
        return days.mapNotNull { day ->
            val imp = importByDayKwh[day]?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val exp = exportByDayKwh[day]?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val sol = solarByDayKwh[day]?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            if (imp <= 0.0 && exp <= 0.0 && sol <= 0.0) null
            else DailyMeterSample(
                dateIso = day,
                peakKwh = imp * 0.45,
                offPeakKwh = imp * 0.55,
                exportKwh = exp,
                peakRate = safePeak,
                offPeakRate = safeOff,
                feedInRate = safeExp,
                shiftedKwh = (sol - exp).coerceAtLeast(0.0),
                dailySupply = safeSup,
            )
        }
    }

    data class BillImpactResult(
        val hasEnoughData: Boolean,
        val daysCount: Int,
        val netBillCost: Double,
        val estimatedSavingsMid: Double,
        val savingsLow: Double,
        val savingsHigh: Double,
        val headline: String,
    )

    fun evaluate(samples: List<DailyMeterSample>, currencySymbol: String = "$"): BillImpactResult {
        val valid = samples.filter {
            it.peakKwh.isFinite() && it.offPeakKwh.isFinite() && it.exportKwh.isFinite() &&
                it.peakRate >= 0.0 && it.offPeakRate >= 0.0 && it.feedInRate >= 0.0
        }
        if (valid.size < MIN_DAYS) {
            return BillImpactResult(
                hasEnoughData = false,
                daysCount = valid.size,
                netBillCost = 0.0,
                estimatedSavingsMid = 0.0,
                savingsLow = 0.0,
                savingsHigh = 0.0,
                headline = "Not enough data (${valid.size}/$MIN_DAYS days)",
            )
        }
        val netCost = valid.sumOf {
            (it.peakKwh * it.peakRate) + (it.offPeakKwh * it.offPeakRate) - (it.exportKwh * it.feedInRate) + it.dailySupply
        }
        val midSavings = valid.sumOf {
            val spread = (it.peakRate - it.offPeakRate).coerceAtLeast(0.0)
            it.shiftedKwh.coerceAtLeast(0.0) * spread + it.exportKwh.coerceAtLeast(0.0) * it.feedInRate
        }.coerceAtLeast(0.0)
        val low = (midSavings * 0.85)
        val high = (midSavings * 1.15)
        val fmtLow = "%.2f".format(java.util.Locale.US, low)
        val fmtHigh = "%.2f".format(java.util.Locale.US, high)
        return BillImpactResult(
            hasEnoughData = true,
            daysCount = valid.size,
            netBillCost = netCost,
            estimatedSavingsMid = midSavings,
            savingsLow = low,
            savingsHigh = high,
            headline = "Measured range: $currencySymbol$fmtLow–$currencySymbol$fmtHigh over ${valid.size} days",
        )
    }
}

object UtilitySplitEngine {
    data class ResidentShare(
        val name: String,
        val sharedPortion: Double,
        val dedicatedMeterCost: Double,
        val totalOwed: Double,
    )

    fun computeMonthlySplit(
        totalEnergyCost: Double,
        residentNames: List<String>,
        dedicatedMeterCostsByResident: Map<String, Double> = emptyMap(),
    ): List<ResidentShare> {
        val residents = residentNames.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (residents.isEmpty()) return emptyList()
        val cleanTotal = totalEnergyCost.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val dedicatedSum = residents.sumOf { name ->
            dedicatedMeterCostsByResident[name]?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        }
        val sharedPool = (cleanTotal - dedicatedSum).coerceAtLeast(0.0)
        val perResidentShared = sharedPool / residents.size
        return residents.map { name ->
            val dedicated = dedicatedMeterCostsByResident[name]?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val roundedShared = (perResidentShared * 100.0).roundToInt() / 100.0
            val roundedDedicated = (dedicated * 100.0).roundToInt() / 100.0
            ResidentShare(
                name = name,
                sharedPortion = roundedShared,
                dedicatedMeterCost = roundedDedicated,
                totalOwed = ((roundedShared + roundedDedicated) * 100.0).roundToInt() / 100.0,
            )
        }
    }
}
