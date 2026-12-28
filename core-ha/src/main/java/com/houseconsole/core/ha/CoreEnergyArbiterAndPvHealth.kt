package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean-room pure-Kotlin Solar Surplus Arbiter (with Home Battery priority rank &
 * BatteryPlausibility guard) and Clear-Sky PV Panel Health detector (80th-percentile baseline).
 */
object CoreEnergyArbiterAndPvHealth {
    const val BATTERY_PRIORITY_ID = "home_battery"
    const val CMD_CONFIGURE_SURPLUS_ARBITER = "house_control/configure_surplus_arbiter"
    const val CMD_RECORD_PV_DAY = "house_control/record_pv_day"
    const val CMD_RESET_PV_BASELINE = "house_control/reset_pv_baseline"
    const val CMD_CONFIGURE_LOAD_SHEDDING = "house_control/configure_load_shedding"
    const val CMD_CONFIGURE_COMFORT_PROFILES = "house_control/configure_comfort_profiles"
    const val CMD_ARM_TIMED_COMMAND = "house_control/arm_timed_command"
    const val CMD_CANCEL_TIMED_COMMAND = "house_control/cancel_timed_command"

    const val FROZEN_BATTERY_MS = 3_600_000L
    const val PLAUSIBILITY_CONFIRM_MS = 120_000L
    const val NIGHT_SOLAR_THRESHOLD_W = 50.0

    @Serializable
    data class ArbiterLoadConfig(
        val entityId: String,
        val name: String,
        val nominalWatts: Double,
        val toleratedImportW: Double = 0.0,
        val minRunSec: Int = 0,
        val minRestSec: Int = 0,
        val shutdownDelaySec: Int = 0,
        val isComfortLoad: Boolean = false,
        val minModulateW: Double? = null,
        val maxModulateW: Double? = null,
        val enabled: Boolean = true,
    )

    @Serializable
    data class ArbiterConfig(
        val enabled: Boolean = false,
        val priorityOrder: List<String> = listOf(BATTERY_PRIORITY_ID),
        val loads: List<ArbiterLoadConfig> = emptyList(),
        val engageMarginW: Double = 100.0,
        val engageHoldSec: Int = 120,
        val releaseHoldSec: Int = 600,
        val smoothingSec: Int = 60,
        val manualOverrideSec: Int = 7200,
        val meterStaleSec: Int = 300,
    )

    enum class ArbiterLoadStatus(val label: String) {
        GRANTED("Granted"),
        GRANTED_IDLE("Granted · Idle"),
        WAITING("Waiting"),
        AT_REST("At rest"),
        MANUAL_OVERRIDE("Manual 2h"),
        OFFLINE("Offline"),
    }

    @Serializable
    data class ArbiterJournalEntry(
        val tsMs: Long,
        val entityId: String,
        val action: String,
        val reason: String,
    )

    @Serializable
    data class ArbiterTimelineSlot(
        val slotEpochSec: Long,
        val stateByEntity: Map<String, String> = emptyMap(),
        val surplusW: Double = 0.0,
    )

    @Serializable
    data class ArbiterLoadRuntime(
        val granted: Boolean = false,
        val grantedAtMs: Long = 0L,
        val revokedAtMs: Long = 0L,
        val idleSinceMs: Long? = null,
        val manualUntilMs: Long = 0L,
        val lastExpectedOn: Boolean? = null,
        val mismatchSinceMs: Long? = null,
        val learnedWatts: Double? = null,
        val learnedRuns: Int = 0,
        val engageEligibleSinceMs: Long? = null,
        val releaseEligibleSinceMs: Long? = null,
        val status: String = ArbiterLoadStatus.AT_REST.name,
    )

    @Serializable
    data class ArbiterSurplusSample(
        val tsMs: Long,
        val balanceW: Double,
        val exportW: Double,
    )

    @Serializable
    data class ArbiterTickInput(
        val nowMs: Long,
        val gridImportW: Double?,
        val gridMeasuredAtMs: Long,
        val batteryChargeW: Double? = null,
        val hasBattery: Boolean = false,
        val batteryRefused: Boolean = false,
        val batteryMeasuredAtMs: Long = 0L,
        val loadOnByEntity: Map<String, Boolean> = emptyMap(),
        val loadWattsByEntity: Map<String, Double> = emptyMap(),
        val loadOnlineByEntity: Map<String, Boolean> = emptyMap(),
        val requestingEntities: Set<String> = emptySet(),
    )

