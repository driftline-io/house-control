package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLightAndEnergyTest {

    @Test
    fun sunOffsetAndNotBeforeNotAfterClampsResolveProperly() {
        val sunsetSpec = ScheduleTimeSpec(
            kind = ScheduleTimeKind.SUNSET,
            sunOffsetMin = -250, // clamped to -180m
            notBeforeMinutes = 16 * 60 + 30,
            notAfterMinutes = 20 * 60,
        )
        // Sunset 18:00 (1080) - 180 = 900 (15:00) -> clamped up to 16:30 (990)
        assertEquals(990, CoreLightScheduler.resolveMinuteOfDay(sunsetSpec, sunriseMin = 390, sunsetMin = 1080))

        val lateSunset = ScheduleTimeSpec(
            kind = ScheduleTimeKind.SUNSET,
            sunOffsetMin = 90,
            notAfterMinutes = 21 * 60,
        )
        // Sunset 20:30 (1230) + 90 = 1320 (22:00) -> clamped down to 21:00 (1260)
        assertEquals(1260, CoreLightScheduler.resolveMinuteOfDay(lateSunset, sunriseMin = 330, sunsetMin = 1230))
    }

    @Test
    fun overnightPairedWindowAndSmartSkipOffOnly() {
        val rule = LightScheduleRule(
            id = "porch",
            name = "Porch Night",
            start = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 22, 0),
            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 6, 0),
        )
        val win = CoreLightScheduler.resolveDailyWindow(rule)
        assertTrue(win.spansOvernight)
        // At 02:30 (150m), mid-cycle of 22:00 -> 06:00: smart skip selects off_only
        assertEquals(
            LightScheduleRule.SKIP_OFF_ONLY,
            CoreLightScheduler.recommendedSkipMode(150, win, isScheduledDayTodayOrYesterday = true),
        )
        // At 15:00 (900m), outside cycle: smart skip selects cycle
        assertEquals(
            LightScheduleRule.SKIP_CYCLE,
            CoreLightScheduler.recommendedSkipMode(900, win, isScheduledDayTodayOrYesterday = true),
        )
        // Applying off_only skips the "off" trigger cleanly and resets skipMode
        val offSkipped = rule.copy(skipMode = LightScheduleRule.SKIP_OFF_ONLY)
        val (runOff, cleared) = CoreLightScheduler.applySkipOnTrigger(offSkipped, "off")
        assertFalse(runOff)
        assertEquals(LightScheduleRule.SKIP_NONE, cleared.skipMode)
        assertTrue(CoreLightScheduler.shouldSkipDstRepeatedHour(isRepeatedFold = true, firedKeyAlreadySeen = true))
        assertFalse(CoreLightScheduler.shouldSkipDstRepeatedHour(isRepeatedFold = false, firedKeyAlreadySeen = true))
    }

    @Test
    fun dynamicFloorMinusExclusionFilteringAndWeeklyRingConflicts() {
        val candidates = listOf(
            LightCapabilityCandidate("light.living_main", areaId = "living", minColorTempKelvin = 2200, maxColorTempKelvin = 4500, supportedFeatures = 32),
            LightCapabilityCandidate("light.living_group", areaId = "living", isGroupWrapper = true),
            LightCapabilityCandidate("light.kitchen_switch", areaId = "kitchen", isSwitchAsLight = true),
            LightCapabilityCandidate("light.kitchen_pendant", areaId = "kitchen", minColorTempKelvin = 2700, maxColorTempKelvin = 5000),
        )
        val floorByArea = mapOf("living" to "ground", "kitchen" to "ground")
        val r1 = LightScheduleRule(
            id = "r1",
            name = "Ground Evening",
            days = listOf(6), // Sunday wrap into Monday
            start = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 22, 0),
            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 2, 0),
            floorIds = listOf("ground"),
            excludeEntityIds = listOf("light.kitchen_pendant"),
        )
        val targets = CoreLightScheduler.resolveTargetEntities(r1, candidates, floorByArea)
        assertEquals(listOf("light.living_main"), targets.map { it.entityId })
        assertEquals(2200, CoreLightScheduler.clampColorTempForBulb(1800, targets.first()))
        assertEquals(4500, CoreLightScheduler.clampColorTempForBulb(6500, targets.first()))
        assertTrue(CoreLightScheduler.supportsTransition(targets.first().supportedFeatures))
        assertFalse(CoreLightScheduler.supportsTransition(0))

        val r2 = LightScheduleRule(
            id = "r2",
            name = "Monday Nightlight",
            days = listOf(0), // Monday
            start = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 1, 0),
            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, 3, 0),
            areaIds = listOf("living"),
        )
        val conflicts = CoreLightScheduler.detectConflicts(listOf(r1, r2), candidates, floorByArea)
        assertEquals(1, conflicts.size)
        assertEquals(60, conflicts.first().overlapMinutes)
        assertEquals(1, conflicts.first().sharedEntityCount)
    }

    @Test
    fun gammaFadeOverrideAndRescueBounceGuards() {
        val midIn = CoreLightScheduler.perceptualBrightnessPct(0, 100, 0.5)
        // Gamma 1.8 fade-in is concave upward (0.5^1.8 ~ 0.29 < 50)
        assertTrue(midIn in 25..35)
        val steps = CoreLightScheduler.buildFadeSteps(80, 0, 60)
        assertTrue(steps.last().omitTransitionOnFinalOff)
        assertEquals(0, steps.last().targetBrightnessPct)

        assertTrue(CoreLightScheduler.detectManualOverride(50, observedIsOn = false, observedPct = 0))
        assertTrue(CoreLightScheduler.detectManualOverride(50, observedIsOn = true, observedPct = 70))
        assertTrue(CoreLightScheduler.detectManualOverride(50, observedIsOn = true, observedPct = 50, expectedKelvin = 3000, observedKelvin = 3400))
        assertFalse(CoreLightScheduler.detectManualOverride(50, observedIsOn = true, observedPct = 55, expectedKelvin = 3000, observedKelvin = 3050))

        val snap = LightRescueSnapshot("light.bed", brightnessPct = 65, colorMode = "color_temp", colorTempKelvin = 2700, offAtMs = 10_000L)
        // < 5s bounce ignored
        assertFalse(CoreLightScheduler.shouldApplyRescue(snap, turnedOnAtMs = 13_500L))
        // >= 5s real off -> on rescued
        assertTrue(CoreLightScheduler.shouldApplyRescue(snap, turnedOnAtMs = 16_000L))
        assertTrue(CoreLightScheduler.shouldCancelRescueForServiceCall(setOf("brightness_pct", "transition")))
        assertFalse(CoreLightScheduler.shouldCancelRescueForServiceCall(setOf("transition")))
    }

    @Test
    fun vacationDeterministicJitterClampsAntiInversion() {
        val a = CoreLightScheduler.applyPairedVacationJitter(18 * 60, 22 * 60, maxJitterMin = 45, seedKey = "living", dateIso = "2026-12-28")
        val b = CoreLightScheduler.applyPairedVacationJitter(18 * 60, 22 * 60, maxJitterMin = 45, seedKey = "living", dateIso = "2026-12-28")
        assertEquals(a, b)
        assertTrue(a.second >= a.first + 10)
    }

    @Test
    fun energyWatchPhaseHeadroomStalenessSpotDebounceAndMeterLedger() {
        val fresh = CoreEnergyInsights.evaluateFuseHeadroom(
            phases = listOf(
                PhaseLoadReading("L1", amp = 14.0, watt = 3200.0),
                PhaseLoadReading("L2", amp = 23.0, watt = 5290.0),
                PhaseLoadReading("L3", amp = 4.0, watt = -920.0),
            ),
            fuseAmps = 25.0,
            limitAmps = 25.0,
            protectionActive = true,
            measuredAtMs = 500_000L,
            nowMs = 600_000L,
        )
        assertFalse(fresh.stale)
        assertTrue(fresh.guarded)
        assertEquals(PhaseLoadLevel.ROOM, fresh.phases[0].level)
        assertEquals(PhaseLoadLevel.FULL, fresh.phases[1].level)
        assertTrue(fresh.phases[2].feedingToGrid)

        val stale = CoreEnergyInsights.evaluateFuseHeadroom(
            phases = fresh.phases,
            fuseAmps = 25.0,
            limitAmps = 25.0,
            protectionActive = true,
            measuredAtMs = 100_000L,
            nowMs = 500_000L,
        )
        assertTrue(stale.stale)
        assertFalse(stale.guarded)

        val slots = listOf(
            SpotPriceSlot(0L, 900, buyPerKwh = -0.05),
            SpotPriceSlot(900L, 900, buyPerKwh = 0.08, batteryMode = BatteryPlanMode.CHARGE),
            SpotPriceSlot(1800L, 900, buyPerKwh = 0.35, batteryMode = BatteryPlanMode.HOLD),
        )
        val goodReconnect = CoreEnergyInsights.evaluateGoodMoment(
            slots = slots,
            nowSec = 100L,
            cheapThresholdPerKwh = 0.10,
            previousWasGood = false,
            previousWasAvailable = false, // recovering from unavailable must NOT double trigger
            sensorAvailableNow = true,
        )
        assertTrue(goodReconnect.isGoodNow)
        assertFalse(goodReconnect.triggerRisingEdge)

        // Gap-safe meter ledger marks counter drop / silence as approximate
        var meter = CoreEnergyInsights.recordMeterReading(null, "sensor.grid_in", 0L, 100.0)
        meter = CoreEnergyInsights.recordMeterReading(meter, "sensor.grid_in", 900L, 101.0)
        // Simulate meter replacement reset (101 -> 5.0)
        meter = CoreEnergyInsights.recordMeterReading(meter, "sensor.grid_in", 1800L, 5.0)
        val cost = CoreEnergyInsights.summarizeDayCost(
            usageMeters = listOf(meter),
            feedInMeters = emptyList(),
            gasMeter = null,
            buyPricesByQuarter = mapOf(0L to 0.25, 900L to 0.25),
            sellPricesByQuarter = emptyMap(),
            gasPricePerUnit = null,
            dayStartSec = 0L,
            dayEndSec = 86_400L,
            fixedDailyCost = 1.0,
            nowSec = 1800L,
        )
        assertTrue(cost.approximate)
        assertEquals(1.25, cost.totalCost, 0.01)

        val batSummary = CoreEnergyInsights.summarizeBatteryArbitrage(slots, nowSec = 950L, carriedOverValue = 0.85, todayGainValue = 1.40)
        assertEquals(BatteryPlanMode.CHARGE, batSummary.currentMode)
        assertEquals(BatteryPlanMode.HOLD, batSummary.nextMode)
        assertTrue(batSummary.provisional)
    }
}
