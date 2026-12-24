package com.houseconsole.app.assistant

import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

class VacationSimulatorTest {

    private fun light(
        id: String,
        name: String,
        state: String = "off",
        groupMembers: List<String>? = null,
    ): Entity {
        val attrs = buildMap {
            put("friendly_name", JsonPrimitive(name))
            if (groupMembers != null) put("entity_id", JsonArray(groupMembers.map { JsonPrimitive(it) }))
        }
        return Entity(id, state, JsonObject(attrs), 0.0)
    }

    @Test
    fun excludesUnassignedDeviceLedsHoodLightsAndGroupsAndPrefersPrimaryRoomLights() {
        val entities = mapOf(
            "light.u7_pro_led" to light("light.u7_pro_led", "U7 Pro LED"),
            "light.cooker_hood_ambient_light" to light("light.cooker_hood_ambient_light", "Hood Ambient light"),
            "light.kitchen_kickboard_led" to light("light.kitchen_kickboard_led", "Kitchen Kickboard Led"),
            "light.kitchen_spots_dimmer" to light("light.kitchen_spots_dimmer", "Kitchen Spot Lights"),
            "light.living_group" to light("light.living_group", "All Living", groupMembers = listOf("light.living_main")),
            "light.living_main" to light("light.living_main", "Living Main Lights"),
            "light.balcony_outside" to light("light.balcony_outside", "Balcony Outside Lights"),
            "light.bedroom_ceiling_dimmer" to light("light.bedroom_ceiling_dimmer", "Bedroom Ceiling Lights"),
        )
        val areaOf = mapOf(
            "light.cooker_hood_ambient_light" to "kitchen",
            "light.kitchen_kickboard_led" to "kitchen",
            "light.kitchen_spots_dimmer" to "kitchen",
            "light.living_group" to "living",
            "light.living_main" to "living",
            "light.balcony_outside" to "bedroom",
            "light.bedroom_ceiling_dimmer" to "bedroom",
        )
        val areas = listOf(
            Area("kitchen", "Kitchen", null),
            Area("living", "Living Room", null),
            Area("bedroom", "Main Bedroom", null),
        )
        val cfg = VacationConfig(enabled = true, activeFromHour = 18, activeUntilHour = 23)
        val preview = VacationSimulator.previewSchedule(cfg, entities, areaOf, areas, LocalDate.of(2026, 12, 12))

        assertTrue(preview.entries.isNotEmpty())
        val scheduledIds = preview.entries.map { it.entityId }.toSet()
        assertFalse("light.u7_pro_led" in scheduledIds)
        assertFalse("light.cooker_hood_ambient_light" in scheduledIds)
        assertFalse("light.kitchen_kickboard_led" in scheduledIds)
        assertFalse("light.living_group" in scheduledIds)
        assertFalse("light.balcony_outside" in scheduledIds)
        assertTrue(scheduledIds.all { it in setOf("light.kitchen_spots_dimmer", "light.living_main", "light.bedroom_ceiling_dimmer") })
        assertTrue(preview.entries.all { it.startMinute >= 18 * 60 && it.endMinute <= 23 * 60 && it.endMinute > it.startMinute })
    }

