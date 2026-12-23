package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Cal
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.WeatherFacts
import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class HouseIntelligenceTest {

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap()), lastChangedSec: Double = 1000.0) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = lastChangedSec)

    @Test
    fun detectsAcFightingOpenDoorAndEmptyHouseSweep() {
        val nowMs = 2_000_000L // 2000s
        val entities = mapOf(
            "climate.living_ac" to ent("climate.living_ac", "cool", buildJsonObject { put("friendly_name", "Living AC") }),
            "binary_sensor.patio_door" to ent("binary_sensor.patio_door", "on", buildJsonObject { put("device_class", "door"); put("friendly_name", "Patio Door") }, lastChangedSec = 500.0),
            "person.alex" to ent("person.alex", "not_home", buildJsonObject { put("source", "device_tracker.alex"); put("friendly_name", "Alex") }, lastChangedSec = 500.0),
            "light.kitchen" to ent("light.kitchen", "on", buildJsonObject { put("friendly_name", "Kitchen") }),
            "lock.front_door" to ent("lock.front_door", "unlocked", buildJsonObject { put("friendly_name", "Front Door") }),
        )
        val areaOf = mapOf("climate.living_ac" to "living", "binary_sensor.patio_door" to "living")
        val alerts = HouseIntelligence.detectOversights(entities, AppConfig(), null, areaOf, nowMs)
        assertTrue(alerts.any { it.icon == "ac_open" })
        assertTrue(alerts.any { it.icon == "away_on" })
    }

    @Test
    fun ignoresInteriorAndCupboardDoorSensorsForAcOversight() {
        val nowMs = 2_000_000L
        val entities = mapOf(
            "climate.bedroom_ac" to ent("climate.bedroom_ac", "cool", buildJsonObject { put("friendly_name", "Bedroom AC") }),
            "binary_sensor.bedroom_door_sensor_06_a" to ent("binary_sensor.bedroom_door_sensor_06_a", "on", buildJsonObject { put("device_class", "door"); put("friendly_name", "BedroomDoorSensor_06_A") }, lastChangedSec = 500.0),
            "binary_sensor.cupboard_door" to ent("binary_sensor.cupboard_door", "on", buildJsonObject { put("device_class", "door"); put("friendly_name", "Cupboard Door") }, lastChangedSec = 500.0),
        )
        val areaOf = mapOf(
            "climate.bedroom_ac" to "bedroom",
            "binary_sensor.bedroom_door_sensor_06_a" to "bedroom",
            "binary_sensor.cupboard_door" to "bedroom",
        )
        val alerts = HouseIntelligence.detectOversights(entities, AppConfig(), null, areaOf, nowMs)
        assertFalse(alerts.any { it.icon == "ac_open" })

        val withWindow = entities + (
            "binary_sensor.bedroom_window" to ent("binary_sensor.bedroom_window", "on", buildJsonObject { put("device_class", "window"); put("friendly_name", "Bedroom Window") }, lastChangedSec = 500.0)
        )
        val alertsWithWindow = HouseIntelligence.detectOversights(withWindow, AppConfig(), null, areaOf + ("binary_sensor.bedroom_window" to "bedroom"), nowMs)
        assertTrue(alertsWithWindow.any { it.icon == "ac_open" })
    }

    @Test
    fun batteryCoachAndApplianceCostRecognizeFreeWindow() {
        val tariff = TariffConfig(
            enabled = true,
            flatRate = 0.3751,
            importWindows = listOf(
                TariffWindow("Peak", 16, 23, 0.5995),
                TariffWindow("Free", 10, 14, 0.0),
            ),
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                batterySoc = "sensor.battery_soc",
                batteryCapacity = "sensor.battery_cap",
                loadPower = "sensor.house_load",
                pvPower = "sensor.solar_power",
                forecastRemaining = "sensor.solar_rem",
                tariff = tariff,
            ),
        )
        val entities = mapOf(
            "sensor.battery_soc" to ent("sensor.battery_soc", "18"),
            "sensor.battery_cap" to ent("sensor.battery_cap", "13.5"),
            "sensor.house_load" to ent("sensor.house_load", "1500", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.solar_power" to ent("sensor.solar_power", "400", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.solar_rem" to ent("sensor.solar_rem", "2.0", buildJsonObject { put("unit_of_measurement", "kWh") }),
        )
        val morning = ZonedDateTime.of(2026, 12, 5, 8, 15, 0, 0, ZoneId.of("UTC"))
        val coach = HouseIntelligence.computeBatteryCoach(entities, cfg, morning)
        assertNotNull(coach)
        assertFalse(coach!!.coversPeak)
        assertEquals(10, coach.nextFreeWindowHour)

        val hintMorning = HouseIntelligence.applianceCostHint(2.0, cfg, entities, morning)
        assertNotNull(hintMorning)
        assertTrue(hintMorning!!.first.contains("10am"))
        assertFalse(hintMorning.second)

        val midday = ZonedDateTime.of(2026, 12, 5, 11, 0, 0, 0, ZoneId.of("UTC"))
        val hintFree = HouseIntelligence.applianceCostHint(2.0, cfg, entities, midday)
        assertNotNull(hintFree)
        assertTrue(hintFree!!.second)
    }

    @Test
    fun leavingSoonBriefTriggersCarPreCoolAndRainSkylights() {
        val now = ZonedDateTime.of(2026, 12, 5, 8, 0, 0, 0, ZoneId.of("UTC"))
        val ev = Event(Cal("cal.main", "Main", Color.Blue), "Soccer Match", false, now.plusMinutes(30), now.plusMinutes(90), "Riverside Park Oval")
        val cfg = AppConfig(
            entities = EntityConfig(
                evs = listOf(EvConfig(name = "EV", batteryLevel = "sensor.ev_soc", insideTemp = "sensor.ev_temp", climate = "climate.ev_hvac")),
                rainCovers = listOf("cover.skylight_1"),
            ),
        )
        val entities = mapOf(
            "sensor.ev_soc" to ent("sensor.ev_soc", "52"),
            "sensor.ev_temp" to ent("sensor.ev_temp", "33"),
            "climate.ev_hvac" to ent("climate.ev_hvac", "off"),
            "cover.skylight_1" to ent("cover.skylight_1", "open"),
        )
        val brief = HouseIntelligence.leavingSoonBrief(listOf(ev), entities, cfg, WeatherFacts(known = true, rainSoon = true), now)
        assertNotNull(brief)
        assertEquals("Soccer Match", brief!!.eventTitle)
        assertEquals("Riverside Park Oval", brief.location)
        assertEquals(2, brief.actions.size)
    }

    @Test
    fun leavingSoonBriefRequiresAwayNonHomeLocation() {
        val now = ZonedDateTime.of(2026, 12, 5, 8, 0, 0, 0, ZoneId.of("UTC"))
        val cal = Cal("cal.main", "Main", Color.Blue)
        val cfg = AppConfig(
            homeName = "Sample Residence",
            entities = EntityConfig(
                evs = listOf(EvConfig(name = "EV", batteryLevel = "sensor.ev_soc")),
            ),
        )
        val entities = mapOf(
            "sensor.ev_soc" to ent("sensor.ev_soc", "57"),
            "zone.home" to ent("zone.home", "0", buildJsonObject {
                put("friendly_name", "Sample Residence")
                put("latitude", -33.8688)
                put("longitude", 151.2093)
            }),
            "sensor.phone_geocoded_location" to ent("sensor.phone_geocoded_location", "42 Maple St\nSpringfield NSW 2000\nAustralia", buildJsonObject {
                put("Sub Thoroughfare", "42")
                put("Thoroughfare", "Maple Street")
                put("Location", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(-33.8689), JsonPrimitive(151.2094))))
            }),
            // Far-away phone geocoded sensor must NOT be treated as the house address
            "sensor.away_phone_geocoded_location" to ent("sensor.away_phone_geocoded_location", "99 Beach Rd, Manly NSW 2095", buildJsonObject {
                put("Sub Thoroughfare", "99")
                put("Thoroughfare", "Beach Road")
                put("Location", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(-33.7970), JsonPrimitive(151.2880))))
            }),
        )

        fun briefFor(location: String) = HouseIntelligence.leavingSoonBrief(
            events = listOf(Event(cal, "Pool: Monthly Clean", false, now.plusMinutes(30), now.plusMinutes(90), location)),
            entities = entities,
            config = cfg,
            weather = null,
            now = now,
            homeAddresses = listOf("42 Maple St, Springfield NSW 2000, Australia"),
            areaNames = listOf("Living Room", "Pool Deck"),
        )

        // Blank, placeholders, virtual meetings, generic home labels, rooms, home name, and house street address -> suppressed
        assertNull(briefFor(""))
        assertNull(briefFor("   "))
        assertNull(briefFor("TBD"))
        assertNull(briefFor("https://meet.google.com/abc-defg-hij"))
        assertNull(briefFor("Zoom"))
        assertNull(briefFor("Online"))
        assertNull(briefFor("Home"))
        assertNull(briefFor("At Home"))
        assertNull(briefFor("Home - Backyard"))
        assertNull(briefFor("The House"))
        assertNull(briefFor("Pool"))
        assertNull(briefFor("Pool Deck"))
        assertNull(briefFor("Sample Residence"))
        assertNull(briefFor("42 Maple Street, Springfield NSW 2000, Australia"))
        assertNull(briefFor("42 Maple St"))
        assertNull(briefFor("42 Maple St, Springfield"))
        assertNull(briefFor("Unit 1, 42 Maple Street"))
        assertFalse(
            HouseIntelligence.isAwayEventLocation(
                "10 Oak Avenue, Springfield",
                emptyMap(),
                AppConfig(),
                homeAddresses = listOf("10 Oak Ave, Springfield NSW 2000"),
            ),
        )

        // Real away destinations -> shown (including different street numbers, public pools, "Home Depot", away phone's location)
        assertNotNull(briefFor("142 Maple Street, Springfield"))
        assertNotNull(briefFor("88 Maple St, Springfield"))
        assertNotNull(briefFor("Olympic Park Pool"))
        assertNotNull(briefFor("Home Depot"))
        assertNotNull(briefFor("99 Beach Rd, Manly NSW 2095"))

        // Skips an earlier at-home event and picks the upcoming away event instead
        val mixed = listOf(
            Event(cal, "Pool: Deep Clean", false, now.plusMinutes(15), now.plusMinutes(45), ""),
            Event(cal, "Home Delivery", false, now.plusMinutes(20), now.plusMinutes(30), "42 Maple St"),
            Event(cal, "Dentist", false, now.plusMinutes(40), now.plusMinutes(70), "100 George St, Sydney"),
        )
        val picked = HouseIntelligence.leavingSoonBrief(mixed, entities, cfg, null, now)
        assertNotNull(picked)
        assertEquals("Dentist", picked!!.eventTitle)
        assertEquals("100 George St, Sydney", picked.location)
    }

    @Test
    fun evaluatesOneOffPromisesAndContextAwayOrder() {
        val nowMs = 500_000L
        val timed = HousePromise("p1", "Off", "light.a", "light", "turn_off", triggerKind = "at_time", triggerAtMs = 400_000L, createdAt = 100_000L)
        val sunset = HousePromise("p2", "Close", "cover.a", "cover", "close_cover", triggerKind = "sunset", createdAt = 100_000L)
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "below_horizon", buildJsonObject { put("elevation", -3.0) }),
            "person.alex" to ent("person.alex", "not_home", buildJsonObject { put("source", "device_tracker.alex") }),
        )
        assertTrue(HouseIntelligence.isPromiseDue(timed, entities, nowMs))
        assertTrue(HouseIntelligence.isPromiseDue(sunset, entities, nowMs))

        val (ordered, morphed) = HouseIntelligence.contextAdjustedOrder(listOf("scenes", "power", "security", "vehicle"), entities, isTablet = false)
        assertTrue(morphed)
        assertEquals("security", ordered.first())
    }

    @Test
    fun detectOversightsUsesHouseTimezoneInsteadOfDeviceTimezone() {
        // 2026-12-16T13:30:00Z is 2026-12-17 in Australia/Sydney (+11) vs 2026-12-16 in UTC.
        val instant = java.time.Instant.parse("2026-12-16T13:30:00Z")
        val nowMs = instant.toEpochMilli()
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon", buildJsonObject {
                put("elevation", 40.0)
                put("azimuth", 280.0)
            }),
            "weather.forecast_home" to ent("weather.forecast_home", "sunny", buildJsonObject {
                put("temperature", 31.0)
            }),
            "cover.living_blind" to ent("cover.living_blind", "open", buildJsonObject {
                put("current_position", 90)
                put("friendly_name", "Living Blind")
            }),
            "cover.dining_blind" to ent("cover.dining_blind", "open", buildJsonObject {
                put("current_position", 85)
                put("friendly_name", "Dining Blind")
            }),
        )
        val sydOversights = HouseIntelligence.detectOversights(entities, AppConfig(), null, emptyMap(), nowMs = nowMs, zone = ZoneId.of("Australia/Sydney"))
        val utcOversights = HouseIntelligence.detectOversights(entities, AppConfig(), null, emptyMap(), nowMs = nowMs, zone = ZoneId.of("UTC"))
        assertTrue("Expected sun_glare:2026-12-17 for Sydney zone", sydOversights.any { it.id == "sun_glare:2026-12-17" })
        assertTrue("Expected sun_glare:2026-12-16 for UTC zone", utcOversights.any { it.id == "sun_glare:2026-12-16" })
    }
}
