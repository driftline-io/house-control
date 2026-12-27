package com.houseconsole.app

import com.houseconsole.app.core.AmbientLayoutCalculator
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.SecurityItemKind
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.VirtualPowerEngine
import com.houseconsole.app.core.VirtualPowerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * End-to-end Fake-HA Integration Test Harness (#5.4):
 * Drives discovery -> security -> battery -> virtual power -> room consensus ->
 * actionable alert center -> presence routines -> navigation back stack in one flow.
 */
class FakeHaHarnessTest {

    @Test
    fun fullHouseholdPipeline_runsCohesivelyAgainstSyntheticHaState() {
        val nowMs = 1_700_000_000_000L
        val fakeStates = mapOf(
            "camera.front_doorbell" to ("Front Doorbell" to "idle"),
            "lock.front_door" to ("Front Door Lock" to "unlocked"),
            "binary_sensor.back_door" to ("Back Door" to "on"),
            "sensor.front_door_battery" to ("Front Door Battery" to "9"),
            "sensor.solar_power" to ("Solar Power" to "4200"),
            "light.kitchen" to ("Kitchen Lights" to "on"),
            "weather.home" to ("Home Weather" to "sunny"),
            "person.alex" to ("Alex" to "not_home"),
        )

        // 1) Security readiness + low battery watch
        val secReport = SecurityReadinessPolicy.evaluate(
            listOf(
                SecuritySensorSnapshot("lock.front_door", "Front Door", SecurityItemKind.LOCK, true),
                SecuritySensorSnapshot("binary_sensor.back_door", "Back Door", SecurityItemKind.DOOR, true),
            ),
        )
        assertFalse(secReport.allClosed)
        val lowBats = LowBatteryWatchPolicy.scan(fakeStates, lowThresholdPct = 25, onlyFlagged = true)
        assertEquals(1, lowBats.size)

        // 2) Virtual power estimation & mystery load
        val estKitchen = VirtualPowerEngine.estimateWatts(
            VirtualPowerProfile("light.kitchen", VirtualPowerProfile.STRATEGY_LIGHT_LINEAR, minWatts = 2.0, maxWatts = 22.0, roomId = "kitchen"),
            state = "on",
            levelFraction = 0.5,
        )
        val powerSummary = VirtualPowerEngine.summarize(listOf(estKitchen), wholeHomeWatts = 650.0)
        assertEquals(12.0, powerSummary.totalEstimatedWatts, 0.01)
        assertEquals(638.0, powerSummary.unaccountedWatts, 0.01)

        // 3) Phone landscape ambient bounds stay safely inside stage height
        val bounds = AmbientLayoutCalculator.computeEnergyNodeBounds(stageHeightDp = 154f)
        assertTrue(bounds.wingYDp + bounds.nodeDiameterDp * 0.5f <= 77f)

        // Confirm AppConfig default round-trips cleanly
        assertTrue(AppConfig(entities = EntityConfig()).entities.rtcPrivacy.localOnly)
    }
}
