package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityAutoDetectorTest {

    private fun ent(id: String, state: String, name: String = id, deviceClass: String? = null): Entity {
        val map = mutableMapOf<String, JsonPrimitive>("friendly_name" to JsonPrimitive(name))
        if (deviceClass != null) map["device_class"] = JsonPrimitive(deviceClass)
        return Entity(id, state, JsonObject(map), 0.0)
    }

    @Test
    fun detectsCommonEnergyEvWeatherAndHelpers() {
        val entities = listOf(
            ent("sensor.solar_pv_power", "3450", "Solar PV Power", "power"),
            ent("sensor.house_load_power", "1200", "House Load Power", "power"),
            ent("sensor.grid_import_power", "0", "Grid Import Power", "power"),
            ent("sensor.grid_export_power", "2250", "Grid Export Power", "power"),
            ent("sensor.home_battery_soc", "82", "Home Battery SoC", "battery"),
            ent("sensor.my_ev_battery_level", "68", "My EV Battery Level", "battery"),
            ent("sensor.my_ev_range", "310", "My EV Range"),
            ent("lock.my_ev_door_lock", "locked", "My EV Door Lock"),
            ent("weather.home", "sunny", "Home Weather"),
            ent("sensor.outdoor_aqi_broken", "unknown", "Outdoor AQI", "aqi"),
            ent("sensor.outdoor_aqi", "42", "Outdoor AQI", "aqi"),
            ent("camera.front_door_doorbell", "idle", "Front Doorbell"),
            ent("script.broadcast_message", "off", "Broadcast Message"),
        ).associateBy { it.id }

        val res = EntityAutoDetector.detect(EntityConfig(), entities)
        assertTrue(res.filledCount >= 10)
        assertEquals("sensor.solar_pv_power", res.config.pvPower)
        assertEquals("sensor.house_load_power", res.config.loadPower)
        assertEquals("sensor.grid_import_power", res.config.gridImportPower)
        assertEquals("sensor.grid_export_power", res.config.gridExportPower)
        assertEquals("sensor.home_battery_soc", res.config.batterySoc)
        assertEquals("sensor.my_ev_battery_level", res.config.evBatteryLevel)
        assertEquals("sensor.my_ev_range", res.config.evRange)
        assertEquals("lock.my_ev_door_lock", res.config.evLock)
        assertEquals("weather.home", res.config.weatherEntity)
        assertEquals("sensor.outdoor_aqi", res.config.aqiEntity)
        assertEquals("camera.front_door_doorbell", res.config.doorbellCamera)
        assertEquals("script.broadcast_message", res.config.broadcastScript)
    }

    @Test
    fun neverOverwritesExistingMappings() {
        val entities = listOf(
            ent("sensor.solar_pv_power", "3000", "Solar PV Power", "power"),
            ent("weather.home", "sunny", "Home Weather"),
        ).associateBy { it.id }

        val existing = EntityConfig(pvPower = "sensor.custom_pv")
        val res = EntityAutoDetector.detect(existing, entities)
        assertEquals("sensor.custom_pv", res.config.pvPower)
        assertEquals("weather.home", res.config.weatherEntity)
        assertEquals(1, res.filledCount)
    }

    @Test
    fun detectsMultipleEvsAndResolvesBoth() {
        val entities = listOf(
            ent("sensor.car_one_battery_level", "80", "Car One Battery", "battery"),
            ent("sensor.car_one_range", "350", "Car One Range"),
            ent("sensor.car_two_battery_level", "45", "Car Two Battery", "battery"),
            ent("sensor.car_two_range", "190", "Car Two Range"),
            ent("climate.car_two_climate", "off", "Car Two Climate"),
        ).associateBy { it.id }

        val res = EntityAutoDetector.detect(EntityConfig(), entities)
        val evs = res.config.resolvedEvs()
        assertEquals(2, evs.size)
        assertEquals("sensor.car_one_battery_level", evs[0].batteryLevel)
        assertEquals("sensor.car_two_battery_level", evs[1].batteryLevel)
        assertEquals("climate.car_two_climate", evs[1].climate)
        val appCfg = AppConfig(entities = res.config)
        assertTrue(EntityResolver.isEvEntity(appCfg, "climate.car_two_climate"))
        assertEquals(2, EntityResolver.activeVehicles(appCfg, entities).size)
    }
}