    @Serializable
    data class ArbiterRuntimeState(
        val samples: List<ArbiterSurplusSample> = emptyList(),
        val loadStates: Map<String, ArbiterLoadRuntime> = emptyMap(),
        val journal: List<ArbiterJournalEntry> = emptyList(),
        val timeline: List<ArbiterTimelineSlot> = emptyList(),
        val smoothedBalanceW: Double? = null,
        val smoothedExportW: Double? = null,
        val meterStale: Boolean = false,
        val statusNote: String = "",
    )

    data class ArbiterAction(
        val entityId: String,
        val turnOn: Boolean,
        val reason: String,
    )

    data class ArbiterTickResult(
        val state: ArbiterRuntimeState,
        val actions: List<ArbiterAction>,
        val statusByEntity: Map<String, ArbiterLoadStatus>,
    )

    @Serializable
    data class BatteryPlausibilityState(
        val refusedAtMs: Long? = null,
        val againstSinceMs: Long? = null,
    ) {
        val refused: Boolean get() = refusedAtMs != null
    }

    /**
     * Cross-checks reported battery power against solar, grid, and largest metered load.
     * Detects frozen/inverted cloud battery telemetry and holds refusal for 2 minutes confirmation.
     */
    fun evaluateBatteryPlausibility(
        batteryW: Double,
        gridW: Double,
        solarW: Double?,
        maxLoadW: Double,
        unchangedMs: Long?,
        nowMs: Long,
        oldestReportMs: Long,
        changedAtMs: Long?,
        prev: BatteryPlausibilityState = BatteryPlausibilityState(),
    ): BatteryPlausibilityState {
        val isFrozen = batteryW != 0.0 && unchangedMs != null && unchangedMs > FROZEN_BATTERY_MS
        val solarSafe = max(0.0, solarW ?: 0.0)
        val supplyW = solarSafe + max(0.0, gridW) + max(0.0, -batteryW)
        val useW = max(0.0, batteryW) + (if (solarSafe < NIGHT_SOLAR_THRESHOLD_W) max(0.0, maxLoadW) else 0.0)
        val impossible = (solarW != null || isFrozen) && useW > supplyW + 200.0 + 0.05 * (supplyW + useW)
        val contradicted = if (prev.refusedAtMs == null) {
            impossible
        } else {
            !impossible && (changedAtMs == null || changedAtMs > prev.refusedAtMs)
        }
        if (!contradicted) {
            return prev.copy(againstSinceMs = null)
        }
        val since = prev.againstSinceMs ?: nowMs
        if (oldestReportMs - since < PLAUSIBILITY_CONFIRM_MS) {
            return prev.copy(againstSinceMs = since)
        }
        return if (impossible) {
            BatteryPlausibilityState(refusedAtMs = nowMs, againstSinceMs = null)
        } else {
            BatteryPlausibilityState(refusedAtMs = null, againstSinceMs = null)
        }
    }

    /**
     * Computes net solar balance available to arbiter loads:
     * positive = surplus solar; negative = deficit / battery discharging; null = telemetry missing/refused.
     */
    fun computeArbiterBalanceW(
        gridImportW: Double?,
        batteryChargeW: Double?,
        hasBattery: Boolean,
        batteryRefused: Boolean,
    ): Double? {
        if (gridImportW == null || !gridImportW.isFinite()) return null
        if (!hasBattery) return -gridImportW
        if (batteryRefused || batteryChargeW == null || !batteryChargeW.isFinite()) return null
        return batteryChargeW - gridImportW
    }

