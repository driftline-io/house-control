package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerBreakdownTest {

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap())) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = 0.0)

    @Test
    fun `combines measured sensors and zero-hardware estimates without double counting`() {
        val cfg = AppConfig(
            entities = EntityConfig(
                pvPower = "sensor.inverter_pv_power",
                loadPower = "sensor.inverter_house_load",
                evs = listOf(EvConfig(name = "EV Charger", power = "sensor.ev_charger_power")),
                poolPump = "switch.pool_pump",
            ),
        )
        val entities = mapOf(
            // Aggregates that must be excluded
            "sensor.inverter_pv_power" to ent("sensor.inverter_pv_power", "4.5", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "kW"); put("friendly_name", "Solar PV")
            }),
            "sensor.inverter_house_load" to ent("sensor.inverter_house_load", "5.0", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "kW"); put("friendly_name", "House Load")
            }),
            // Measured EV charger (kW)
            "sensor.ev_charger_power" to ent("sensor.ev_charger_power", "2.2", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "kW"); put("friendly_name", "EV Charger Power")
            }),
            // Measured smart plug (W)
            "sensor.server_rack_power" to ent("sensor.server_rack_power", "180", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Server Rack Power")
            }),
            // Measured light via virtual power sensor (should suppress estimate for light.desk_lamp)
            "sensor.desk_lamp_power" to ent("sensor.desk_lamp_power", "14", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Desk Lamp Power")
            }),
            "light.desk_lamp" to ent("light.desk_lamp", "on", buildJsonObject {
                put("friendly_name", "Desk Lamp"); put("brightness", 255)
            }),
            // Unmeasured active devices (zero-hardware estimates)
            "climate.living_room" to ent("climate.living_room", "cool", buildJsonObject {
                put("friendly_name", "Living Room AC"); put("hvac_action", "cooling")
            }),
            "switch.pool_pump" to ent("switch.pool_pump", "on", buildJsonObject {
                put("friendly_name", "Pool Pump")
            }),
            "light.kitchen" to ent("light.kitchen", "on", buildJsonObject {
                put("friendly_name", "Kitchen"); put("brightness", 255)
            }),
            "media_player.living_tv" to ent("media_player.living_tv", "playing", buildJsonObject {
                put("friendly_name", "Living Room TV")
            }),
        )

        val result = PowerBreakdown.compute(cfg, entities, totalHouseWatts = 5000.0)

        // Measured: Tesla 2200W + Server Rack 180W + Desk Lamp 14W = 2394W
        assertEquals(2394.0, result.measuredWatts, 0.5)
        // Estimated: Living Room AC 1500W + Pool Pump 750W + Kitchen Light 12W + Living Room TV 110W = 2372W
        // (Desk Lamp must NOT be double-counted as an estimate!)
        assertEquals(2372.0, result.estimatedWatts, 0.5)
        // Untracked: 5000 - 2394 - 2372 = 234W
        assertEquals(234.0, result.untrackedWatts, 0.5)
        assertTrue(result.consumers.none { it.key == "est:light.desk_lamp" })
        assertTrue(result.consumers.any { it.key == "ev:sensor.ev_charger_power" && it.watts == 2200.0 })
    }

    @Test
    fun `groups multiple active lights into one expandable consumer`() {
        val entities = mapOf(
            "light.a" to ent("light.a", "on", buildJsonObject { put("friendly_name", "Light A"); put("brightness", 255) }),
            "light.b" to ent("light.b", "on", buildJsonObject { put("friendly_name", "Light B"); put("brightness", 128) }),
            "light.c" to ent("light.c", "off", buildJsonObject { put("friendly_name", "Light C") }),
        )
        val result = PowerBreakdown.compute(AppConfig(), entities, totalHouseWatts = 500.0)
        assertEquals(1, result.consumers.size)
        val group = result.consumers.first()
        assertEquals("est:lights_group", group.key)
        assertEquals(2, group.children.size)
        assertEquals(PowerSource.Estimated, group.source)
        assertTrue(group.watts > 15.0 && group.watts < 25.0)
    }

    @Test
    fun `applies custom wattage overrides and hides ignored entities`() {
        val cfg = AppConfig(
            entities = EntityConfig(
                powerOverrides = mapOf("climate.ducted" to 3200.0),
                hiddenPowerEntities = listOf("sensor.noisy_plug_power"),
            ),
        )
        val entities = mapOf(
            "climate.ducted" to ent("climate.ducted", "cool", buildJsonObject {
                put("friendly_name", "Ducted AC"); put("hvac_action", "cooling")
            }),
            "sensor.noisy_plug_power" to ent("sensor.noisy_plug_power", "250", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Noisy Plug")
            }),
        )
        val result = PowerBreakdown.compute(cfg, entities, totalHouseWatts = 4000.0)
        assertEquals(1, result.consumers.size)
        val ac = result.consumers.first()
        assertEquals(3200.0, ac.watts, 0.1)
        assertTrue(ac.calibrated)
        assertEquals(800.0, result.untrackedWatts, 0.1)
    }

    @Test
    fun `tariff calculator resolves ToU periods and daily net cost`() {
        val tou = TariffConfig(
            useTou = true,
            peakRate = 0.52,
            shoulderRate = 0.30,
            offPeakRate = 0.18,
            peakStartHour = 14,
            peakEndHour = 20,
            offPeakStartHour = 22,
            offPeakEndHour = 7,
            feedInRate = 0.05,
            dailySupply = 1.20,
        )
        assertEquals("Peak", TariffCalculator.currentPeriod(tou, 17).label)
        assertEquals("Off-Peak", TariffCalculator.currentPeriod(tou, 23).label)
        assertEquals("Off-Peak", TariffCalculator.currentPeriod(tou, 3).label)
        assertEquals("Shoulder", TariffCalculator.currentPeriod(tou, 10).label)

        // Flat rate net cost: 10 kWh * $0.34 - 20 kWh * $0.05 + $1.15 = $3.40 - $1.00 + $1.15 = $3.55
        val flat = TariffConfig(useTou = false, flatRate = 0.34, feedInRate = 0.05, dailySupply = 1.15)
        assertEquals(3.55, TariffCalculator.dailyNetCost(10.0, 20.0, flat), 0.01)
        // Solar savings: 30 kWh PV, 20 kWh exported => 10 self-used * 0.34 + 20 * 0.05 = $4.40
        assertEquals(4.40, TariffCalculator.solarSavingsToday(30.0, 20.0, flat), 0.01)

        // Custom import + export windows (including overnight wrap & evening peak export bonus)
        val custom = TariffConfig(
            importWindows = listOf(
                TariffWindow("Free EV", 11, 14, 0.00),
                TariffWindow("Peak", 15, 21, 0.58),
                TariffWindow("Night", 22, 7, 0.15),
            ),
            exportWindows = listOf(
                TariffWindow("Evening FiT", 17, 20, 0.14),
                TariffWindow("Day FiT", 7, 17, 0.03),
            ),
            flatRate = 0.30,
            feedInRate = 0.02,
        )
        assertEquals("Free EV", TariffCalculator.currentPeriod(custom, 12).label)
        assertEquals(0.00, TariffCalculator.currentPeriod(custom, 12).ratePerKwh, 0.001)
        assertEquals("Peak", TariffCalculator.currentPeriod(custom, 18).label)
        assertEquals(0.58, TariffCalculator.currentPeriod(custom, 18).ratePerKwh, 0.001)
        assertEquals("Night", TariffCalculator.currentPeriod(custom, 2).label)
        assertEquals(0.15, TariffCalculator.currentPeriod(custom, 2).ratePerKwh, 0.001)
        assertEquals("Evening FiT", TariffCalculator.currentExportPeriod(custom, 18).label)
        assertEquals(0.14, TariffCalculator.currentExportPeriod(custom, 18).ratePerKwh, 0.001)
        assertEquals("Day FiT", TariffCalculator.currentExportPeriod(custom, 10).label)
        assertEquals(0.03, TariffCalculator.currentExportPeriod(custom, 10).ratePerKwh, 0.001)

        // Exact hour-by-hour net cost with $0 free window + evening-only FiT:
        // 12pm: 10 kWh import @ $0.00 + 4 kWh export @ $0.00 = $0.00
        // 6pm: 1 kWh import @ $0.60 + 5 kWh export @ $0.10 = +$0.60 - $0.50 = +$0.10
        // Daily supply $1.34 => total = $1.44
        val freeWindowPlan = TariffConfig(
            importWindows = listOf(
                TariffWindow("Off-Peak", 11, 14, 0.00),
                TariffWindow("Peak", 15, 21, 0.60),
            ),
            exportWindows = listOf(
                TariffWindow("Evening FiT", 17, 21, 0.10),
            ),
            flatRate = 0.375,
            feedInRate = 0.00,
            dailySupply = 1.34,
        )
        val slices = listOf(
            HourlyEnergySlice(hour = 12, gridInKwh = 10.0, gridOutKwh = 4.0, solarKwh = 6.0),
            HourlyEnergySlice(hour = 18, gridInKwh = 1.0, gridOutKwh = 5.0, solarKwh = 5.0),
        )
        assertEquals(1.44, TariffCalculator.dailyNetCostHourly(slices, freeWindowPlan), 0.01)
    }

    @Test
    fun evChargingPowerOnlyCountedWhenAtHome() {
        val evCfg = EvConfig(
            name = "EV",
            prefix = "ev_",
            power = "sensor.ev_charging_power",
            charging = "sensor.ev_charging",
            location = "device_tracker.ev_location",
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                loadPower = "sensor.house_load",
                evs = listOf(evCfg),
            ),
        )
        val base = mapOf(
            "sensor.house_load" to ent("sensor.house_load", "8.0", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.ev_charging_power" to ent("sensor.ev_charging_power", "7.0", buildJsonObject {
                put("unit_of_measurement", "kW"); put("device_class", "power")
            }),
            "sensor.ev_charging" to ent("sensor.ev_charging", "charging"),
        )

        val atHome = PowerBreakdown.compute(
            config = cfg,
            entities = base + ("device_tracker.ev_location" to ent("device_tracker.ev_location", "home")),
            totalHouseWatts = 8000.0,
        )
        assertTrue(atHome.consumers.any { it.category == PowerCategory.Ev && it.watts == 7000.0 })

        val away = PowerBreakdown.compute(
            config = cfg,
            entities = base + ("device_tracker.ev_location" to ent("device_tracker.ev_location", "not_home")),
            totalHouseWatts = 1000.0,
        )
        assertTrue(away.consumers.none { it.category == PowerCategory.Ev || it.entityId == "sensor.ev_charging_power" })
    }

    @Test
    fun powerDependenciesGateEstimatedConsumersUntilRequiredEntityIsActive() {
        val cfg = AppConfig(
            entities = EntityConfig(
                poolHeater = "climate.pool_heater",
                powerDependencies = mapOf("climate.pool_heater" to "switch.pool_chlorinator"),
            ),
        )
        val heaterOn = ent("climate.pool_heater", "heat", buildJsonObject {
            put("friendly_name", "Pool Heater")
            put("hvac_action", "heating")
        })

        // Chlorinator off -> pool heater counts as 0 W
        val offRes = PowerBreakdown.compute(
            config = cfg,
            entities = mapOf(
                "climate.pool_heater" to heaterOn,
                "switch.pool_chlorinator" to ent("switch.pool_chlorinator", "off"),
            ),
            totalHouseWatts = 1000.0,
        )
        assertTrue(offRes.consumers.none { it.entityId == "climate.pool_heater" })

        // Chlorinator on -> pool heater counts normally
        val onRes = PowerBreakdown.compute(
            config = cfg,
            entities = mapOf(
                "climate.pool_heater" to heaterOn,
                "switch.pool_chlorinator" to ent("switch.pool_chlorinator", "on"),
            ),
            totalHouseWatts = 3500.0,
        )
        assertTrue(onRes.consumers.any { it.entityId == "climate.pool_heater" && it.watts == 2400.0 })

        // Numeric sensor dependency (e.g. chlorinator output %): 0 -> inactive, 80 -> active
        assertFalse(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_output", "0")))
        assertTrue(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_output", "80")))
        assertFalse(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_status", "Idle")))
        assertTrue(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_status", "Running")))
    }

    @Test
    fun evConsideredHomeWhenParkedWithin100mOfHouse() {
        val ev = EvConfig(name = "EV", prefix = "ev_", location = "device_tracker.ev_location")
        val home = ent("zone.home", "0", buildJsonObject {
            put("latitude", -33.8688)
            put("longitude", 151.2093)
        })
        // ~45 m north of zone.home, parked (shift P, speed 0), tracker says not_home -> still home!
        val nearParked = mapOf(
            "zone.home" to home,
            "device_tracker.ev_location" to ent("device_tracker.ev_location", "not_home", buildJsonObject {
                put("latitude", -33.8684)
                put("longitude", 151.2093)
            }),
            "sensor.ev_shift_state" to ent("sensor.ev_shift_state", "P"),
            "sensor.ev_speed" to ent("sensor.ev_speed", "0"),
        )
        assertTrue(EntityResolver.isEvAtHome(ev, nearParked))

        // Same 45 m spot, but actively driving (shift D / speed 30) -> NOT home!
        val nearMoving = nearParked + ("sensor.ev_shift_state" to ent("sensor.ev_shift_state", "D"))
        assertFalse(EntityResolver.isEvAtHome(ev, nearMoving))

        val nearSpeeding = nearParked + ("sensor.ev_speed" to ent("sensor.ev_speed", "25"))
        assertFalse(EntityResolver.isEvAtHome(ev, nearSpeeding))

        // ~250 m away, parked -> NOT home!
        val farParked = nearParked + (
            "device_tracker.ev_location" to ent("device_tracker.ev_location", "not_home", buildJsonObject {
                put("latitude", -33.8710)
                put("longitude", 151.2093)
            })
        )
        assertFalse(EntityResolver.isEvAtHome(ev, farParked))

        // Driving status threshold: <= 2 km/h is not driving, > 2 km/h is driving
        assertFalse(EntityResolver.isEvDriving(ev, nearParked + ("sensor.ev_speed" to ent("sensor.ev_speed", "2"))))
        assertTrue(EntityResolver.isEvDriving(ev, nearParked + ("sensor.ev_speed" to ent("sensor.ev_speed", "3"))))
    }
}
