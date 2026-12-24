package com.houseconsole.app.ui

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabSummaryCardsTest {

    private fun ent(
        id: String,
        state: String,
        name: String = id.substringAfter('.').replace('_', ' '),
        attrs: Map<String, Any> = emptyMap(),
    ): Entity {
        val m = buildMap<String, kotlinx.serialization.json.JsonElement> {
            put("friendly_name", JsonPrimitive(name))
            attrs.forEach { (k, v) ->
                when (v) {
                    is Number -> put(k, JsonPrimitive(v))
                    is Boolean -> put(k, JsonPrimitive(v))
                    is List<*> -> put(k, JsonArray(v.map { JsonPrimitive(it.toString()) }))
                    else -> put(k, JsonPrimitive(v.toString()))
                }
            }
        }
        return Entity(id, state, JsonObject(m), 0.0)
    }

    @Test
    fun climateSummaryAggregatesModesTempsWeatherTimersAndHolds() {
        val living = ent("climate.living_room", "cool", "Living Room AC", mapOf("current_temperature" to 22.0, "temperature" to 21.0))
        val office = ent("climate.office", "dry", "Office Air Conditioner", mapOf("current_temperature" to 25.0, "temperature" to 22.0))
        val study = ent("climate.study", "heat_cool", "Study Climate", mapOf("current_temperature" to 20.0, "temperature" to 21.0, "hvac_action" to "heating"))
        val guest = ent("climate.guest_bedroom", "off", "Guest Bedroom", mapOf("current_temperature" to 23.0))
        val offline = ent("climate.attic", "unavailable", "Attic")
        val weather = ent("weather.home", "sunny", "Home Weather", mapOf("temperature" to 31.5, "humidity" to 45.0))
        val timer = ent("timer.living_room_ac_auto_off", "active")
        val holdActive = ent("input_boolean.office_sleep_hold_active", "on")
        val holdEnd = ent("input_datetime.office_sleep_hold_end", "2026-12-13 07:00:00")

        val climates = listOf(living, office, study, guest, offline)
        val entities = (climates + listOf(weather, timer, holdActive, holdEnd)).associateBy { it.id }
        val cfg = AppConfig(entities = EntityConfig(weatherEntity = "weather.home"))

        val s = computeClimateSummary(climates, entities, cfg)
        assertEquals(5, s.totalZones)
        assertEquals(3, s.activeZones)
        assertEquals(1, s.coolingCount)
        assertEquals(1, s.heatingCount)
        assertEquals(1, s.dryCount)
        assertEquals(0, s.fanOnlyCount)
        assertEquals(0, s.autoCount)
        assertEquals(22.5, s.avgInsideTemp!!, 0.01)
        assertEquals(20.0, s.minInsideTemp!!, 0.01)
        assertEquals(25.0, s.maxInsideTemp!!, 0.01)
        assertEquals("Office Air Conditioner", s.warmestZoneName)
        assertEquals("Study Climate", s.coolestZoneName)
        assertEquals(31.5, s.outsideTemp!!, 0.01)
        assertEquals(45.0, s.outsideHumidity!!, 0.01)
        assertEquals(1, s.activeTimersCount)
        assertEquals(1, s.activeSleepHoldsCount)
        assertEquals(listOf("Living Room", "Office", "Study"), s.activeChips.map { it.name })
    }

    @Test
    fun lightsSummaryComputesCountsAverageBrightnessAndFloors() {
        val kitchen1 = ent("light.kitchen_main", "on", "Kitchen Main", mapOf("brightness" to 255))
        val kitchen2 = ent("light.kitchen_island", "on", "Kitchen Island", mapOf("brightness" to 128))
        val lounge1 = ent("light.lounge_lamp", "on", "Lounge Lamp") // non-dimmable on
        val lounge2 = ent("light.lounge_overhead", "off", "Lounge Overhead")
        val bed1 = ent("light.bedroom_ceiling", "off", "Bedroom Ceiling")
        val entities = listOf(kitchen1, kitchen2, lounge1, lounge2, bed1).associateBy { it.id }

        val summaries = listOf(
            AreaSummary(Area("kitchen", "Kitchen", "Ground"), 2, 2, listOf(kitchen1.id, kitchen2.id), 0, 0, null),
            AreaSummary(Area("lounge", "Lounge", "Ground"), 1, 2, listOf(lounge1.id, lounge2.id), 0, 0, null),
            AreaSummary(Area("bed", "Bedroom", "Upstairs"), 0, 1, listOf(bed1.id), 0, 0, null),
            AreaSummary(Area("hall", "Hallway", "Upstairs"), 0, 0, emptyList(), 0, 0, null),
        )

        val s = computeLightsSummary(summaries, entities)
        assertEquals(3, s.lightsOn)
        assertEquals(5, s.totalLights)
        assertEquals(2, s.activeRooms)
        assertEquals(3, s.totalRooms)
        assertEquals(75, s.avgBrightnessPct)
        assertEquals("Kitchen", s.busiestRoomName)
        assertEquals(2, s.busiestRoomCount)
        assertEquals(listOf("Ground" to 3), s.floorBreakdown)
        assertEquals(listOf("Kitchen", "Lounge"), s.litRooms.map { it.area.name })
    }

    @Test
    fun coversSummaryClassifiesOpenPartialClosedMovingAndIgnoresUnavailable() {
        val c1 = ent("cover.living_blind", "open", "Living Blind", mapOf("current_position" to 100))
        val c2 = ent("cover.office_blind", "open", "Office Blind", mapOf("current_position" to 50))
        val c3 = ent("cover.bedroom_blind", "closed", "Bedroom Blind", mapOf("current_position" to 0))
        val c4 = ent("cover.skylight", "opening", "Skylight", mapOf("current_position" to 25))
        val c5 = ent("cover.patio_awning", "unavailable", "Patio Awning")

        val s = computeCoversSummary(listOf(c1, c2, c3, c4, c5))
        assertEquals(5, s.totalCovers)
        assertEquals(1, s.fullyOpenCount)
        assertEquals(1, s.partialCount)
        assertEquals(1, s.closedCount)
        assertEquals(1, s.movingCount)
        assertEquals(44, s.avgOpenPct) // (100 + 50 + 0 + 25) / 4 = 43.75 -> 44
        assertTrue(s.anyOpen)
        assertTrue(s.anyClosedOrPartial)
        assertEquals(listOf("cover.living_blind", "cover.office_blind", "cover.skylight"), s.openOrMoving.map { it.id })
    }

    @Test
    fun coversSummaryAllClosedDisablesCloseAll() {
        val c1 = ent("cover.front", "closed", "Front", mapOf("current_position" to 0))
        val c2 = ent("cover.back", "closed", "Back", mapOf("current_position" to 0))

        val s = computeCoversSummary(listOf(c1, c2))
        assertEquals(0, s.fullyOpenCount)
        assertEquals(0, s.partialCount)
        assertEquals(2, s.closedCount)
        assertEquals(0, s.avgOpenPct)
        assertFalse(s.anyOpen)
        assertTrue(s.anyClosedOrPartial)
    }

    @Test
    fun devicesSummaryAggregatesAppliancesPowerVacuumsPoolCoffeeAndAlerts() {
        val ec = EntityConfig(
            washerSwitch = "switch.washer",
            washerPower = "sensor.washer_power",
            washerPhase = "sensor.washer_phase",
            washerProblem = "binary_sensor.washer_problem",
            dryerRunning = "binary_sensor.dryer_running",
            dryerPower = "sensor.dryer_power",
            coffeeSwitch = "switch.espresso",
            coffeeSteamBoiler = "sensor.espresso_boiler_temp",
            coffeeTankEmpty = "binary_sensor.espresso_tank_empty",
            poolWaterTemp = "sensor.pool_temp",
            poolPump = "switch.pool_pump",
        )
        val cfg = AppConfig(entities = ec)
        val entities = listOf(
            ent("vacuum.floor_bot", "cleaning", "Floor Bot", mapOf("battery_level" to 72)),
            ent("vacuum.upstairs_bot", "docked", "Upstairs Bot", mapOf("battery_level" to 100)),
            ent("switch.washer", "on"),
            ent("sensor.washer_power", "420"),
            ent("sensor.washer_phase", "rinse"),
            ent("binary_sensor.washer_problem", "on"),
            ent("binary_sensor.dryer_running", "off"),
            ent("sensor.dryer_power", "2"),
            ent("switch.espresso", "on"),
            ent("sensor.espresso_boiler_temp", "124.6"),
            ent("binary_sensor.espresso_tank_empty", "on"),
            ent("sensor.pool_temp", "28.4"),
            ent("switch.pool_pump", "on"),
        ).associateBy { it.id }

        val s = computeDevicesSummary(cfg, entities)
        assertEquals(6, s.totalDevices) // 2 vacuums + washer + dryer + coffee + pool
        assertEquals(4, s.activeDevices) // washer + floor_bot + coffee + pool
        assertEquals(422.0, s.totalPowerWatts, 0.01)
        assertEquals(2, s.vacuumCount)
        assertEquals(1, s.activeVacuums)
        assertEquals(72, s.minVacuumBattery)
        assertNotNull(s.poolTempC)
        assertEquals(28.4, s.poolTempC!!, 0.01)
        assertTrue(s.poolActive)
        assertTrue(s.hasCoffee)
        assertTrue(s.coffeeOn)
        assertEquals(124.6, s.coffeeTempC!!, 0.01)
        assertEquals(2, s.alerts.size) // coffee tank empty + washer problem
        assertEquals(4, s.highlights.size) // washer + floor_bot + coffee + pool
    }

    @Test
    fun devicesSummaryIdleStateWithMinimalConfig() {
        val cfg = AppConfig(entities = EntityConfig())
        val entities = listOf(
            ent("vacuum.bot", "docked", "Bot", mapOf("battery_level" to 98)),
        ).associateBy { it.id }

        val s = computeDevicesSummary(cfg, entities)
        assertEquals(1, s.totalDevices)
        assertEquals(0, s.activeDevices)
        assertEquals(0.0, s.totalPowerWatts, 0.01)
        assertFalse(s.hasCoffee)
        assertFalse(s.coffeeOn)
        assertNull(s.poolTempC)
        assertFalse(s.poolActive)
        assertTrue(s.alerts.isEmpty())
        assertTrue(s.highlights.isEmpty())
    }
}