    fun evaluateSurplusArbiterTick(
        config: ArbiterConfig,
        input: ArbiterTickInput,
        prev: ArbiterRuntimeState = ArbiterRuntimeState(),
    ): ArbiterTickResult {
        if (!config.enabled || config.loads.isEmpty()) {
            return ArbiterTickResult(prev.copy(statusNote = if (config.enabled) "No loads configured" else "Paused"), emptyList(), emptyMap())
        }
        val nowMs = input.nowMs
        val staleMs = config.meterStaleSec.coerceAtLeast(30) * 1000L
        val gridStale = input.gridImportW == null || input.gridMeasuredAtMs <= 0L || (nowMs - input.gridMeasuredAtMs) > staleMs
        val batStale = input.hasBattery && (input.batteryRefused || input.batteryChargeW == null || input.batteryMeasuredAtMs <= 0L || (nowMs - input.batteryMeasuredAtMs) > staleMs)
        val balanceNow = computeArbiterBalanceW(input.gridImportW, input.batteryChargeW, input.hasBattery, input.batteryRefused)
        val exportNow = input.gridImportW?.let { -it }
        val actions = mutableListOf<ArbiterAction>()
        val nextJournal = prev.journal.toMutableList()
        val nextLoadStates = prev.loadStates.toMutableMap()
        val statuses = LinkedHashMap<String, ArbiterLoadStatus>()

        fun log(entityId: String, action: String, reason: String) {
            nextJournal += ArbiterJournalEntry(nowMs, entityId, action, reason)
        }

        if (gridStale || batStale || balanceNow == null || exportNow == null) {
            val reason = when {
                input.batteryRefused -> "Battery reading contradicted meters — suspending grants"
                gridStale -> "Grid meter silent — suspending grants"
                else -> "Home battery reading silent — suspending grants"
            }
            for (load in config.loads.filter { it.enabled }) {
                val cur = nextLoadStates[load.entityId] ?: ArbiterLoadRuntime()
                val reset = cur.copy(engageEligibleSinceMs = null, releaseEligibleSinceMs = null)
                if (reset.granted) {
                    actions += ArbiterAction(load.entityId, turnOn = false, reason = reason)
                    log(load.entityId, "revoke", reason)
                    nextLoadStates[load.entityId] = reset.copy(granted = false, revokedAtMs = nowMs, idleSinceMs = null, status = ArbiterLoadStatus.WAITING.name)
                } else {
                    nextLoadStates[load.entityId] = reset
                }
                statuses[load.entityId] = if (input.loadOnlineByEntity[load.entityId] == false) ArbiterLoadStatus.OFFLINE else ArbiterLoadStatus.WAITING
            }
            return ArbiterTickResult(
                prev.copy(
                    loadStates = nextLoadStates,
                    journal = nextJournal.takeLast(80),
                    meterStale = true,
                    statusNote = reason,
                ),
                actions,
                statuses,
            )
        }

        val smoothWindowMs = config.smoothingSec.coerceAtLeast(10) * 1000L
        val samples = (prev.samples + ArbiterSurplusSample(nowMs, balanceNow, exportNow))
            .filter { nowMs - it.tsMs <= smoothWindowMs }
            .takeLast(120)
        val smoothedBalance = samples.map { it.balanceW }.average()
        val smoothedExport = samples.map { it.exportW }.average()

        val orderedIds = buildList {
            config.priorityOrder.forEach { if (it !in this) add(it) }
            if (BATTERY_PRIORITY_ID !in this) add(BATTERY_PRIORITY_ID)
            config.loads.map { it.entityId }.forEach { if (it !in this) add(it) }
        }
        val batRank = orderedIds.indexOf(BATTERY_PRIORITY_ID)
        val loadsById = config.loads.associateBy { it.entityId }
        val activeOrderedLoads = orderedIds.mapNotNull { loadsById[it] }.filter { it.enabled }

        // Detect manual wall-switch overrides & update learned watt draw
        for (load in activeOrderedLoads) {
            val online = input.loadOnlineByEntity[load.entityId] != false
            var rt = nextLoadStates[load.entityId] ?: ArbiterLoadRuntime()
            val actualOn = input.loadOnByEntity[load.entityId]
            val liveW = input.loadWattsByEntity[load.entityId]
            if (!online) {
                nextLoadStates[load.entityId] = rt.copy(status = ArbiterLoadStatus.OFFLINE.name)
                statuses[load.entityId] = ArbiterLoadStatus.OFFLINE
                continue
            }
            if (rt.manualUntilMs > nowMs) {
                nextLoadStates[load.entityId] = rt.copy(status = ArbiterLoadStatus.MANUAL_OVERRIDE.name)
                statuses[load.entityId] = ArbiterLoadStatus.MANUAL_OVERRIDE
                continue
            }
            if (rt.granted && liveW != null && liveW.isFinite() && liveW > 20.0) {
                val runs = rt.learnedRuns + 1
                val ema = rt.learnedWatts?.let { it * 0.75 + liveW * 0.25 } ?: liveW
                rt = rt.copy(learnedWatts = ema, learnedRuns = min(runs, 200), idleSinceMs = null)
            } else if (rt.granted && liveW != null && liveW <= 15.0) {
                rt = rt.copy(idleSinceMs = rt.idleSinceMs ?: nowMs)
            }
            if (actualOn != null && rt.granted != actualOn && (rt.lastExpectedOn == rt.granted)) {
                val since = rt.mismatchSinceMs ?: nowMs
                if (nowMs - since >= 60_000L) {
                    val until = nowMs + config.manualOverrideSec.coerceAtLeast(300) * 1000L
                    rt = rt.copy(granted = false, manualUntilMs = until, mismatchSinceMs = null, status = ArbiterLoadStatus.MANUAL_OVERRIDE.name)
                    log(load.entityId, "manual_override", "${load.name} changed manually — stepping aside for ${config.manualOverrideSec / 60}m")
                    nextLoadStates[load.entityId] = rt
                    statuses[load.entityId] = ArbiterLoadStatus.MANUAL_OVERRIDE
                    continue
                } else {
                    rt = rt.copy(mismatchSinceMs = since)
                }
            } else {
                rt = rt.copy(mismatchSinceMs = null, lastExpectedOn = rt.granted)
            }
            nextLoadStates[load.entityId] = rt
        }

        // Revoke lowest-priority granted loads first on deficit (below battery first)
        var remainingBalance = smoothedBalance
        var remainingExport = smoothedExport
        for (load in activeOrderedLoads.reversed()) {
            var rt = nextLoadStates[load.entityId] ?: continue
            if (!rt.granted || rt.manualUntilMs > nowMs || input.loadOnlineByEntity[load.entityId] == false) continue
            val isAboveBat = !input.hasBattery || orderedIds.indexOf(load.entityId) < batRank
            val pool = if (isAboveBat) remainingBalance else min(remainingBalance, remainingExport)
            val tolerance = if (input.hasBattery) 0.0 else load.toleratedImportW.coerceAtLeast(0.0)
            val minRunOk = (nowMs - rt.grantedAtMs) >= load.minRunSec.coerceAtLeast(0) * 1000L
            val discharging = input.hasBattery && remainingBalance < 0.0
            val inDeficit = pool < -tolerance || discharging
            if (inDeficit) {
                val relSince = rt.releaseEligibleSinceMs ?: nowMs
                if (minRunOk && (nowMs - relSince) >= config.releaseHoldSec.coerceAtLeast(0) * 1000L) {
                    val effW = rt.learnedWatts ?: load.nominalWatts
                    val reason = if (discharging) "Battery discharging — releasing ${load.name}" else "Solar deficit — releasing ${load.name}"
                    actions += ArbiterAction(load.entityId, turnOn = false, reason = reason)
                    log(load.entityId, "revoke", reason)
                    remainingBalance += effW
                    remainingExport += effW
                    rt = rt.copy(granted = false, revokedAtMs = nowMs, lastExpectedOn = false, idleSinceMs = null, releaseEligibleSinceMs = null, engageEligibleSinceMs = null, status = ArbiterLoadStatus.AT_REST.name)
                } else {
                    rt = rt.copy(releaseEligibleSinceMs = relSince)
                }
            } else {
                rt = rt.copy(releaseEligibleSinceMs = null)
            }
            nextLoadStates[load.entityId] = rt
        }

        // Grant highest-priority waiting loads when surplus covers effective need + engage margin
        for (load in activeOrderedLoads) {
            var rt = nextLoadStates[load.entityId] ?: ArbiterLoadRuntime()
            if (rt.manualUntilMs > nowMs || input.loadOnlineByEntity[load.entityId] == false) continue
            if (rt.granted) {
                val idleFor = rt.idleSinceMs?.let { nowMs - it } ?: 0L
                val st = if (idleFor >= 300_000L) ArbiterLoadStatus.GRANTED_IDLE else ArbiterLoadStatus.GRANTED
                nextLoadStates[load.entityId] = rt.copy(status = st.name)
                statuses[load.entityId] = st
                continue
            }
            val requested = input.requestingEntities.isEmpty() || load.entityId in input.requestingEntities
            val restOk = rt.revokedAtMs == 0L || (nowMs - rt.revokedAtMs) >= load.minRestSec.coerceAtLeast(0) * 1000L
            val isAboveBat = !input.hasBattery || orderedIds.indexOf(load.entityId) < batRank
            val pool = if (isAboveBat) remainingBalance else min(remainingBalance, remainingExport)
            val effNeedW = max(50.0, rt.learnedWatts ?: load.nominalWatts)
            val enough = requested && restOk && pool >= (effNeedW + config.engageMarginW.coerceAtLeast(0.0))
            if (enough) {
                val engSince = rt.engageEligibleSinceMs ?: nowMs
                if ((nowMs - engSince) >= config.engageHoldSec.coerceAtLeast(0) * 1000L) {
                    val reason = "Surplus ${pool.roundToInt()} W covers ${load.name} (${effNeedW.roundToInt()} W)"
                    actions += ArbiterAction(load.entityId, turnOn = true, reason = reason)
                    log(load.entityId, "grant", reason)
                    remainingBalance -= effNeedW
                    remainingExport -= effNeedW
                    rt = rt.copy(granted = true, grantedAtMs = nowMs, lastExpectedOn = true, engageEligibleSinceMs = null, releaseEligibleSinceMs = null, status = ArbiterLoadStatus.GRANTED.name)
                    statuses[load.entityId] = ArbiterLoadStatus.GRANTED
                } else {
                    rt = rt.copy(engageEligibleSinceMs = engSince, status = ArbiterLoadStatus.WAITING.name)
                    statuses[load.entityId] = ArbiterLoadStatus.WAITING
                }
            } else {
                val st = if (!restOk) ArbiterLoadStatus.AT_REST else ArbiterLoadStatus.WAITING
                rt = rt.copy(engageEligibleSinceMs = null, status = st.name)
                statuses[load.entityId] = st
            }
            nextLoadStates[load.entityId] = rt
        }

        // Update 15-minute timeline slot
        val slotSec = ((nowMs / 1000L) / 900L) * 900L
        val slotMap = statuses.mapValues { it.value.name }
        val nextTimeline = prev.timeline.toMutableList()
        if (nextTimeline.lastOrNull()?.slotEpochSec == slotSec) {
            nextTimeline[nextTimeline.lastIndex] = ArbiterTimelineSlot(slotSec, slotMap, smoothedBalance)
        } else {
            nextTimeline += ArbiterTimelineSlot(slotSec, slotMap, smoothedBalance)
        }
        val note = if (smoothedBalance >= 0) "Solar surplus ${smoothedBalance.roundToInt()} W" else "Deficit ${(-smoothedBalance).roundToInt()} W"
        return ArbiterTickResult(
            ArbiterRuntimeState(
                samples = samples,
                loadStates = nextLoadStates,
                journal = nextJournal.takeLast(80),
                timeline = nextTimeline.takeLast(96),
                smoothedBalanceW = smoothedBalance,
                smoothedExportW = smoothedExport,
                meterStale = false,
                statusNote = note,
            ),
            actions,
            statuses,
        )
    }

