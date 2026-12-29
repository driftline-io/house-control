package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FeelPulseTracker
import com.houseconsole.app.core.FirstWeekChecklistEngine
import com.houseconsole.app.core.SampleHomeCatalog
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.OptimisticStateOverlay
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.ui.HouseholdCopy
import com.houseconsole.app.ui.selectSecurityPerimeterSensors
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CalmUxAndReceiptsTest {

    @Test
    fun sampleHomeCatalogTogglesLightsProfilesAndBedtimeCheckOffline() {
        val initial = SampleHomeCatalog.SampleHomeState()
        assertEquals(4, initial.rooms.size)
        assertTrue(initial.lightsOnCount > 0)

        val toggled = SampleHomeCatalog.toggleLight(initial, "sample.living_main")
        assertEquals(initial.lightsOnCount - 1, toggled.lightsOnCount)

        val eco = SampleHomeCatalog.applyProfile(initial, "Eco")
        assertEquals("Eco", eco.activeProfile)
        assertTrue(eco.rooms.flatMap { it.lights }.filter { it.on }.all { it.brightnessPct <= 40 })

        val night = SampleHomeCatalog.runBedtimeCheck(SampleHomeCatalog.toggleFrontDoorLock(initial))
        assertTrue(night.frontDoorLocked)
        assertTrue(night.bedtimeChecked)
        assertEquals(1, night.lightsOnCount) // porch stays on at 25%
    }

    @Test
    fun firstWeekChecklistIsRoleAwareAndHasThreeSteps() {
        val adminSteps = FirstWeekChecklistEngine.stepsFor(isAdmin = true, hasSolar = true, hasClimate = true)
        val memberSteps = FirstWeekChecklistEngine.stepsFor(isAdmin = false, hasSolar = false, hasClimate = true)
        assertEquals(3, adminSteps.size)
        assertEquals(3, memberSteps.size)
        assertTrue(adminSteps.any { it.id == "bedtime_check" })
        assertTrue(memberSteps.any { it.id == "test_alerts" })
        assertFalse(memberSteps.any { it.id == "bedtime_check" })
    }

    @Test
    fun feelPulseSuggestsShiftAfterThreeConsecutiveVotesAndResets() {
        var state = FeelPulseTracker.PulseState()
        state = FeelPulseTracker.recordVote(state, "too_warm")
        state = FeelPulseTracker.recordVote(state, "too_warm")
        assertNull(state.suggestedDeltaC)

        state = FeelPulseTracker.recordVote(state, "too_warm")
        assertEquals(-0.5, state.suggestedDeltaC!!, 0.001)

        state = FeelPulseTracker.recordVote(state, "just_right")
        assertEquals(0, state.streakCount)
        assertNull(state.suggestedDeltaC)

        repeat(3) { state = FeelPulseTracker.recordVote(state, "too_cold") }
        assertEquals(0.5, state.suggestedDeltaC!!, 0.001)
    }

    @Test
    fun optimisticOverlayTracksLastFiveReceiptsConfirmsAndRecordsFailure() {
        val overlay = OptimisticStateOverlay()
        repeat(7) { idx ->
            val eid = "light.room_$idx"
            overlay.recordCommand("light", "turn_on", eid, JsonObject(emptyMap()), Entity(eid, "off", JsonObject(emptyMap()), lastChanged = 1.0))
        }
        assertEquals(5, overlay.recentReceipts.value.size)
        assertEquals("light.room_6", overlay.recentReceipts.value.first().entityId)
        assertEquals(ReceiptStatus.WAITING, overlay.recentReceipts.value.first().status)
        assertEquals("turn_off", overlay.recentReceipts.value.first().undoService)

        overlay.onEntityStateChanged("light.room_6", "on")
        assertEquals(ReceiptStatus.CONFIRMED, overlay.recentReceipts.value.first().status)

        overlay.recordFailure("light.room_5", "light", "turn_on", "Timeout")
        val failed = overlay.recentReceipts.value.first { it.entityId == "light.room_5" }
        assertEquals(ReceiptStatus.FAILED, failed.status)
        assertEquals("Timeout", failed.error)

        overlay.dismissReceipt(failed.id)
        assertFalse(overlay.recentReceipts.value.any { it.id == failed.id })
        assertNotNull(overlay.recentReceipts.value.firstOrNull())
    }

    @Test
    fun perimeterSelectionRetainsOfflineDoorAndWindowSensors() {
        val offlineDoor = Entity(
            id = "binary_sensor.back_door",
            state = "unavailable",
            attrs = buildJsonObject {
                put("friendly_name", JsonPrimitive("Back Door"))
                put("device_class", JsonPrimitive("door"))
            },
            lastChanged = 1.0,
        )
        val onlineWindow = Entity(
            id = "binary_sensor.kitchen_window",
            state = "off",
            attrs = buildJsonObject {
                put("friendly_name", JsonPrimitive("Kitchen Window"))
                put("device_class", JsonPrimitive("window"))
            },
            lastChanged = 1.0,
        )
        val (selected, byLabel) = selectSecurityPerimeterSensors(
            entities = mapOf(offlineDoor.id to offlineDoor, onlineWindow.id to onlineWindow),
            labelsOf = emptyMap(),
        )
        assertFalse(byLabel)
        assertEquals(setOf("binary_sensor.back_door", "binary_sensor.kitchen_window"), selected.map { it.id }.toSet())
    }

    @Test
    fun householdCopyAndDensityDefaultsArePlainAndCalm() {
        assertEquals(AppConfig.DENSITY_GLANCE, AppConfig().densityMode)
        assertEquals("Apple TV", HouseholdCopy.formatStreamerType("apple_tv"))
        assertEquals("Google TV", HouseholdCopy.formatStreamerType("google_tv"))
        assertEquals("Android TV", HouseholdCopy.formatStreamerType("android_tv"))
        assertEquals("Roku", HouseholdCopy.formatStreamerType("roku"))
        assertEquals("Media box", HouseholdCopy.formatStreamerType(""))
        assertEquals("Custom Box", HouseholdCopy.formatStreamerType("custom_box"))
    }
}
