package com.houseconsole.app.core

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
import java.util.Locale

class HouseUnitsAndNorthAmericaTest {

    private fun climate(
        id: String,
        name: String,
        state: String = "cool",
        temp: Double? = 74.0,
        curTemp: Double? = 78.0,
        tempUnit: String? = "°F",
        minTemp: Double = 50.0,
        maxTemp: Double = 90.0,
        modes: List<String> = listOf("off", "cool", "heat", "dry"),
    ): Entity {
        val attrs = buildMap {
            put("friendly_name", JsonPrimitive(name))
            put("hvac_modes", JsonArray(modes.map { JsonPrimitive(it) }))
            put("min_temp", JsonPrimitive(minTemp))
            put("max_temp", JsonPrimitive(maxTemp))
            if (tempUnit != null) put("temperature_unit", JsonPrimitive(tempUnit))
            if (temp != null) put("temperature", JsonPrimitive(temp))
            if (curTemp != null) put("current_temperature", JsonPrimitive(curTemp))
        }
        return Entity(id = id, state = state, attrs = JsonObject(attrs), lastChanged = 1_700_000_000.0)
    }

    @Test
    fun `HaUnitSystem parses US Imperial, Canada metric, and Metric configs`() {
        val usJson = JsonObject(
            mapOf(
                "country" to JsonPrimitive("US"),
                "unit_system" to JsonObject(
                    mapOf(
                        "temperature" to JsonPrimitive("°F"),
                        "length" to JsonPrimitive("mi"),
                        "wind_speed" to JsonPrimitive("mph"),
                        "pressure" to JsonPrimitive("inHg"),
                        "accumulated_precipitation" to JsonPrimitive("in"),
                    ),
                ),
            ),
        )
        val us = HaUnitSystem.fromGetConfig(usJson)
        assertTrue(us.isFahrenheit)
        assertTrue(us.isImperialDistance)
        assertTrue(us.isMphWind)
        assertEquals("inHg", us.pressureUnit)
        assertEquals("in", us.precipUnit)
        assertEquals("US", us.country)

        val caJson = JsonObject(
            mapOf(
                "country" to JsonPrimitive("CA"),
                "unit_system" to JsonObject(
                    mapOf(
                        "temperature" to JsonPrimitive("°C"),
                        "length" to JsonPrimitive("km"),
                        "wind_speed" to JsonPrimitive("km/h"),
                    ),
                ),
            ),
        )
        val ca = HaUnitSystem.fromGetConfig(caJson)
        assertFalse(ca.isFahrenheit)
        assertFalse(ca.isImperialDistance)
        val caResolved = ResolvedUnitPrefs.resolve(AppConfig(), haUnitSystem = ca, deviceLocale = Locale.CANADA)
        assertFalse(caResolved.isFahrenheit)
        assertTrue(caResolved.use12HourClock)
        assertTrue(caResolved.isUsEnglish)

        // Metric HA with blank country on an en_US device must stay metric (°C & km)
        val metricBlankCountry = HaUnitSystem.fromGetConfig(
            JsonObject(
                mapOf(
                    "unit_system" to JsonObject(
                        mapOf(
                            "temperature" to JsonPrimitive("°C"),
                            "length" to JsonPrimitive("km"),
                        ),
                    ),
                ),
            ),
        )
        val resolvedBlank = ResolvedUnitPrefs.resolve(AppConfig(), haUnitSystem = metricBlankCountry, deviceLocale = Locale.US)
        assertFalse(resolvedBlank.isFahrenheit)
        assertFalse(resolvedBlank.isImperialDistance)
    }

    @Test
    fun `HouseUnits accurately converts temperatures, speeds, distances, pressures, rain, and clocks`() {
        assertEquals(68.0, HouseUnits.cToF(20.0), 0.01)
        assertEquals(20.0, HouseUnits.fToC(68.0), 0.01)
        assertEquals(18.0, HouseUnits.cDeltaToDisplay(10.0, isFahrenheit = true), 0.01)

        val usPrefs = ResolvedUnitPrefs.US_IMPERIAL
        assertEquals("72°F", HouseUnits.formatCanonicalTempC(22.22, usPrefs, decimals = 0, includeUnit = true))
        assertEquals("72°F", HouseUnits.formatEntityTemp(72.0, "°F", usPrefs, decimals = 0, includeUnit = true))
        assertEquals("62 mph", HouseUnits.formatSpeedKmh(100.0, imperial = true))
        assertEquals("62 mi", HouseUnits.formatDistanceKm(100.0, imperial = true))
        assertEquals("29.92 inHg", HouseUnits.formatPressure(1013.25, "hPa", imperial = true))
        assertEquals("1013 hPa", HouseUnits.formatPressure(29.92, "inHg", imperial = false))
        assertEquals("1.00 in", HouseUnits.formatRainMm(25.4, imperial = true))
        assertEquals("4:30 PM", HouseUnits.formatClockString("16:30", use12Hour = true))
        assertEquals("12:05 AM", HouseUnits.formatClockString("00:05", use12Hour = true))
        assertEquals("16:30", HouseUnits.formatClockString("16:30", use12Hour = false))
    }

