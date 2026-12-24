package com.houseconsole.app.assistant

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.CircadianConfig
import com.houseconsole.app.core.EnergyAutoJob
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.TariffConfig
import com.houseconsole.app.core.TariffWindow
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SuperHomeEnginesTest {

    private val zone = ZoneId.of("UTC")
    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap()), lastChangedSec: Double = 1000.0) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = lastChangedSec)

    @Test
    fun naturalFlowParserBuildsStructuredWhenAndThenFlow() {
        val ents = mapOf(
            "cover.west_blind" to ent("cover.west_blind", "open", buildJsonObject { put("friendly_name", "West Blind") }),
            "light.porch" to ent("light.porch", "off", buildJsonObject { put("friendly_name", "Porch Light") }),
        )
        val f1 = NaturalFlowParser.parse("Close the west blinds when it's over 30° and sunny", ents)
        assertNotNull(f1)
        assertEquals("temp_above", f1!!.triggerKind)
        assertEquals("30", f1.triggerValue)
        assertEquals("sun_up", f1.conditionKind)
        assertEquals("close_cover", f1.actionKind)
        assertEquals("cover.west_blind", f1.actionEntityId)

        val f2 = NaturalFlowParser.parse("Turn on porch light at sunset if nobody is home", ents)
        assertNotNull(f2)
        assertEquals("sunset", f2!!.triggerKind)
        assertEquals("everyone_away", f2.conditionKind)
        assertEquals("turn_on", f2.actionKind)
        assertEquals("light.porch", f2.actionEntityId)

        val haJson = NaturalFlowParser.toHaAutomationJson(f2, AppConfig(), ents)
        assertEquals(f2.name, (haJson["alias"] as JsonPrimitive).content)
    }

    @Test
    fun flowEngineFiresOnRisingEdgeAndHonorsCondition() {
        val engine = FlowEngine()
        val flow = HouseFlow(
            id = "f1",
            name = "Porch on at sunset when away",
            triggerKind = "sunset",
            conditionKind = "everyone_away",
            actionKind = "turn_on",
            actionEntityId = "light.porch",
        )
        val now = ZonedDateTime.of(2026, 12, 6, 19, 30, 0, 0, zone)
        val base = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon"),
            "person.alex" to ent("person.alex", "not_home", buildJsonObject { put("source", "device_tracker.alex") }),
            "light.porch" to ent("light.porch", "off"),
        )
        // Tick 1 primes baseline -> no fire
        assertTrue(engine.evaluate(listOf(flow), base, AppConfig(), now).isEmpty())
        // Tick 2 sun drops below horizon while everyone away -> fires!
        val fired = engine.evaluate(listOf(flow), base + ("sun.sun" to ent("sun.sun", "below_horizon")), AppConfig(), now.plusMinutes(1))
        assertEquals(1, fired.size)
        assertEquals("light.porch", fired.first().calls.first().entityId)
        // Tick 3 stays below horizon -> no duplicate fire
        assertTrue(engine.evaluate(listOf(flow), base + ("sun.sun" to ent("sun.sun", "below_horizon")), AppConfig(), now.plusMinutes(2)).isEmpty())
    }

    @Test
    fun circadianEngineShiftsKelvinAndYieldsOnManualOverride() {
        val cfg = CircadianConfig(enabled = true, areaIds = listOf("living"), minKelvin = 2200, maxKelvin = 5500)
        val (nightK, nightB) = CircadianEngine.targetForSun(-10.0, cfg)
        val (noonK, noonB) = CircadianEngine.targetForSun(50.0, cfg)
        assertEquals(2200, nightK)
        assertEquals(5500, noonK)
        assertTrue(noonB > nightB)

        val engine = CircadianEngine()
        val areaOf = mapOf("light.living" to "living")
        val t0 = 1_000_000L
        val ents = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon", buildJsonObject { put("elevation", 45.0) }),
            "light.living" to ent(
                "light.living",
                "on",
                buildJsonObject {
                    put("supported_color_modes", JsonArray(listOf(JsonPrimitive("color_temp"))))
                    put("color_temp_kelvin", 2700)
                    put("brightness", 100)
                },
            ),
        )
        val calls = engine.computeCalls(cfg, ents, areaOf, t0)
        assertEquals(1, calls.size)

        // User manually switches bulb to warm 2200K 20s later -> circadian yields!
        val overriddenEnts = ents + (
            "light.living" to ent(
                "light.living",
                "on",
                buildJsonObject {
                    put("supported_color_modes", JsonArray(listOf(JsonPrimitive("color_temp"))))
                    put("color_temp_kelvin", 2200)
                    put("brightness", 255)
                },
            )
        )
        assertTrue(engine.computeCalls(cfg, overriddenEnts, areaOf, t0 + 20_000L).isEmpty())
        assertTrue("light.living" in engine.overriddenIds())

        // Turning off clears manual override
        engine.computeCalls(cfg, ents + ("light.living" to ent("light.living", "off")), areaOf, t0 + 30_000L)
        assertFalse("light.living" in engine.overriddenIds())
    }

    @Test
    fun vacationSimulatorPulsesLightsWhileAwayAndTurnsOffWhenHome() {
        val sim = VacationSimulator()
        val cfg = VacationConfig(enabled = true, activeFromHour = 18, activeUntilHour = 23)
        val areaOf = mapOf("light.living" to "living", "light.kitchen" to "kitchen")
        val away = mapOf(
            "person.alex" to ent("person.alex", "not_home", buildJsonObject { put("source", "device_tracker.alex") }),
            "light.living" to ent("light.living", "off"),
            "light.kitchen" to ent("light.kitchen", "off"),
        )
        val evening = ZonedDateTime.of(2026, 12, 6, 20, 0, 0, 0, zone)
        val onCalls = sim.evaluate(cfg, away, areaOf, evening)
        assertTrue(onCalls.isNotEmpty())
        assertTrue(onCalls.all { it.service == "turn_on" })

        // Someone arrives home -> simulated lights turn back off
        val litIds = onCalls.map { it.entityId }.toSet()
        val backHome = away + ("person.alex" to ent("person.alex", "home", buildJsonObject { put("source", "device_tracker.alex") })) +
            litIds.associateWith { ent(it, "on") }
        val offCalls = sim.evaluate(cfg, backHome, areaOf, evening.plusMinutes(5))
        assertEquals(litIds, offCalls.map { it.entityId }.toSet())
        assertTrue(offCalls.all { it.service == "turn_off" })
    }

    @Test
    fun homeHealthScannerDetectsOfflineStaleWeakSignalUpdatesAndBatteries() {
        val nowMs = 1_800_000_000_000L
        val staleSec = (nowMs / 1000.0) - 72 * 3600.0
        val ents = mapOf(
            "light.patio" to ent("light.patio", "unavailable"),
            "sensor.hall_temp" to ent("sensor.hall_temp", "21.4", buildJsonObject { put("device_class", "temperature") }, lastChangedSec = staleSec),
            "sensor.garage_linkquality" to ent("sensor.garage_linkquality", "18"),
            "update.hub_firmware" to ent("update.hub_firmware", "on", buildJsonObject {
                put("friendly_name", "Hub Firmware Update")
                put("installed_version", "1.0")
                put("latest_version", "1.2")
            }),
            "sensor.door_battery" to ent("sensor.door_battery", "10", buildJsonObject {
                put("device_class", "battery")
                put("unit_of_measurement", "%")
            }),
        )
        val rep = HomeHealthScanner.scan(
            entities = ents,
            areas = listOf(Area("hall", "Hallway", null)),
            areaOf = mapOf("sensor.hall_temp" to "hall"),
            batteryTypes = mapOf("sensor.door_battery" to "CR2032"),
            nowMs = nowMs,
        )
        assertEquals(1, rep.unavailable.size)
        assertEquals(1, rep.staleSensors.size)
        assertEquals("Hallway", rep.staleSensors.first().areaName)
        assertEquals(1, rep.weakSignal.size)
        assertEquals(1, rep.pendingUpdates.size)
        assertEquals(1, rep.lowBatteries.size)
        assertEquals("CR2032", rep.lowBatteries.first().batteryType)
        assertTrue(rep.score < 100)
    }

    @Test
    fun energySchedulerFiresInFreeWindowAndSolarSurplus() {
        val cfg = AppConfig(
            entities = EntityConfig(
                pvPower = "sensor.pv",
                loadPower = "sensor.load",
                batterySoc = "sensor.soc",
                tariff = TariffConfig(
                    useTou = true,
                    importWindows = listOf(
                        TariffWindow("Free", 10, 14, 0.0),
                        TariffWindow("Peak", 14, 20, 0.50),
                    ),
                ),
            ),
        )
        val job = EnergyAutoJob("j1", "Pool Pump", "switch.pool_pump", mode = "free_or_solar", minSolarSurplusKw = 1.5)
        val ents = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon"),
            "switch.pool_pump" to ent("switch.pool_pump", "off"),
            "sensor.pv" to ent("sensor.pv", "0.8", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.load" to ent("sensor.load", "1.0", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.soc" to ent("sensor.soc", "40"),
        )

        // At 15:00 peak with low solar -> not ready
        val peakRes = EnergyScheduler.evaluate(listOf(job), ents, cfg, ZonedDateTime.of(2026, 12, 6, 15, 0, 0, 0, zone)).first()
        assertFalse(peakRes.readyNow)

        // At 11:00 free window -> ready!
        val freeRes = EnergyScheduler.evaluate(listOf(job), ents, cfg, ZonedDateTime.of(2026, 12, 6, 11, 0, 0, 0, zone)).first()
        assertTrue(freeRes.readyNow)

        // At 15:00 with 3.5 kW solar surplus -> ready!
        val surplusEnts = ents + ("sensor.pv" to ent("sensor.pv", "4.5", buildJsonObject { put("unit_of_measurement", "kW") }))
        val solarRes = EnergyScheduler.evaluate(listOf(job), surplusEnts, cfg, ZonedDateTime.of(2026, 12, 6, 15, 0, 0, 0, zone)).first()
        assertTrue(solarRes.readyNow)
    }

    @Test
    fun naturalFlowParserPrefersHouseFrontDoorOverEvDoor() {
        val cfg = AppConfig(
            entities = EntityConfig(
                evs = listOf(
                    com.houseconsole.app.core.EvConfig(
                        name = "MyEV",
                        batteryLevel = "sensor.myev_battery",
                        lock = "lock.myev_doors",
                    ),
                ),
            ),
        )
        val ents = mapOf(
            "binary_sensor.myev_front_driver_door" to ent(
                "binary_sensor.myev_front_driver_door",
                "off",
                buildJsonObject {
                    put("friendly_name", "MyEV Front driver door")
                    put("device_class", "door")
                },
            ),
            "lock.front_door" to ent(
                "lock.front_door",
                "locked",
                buildJsonObject { put("friendly_name", "Front Door") },
            ),
        )
        val flow = NaturalFlowParser.parse(
            "Notify me when front door opens if everyone is away",
            ents,
            config = cfg,
        )
        assertNotNull(flow)
        assertEquals("lock.front_door", flow!!.triggerEntityId)
        assertEquals("unlocked", flow.triggerValue)
        assertEquals("everyone_away", flow.conditionKind)
        assertEquals("notify", flow.actionKind)
        assertEquals("Front Door opened", flow.actionValue)
    }

    @Test
    fun vehicleVisualStatePrioritizesDrivingChargingAtHomeAndAway() {
        assertEquals(
            com.houseconsole.app.ui.VehicleVisualState.DRIVING,
            com.houseconsole.app.ui.resolveVehicleVisualState(driving = true, charging = false, atHome = true),
        )
        assertEquals(
            com.houseconsole.app.ui.VehicleVisualState.CHARGING,
            com.houseconsole.app.ui.resolveVehicleVisualState(driving = false, charging = true, atHome = true),
        )
        assertEquals(
            com.houseconsole.app.ui.VehicleVisualState.CHARGING,
            com.houseconsole.app.ui.resolveVehicleVisualState(driving = false, charging = true, atHome = false),
        )
        assertEquals(
            com.houseconsole.app.ui.VehicleVisualState.AT_HOME,
            com.houseconsole.app.ui.resolveVehicleVisualState(driving = false, charging = false, atHome = true),
        )
        assertEquals(
            com.houseconsole.app.ui.VehicleVisualState.AWAY,
            com.houseconsole.app.ui.resolveVehicleVisualState(driving = false, charging = false, atHome = false),
        )
    }
}
