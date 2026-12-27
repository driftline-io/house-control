package com.houseconsole.app

import com.houseconsole.app.core.AccountSwitchGuard
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ClockDriftFilter
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.SignOutScopeManifest
import com.houseconsole.app.core.ThemeSchedulePolicy
import com.houseconsole.app.core.VoiceDuckController
import com.houseconsole.app.kiosk.ReconnectBackoff
import com.houseconsole.app.kiosk.WakeRedrawWatchdog
import com.houseconsole.app.ui.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashieBoardFeaturesTest {

    @Test
    fun signOutManifestAndAccountSwitchGuard() {
        val wiped = SignOutScopeManifest.prefsToWipe()
        assertTrue(wiped.contains("secrets"))
        assertTrue(wiped.contains("guest_mode"))
        assertTrue(wiped.contains("assistant"))
        assertTrue(wiped.contains("gemma_ai_prefs"))
        assertTrue(wiped.contains("doorbell_unifiedpush"))
        assertFalse(wiped.contains("kiosk_prefs"))

        val fpA = AccountSwitchGuard.fingerprint("https://home.local:8123/", "alice")
        val fpA2 = AccountSwitchGuard.fingerprint("https://home.local:8123", "ALICE")
        assertEquals(fpA, fpA2)
        assertFalse(AccountSwitchGuard.didSwitch(null, "https://home.local:8123", "alice"))
        assertFalse(AccountSwitchGuard.didSwitch(fpA, "https://home.local:8123", "alice"))
        assertTrue(AccountSwitchGuard.didSwitch(fpA, "https://home.local:8123", "bob"))
    }

    @Test
    fun tabletReliabilityBackoffAndWatchdog() {
        val bo = ReconnectBackoff(longArrayOf(1_000L, 2_000L, 5_000L))
        assertEquals(1_000L, bo.recordFailure(100L))
        assertFalse(bo.shouldAttempt(500L))
        assertTrue(bo.shouldAttempt(1_100L))
        assertEquals(2_000L, bo.recordFailure(1_100L))
        bo.recordSuccess()
        assertTrue(bo.shouldAttempt(0L))

        val wd = WakeRedrawWatchdog()
        wd.markDataReloaded(ambientActive = false)
        assertFalse(wd.consumeNeedsRedrawOnWake())
        wd.markDataReloaded(ambientActive = true)
        assertTrue(wd.consumeNeedsRedrawOnWake())
        assertFalse(wd.consumeNeedsRedrawOnWake())
    }

    @Test
    fun themeScheduleMotionLevelAndBatteryFilter() {
        val cfg = AppConfig(dimScheduleEnabled = true, dimStartHour = 22, dimEndHour = 6, themeScheduleEnabled = true, darkStartHour = 20, lightStartHour = 7)
        assertTrue(ThemeSchedulePolicy.isDimHour(23, cfg))
        assertTrue(ThemeSchedulePolicy.isDimHour(3, cfg))
        assertFalse(ThemeSchedulePolicy.isDimHour(12, cfg))
        assertEquals(true, ThemeSchedulePolicy.scheduledDark(21, cfg))
        assertEquals(false, ThemeSchedulePolicy.scheduledDark(10, cfg))

        assertEquals(MotionLevel.STILL, MotionLevel.resolve("still", osReduced = false))
        assertEquals(MotionLevel.REDUCED, MotionLevel.resolve("full", osReduced = true))
        assertEquals(MotionLevel.FULL, MotionLevel.resolve("full", osReduced = false))

        val scanned = LowBatteryWatchPolicy.scan(
            mapOf(
                "sensor.home_battery_power" to ("Home Battery Power" to "2"),
                "sensor.battery_discharge_today" to ("Battery Discharge Today" to "7"),
                "sensor.battery_capacity" to ("Battery Capacity" to "24"),
                "sensor.front_door_lock_battery" to ("Front Door Lock Battery" to "14"),
            ),
        )
        assertEquals(1, scanned.size)
        assertEquals("sensor.front_door_lock_battery", scanned.first().entityId)
    }

    @Test
    fun clockDriftAndDuck() {
        val drift = ClockDriftFilter(windowSize = 5, maxRttMs = 100L)
        drift.recordExchange(100, 160, 162, 120) // offset ~ +51ms, rtt=18
        drift.recordExchange(200, 260, 262, 220) // offset ~ +51ms, rtt=18
        drift.recordExchange(300, 999, 1000, 900) // outlier rtt=599 ignored
        assertEquals(51L, drift.currentOffsetMs())

        val duck = VoiceDuckController(duckFactor = 0.25f)
        val v1 = duck.acquireDuck(0.8f)
        val v2 = duck.acquireDuck(v1)
        assertEquals(0.2f, v1, 0.001f)
        assertTrue(duck.isDucked())
        assertEquals(v2, duck.releaseDuck(v2), 0.001f)
        assertEquals(0.8f, duck.releaseDuck(v2), 0.001f)
        assertFalse(duck.isDucked())
    }
}
