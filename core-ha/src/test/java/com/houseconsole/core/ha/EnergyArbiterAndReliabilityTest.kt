package com.houseconsole.core.ha

import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterConfig
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterLoadConfig
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterLoadStatus
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterTickInput
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvDailyRatio
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvHourlySample
import com.houseconsole.core.ha.CoreEnergyProtection.LoadSheddingConfig
import com.houseconsole.core.ha.CoreEnergyProtection.OpenWindowRule
import com.houseconsole.core.ha.CoreReliabilityAndRules.AutomationRuleSpec
import com.houseconsole.core.ha.CoreReliabilityAndRules.CoverMotionEstimator
import com.houseconsole.core.ha.CoreReliabilityAndRules.ExpectedStatesTracker
import com.houseconsole.core.ha.CoreReliabilityAndRules.IrAmpStepQueue
import com.houseconsole.core.ha.CoreReliabilityAndRules.OrderOutcomeStatus
import com.houseconsole.core.ha.CoreReliabilityAndRules.OrderOutcomeTracker
import com.houseconsole.core.ha.CoreReliabilityAndRules.PushCrypto
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleActionSpec
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleConditionKind
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleConditionSpec
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleTriggerSpec
import com.houseconsole.core.ha.CoreReliabilityAndRules.TimedCommandEngine
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsPinVerdict
import com.houseconsole.core.ha.CoreReliabilityAndRules.WeatherConfidenceLevel
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyArbiterAndReliabilityTest {

    @Test
    fun `battery plausibility holds refusal for 2 minutes confirmation`() {
        val s0 = CoreEnergyArbiterAndPvHealth.evaluateBatteryPlausibility(
            batteryW = 5000.0, gridW = 0.0, solarW = 0.0, maxLoadW = 500.0,
            unchangedMs = null, nowMs = 1_000L, oldestReportMs = 1_000L, changedAtMs = 1_000L,
        )
        assertFalse(s0.refused)
        assertNotNull(s0.againstSinceMs)
        val s1 = CoreEnergyArbiterAndPvHealth.evaluateBatteryPlausibility(
            batteryW = 5000.0, gridW = 0.0, solarW = 0.0, maxLoadW = 500.0,
            unchangedMs = null, nowMs = 125_000L, oldestReportMs = 125_000L, changedAtMs = 125_000L, prev = s0,
        )
        assertTrue(s1.refused)
        assertNull(CoreEnergyArbiterAndPvHealth.computeArbiterBalanceW(-2000.0, 5000.0, hasBattery = true, batteryRefused = true))
        assertEquals(2000.0, CoreEnergyArbiterAndPvHealth.computeArbiterBalanceW(-2000.0, null, hasBattery = false, batteryRefused = false)!!, 0.1)
    }

    @Test
    fun `surplus arbiter grants above battery load and revokes on stale meter`() {
        val cfg = ArbiterConfig(
            enabled = true,
            priorityOrder = listOf("switch.pool", CoreEnergyArbiterAndPvHealth.BATTERY_PRIORITY_ID, "switch.ev"),
            loads = listOf(
                ArbiterLoadConfig("switch.pool", "Pool", 1000.0),
                ArbiterLoadConfig("switch.ev", "EV", 2000.0),
            ),
            engageMarginW = 100.0,
            engageHoldSec = 0,
            releaseHoldSec = 0,
        )
        val r1 = CoreEnergyArbiterAndPvHealth.evaluateSurplusArbiterTick(
            cfg,
            ArbiterTickInput(
                nowMs = 10_000L, gridImportW = -1500.0, gridMeasuredAtMs = 10_000L,
                batteryChargeW = 1000.0, hasBattery = true, batteryMeasuredAtMs = 10_000L,
                loadOnByEntity = mapOf("switch.pool" to false, "switch.ev" to false),
                loadOnlineByEntity = mapOf("switch.pool" to true, "switch.ev" to true),
            ),
        )
        assertEquals(1, r1.actions.size)
        assertEquals("switch.pool", r1.actions.first().entityId)
        assertTrue(r1.actions.first().turnOn)
        assertEquals(ArbiterLoadStatus.GRANTED, r1.statusByEntity["switch.pool"])

        val rStale = CoreEnergyArbiterAndPvHealth.evaluateSurplusArbiterTick(
            cfg,
            ArbiterTickInput(
                nowMs = 400_000L, gridImportW = null, gridMeasuredAtMs = 10_000L,
                batteryChargeW = 1000.0, hasBattery = true, batteryMeasuredAtMs = 400_000L,
                loadOnByEntity = mapOf("switch.pool" to true),
                loadOnlineByEntity = mapOf("switch.pool" to true),
            ),
            prev = r1.state,
        )
        assertTrue(rStale.state.meterStale)
        assertTrue(rStale.actions.any { it.entityId == "switch.pool" && !it.turnOn })
    }

    @Test
    fun `pv health uses p80 baseline, freezes alert ref, and resets on capacity change`() {
        val ratio = CoreEnergyArbiterAndPvHealth.computeDailyClearSkyRatio(
            "2026-10-01",
            (10..14).map { PvHourlySample(it * 3600L, it, 800.0, 800.0, 0.9) },
        )
        assertNotNull(ratio)
        assertEquals(1.0, ratio!!.ratio, 0.001)

        val baseline = (1..30).map { d -> PvDailyRatio("2026-09-%02d".format(d), 1.0, 5, 4000.0) }
        val healthy = CoreEnergyArbiterAndPvHealth.evaluatePvHealth(baseline)
        assertFalse(healthy.alertActive)

        val degraded = baseline + listOf(
            PvDailyRatio("2026-10-01", 0.75, 5, 3000.0),
            PvDailyRatio("2026-10-02", 0.74, 5, 2960.0),
            PvDailyRatio("2026-10-03", 0.73, 5, 2920.0),
        )
        val alert = CoreEnergyArbiterAndPvHealth.evaluatePvHealth(degraded, prev = healthy)
        assertTrue(alert.alertActive)
        assertEquals(1.0, alert.frozenAlertRatio!!, 0.001)

        val reset = CoreEnergyArbiterAndPvHealth.evaluatePvHealth(degraded, capacityResetDate = "2026-10-03", prev = alert)
        assertFalse(reset.alertActive)
        assertEquals(1, reset.qualifyingDaysCount)
    }

    @Test
    fun `freshness budget, metered plug guard, load shedding, and open window holds`() {
        assertEquals(120_000L, CoreEnergyProtection.resolveFreshnessBudgetMs(observedCadenceMs = 10_000L))
        assertEquals(1_800_000L, CoreEnergyProtection.resolveFreshnessBudgetMs(observedCadenceMs = 1_000_000L))
        assertTrue(CoreEnergyProtection.isReadingStale(1_000L, 200_000L, 120_000L))
        assertFalse(CoreEnergyProtection.isReadingStale(150_000L, 200_000L, 120_000L))
        assertTrue(CoreEnergyProtection.isMeteredPowerPlug("switch", "outlet", hasPowerReading = false, name = "Washer Plug"))
        assertFalse(CoreEnergyProtection.isMeteredPowerPlug("light", "outlet", hasPowerReading = true, name = "Lamp"))

        val shedCfg = LoadSheddingConfig(enabled = true, subscribedPowerW = 10_000.0, shedThresholdPct = 90, restoreThresholdPct = 75, priorityEntityIds = listOf("switch.heater"))
        val (h1, out1) = CoreEnergyProtection.evaluateLoadShedding(
            shedCfg, 9_500.0, 10_000L, emptyMap(), mapOf("switch.heater" to "on"), emptyMap(), mapOf("switch.heater" to true),
        )
        assertTrue("switch.heater" in h1)
        assertFalse(out1.first.first().restore)

        val (h2, out2) = CoreEnergyProtection.evaluateLoadShedding(
            shedCfg, 7_000.0, 20_000L, h1, mapOf("switch.heater" to "off"), emptyMap(), mapOf("switch.heater" to false),
        )
        assertTrue(h2.isEmpty())
        assertTrue(out2.first.first().restore)

        val winRules = listOf(OpenWindowRule("living", "Living Room", listOf("binary_sensor.win"), listOf("climate.living"), delaySec = 60))
        val (wh1, wOut1) = CoreEnergyProtection.evaluateOpenWindowHolds(
            winRules, mapOf("binary_sensor.win" to 0L), 65_000L, emptyMap(), mapOf("climate.living" to "cool"), mapOf("climate.living" to 22.0),
        )
        assertTrue("climate.living" in wh1)
        assertEquals("window", wh1["climate.living"]!!.reason)
        assertEquals("off", wOut1.first.first().targetMode)
        val (wh2, wOut2) = CoreEnergyProtection.evaluateOpenWindowHolds(
            winRules, emptyMap(), 90_000L, wh1, mapOf("climate.living" to "off"), mapOf("climate.living" to 22.0),
        )
        assertTrue(wh2.isEmpty())
        assertTrue(wOut2.first.first().restore)
    }

    @Test
    fun `order outcomes disable pulse auto retry and timed commands survive restart`() {
        val tracker = OrderOutcomeTracker()
        val pulse = tracker.startTracking("p1", "cover.garage", "cover", "toggle", currentState = "closed", isPulse = true, nowMs = 1_000L)
        assertFalse(pulse.allowAutoRetry)
        assertEquals(15_000L, pulse.windowMs)
        val expired = tracker.sweepTimeouts(nowMs = 16_000L)
        assertEquals(OrderOutcomeStatus.NO_CONFIRMATION, expired.first().status)

        val armed = TimedCommandEngine.armOrExtend(emptyMap(), "switch.pump", "switch", "turn_on", "turn_off", durationSec = 300, nowMs = 1_000L)
        assertTrue(armed.shouldDispatchAction)
        val extended = TimedCommandEngine.armOrExtend(armed.entries, "switch.pump", "switch", "turn_on", "turn_off", durationSec = 600, nowMs = 2_000L)
        assertFalse(extended.shouldDispatchAction)
        val due = TimedCommandEngine.collectDueReverts(extended.entries, nowMs = 700_000L)
        assertEquals(1, due.dueReverts.size)
        assertTrue(due.entries.isEmpty())
    }

    @Test
    fun `weather ensemble, ir ramp, expected states, cover estimator, conflicts, tls pin, and push crypto`() {
        val low = CoreReliabilityAndRules.computeEnsembleConfidence("2026-10-01", listOf(18.0, 26.0), listOf(17.0, 20.0, 27.0), listOf(0.0, 2.0, 4.0))
        assertEquals(WeatherConfidenceLevel.LOW, low.confidence)
        assertTrue(CoreReliabilityAndRules.shouldSoftenAutomation(low))
        assertEquals(67, low.rainProbPct)

        val q = IrAmpStepQueue(maxPending = 3)
        repeat(5) { q.enqueue(1) }
        assertEquals(3, q.pendingCount())
        assertEquals(1 to 1, q.takeNextBatch(supportsStepsCount = false))
        q.letGo()
        assertEquals(0, q.pendingCount())
        assertEquals(450L, IrAmpStepQueue.rampDelayMs(0))
        assertEquals(260L, IrAmpStepQueue.rampDelayMs(1))

        var clock = 1_000L
        val exp = ExpectedStatesTracker(holdMs = 20_000L) { clock }
        exp.expect("light.hall", mapOf("brightness" to JsonPrimitive(200)))
        assertEquals("200", (exp.view("light.hall", mapOf("brightness" to JsonPrimitive(50)))["brightness"] as JsonPrimitive).content)
        // Within ±2% tolerance clears early
        assertEquals("198", (exp.view("light.hall", mapOf("brightness" to JsonPrimitive(198)))["brightness"] as JsonPrimitive).content)

        val est = CoverMotionEstimator(msPerPercent = 250L, graceMs = 20_000L) { clock }
        est.start("cover.living", 0, 100)
        clock = 13_500L
        val mid = est.view("cover.living", 0, "opening")
        assertTrue(mid.isEstimated && mid.positionPct in 45..55)

        val rA = AutomationRuleSpec(
            "a", "Day On", true,
            listOf(RuleTriggerSpec("time", "08:00", setOf(1))),
            listOf(RuleConditionSpec(RuleConditionKind.DAYLIGHT, value = "day")),
            true,
            listOf(RuleActionSpec("light.a", "turn_on")),
        )
        val rB = rA.copy(id = "b", name = "Night Off", conditions = listOf(RuleConditionSpec(RuleConditionKind.DAYLIGHT, value = "night")), actions = listOf(RuleActionSpec("light.a", "turn_off")))
        val rC = rA.copy(id = "c", name = "Day Off", actions = listOf(RuleActionSpec("light.a", "turn_off")))
        assertTrue(CoreReliabilityAndRules.detectRuleConflicts(listOf(rA, rB)).isEmpty())
        assertEquals(1, CoreReliabilityAndRules.detectRuleConflicts(listOf(rA, rC)).size)

        val pins = mapOf("ha.local:8123" to TlsCertPin("ha.local:8123", "abcdef01"))
        assertEquals(TlsPinVerdict.MATCHED, CoreReliabilityAndRules.verifyTlsPin("ha.local:8123", "ABCDEF01", pins))
        assertEquals(TlsPinVerdict.MISMATCH, CoreReliabilityAndRules.verifyTlsPin("ha.local:8123", "00000000", pins))
        assertEquals(TlsPinVerdict.UNPINNED, CoreReliabilityAndRules.verifyTlsPin("other.local:8123", "abcdef01", pins))

        val key = PushCrypto.generateKeyBase64()
        val otherKey = PushCrypto.generateKeyBase64()
        val secretJson = """{"type":"doorbell_ring","secret":"synthetic-secret-123456"}"""
        val env = PushCrypto.encryptPayload(secretJson, ref = "ref-1", keyBase64 = key)
        assertEquals("ref-1" to secretJson, PushCrypto.decryptPayload(env, key))
        assertNull(PushCrypto.decryptPayload(env, otherKey))
        assertNull(PushCrypto.decryptPayload(env.replace("ref-1", "ref-2"), key))
    }

    @Test
    fun `hardening covers low shed threshold, expected array equality and clear, stale timer clear and nan liveW`() {
        val lowShed = LoadSheddingConfig(enabled = true, subscribedPowerW = 10_000.0, shedThresholdPct = 20, restoreThresholdPct = 90, priorityEntityIds = listOf("switch.heater"))
        val (sh1, sOut1) = CoreEnergyProtection.evaluateLoadShedding(
            lowShed, 5_100.0, 10_000L, emptyMap(), mapOf("switch.heater" to "on"), emptyMap(), mapOf("switch.heater" to true),
        )
        assertTrue("switch.heater" in sh1)
        assertFalse(sOut1.first.first().restore)
        val (sh2, _) = CoreEnergyProtection.evaluateLoadShedding(
            lowShed, 4_700.0, 20_000L, sh1, mapOf("switch.heater" to "off"), emptyMap(), mapOf("switch.heater" to false),
        )
        assertTrue("restore capped below 50% (45%)" , "switch.heater" in sh2)

        val clock = 1_000L
        val exp = ExpectedStatesTracker(holdMs = 20_000L) { clock }
        val rgb = kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(255), JsonPrimitive(10), JsonPrimitive(20)))
        exp.expect("light.strip", mapOf("rgb_color" to rgb))
        assertEquals(rgb, exp.view("light.strip", mapOf("rgb_color" to rgb))["rgb_color"])
        exp.expect("light.hall", mapOf("brightness" to JsonPrimitive(200)))
        exp.clear()
        assertEquals("50", (exp.view("light.hall", mapOf("brightness" to JsonPrimitive(50)))["brightness"] as JsonPrimitive).content)

        val arbCfg = ArbiterConfig(
            enabled = true,
            priorityOrder = listOf("switch.pool"),
            loads = listOf(ArbiterLoadConfig("switch.pool", "Pool", 1000.0)),
            engageMarginW = 100.0,
            engageHoldSec = 60,
            releaseHoldSec = 60,
        )
        val pending = CoreEnergyArbiterAndPvHealth.evaluateSurplusArbiterTick(
            arbCfg,
            ArbiterTickInput(
                nowMs = 10_000L, gridImportW = -1500.0, gridMeasuredAtMs = 10_000L,
                batteryChargeW = null, hasBattery = false, batteryMeasuredAtMs = 0L,
                loadOnByEntity = mapOf("switch.pool" to false),
                loadOnlineByEntity = mapOf("switch.pool" to true),
            ),
        )
        assertNotNull(pending.state.loadStates["switch.pool"]?.engageEligibleSinceMs)
        val staleNan = CoreEnergyArbiterAndPvHealth.evaluateSurplusArbiterTick(
            arbCfg,
            ArbiterTickInput(
                nowMs = 400_000L, gridImportW = Double.NaN, gridMeasuredAtMs = 400_000L,
                batteryChargeW = null, hasBattery = false, batteryMeasuredAtMs = 0L,
                loadOnByEntity = mapOf("switch.pool" to false),
                loadOnlineByEntity = mapOf("switch.pool" to true),
            ),
            prev = pending.state,
        )
        assertTrue(staleNan.state.meterStale)
        assertNull(staleNan.state.loadStates["switch.pool"]?.engageEligibleSinceMs)
    }
}
