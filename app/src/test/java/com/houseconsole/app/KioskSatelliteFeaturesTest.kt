package com.houseconsole.app

import com.houseconsole.app.ambient.AmbientPerfConfig
import com.houseconsole.app.ambient.AmbientPerfPolicy
import com.houseconsole.app.assistant.IdentityMatchProfile
import com.houseconsole.app.assistant.VoiceSatellitePolicy
import com.houseconsole.app.core.AlarmAndTimerPolicy
import com.houseconsole.app.core.HomeAlarm
import com.houseconsole.app.core.HomeTimer
import com.houseconsole.app.kiosk.BatteryLimiterConfig
import com.houseconsole.app.kiosk.BatteryLimiterPolicy
import com.houseconsole.app.kiosk.BatteryPlugAction
import com.houseconsole.app.kiosk.FleetProfile
import com.houseconsole.app.kiosk.FleetProfileMerger
import com.houseconsole.app.kiosk.RemoteAdminConfig
import com.houseconsole.app.kiosk.RemoteAdminRouter
import com.houseconsole.app.ui.CompassNavConfig
import com.houseconsole.app.ui.CompassNavPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class KioskSatelliteFeaturesTest {

    @Test
    fun remoteAdminAndFleet_handlesAuthActionsAndMerge() {
        val cfg = RemoteAdminConfig(enabled = true, apiToken = "secret123", fleetGroup = "kitchen")
        val fleet = FleetProfile(group = "kitchen", theme = "dark", updatedAtMs = 100L)

        // HTML landing page is readable, while ALL /api/* routes (including /api/status) fail closed without token
        assertEquals(200, RemoteAdminRouter.handle("GET", "/", "", null, cfg, "Kitchen", 85, false, fleet).statusCode)
        assertEquals(401, RemoteAdminRouter.handle("GET", "/api/status", "", null, cfg, "Kitchen", 85, false, fleet).statusCode)
        assertEquals(200, RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer secret123", cfg, "Kitchen", 85, false, fleet).statusCode)

        // Mutating route requires token
        assertEquals(401, RemoteAdminRouter.handle("POST", "/api/wake", "", null, cfg, "Kitchen", 85, false, fleet).statusCode)
        var actionSeen = ""
        val ok = RemoteAdminRouter.handle("POST", "/api/wake", "", "Bearer secret123", cfg, "Kitchen", 85, false, fleet) { a, _ -> actionSeen = a }
        assertEquals(200, ok.statusCode)
        assertEquals("wake", actionSeen)

        val newer = FleetProfile(group = "kitchen", theme = "light", updatedAtMs = 200L)
        assertEquals("light", FleetProfileMerger.merge(fleet, newer).theme)
    }

    @Test
    fun alarmsAndTimers_computeCountdownDueSnoozeAndAmbientSummary() {
        val now = 10_000L
        val timer = AlarmAndTimerPolicy.startTimer(HomeTimer("t1", "Pasta", durationSec = 300), now)
        assertEquals(240, AlarmAndTimerPolicy.remainingSec(timer, now + 60_000L))
        assertEquals("04:00", AlarmAndTimerPolicy.formatCountdown(240))
        assertEquals("Pasta: 04:00", AlarmAndTimerPolicy.ambientSummary(emptyList(), listOf(timer), now + 60_000L))

        val z = ZoneId.of("UTC")
        val dt = ZonedDateTime.of(2026, 12, 26, 7, 30, 0, 0, z)
        val alarm = HomeAlarm("a1", "Wake", hour = 7, minute = 30)
        assertTrue(AlarmAndTimerPolicy.isAlarmDue(alarm, dt))
        val snoozed = AlarmAndTimerPolicy.snooze(alarm, dt.toInstant().toEpochMilli())
        assertFalse(AlarmAndTimerPolicy.isAlarmDue(snoozed, dt.plusMinutes(5)))
        assertTrue(AlarmAndTimerPolicy.isAlarmDue(snoozed, dt.plusMinutes(10)))
    }

    @Test
    fun voiceSatelliteAndIdentityMatch_workCleanly() {
        assertTrue(VoiceSatellitePolicy.matchesWakeWord("Hey house, turn on kitchen lights", "hey house"))
        assertEquals("turn on kitchen lights", VoiceSatellitePolicy.stripWakeWord("Hey house, turn on kitchen lights", "hey house"))

        val profiles = listOf(
            IdentityMatchProfile("person.alice", "Alice", voiceTag = "alice_v1", visionTag = "alice_face"),
            IdentityMatchProfile("person.kid", "Sam", voiceTag = "sam_v1", kidMode = true),
        )
        assertEquals("person.alice", VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "alice_v1")?.personId)
        assertTrue(VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "sam_v1")?.kidMode == true)
        assertNull(VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "unknown"))
    }

    @Test
    fun compassBatteryLimiterAndAmbientPerf_behaveCorrectly() {
        val navCfg = CompassNavConfig(enabled = true)
        assertEquals("cameras", CompassNavPolicy.resolveSwipe(120f, 10f, 70f, navCfg))
        assertEquals("areas", CompassNavPolicy.resolveSwipe(-120f, 5f, 70f, navCfg))
        assertNull(CompassNavPolicy.resolveSwipe(90f, 80f, 70f, navCfg)) // diagonal rejected

        val batCfg = BatteryLimiterConfig(enabled = true, plugSwitchEntity = "switch.tab_charger", minPercent = 20, maxPercent = 80)
        assertEquals(BatteryPlugAction.TURN_OFF, BatteryLimiterPolicy.decide(82, plugIsOn = true, batCfg))
        assertEquals(BatteryPlugAction.TURN_ON, BatteryLimiterPolicy.decide(18, plugIsOn = false, batCfg))
        assertEquals(BatteryPlugAction.HOLD, BatteryLimiterPolicy.decide(50, plugIsOn = true, batCfg))

        val idle = AmbientPerfPolicy.decide(ambientActive = true, isLowPowerDevice = true, AmbientPerfConfig())
        assertFalse(idle.renderDashboard)
        assertEquals(15, idle.targetFps)
        val active = AmbientPerfPolicy.decide(ambientActive = false)
        assertTrue(active.renderDashboard)
        assertEquals(60, active.targetFps)
    }
}