    // -----------------------------------------------------------------------
    // 1.2 Clear-Sky Solar Panel Health Detector
    // -----------------------------------------------------------------------

    @Serializable
    data class PvHourlySample(
        val epochSec: Long,
        val localHour: Int,
        val productionWh: Double,
        val poaIrradianceWhM2: Double,
        val directBeamFraction: Double,
    )

    @Serializable
    data class PvDailyRatio(
        val dateIso: String,
        val ratio: Double,
        val qualifyingHours: Int,
        val totalProductionWh: Double,
    )

    @Serializable
    data class PvHealthState(
        val baselineRatio: Double? = null,
        val frozenAlertRatio: Double? = null,
        val consecutiveLowDays: Int = 0,
        val consecutiveRecoveredDays: Int = 0,
        val alertActive: Boolean = false,
        val alertSinceDate: String? = null,
        val capacityResetDate: String? = null,
        val qualifyingDaysCount: Int = 0,
        val latestRatioPct: Int? = null,
        val summary: String = "Waiting for 30 clear days",
    )

    fun computeDailyClearSkyRatio(dateIso: String, samples: List<PvHourlySample>): PvDailyRatio? {
        val clear = samples.filter {
            it.localHour in 10..15 &&
                it.directBeamFraction > 0.75 &&
                it.poaIrradianceWhM2 > 50.0 &&
                it.productionWh.isFinite() && it.productionWh >= 0.0
        }
        if (clear.size < 4) return null
        val prod = clear.sumOf { it.productionWh }
        val irr = clear.sumOf { it.poaIrradianceWhM2 }
        if (irr <= 0.0) return null
        return PvDailyRatio(dateIso = dateIso, ratio = prod / irr, qualifyingHours = clear.size, totalProductionWh = prod)
    }

