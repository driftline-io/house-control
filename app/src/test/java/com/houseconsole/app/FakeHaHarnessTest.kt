package com.houseconsole.app

import com.houseconsole.app.audio.SoundAlertEvent
import com.houseconsole.app.audio.SoundEventKind
import com.houseconsole.app.core.ActionableAlertCenter
import com.houseconsole.app.core.AlertActionKind
import com.houseconsole.app.core.AmbientLayoutCalculator
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.BroadcastAlert
import com.houseconsole.app.core.ConsoleNavController
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.FrontDoorVisit
import com.houseconsole.app.core.GlancePriorityPolicy
import com.houseconsole.app.core.GlanceSeverity
import com.houseconsole.app.core.HaAutoDiscovery
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.PresenceRoutineEngine
import com.houseconsole.app.core.QuietHoursConfig
import com.houseconsole.app.core.SecurityItemKind
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.UpkeepTask
import com.houseconsole.app.core.VirtualPowerEngine
import com.houseconsole.app.core.VirtualPowerProfile
import com.houseconsole.app.core.WasteBin
import com.houseconsole.app.positioning.RoomConsensusEngine
import com.houseconsole.app.positioning.StationRssiReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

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

        // 1) Auto-discover from live entities
        val draft = HaAutoDiscovery.discover(fakeStates.keys, deviceLocale = "en-AU")
        assertTrue(draft.moduleAvailability.hasLights)
        assertTrue(draft.moduleAvailability.hasCameras)
        assertEquals("en", draft.detectedLocale)

        // 2) Security readiness + low battery watch
        val secReport = SecurityReadinessPolicy.evaluate(
            listOf(
                SecuritySensorSnapshot("lock.front_door", "Front Door", SecurityItemKind.LOCK, true),
                SecuritySensorSnapshot("binary_sensor.back_door", "Back Door", SecurityItemKind.DOOR, true),
            ),
        )
        assertFalse(secReport.allClosed)
        val lowBats = LowBatteryWatchPolicy.scan(fakeStates, lowThresholdPct = 25, onlyFlagged = true)
        assertEquals(1, lowBats.size)

        // 3) Virtual power estimation & mystery load
        val estKitchen = VirtualPowerEngine.estimateWatts(
            VirtualPowerProfile("light.kitchen", VirtualPowerProfile.STRATEGY_LIGHT_LINEAR, minWatts = 2.0, maxWatts = 22.0, roomId = "kitchen"),
            state = "on",
            levelFraction = 0.5,
        )
        val powerSummary = VirtualPowerEngine.summarize(listOf(estKitchen), wholeHomeWatts = 650.0)
        assertEquals(12.0, powerSummary.totalEstimatedWatts, 0.01)
        assertEquals(638.0, powerSummary.unaccountedWatts, 0.01)

        // 4) Glance priority picks CRITICAL first
        val attention = GlancePriorityPolicy.collectAttentionItems(
            secReport,
            bins = listOf(WasteBin("b1", "Recycling", nextDateIso = LocalDate.now().toString())),
            lowBatteries = lowBats,
            upkeepTasks = listOf(UpkeepTask("u1", "HVAC Filter", intervalDays = 30, lastDoneMs = nowMs - 40L * 86_400_000L)),
            nowMs = nowMs,
        )
        assertEquals(GlanceSeverity.CRITICAL, GlancePriorityPolicy.topAlert(attention)?.severity)

        // 5) Actionable Alert Center respects Quiet Hours & supports snooze/dismiss
        val center = ActionableAlertCenter()
        val qh = QuietHoursConfig(enabled = true, startHour = 20, endHour = 7)
        val night = ZonedDateTime.of(2026, 12, 26, 22, 0, 0, 0, ZoneId.of("UTC"))
        center.ingestSoundAlert(SoundAlertEvent(SoundEventKind.BABY_CRY, -25.0, 0.9, ts = nowMs), qh, night)
        center.ingestVisit(FrontDoorVisit("v1", nowMs + 1, "Parcel delivery", FrontDoorVisit.KIND_DELIVERY), hasDoorOpener = true, qh, night)
        center.ingestBroadcast(BroadcastAlert("bc1", "Parcel", "Front gate box", BroadcastAlert.CATEGORY_PARCEL, ts = nowMs + 2), qh, night)
        assertEquals(3, center.active(nowMs + 5).size)
        assertTrue(center.active(nowMs + 5).all { it.silent })
        center.applyAction("bc:bc1", AlertActionKind.MARK_DONE, nowMs + 5)
        assertEquals(2, center.active(nowMs + 5).size)

        // 6) Presence consensus + smart routine prompts
        val decision = RoomConsensusEngine.electRoom(
            "phone_alex",
            listOf(StationRssiReading("tab_kitchen", "kitchen", "phone_alex", -52.0, tsMs = nowMs)),
            currentRoomId = null,
            currentRoomSinceMs = 0L,
            nowMs = nowMs,
        )
        val prompts = PresenceRoutineEngine.evaluatePrompts(
            everyoneAway = true,
            securityOpenCount = secReport.openItems.size,
            approachingPersonName = "Alex",
            approachingDistanceM = 1_800.0,
            roomDecision = decision,
            outdoorTempC = 32.0,
        )
        assertEquals(3, prompts.size)
        assertTrue(prompts.any { it.kind == "leaving" })
        assertTrue(prompts.any { it.kind == "arriving" && it.subtitle.contains("pre-cool") })

        // 7) Navigation back-stack pops Settings sub-category before closing Settings
        val nav = ConsoleNavController()
        nav.navigateTo("overview", openSettings = true)
        nav.selectSettingsCategory("intercom")
        assertTrue(nav.navigateBack())
        assertTrue(nav.settingsOpen)
        assertEquals("hub", nav.settingsCategory)
        assertTrue(nav.navigateBack())
        assertFalse(nav.settingsOpen)

        // 8) Phone landscape ambient bounds stay safely inside stage height
        val bounds = AmbientLayoutCalculator.computeEnergyNodeBounds(stageHeightDp = 154f)
        assertTrue(bounds.wingYDp + bounds.nodeDiameterDp * 0.5f <= 77f)

        // Confirm AppConfig default round-trips cleanly
        assertTrue(AppConfig(entities = EntityConfig()).entities.rtcPrivacy.localOnly)
    }
}