    @Test
    fun previewMatchesEvaluateAndRespectsSelectedRooms() {
        val entities = mapOf(
            "person.resident" to Entity(
                "person.resident",
                "not_home",
                JsonObject(mapOf("friendly_name" to JsonPrimitive("Resident"), "source" to JsonPrimitive("device_tracker.phone"))),
                0.0,
            ),
            "light.living_main" to light("light.living_main", "Living Main"),
            "light.office_main" to light("light.office_main", "Office Main"),
        )
        val areaOf = mapOf("light.living_main" to "living", "light.office_main" to "office")
        val areas = listOf(Area("living", "Living Room", null), Area("office", "Office", null))

        val filteredCfg = VacationConfig(enabled = true, areaIds = listOf("office"), activeFromHour = 19, activeUntilHour = 21)
        val date = LocalDate.of(2026, 12, 12)
        val preview = VacationSimulator.previewSchedule(filteredCfg, entities, areaOf, areas, date)

        // Single selected room stays on continuously across the entire 19:00-21:00 window (merged into 1 entry)
        assertEquals(1, preview.entries.size)
        assertEquals("light.office_main", preview.entries[0].entityId)
        assertEquals(19 * 60, preview.entries[0].startMinute)
        assertEquals(21 * 60, preview.entries[0].endMinute)

        // Runtime evaluate at 19:15 must turn on the exact same light
        val sim = VacationSimulator()
        val calls = sim.evaluate(filteredCfg, entities, areaOf, ZonedDateTime.of(2026, 12, 12, 19, 15, 0, 0, ZoneOffset.UTC))
        assertEquals(1, calls.size)
        assertEquals("turn_on", calls[0].service)
        assertEquals("light.office_main", calls[0].entityId)
    }

    @Test
    fun discoversVacationAutomationsExcludingPublicHolidays() {
        val entities = mapOf(
            "automation.holiday_hot_day_ac" to Entity("automation.holiday_hot_day_ac", "on", JsonObject(mapOf("friendly_name" to JsonPrimitive("Holiday Mode: Hot Day AC"))), 0.0),
            "automation.public_holiday_alarm" to Entity("automation.public_holiday_alarm", "on", JsonObject(mapOf("friendly_name" to JsonPrimitive("Public Holiday Alarm"))), 0.0),
            "automation.porch_motion" to Entity("automation.porch_motion", "on", JsonObject(mapOf("friendly_name" to JsonPrimitive("Porch Motion"))), 0.0),
        )
        val found = EntityResolver.vacationAutomations(entities)
        assertEquals(listOf("automation.holiday_hot_day_ac"), found.map { it.id })
    }

    private fun histEntry(state: String, zdt: ZonedDateTime): JsonObject = JsonObject(
        mapOf(
            "s" to JsonPrimitive(state),
            "lu" to JsonPrimitive(zdt.toInstant().epochSecond.toDouble()),
        ),
    )