    /** 80th percentile of qualifying ratios over trailing 180 days (avoids rolling-median fault absorption). */
    fun evaluatePvHealth(
        dailyRatios: List<PvDailyRatio>,
        capacityResetDate: String? = null,
        prev: PvHealthState = PvHealthState(),
    ): PvHealthState {
        val resetChanged = !capacityResetDate.isNullOrBlank() && capacityResetDate != prev.capacityResetDate
        val scoped = dailyRatios
            .filter { capacityResetDate.isNullOrBlank() || it.dateIso >= capacityResetDate }
            .sortedBy { it.dateIso }
            .takeLast(180)
        if (scoped.size < 30) {
            val msg = if (resetChanged) "Monitoring reset (${scoped.size}/30 clear days)" else "Collecting baseline (${scoped.size}/30 clear days)"
            return PvHealthState(
                capacityResetDate = capacityResetDate,
                qualifyingDaysCount = scoped.size,
                summary = msg,
            )
        }
        val sortedVals = scoped.map { it.ratio }.sorted()
        val p80Idx = min(sortedVals.lastIndex, max(0, ceil(0.80 * sortedVals.size).toInt() - 1))
        val p80Ref = sortedVals[p80Idx]
        val activeBase = if (prev.alertActive && !resetChanged) (prev.frozenAlertRatio ?: p80Ref) else p80Ref
        val threshold = activeBase * 0.90
        val tail = scoped.takeLast(3)
        val lowStreak = tail.reversed().takeWhile { it.ratio < threshold }.size
        val recStreak = tail.reversed().takeWhile { it.ratio >= threshold }.size
        val latestPct = if (activeBase > 0.0) ((scoped.last().ratio / activeBase) * 100.0).roundToInt() else 100
        return when {
            resetChanged -> PvHealthState(
                baselineRatio = p80Ref,
                capacityResetDate = capacityResetDate,
                qualifyingDaysCount = scoped.size,
                latestRatioPct = latestPct,
                summary = "Monitoring reset · $latestPct% of baseline",
            )
            !prev.alertActive && lowStreak >= 3 -> PvHealthState(
                baselineRatio = p80Ref,
                frozenAlertRatio = p80Ref,
                consecutiveLowDays = lowStreak,
                alertActive = true,
                alertSinceDate = tail.first().dateIso,
                capacityResetDate = capacityResetDate,
                qualifyingDaysCount = scoped.size,
                latestRatioPct = latestPct,
                summary = "Output down ${max(0, 100 - latestPct)}% across 3 clear days — inspect panels/inverter",
            )
            prev.alertActive && recStreak >= 3 -> PvHealthState(
                baselineRatio = p80Ref,
                frozenAlertRatio = null,
                consecutiveRecoveredDays = recStreak,
                alertActive = false,
                capacityResetDate = capacityResetDate,
                qualifyingDaysCount = scoped.size,
                latestRatioPct = latestPct,
                summary = "Recovered · $latestPct% of baseline",
            )
            prev.alertActive -> prev.copy(
                consecutiveLowDays = lowStreak,
                consecutiveRecoveredDays = recStreak,
                qualifyingDaysCount = scoped.size,
                latestRatioPct = latestPct,
                summary = "Degraded ($latestPct% of frozen baseline since ${prev.alertSinceDate ?: "?"})",
            )
            else -> PvHealthState(
                baselineRatio = p80Ref,
                consecutiveLowDays = lowStreak,
                consecutiveRecoveredDays = recStreak,
                alertActive = false,
                capacityResetDate = capacityResetDate,
                qualifyingDaysCount = scoped.size,
                latestRatioPct = latestPct,
                summary = "Healthy · $latestPct% of clear-sky capability",
            )
        }
    }
}
