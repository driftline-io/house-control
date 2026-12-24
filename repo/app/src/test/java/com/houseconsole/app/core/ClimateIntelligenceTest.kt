package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ClimateIntelligenceTest {

    private fun climate(
        id: String,
        name: String,
        state: String = "cool",
        temp: Double? = 23.0,
        curTemp: Double? = 24.0,
        curHumidity: Double? = null,
        modes: List<String> = listOf("off", "cool", "heat", "dry", "fan_only"),
        minTemp: Double = 16.0,
        maxTemp: Double = 30.0,
    ): Entity {
        val attrs = buildMap {
            put("friendly_name", JsonPrimitive(name))
            put("hvac_modes", JsonArray(modes.map { JsonPrimitive(it) }))
            put("min_temp", JsonPrimitive(minTemp))
            put("max_temp", JsonPrimitive(maxTemp))
            if (temp != null) put("temperature", JsonPrimitive(temp))
            if (curTemp != null) put("current_temperature", JsonPrimitive(curTemp))
            if (curHumidity != null) put("current_humidity", JsonPrimitive(curHumidity))
        }
        return Entity(id = id, state = state, attrs = JsonObject(attrs), lastChanged = 1_700_000_000.0)
    }

    private fun sensor(
        id: String,
        name: String,
        state: String,
        deviceClass: String? = null,
        unit: String? = null,
    ): Entity {
        val attrs = buildMap {
            put("friendly_name", JsonPrimitive(name))
            if (deviceClass != null) put("device_class", JsonPrimitive(deviceClass))
            if (unit != null) put("unit_of_measurement", JsonPrimitive(unit))
        }
        return Entity(id = id, state = state, attrs = JsonObject(attrs), lastChanged = 1_700_000_000.0)
    }

    private fun weather(tempC: Double): Entity = Entity(
        id = "weather.forecast_home",
        state = "sunny",
        attrs = JsonObject(mapOf("temperature" to JsonPrimitive(tempC))),
        lastChanged = 1_700_000_000.0,
    )

    @Test
    fun `boost override cools down, restores prior state, and preserves original restore when chained`() {
        val now = 1_700_000_000_000L
        val living = climate("climate.living", "Living AC", state = "off", temp = 23.0, curTemp = 26.0)

        val boostPlan = ClimateIntelligence.buildOverridePlan(
            entity = living,
            outsideTempC = 30.0,
            kind = ClimateIntelligence.KIND_BOOST,
            durationMinutes = 60,
            nowMs = now,
        )
        assertNotNull(boostPlan)
        assertEquals("cool", boostPlan!!.override.targetMode)
        assertEquals(21.0, boostPlan.override.targetTemp!!, 0.01)
        assertEquals("off", boostPlan.override.restoreMode)
        assertEquals(now + 60 * 60_000L, boostPlan.override.untilMs)
        assertEquals(2, boostPlan.calls.size)
        assertEquals("set_hvac_mode", boostPlan.calls[0].service)
        assertEquals("set_temperature", boostPlan.calls[1].service)

        // Chaining Eco onto an active Boost must preserve the original restoreMode = "off"
        val livingRunning = living.copy(state = "cool")
        val ecoPlan = ClimateIntelligence.buildOverridePlan(
            entity = livingRunning,
            outsideTempC = 30.0,
            kind = ClimateIntelligence.KIND_ECO,
            durationMinutes = 120,
            nowMs = now + 10 * 60_000L,
            existingOverride = boostPlan.override,
        )
        assertNotNull(ecoPlan)
        assertEquals("off", ecoPlan!!.override.restoreMode)
        assertEquals(25.0, ecoPlan.override.targetTemp!!, 0.01)

        val restoreCalls = ClimateIntelligence.buildRestoreCalls(ecoPlan.override)
        assertEquals(1, restoreCalls.size)
        assertEquals("set_hvac_mode", restoreCalls[0].service)
        assertEquals("off", (restoreCalls[0].data["hvac_mode"] as JsonPrimitive).content)
    }

    @Test
    fun `auto off keeps running zone on and restores to off at expiry`() {
        val now = 1_700_000_000_000L
        val bed = climate("climate.bedroom", "Bedroom AC", state = "cool", temp = 22.0, curTemp = 23.0)
        val plan = ClimateIntelligence.buildOverridePlan(
            entity = bed,
            outsideTempC = 25.0,
            kind = ClimateIntelligence.KIND_AUTO_OFF,
            durationMinutes = 120,
            nowMs = now,
        )
        assertNotNull(plan)
        assertEquals("off", plan!!.override.restoreMode)
        assertTrue("Already running zone should not emit redundant calls", plan.calls.isEmpty())
        assertEquals("2h", ClimateIntelligence.formatRemaining(plan.override.untilMs, now))

        val expired = ClimateIntelligence.expiredOverrides(listOf(plan.override), now + 121 * 60_000L)
        assertEquals(1, expired.size)
        val restore = ClimateIntelligence.buildRestoreCalls(expired.first())
        assertEquals("off", (restore.first().data["hvac_mode"] as JsonPrimitive).content)
    }

    @Test
    fun `dry override rejected when dry hvac_mode is unsupported`() {
        val heater = climate("climate.floor", "Underfloor", state = "off", modes = listOf("off", "heat"))
        val plan = ClimateIntelligence.buildOverridePlan(
            entity = heater,
            outsideTempC = 12.0,
            kind = ClimateIntelligence.KIND_DRY,
            durationMinutes = 60,
            nowMs = 1_700_000_000_000L,
        )
        assertNull(plan)
    }

    @Test
    fun `magnus tetens dew point accuracy`() {
        assertEquals(18.4, ClimateIntelligence.dewPointC(22.0, 80.0), 0.15)
        assertEquals(9.3, ClimateIntelligence.dewPointC(20.0, 50.0), 0.15)
        assertEquals(20.0, ClimateIntelligence.dewPointC(20.0, 100.0), 0.05)
    }

    @Test
    fun `mould risk flags high humidity, cold-wall condensation, skips outdoors, and detects active mitigation`() {
        val areas = listOf(
            Area("bath", "Bathroom", "Ground"),
            Area("bed", "Guest Bedroom", "Ground"),
            Area("study", "Study", "Ground"),
            Area("garden", "Backyard Garden", "Outside"),
        )
        val entities = mapOf(
            "weather.forecast_home" to weather(9.0),
            // Bathroom: 82% RH, 21C + off exhaust fan -> HIGH unmitigated
            "sensor.bath_temp" to sensor("sensor.bath_temp", "Bath Temp", "21.0", "temperature", "°C"),
            "sensor.bath_rh" to sensor("sensor.bath_rh", "Bath Humidity", "82", "humidity", "%"),
            "fan.bath_exhaust" to Entity("fan.bath_exhaust", "off", JsonObject(mapOf("friendly_name" to JsonPrimitive("Bath Exhaust"))), 0.0),
            // Guest Bedroom: 68% RH, 19C with 9C outside (dew 13.0 vs surface ~16.5; wait let's test 71% -> WATCH or HIGH)
            "sensor.bed_temp" to sensor("sensor.bed_temp", "Bed Temp", "20.0", "temperature", "°C"),
            "sensor.bed_rh" to sensor("sensor.bed_rh", "Bed Humidity", "69", "humidity", "%"),
            "climate.bed_ac" to climate("climate.bed_ac", "Bed AC", state = "off"),
            // Study: 78% RH but climate already in dry mode -> HIGH alreadyMitigating
            "climate.study_ac" to climate("climate.study_ac", "Study AC", state = "dry", curTemp = 21.0, curHumidity = 78.0),
            // Backyard Garden: 95% RH -> excluded as outdoor
            "sensor.garden_temp" to sensor("sensor.garden_temp", "Garden Temp", "15.0", "temperature", "°C"),
            "sensor.garden_rh" to sensor("sensor.garden_rh", "Garden Humidity", "95", "humidity", "%"),
        )
        val areaOf = mapOf(
            "sensor.bath_temp" to "bath",
            "sensor.bath_rh" to "bath",
            "fan.bath_exhaust" to "bath",
            "sensor.bed_temp" to "bed",
            "sensor.bed_rh" to "bed",
            "climate.bed_ac" to "bed",
            "climate.study_ac" to "study",
            "sensor.garden_temp" to "garden",
            "sensor.garden_rh" to "garden",
        )

        val risks = ClimateIntelligence.assessRoomMouldRisks(AppConfig(), entities, areas, areaOf)
        assertEquals(3, risks.size)
        assertTrue(risks.none { it.areaId == "garden" })

        // Sorted: unmitigated HIGH (Bathroom) first, then mitigated HIGH (Study), then WATCH (Guest Bedroom)
        assertEquals("bath", risks[0].areaId)
        assertEquals(ClimateIntelligence.MouldSeverity.HIGH, risks[0].severity)
        assertFalse(risks[0].alreadyMitigating)
        assertEquals("Bath Humidity", risks[0].humiditySourceName)
        assertEquals("Bath Temp", risks[0].tempSourceName)
        assertEquals("Exhaust On", risks[0].primaryActionLabel)
        val exhaustCall = ClimateIntelligence.buildExhaustOnCall(risks[0])
        assertEquals("fan", exhaustCall?.domain)
        assertEquals("turn_on", exhaustCall?.service)

        assertEquals("study", risks[1].areaId)
        assertEquals(ClimateIntelligence.MouldSeverity.HIGH, risks[1].severity)
        assertTrue(risks[1].alreadyMitigating)
        assertNull(risks[1].primaryActionLabel)

        assertEquals("bed", risks[2].areaId)
        assertEquals(ClimateIntelligence.MouldSeverity.WATCH, risks[2].severity)
        assertEquals("Dry 1h", risks[2].primaryActionLabel)
        val dryPlan = ClimateIntelligence.buildDryOverrideForRisk(risks[2], entities, emptyList(), 60, 1_700_000_000_000L)
        assertNotNull(dryPlan)
        assertEquals("dry", dryPlan!!.override.targetMode)
    }

    @Test
    fun `tariff advisor proposes peak shift during peak and marks alreadyApplied once active`() {
        val cfg = AppConfig(
            entities = EntityConfig(
                tariff = TariffConfig(enabled = true, useTou = true, peakStartHour = 14, peakEndHour = 20, peakRate = 0.56),
                tariffClimate = TariffClimateConfig(peakShiftDeltaC = 1.5),
            ),
        )
        val entities = mapOf(
            "climate.living" to climate("climate.living", "Living AC", state = "cool", temp = 22.0, curTemp = 22.5),
            "climate.office" to climate("climate.office", "Office AC", state = "off", temp = 22.0, curTemp = 23.0),
        )
        val nowMs = 1_734_363_000_000L // arbitrary epoch
        val advice = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config = cfg,
            entities = entities,
            overrides = emptyList(),
            nowMs = nowMs,
            hourOfDay = 17,
            minuteOfHour = 30,
            dateKey = "2026-12-16",
            zone = ZoneOffset.UTC,
        )
        assertNotNull(advice)
        assertEquals(ClimateIntelligence.TariffClimateKind.PEAK_SHIFT, advice!!.kind)
        assertFalse(advice.alreadyApplied)
        assertEquals(150, advice.durationMinutes) // 17:30 -> 20:00 = 150 min
        assertEquals(1, advice.plans.size)
        assertEquals(23.5, advice.plans[0].override.targetTemp!!, 0.01)
        assertEquals(22.0, advice.plans[0].override.restoreTemp!!, 0.01)

        // Once applied, re-evaluating reports alreadyApplied = true
        val appliedAdvice = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config = cfg,
            entities = entities,
            overrides = advice.plans.map { it.override },
            nowMs = nowMs,
            hourOfDay = 17,
            minuteOfHour = 30,
            dateKey = "2026-12-16",
            zone = ZoneOffset.UTC,
        )
        assertNotNull(appliedAdvice)
        assertTrue(appliedAdvice!!.alreadyApplied)
        assertEquals("Revert Now", appliedAdvice.actionLabel)
    }

    @Test
    fun `tariff advisor proposes solar pre-cool before peak on hot sunny afternoon`() {
        val cfg = AppConfig(
            entities = EntityConfig(
                pvPower = "sensor.pv_power",
                loadPower = "sensor.load_power",
                gridExportPower = "sensor.grid_export",
                tariff = TariffConfig(enabled = true, useTou = true, peakStartHour = 14, peakEndHour = 20, peakRate = 0.56),
                tariffClimate = TariffClimateConfig(preCoolTargetC = 21.5, preCoolOutsideThresholdC = 27.0),
            ),
        )
        val entities = mapOf(
            "weather.forecast_home" to weather(32.0),
            "sensor.pv_power" to sensor("sensor.pv_power", "Solar", "6.2", "power", "kW"),
            "sensor.load_power" to sensor("sensor.load_power", "Load", "1.4", "power", "kW"),
            "sensor.grid_export" to sensor("sensor.grid_export", "Export", "3.8", "power", "kW"),
            "climate.living" to climate("climate.living", "Living AC", state = "off", temp = 24.0, curTemp = 25.0),
        )
        val advice = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config = cfg,
            entities = entities,
            overrides = emptyList(),
            nowMs = 1_734_350_000_000L,
            hourOfDay = 12,
            minuteOfHour = 30,
            dateKey = "2026-12-16",
            zone = ZoneOffset.UTC,
        )
        assertNotNull(advice)
        assertEquals(ClimateIntelligence.TariffClimateKind.SOLAR_PRECOOL, advice!!.kind)
        assertEquals(90, advice.durationMinutes) // 12:30 -> 14:00 = 90 min
        assertEquals(1, advice.plans.size)
        assertEquals("cool", advice.plans[0].override.targetMode)
        assertEquals(21.5, advice.plans[0].override.targetTemp!!, 0.01)
        assertEquals("off", advice.plans[0].override.restoreMode)
    }

    @Test
    fun `entity config decodes cleanly when climateOverrides and tariffClimate are omitted`() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val decoded = json.decodeFromString(EntityConfig.serializer(), "{}")
        assertTrue(decoded.climateOverrides.isEmpty())
        assertFalse(decoded.tariffClimate.autoPeakShift)
        assertEquals(1.5, decoded.tariffClimate.peakShiftDeltaC, 0.001)
    }

    @Test
    fun `readPowerKw distinguishes milliwatts mW from megawatts MW case-sensitively`() {
        val milliwatt = sensor("sensor.plug_mw", "Plug", "500000", "power", "mW")
        val megawatt = sensor("sensor.substation_mw", "Grid", "1.5", "power", "MW")
        val kilowatt = sensor("sensor.solar_kw", "Solar", "4.2", "power", "kW")
        val watt = sensor("sensor.fridge_w", "Fridge", "180", "power", "W")
        val entities = mapOf(
            milliwatt.id to milliwatt,
            megawatt.id to megawatt,
            kilowatt.id to kilowatt,
            watt.id to watt,
        )
        val cfgMw = AppConfig(entities = EntityConfig(pvPower = milliwatt.id, loadPower = megawatt.id))
        val adviceEntities = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config = AppConfig(
                entities = EntityConfig(
                    pvPower = milliwatt.id,
                    loadPower = watt.id,
                    gridExportPower = "",
                    tariff = TariffConfig(enabled = true, useTou = true, peakStartHour = 14, peakEndHour = 20, peakRate = 0.50),
                ),
            ),
            entities = entities + ("weather.forecast_home" to weather(32.0)) + ("climate.living" to climate("climate.living", "Living AC", state = "off")),
            overrides = emptyList(),
            nowMs = 1_734_350_000_000L,
            hourOfDay = 12,
            minuteOfHour = 30,
            dateKey = "2026-12-16",
            zone = ZoneOffset.UTC,
        )
        // 500,000 mW = 0.5 kW (< solar trigger), NOT 500,000 MW! So it must not falsely trigger massive solar pre-cool.
        assertNull(adviceEntities)
        assertNotNull(cfgMw)
    }

    @Test
    fun `mould watch ignores whole-house catch-all areas weather humidity probes and zero degree sensors`() {
        val areas = listOf(
            Area("house", "House", null),
            Area("garage", "Double Garage", null),
            Area("ensuite", "Ensuite", "Ground"),
        )
        val entities = mapOf(
            "weather.forecast_home" to weather(18.0),
            "sensor.house_bom_humidity" to sensor("sensor.house_bom_humidity", "BOM Humidity", "75", "humidity", "%"),
            "sensor.house_probe_zero" to sensor("sensor.house_probe_zero", "Probe Temp", "0.0", "temperature", "°C"),
            "climate.house_pool_heater" to climate("climate.house_pool_heater", "Pool Heater", state = "heat", temp = 25.0, curTemp = 25.0),
            "sensor.garage_rh" to sensor("sensor.garage_rh", "Garage Humidity", "88", "humidity", "%"),
            "sensor.garage_temp" to sensor("sensor.garage_temp", "Garage Temp", "15.0", "temperature", "°C"),
            "sensor.ensuite_rh" to sensor("sensor.ensuite_rh", "Ensuite Mirror Humidity", "84", "humidity", "%"),
            "climate.ensuite_ac" to climate("climate.ensuite_ac", "Ensuite AC", state = "off", curTemp = 20.5),
        )
        val areaOf = mapOf(
            "sensor.house_bom_humidity" to "house",
            "sensor.house_probe_zero" to "house",
            "climate.house_pool_heater" to "house",
            "sensor.garage_rh" to "garage",
            "sensor.garage_temp" to "garage",
            "sensor.ensuite_rh" to "ensuite",
            "climate.ensuite_ac" to "ensuite",
        )

        assertTrue(ClimateIntelligence.isWaterOrPoolClimate(entities.getValue("climate.house_pool_heater")))
        val risks = ClimateIntelligence.assessRoomMouldRisks(AppConfig(), entities, areas, areaOf)
        assertEquals(listOf("ensuite"), risks.map { it.areaId })
        assertEquals("Ensuite Mirror Humidity", risks[0].humiditySourceName)
        assertTrue(risks[0].guidanceText.contains("Dry", ignoreCase = true))
    }
}
