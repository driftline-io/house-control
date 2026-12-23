package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VacationStatusTest {

    private fun entity(
        id: String,
        state: String,
        friendlyName: String? = null,
        extraAttrs: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        lastChanged: Double = 0.0,
    ): Entity {
        val attrs = buildMap {
            if (friendlyName != null) put("friendly_name", JsonPrimitive(friendlyName))
            putAll(extraAttrs)
        }
        return Entity(id, state, JsonObject(attrs), lastChanged)
    }

    @Test
    fun detectsInputBooleanVacationModeAndDryAcs() {
        val now = 1_800_000_000.0
        val entities = mapOf(
            "input_boolean.vacation_mode" to entity("input_boolean.vacation_mode", "on", "Vacation Mode", lastChanged = now - 5400.0),
            "climate.bedroom_1" to entity("climate.bedroom_1", "dry", "Bedroom 1 AC", mapOf("temperature" to JsonPrimitive(21.0))),
            "climate.office" to entity("climate.office", "dry", "Office AC", mapOf("temperature" to JsonPrimitive(21.0))),
            "climate.living" to entity("climate.living", "off", "Living AC"),
        )
        val status = EntityResolver.vacationStatus(AppConfig(), entities, simulatorActive = false, nowSec = now)
        assertTrue(status.active)
        assertEquals("Vacation Mode", status.title)
        assertEquals("input_boolean.vacation_mode", status.toggleEntityId)
        assertTrue(status.detail.contains("Active for 1h 30m"))
        assertTrue(status.detail.contains("2 ACs on Dry 21°"))
    }

    @Test
    fun excludesPublicHolidayAndUnderfloorVacationSwitches() {
        val entities = mapOf(
            "binary_sensor.public_holiday" to entity("binary_sensor.public_holiday", "on", "Public Holiday"),
            "switch.bathroom_underfloor_vacation" to entity("switch.bathroom_underfloor_vacation", "on", "Bathroom Underfloor Vacation"),
            "input_boolean.vacation_mode" to entity("input_boolean.vacation_mode", "off", "Vacation Mode"),
        )
        val status = EntityResolver.vacationStatus(AppConfig(), entities)
        assertFalse(status.active)
    }

    @Test
    fun detectsInputSelectHouseModeHolidayAndAlarmArmedVacation() {
        val entities = mapOf(
            "input_select.house_mode" to entity("input_select.house_mode", "Holiday", "House Mode"),
            "alarm_control_panel.home" to entity("alarm_control_panel.home", "armed_vacation", "Home Alarm"),
        )
        val status = EntityResolver.vacationStatus(AppConfig(), entities)
        assertTrue(status.active)
        assertEquals("Holiday Mode", status.title)
        assertNull(status.toggleEntityId)
        assertTrue(status.alarmArmedVacation)
        assertTrue(status.detail.contains("Alarm armed (Vacation)"))
    }

    @Test
    fun detectsInAppVacationSimulatorAndExplicitEntityOverride() {
        val cfg = AppConfig(entities = EntityConfig(vacation = VacationConfig(enabled = true)))
        val simStatus = EntityResolver.vacationStatus(cfg, emptyMap(), simulatorActive = true)
        assertTrue(simStatus.active)
        assertTrue(simStatus.simulatorEnabled)
        assertTrue(simStatus.simulatorRunning)
        assertTrue(simStatus.detail.contains("Replaying evening lights"))

        val overrideCfg = AppConfig(entities = EntityConfig(vacationModeEntity = "input_boolean.away_trip"))
        val entities = mapOf(
            "input_boolean.away_trip" to entity("input_boolean.away_trip", "on", "Holiday Away"),
        )
        val overrideStatus = EntityResolver.vacationStatus(overrideCfg, entities)
        assertTrue(overrideStatus.active)
        assertEquals("Holiday Away", overrideStatus.title)
        assertEquals("input_boolean.away_trip", overrideStatus.toggleEntityId)
    }

    @Test
    fun doesNotShowVacationBannerWhenSomeoneIsHomeAndHaVacationIsOff() {
        val cfg = AppConfig(entities = EntityConfig(vacation = VacationConfig(enabled = true)))
        val entities = mapOf(
            "input_boolean.vacation_mode" to entity("input_boolean.vacation_mode", "off", "Vacation Mode"),
            "person.alex" to entity("person.alex", "home", "Alex", mapOf("source" to JsonPrimitive("device_tracker.alex_phone"))),
            "device_tracker.alex_phone" to entity("device_tracker.alex_phone", "home", "Alex Phone"),
            "person.sam" to entity("person.sam", "not_home", "Sam", mapOf("source" to JsonPrimitive("device_tracker.sam_phone"))),
            "device_tracker.sam_phone" to entity("device_tracker.sam_phone", "not_home", "Sam Phone"),
        )
        val status = EntityResolver.vacationStatus(cfg, entities, simulatorActive = false)
        assertFalse(status.active)
    }

    @Test
    fun suppressesDayPlanAndPredictiveActionsDuringVacationMode() {
        val cfg = AppConfig(entities = EntityConfig(coffeeSwitch = "switch.espresso"))
        val entities = mapOf(
            "input_boolean.vacation_mode" to entity("input_boolean.vacation_mode", "on", "Vacation Mode"),
            "switch.espresso" to entity("switch.espresso", "off", "Espresso"),
            "light.living" to entity("light.living", "on", "Living Lamp"),
            "light.kitchen" to entity("light.kitchen", "on", "Kitchen Strip"),
            "climate.living" to entity("climate.living", "off", "Living AC"),
        )
        val utc = java.time.ZoneId.of("UTC")
        val morning = java.time.ZonedDateTime.of(2026, 6, 15, 7, 30, 0, 0, utc)
        val plan = com.houseconsole.app.assistant.DayPlanner.build(
            now = morning,
            entities = entities,
            config = cfg,
            weather = null,
            todayMaxTemp = 32.0,
            memory = com.houseconsole.app.assistant.RoutineMemory(),
        )
        assertNull("Today's Plan must be suppressed while Vacation Mode is active", plan)

        val predicted = PredictiveActionEngine.evaluate(
            config = cfg,
            entities = entities,
            areas = emptyList(),
            areaOf = emptyMap(),
            nowMs = morning.toInstant().toEpochMilli(),
            zoneId = utc,
        )
        assertTrue("Predictive action suggestions must be empty while Vacation Mode is active", predicted.isEmpty())
    }
}