    @Test
    fun `ClimateIntelligence handles US Fahrenheit thermostats and uses Mold spelling`() {
        val usThermostat = climate(
            id = "climate.living_room",
            name = "Living Thermostat",
            state = "off",
            temp = 74.0,
            curTemp = 78.0,
            tempUnit = "°F",
        )
        val bounds = HouseUnits.climateMinMaxStep(usThermostat, haDefaultIsF = true)
        assertEquals(50.0, bounds.first, 0.01)
        assertEquals(90.0, bounds.second, 0.01)
        assertEquals(1.0, bounds.third, 0.01)

        val boost = ClimateIntelligence.buildOverridePlan(
            entity = usThermostat,
            outsideTempC = 32.0,
            kind = ClimateIntelligence.KIND_BOOST,
            durationMinutes = 60,
            nowMs = 1_700_000_000_000L,
            haIsFahrenheit = true,
            unitPrefs = ResolvedUnitPrefs.US_IMPERIAL,
        )
        assertNotNull(boost)
        assertEquals("cool", boost!!.override.targetMode)
        val targetF = boost.override.targetTemp!!
        assertTrue("Expected Fahrenheit cool target between 65 and 73, got $targetF", targetF in 65.0..73.0)

        val bath = Area(id = "bath", name = "Master Bath", floor = "Ground")
        val hum = Entity(
            id = "sensor.bath_humidity",
            state = "82",
            attrs = JsonObject(
                mapOf(
                    "friendly_name" to JsonPrimitive("Bath Humidity"),
                    "device_class" to JsonPrimitive("humidity"),
                    "unit_of_measurement" to JsonPrimitive("%"),
                ),
            ),
            lastChanged = 1_700_000_000.0,
        )
        val temp = Entity(
            id = "sensor.bath_temperature",
            state = "71.6",
            attrs = JsonObject(
                mapOf(
                    "friendly_name" to JsonPrimitive("Bath Temperature"),
                    "device_class" to JsonPrimitive("temperature"),
                    "unit_of_measurement" to JsonPrimitive("°F"),
                ),
            ),
            lastChanged = 1_700_000_000.0,
        )
        val risks = ClimateIntelligence.assessRoomMouldRisks(
            config = AppConfig(),
            entities = mapOf(hum.id to hum, temp.id to temp),
            areas = listOf(bath),
            areaOf = mapOf(hum.id to "bath", temp.id to "bath"),
            haIsFahrenheit = true,
            unitPrefs = ResolvedUnitPrefs.US_IMPERIAL,
        )
        assertEquals(1, risks.size)
        assertEquals(22.0, risks[0].tempC, 0.2)
        assertEquals(ClimateIntelligence.MouldSeverity.HIGH, risks[0].severity)
        assertTrue(risks[0].reason.contains("mold", ignoreCase = true))
        assertEquals("Mold", HouseStrings.moldWord(ResolvedUnitPrefs.US_IMPERIAL, capitalized = true))
        assertEquals("Mould", HouseStrings.moldWord(ResolvedUnitPrefs.METRIC, capitalized = true))
        assertEquals("Color", HouseStrings.colorWord(ResolvedUnitPrefs.US_IMPERIAL, capitalized = true))
        assertEquals("Colour", HouseStrings.colorWord(ResolvedUnitPrefs.METRIC, capitalized = true))
    }

    @Test
    fun `TariffPresets includes North America TOU, CA NEM 3_0, and Canada presets`() {
        val ids = TariffPresets.ALL.map { it.id }.toSet()
        assertTrue("us_flat" in ids)
        assertTrue("us_tou" in ids)
        assertTrue("ca_nem3" in ids)
        assertTrue("canada_tou" in ids)

        val nem3 = TariffPresets.ALL.first { it.id == "ca_nem3" }
        assertEquals("$", nem3.currencySymbol)
        assertTrue(nem3.useTou)
        assertTrue(nem3.importWindows.any { it.ratePerKwh >= 0.50 })
        assertTrue(nem3.exportWindows.isNotEmpty())
    }
}
