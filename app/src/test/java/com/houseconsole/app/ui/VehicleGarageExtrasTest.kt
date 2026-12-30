package com.houseconsole.app.ui

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.EvConfig
import com.houseconsole.core.ha.EvGarageMeta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleGarageExtrasTest {
    @Test
    fun manualIceCarDiscoversAndStaysActiveWithoutHaEntities() {
        val manualCar = EvConfig(
            name = "Weekend Wagon",
            subtitle = "Outback",
            garage = EvGarageMeta(
                powertrain = "ice",
                manualOnly = true,
                licensePlate = "ABC123",
                bluetoothDeviceName = "Outback BT",
                manualOdometerKm = 42_500.0,
                parkedLat = -33.8688,
                parkedLon = 151.2093,
                parkedAtMs = 1_700_000_000_000L,
            ),
        )
        val cfg = AppConfig(entities = EntityConfig(evs = listOf(manualCar)))
        val active = EntityResolver.activeVehicles(cfg, emptyMap())
        assertEquals(1, active.size)

        val snaps = VehicleDiscovery.discover(cfg, emptyMap())
        assertEquals(1, snaps.size)
        val v = snaps.single()
        assertTrue(v.isManualOnly)
        assertFalse(v.isElectric)
        assertEquals(42_500.0, v.odometer ?: 0.0, 0.01)
        assertEquals("ABC123", v.garageMeta?.licensePlate)
    }
}
