package com.houseconsole.core.ha

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreFleetHealthTest {
    @Test
    fun groupsConsoleSensorsByDeviceSlugAndSortsOnlineFirst() {
        val nodes = CoreFleetHealth.collectNodes(
            listOf(
                RawDeltaEntity(
                    id = "sensor.house_console_hall_wall_battery",
                    state = "82",
                    attrs = buildJsonObject {
                        put("friendly_name", "Hall Wall Battery")
                        put("charging", true)
                    },
                    lastChangedSec = 1700000100.0,
                ),
                RawDeltaEntity(
                    id = "sensor.house_console_hall_wall_battery_temperature",
                    state = "32.5",
                    attrs = buildJsonObject { put("friendly_name", "Hall Wall Battery Temperature") },
                ),
                RawDeltaEntity(
                    id = "binary_sensor.house_console_hall_wall_screen",
                    state = "on",
                    attrs = buildJsonObject { put("friendly_name", "Hall Wall Screen") },
                ),
                RawDeltaEntity(
                    id = "sensor.house_console_hall_wall_lux",
                    state = "120",
                    attrs = buildJsonObject { put("friendly_name", "Hall Wall Light Level") },
                ),
                RawDeltaEntity(
                    id = "binary_sensor.house_console_kitchen_screen",
                    state = "unavailable",
                    attrs = buildJsonObject { put("friendly_name", "Kitchen Screen") },
                ),
            ),
        )
        assertEquals(2, nodes.size)
        val hall = nodes[0]
        assertEquals("hall_wall", hall.slug)
        assertEquals("Hall Wall", hall.name)
        assertTrue(hall.available)
        assertEquals(82, hall.batteryPct)
        assertEquals(true, hall.charging)
        assertEquals(32.5, hall.batteryTempC!!, 0.01)
        assertEquals(true, hall.screenOn)
        assertEquals(120, hall.lux)

        assertEquals("kitchen", nodes[1].slug)
        assertFalse(nodes[1].available)
    }
}