    @Test
    fun ingestsHistoryExcludingVacationDaysAwayDaysAndAlwaysOnLights() {
        val zone = ZoneOffset.UTC
        // Build 4 days: Dec 8 (occupied), Dec 9 (occupied), Dec 10 (vacation on), Dec 11 (everyone away)
        val dec8 = LocalDate.of(2026, 12, 8)
        val dec9 = LocalDate.of(2026, 12, 9)
        val dec10 = LocalDate.of(2026, 12, 10)
        val dec11 = LocalDate.of(2026, 12, 11)
        val nowMs = ZonedDateTime.of(2026, 12, 12, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

        val lightHistory = mapOf(
            // Kitchen light on 19:00-21:00 on all 4 days
            "light.kitchen_pendant" to listOf(
                histEntry("off", dec8.atTime(0, 0).atZone(zone)),
                histEntry("on", dec8.atTime(19, 0).atZone(zone)),
                histEntry("off", dec8.atTime(21, 0).atZone(zone)),
                histEntry("on", dec9.atTime(19, 0).atZone(zone)),
                histEntry("off", dec9.atTime(21, 0).atZone(zone)),
                histEntry("on", dec10.atTime(19, 0).atZone(zone)),
                histEntry("off", dec10.atTime(21, 0).atZone(zone)),
                histEntry("on", dec11.atTime(19, 0).atZone(zone)),
                histEntry("off", dec11.atTime(21, 0).atZone(zone)),
            ),
            // Always-on decorative strip: ON continuously across all days
            "light.cabinet_strip" to listOf(
                histEntry("on", dec8.atTime(0, 0).atZone(zone)),
            ),
        )
        val personHistory = mapOf(
            "person.resident" to listOf(
                histEntry("home", dec8.atTime(0, 0).atZone(zone)),
                histEntry("not_home", dec11.atTime(8, 0).atZone(zone)),
            ),
        )
        val vacationHistory = listOf(
            histEntry("off", dec8.atTime(0, 0).atZone(zone)),
            histEntry("on", dec10.atTime(12, 0).atZone(zone)),
            histEntry("off", dec11.atTime(6, 0).atZone(zone)),
        )

        val state = VacationSimulator.ingestHistory(
            existing = VacationLightHistoryState(),
            lightHistory = lightHistory,
            personHistory = personHistory,
            vacationModeHistory = vacationHistory,
            nowMs = nowMs,
            zone = zone,
        )

        // Dec 8 and Dec 9 kept; Dec 10 (vacation) and Dec 11 (everyone away) excluded
        assertEquals(setOf("2026-12-08", "2026-12-09"), state.days.keys)
        // Always-on strip detected and excluded from slot records
        assertTrue("light.cabinet_strip" in state.alwaysOnIds)
        assertTrue("light.kitchen_pendant" !in state.alwaysOnIds)
        // Slot 38 = 19:00-19:30 must contain kitchen_pendant, not cabinet_strip
        val dec8Slots = state.days["2026-12-08"]!!.slots
        assertTrue("light.kitchen_pendant" in dec8Slots[38].orEmpty())
        assertFalse("light.cabinet_strip" in dec8Slots[38].orEmpty())
        assertFalse("light.kitchen_pendant" in dec8Slots[44].orEmpty()) // 22:00 off
    }

    @Test
    fun replaysSameDayOfWeekPatternAndMatchesEvaluateAtExactMinute() {
        val entities = mapOf(
            "person.resident" to Entity(
                "person.resident",
                "not_home",
                JsonObject(mapOf("friendly_name" to JsonPrimitive("Resident"), "source" to JsonPrimitive("device_tracker.phone"))),
                0.0,
            ),
            "light.kitchen_pendant" to light("light.kitchen_pendant", "Kitchen Pendant"),
            "light.patio_lights" to light("light.patio_lights", "Patio Lights"),
            "light.office_main" to light("light.office_main", "Office Lights"),
        )
        val areaOf = mapOf(
            "light.kitchen_pendant" to "kitchen",
            "light.patio_lights" to "patio",
            "light.office_main" to "office",
        )
        val areas = listOf(
            Area("kitchen", "Kitchen", null),
            Area("patio", "Patio", null),
            Area("office", "Office", null),
        )

        // 4 past Saturdays: patio (20:00-22:00) + kitchen (18:30-20:30)
        // 4 past Mondays: office (19:00-21:00) + kitchen (18:00-20:00)
        val satSlots = mapOf(
            37 to listOf("light.kitchen_pendant"),
            38 to listOf("light.kitchen_pendant"),
            39 to listOf("light.kitchen_pendant"),
            40 to listOf("light.kitchen_pendant", "light.patio_lights"),
            41 to listOf("light.patio_lights"),
            42 to listOf("light.patio_lights"),
            43 to listOf("light.patio_lights"),
        )
        val monSlots = mapOf(
            36 to listOf("light.kitchen_pendant"),
            37 to listOf("light.kitchen_pendant"),
            38 to listOf("light.kitchen_pendant", "light.office_main"),
            39 to listOf("light.kitchen_pendant", "light.office_main"),
            40 to listOf("light.office_main"),
            41 to listOf("light.office_main"),
        )
        val days = buildMap {
            listOf("2026-11-14", "2026-11-21", "2026-11-28", "2026-12-05").forEach { d ->
                put(d, VacationLightDay(d, dayOfWeek = 6, slots = satSlots))
            }
            listOf("2026-11-16", "2026-11-23", "2026-11-30", "2026-12-07").forEach { d ->
                put(d, VacationLightDay(d, dayOfWeek = 1, slots = monSlots))
            }
        }
        val history = VacationLightHistoryState(days = days, refreshedAtMs = 1L)
        val cfg = VacationConfig(enabled = true, activeFromHour = 18, activeUntilHour = 23)

        // Target Saturday Dec 12: must use SAME_DAY_OF_WEEK and schedule patio + kitchen, NOT office
        val satDate = LocalDate.of(2026, 12, 12)
        val satPreview = VacationSimulator.previewSchedule(cfg, entities, areaOf, areas, satDate, history = history)
        assertEquals(VacationSimulator.ScheduleBasis.SAME_DAY_OF_WEEK, satPreview.basis)
        assertEquals(4, satPreview.sameDaySamples)
        assertTrue(satPreview.basisSummary.contains("4 past Saturdays"))
        val satIds = satPreview.entries.map { it.entityId }.toSet()
        assertTrue("light.patio_lights" in satIds)
        assertTrue("light.kitchen_pendant" in satIds)
        assertFalse("light.office_main" in satIds)
        assertTrue(satPreview.entries.all { it.confidencePct == 100 })
        assertTrue(satPreview.entries.all { it.startMinute >= 18 * 60 && it.endMinute <= 23 * 60 })

        // Target Monday Dec 14: must use SAME_DAY_OF_WEEK and schedule office + kitchen, NOT patio
        val monDate = LocalDate.of(2026, 12, 14)
        val monPreview = VacationSimulator.previewSchedule(cfg, entities, areaOf, areas, monDate, history = history)
        assertEquals(VacationSimulator.ScheduleBasis.SAME_DAY_OF_WEEK, monPreview.basis)
        val monIds = monPreview.entries.map { it.entityId }.toSet()
        assertTrue("light.office_main" in monIds)
        assertTrue("light.kitchen_pendant" in monIds)
        assertFalse("light.patio_lights" in monIds)

        // Runtime evaluate at patio's exact jittered start minute turns on patio_lights
        val patioEntry = satPreview.entries.first { it.entityId == "light.patio_lights" }
        val sim = VacationSimulator()
        val atPatioStart = ZonedDateTime.of(
            satDate.year, satDate.monthValue, satDate.dayOfMonth,
            patioEntry.startMinute / 60, patioEntry.startMinute % 60, 0, 0, ZoneOffset.UTC,
        )
        val calls = sim.evaluate(cfg, entities, areaOf, atPatioStart, history = history)
        assertTrue(calls.any { it.entityId == "light.patio_lights" && it.service == "turn_on" })
    }

    @Test
    fun fallbackRotationPicksDistinctRoomsEvenWithThirteenRooms() {
        val byArea = (1..13).map { i ->
            val aid = "room_$i"
            aid to listOf(light("light.room_${i}_main", "Room $i Lights"))
        }
        val twoRoomSlots = (36 until 46).count { slot ->
            VacationSimulator.chosenLightsForSlot(byArea, dayOfYear = 346, slot = slot).size == 2
        }
        assertTrue("Expected at least one 2-room slot with 13 rooms", twoRoomSlots > 0)
        for (slot in 36 until 46) {
            val picks = VacationSimulator.chosenLightsForSlot(byArea, dayOfYear = 346, slot = slot)
            assertEquals(picks.size, picks.map { it.first }.distinct().size)
        }
    }

    @Test
    fun targetScheduleDatePreStagesTomorrowAfterEveningWindowEnds() {
        val cfg = VacationConfig(enabled = true, activeFromHour = 18, activeUntilHour = 23)
        val melbourne = java.time.ZoneId.of("Australia/Melbourne")
        val morning = ZonedDateTime.of(2026, 12, 18, 9, 15, 0, 0, melbourne)
        val midEvening = ZonedDateTime.of(2026, 12, 18, 20, 30, 0, 0, melbourne)
        val afterWindow = ZonedDateTime.of(2026, 12, 18, 23, 5, 0, 0, melbourne)

        assertEquals(LocalDate.of(2026, 12, 18), VacationAutomationSync.targetScheduleDate(cfg, morning))
        assertEquals(LocalDate.of(2026, 12, 18), VacationAutomationSync.targetScheduleDate(cfg, midEvening))
        assertEquals(LocalDate.of(2026, 12, 19), VacationAutomationSync.targetScheduleDate(cfg, afterWindow))
    }

    @Test
    fun buildSyncPlanEmitsValidHaTriggersConditionsActionsAndCatchUp() {
        val melbourne = java.time.ZoneId.of("Australia/Melbourne")
        val preview = VacationSimulator.SchedulePreview(
            dateIso = "2026-12-18",
            fromHour = 18,
            untilHour = 23,
            entries = listOf(
                VacationSimulator.ScheduleEntry("light.kitchen_pendant", "Kitchen Pendant", "kitchen", "Kitchen", 18 * 60 + 4, 22 * 60 + 25),
                VacationSimulator.ScheduleEntry("light.hallway_wall", "Hallway Wall", "hallway", "Hallway", 19 * 60 + 0, 23 * 60 + 0),
            ),
            eligibleAreas = listOf("kitchen" to "Kitchen", "hallway" to "Hallway"),
            basis = VacationSimulator.ScheduleBasis.DAY_AND_WEEK_PATTERN,
            basisSummary = "Based on 10 past weekdays (weighted to Fridays)",
        )
        val vacEnt = Entity(
            id = "input_boolean.vacation_mode",
            state = "on",
            attrs = kotlinx.serialization.json.buildJsonObject { put("friendly_name", kotlinx.serialization.json.JsonPrimitive("Vacation Mode")) },
            lastChanged = 0.0,
        )
        val nowMidEvening = ZonedDateTime.of(2026, 12, 18, 19, 30, 0, 0, melbourne)
        val plan = VacationAutomationSync.buildSyncPlan(preview, vacEnt, nowMidEvening)
        assertNotNull(plan)
        plan!!
        assertEquals("2026-12-18", plan.targetDateIso)
        assertEquals(listOf("light.hallway_wall", "light.kitchen_pendant"), plan.scheduledLightIds)
        assertEquals(listOf("light.hallway_wall", "light.kitchen_pendant"), plan.activeNowTurnOnIds)

        val payloadStr = plan.payload.toString()
        assertTrue(payloadStr.contains("\"alias\":\"House Console: Vacation Lights Replay\""))
        assertTrue(payloadStr.contains("\"at\":\"18:04:00\""))
        assertTrue(payloadStr.contains("\"at\":\"19:00:00\""))
        assertTrue(payloadStr.contains("\"at\":\"22:25:00\""))
        assertTrue(payloadStr.contains("\"at\":\"23:00:00\""))
        assertTrue(payloadStr.contains("\"id\":\"window_end\""))
        assertTrue(payloadStr.contains("\"id\":\"vacation_off\""))
        assertTrue(payloadStr.contains("\"id\":\"returned_home\""))
        assertTrue(payloadStr.contains("\"entity_id\":\"zone.home\""))
        assertTrue(payloadStr.contains("\"entity_id\":\"input_boolean.vacation_mode\""))
        assertTrue(payloadStr.contains("\"action\":\"light.turn_on\""))
        assertTrue(payloadStr.contains("\"action\":\"light.turn_off\""))
        assertTrue(payloadStr.contains("\"action\":\"input_boolean.turn_off\""))
        // Should not emit duplicate slot_2300 trigger when window_end already covers 23:00:00
        assertFalse(payloadStr.contains("\"id\":\"slot_2300\""))
    }

    @Test
    fun simulatorHonorsHaVacationEntityAndRestoresSimulatedOnAcrossRestart() {
        val entities = mapOf(
            "person.alex" to Entity(
                "person.alex",
                "not_home",
                JsonObject(mapOf("source" to JsonPrimitive("device_tracker.alex_phone"))),
                0.0,
            ),
            "light.kitchen_pendant" to light("light.kitchen_pendant", "Kitchen Pendant", state = "on"),
        )
        val disabledCfg = VacationConfig(enabled = false, autoAfterHours = 24, activeFromHour = 18, activeUntilHour = 23)
        val sim = VacationSimulator()
        assertFalse(sim.isSimulating(disabledCfg, entities, nowMs = 1_000L, haVacationActive = false))
        assertTrue(sim.isSimulating(disabledCfg, entities, nowMs = 1_000L, haVacationActive = true))

        // Persisted simulatedOn gets cleaned up when evening ends even after an app restart
        sim.restoreSimulatedOn(setOf("light.kitchen_pendant"))
        val afterWindow = ZonedDateTime.of(2026, 12, 18, 23, 5, 0, 0, ZoneOffset.UTC)
        val calls = sim.evaluate(disabledCfg, entities, mapOf("light.kitchen_pendant" to "kitchen"), afterWindow, haVacationActive = true)
        assertEquals(1, calls.size)
        assertEquals("turn_off", calls.first().service)
        assertEquals("light.kitchen_pendant", calls.first().entityId)
        assertTrue(sim.currentSimulatedOn().isEmpty())
    }

    @Test
    fun ingestHistoryDiscardsStaleCacheWhenHouseTimezoneDiffersFromTravelTimezone() {
        val perth = java.time.ZoneId.of("Australia/Perth")
        val melbourne = java.time.ZoneId.of("Australia/Melbourne")
        // Stale cache previously bucketed in Perth timezone (UTC+8)
        val stalePerthCache = VacationLightHistoryState(
            days = mapOf(
                "2026-12-10" to VacationLightDay("2026-12-10", dayOfWeek = 4, slots = mapOf(30 to listOf("light.kitchen_pendant"))),
            ),
            refreshedAtMs = 1L,
            zoneId = perth.id,
        )
        // Fresh event at 19:00..20:00 Melbourne AEDT (UTC+11) = 16:00..17:00 Perth AWST (UTC+8)
        val dec14On = ZonedDateTime.of(2026, 12, 14, 19, 0, 0, 0, melbourne).toEpochSecond()
        val dec14Off = ZonedDateTime.of(2026, 12, 14, 20, 0, 0, 0, melbourne).toEpochSecond()
        val dec14Base = ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, melbourne).toEpochSecond()
        val nowMs = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, melbourne).toInstant().toEpochMilli()

        val hist = mapOf(
            "light.kitchen_pendant" to listOf(
                JsonObject(mapOf("s" to JsonPrimitive("off"), "lu" to JsonPrimitive(dec14Base))),
                JsonObject(mapOf("s" to JsonPrimitive("on"), "lu" to JsonPrimitive(dec14On))),
                JsonObject(mapOf("s" to JsonPrimitive("off"), "lu" to JsonPrimitive(dec14Off))),
            ),
        )
        val updated = VacationSimulator.ingestHistory(
            existing = stalePerthCache,
            lightHistory = hist,
            nowMs = nowMs,
            zone = melbourne,
        )
        assertEquals(melbourne.id, updated.zoneId)
        // Stale Perth-bucketed day must be discarded, and Dec 14 must be bucketed at Melbourne slots 38 & 39 (19:00-20:00), NOT Perth slots 32 & 33
        assertFalse("2026-12-10" in updated.days)
        val dec14Slots = updated.days["2026-12-14"]?.slots.orEmpty()
        assertTrue(dec14Slots[38]?.contains("light.kitchen_pendant") == true)
        assertTrue(dec14Slots[39]?.contains("light.kitchen_pendant") == true)
        assertFalse(dec14Slots[32]?.contains("light.kitchen_pendant") == true)
    }
}
