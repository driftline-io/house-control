package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightDynamicsTest {

    @Test
    fun transitionOnlyAttachedWhenPositive() {
        val base = JsonObject(mapOf("brightness" to JsonPrimitive(180)))
        val instant = LightDynamics.withTransition(base, 0)
        assertFalse("Instant (0s) must omit transition", instant.containsKey("transition"))

        val faded = LightDynamics.withTransition(base, 10)
        assertEquals(JsonPrimitive(10), faded["transition"])
        assertEquals(JsonPrimitive(180), faded["brightness"])
        assertEquals("Instant", LightDynamics.fadeLabel(0))
        assertEquals("10s", LightDynamics.fadeLabel(10))
        assertEquals("45s", LightDynamics.fadeLabel(45))
    }

    @Test
    fun gestureDeltasAndDetentsBehavePredictably() {
        assertEquals(75, LightDynamics.applyBrightnessDelta(50, 0.25f))
        assertEquals(1, LightDynamics.applyBrightnessDelta(20, -0.50f))
        assertEquals(100, LightDynamics.applyBrightnessDelta(80, 0.50f))

        assertEquals(4200, LightDynamics.applyKelvinDelta(3200, 0.25f, 2200, 6200))
        assertEquals(2200, LightDynamics.applyKelvinDelta(2500, -0.5f, 2200, 6200))
        assertEquals(6200, LightDynamics.applyKelvinDelta(5900, 0.5f, 2200, 6200))

        assertEquals(50, LightDynamics.crossedDetent(47, 52))
        assertEquals(10, LightDynamics.crossedDetent(13, 9))
        assertEquals(100, LightDynamics.crossedDetent(96, 100))
        assertNull(LightDynamics.crossedDetent(20, 35))
        assertNull(LightDynamics.crossedDetent(50, 50))
    }

    @Test
    fun circadianCurveFollowsSolarDayAndDaylightHarvestingDims() {
        val midnight = LightDynamics.circadianTarget(hourFloat = 0.0)
        val noon = LightDynamics.circadianTarget(hourFloat = 13.0)
        val evening = LightDynamics.circadianTarget(hourFloat = 21.0)

        assertEquals(2200, midnight.kelvin)
        assertTrue("Noon should be cooler than midnight", noon.kelvin >= 4800)
        assertTrue("Noon should be brighter than evening", noon.brightnessPct > evening.brightnessPct)
        assertTrue("Evening should be warmer than noon", evening.kelvin < noon.kelvin)

        val noonBrightRoom = LightDynamics.circadianTarget(hourFloat = 13.0, indoorLux = 600.0)
        assertTrue("High lux must trim brightness", noonBrightRoom.brightnessPct < noon.brightnessPct)
        assertTrue("Daylight delta must be negative", noonBrightRoom.daylightDimDeltaPct < 0)
        assertTrue("Must never dim below 15%", noonBrightRoom.brightnessPct >= 15)
    }

    @Test
    fun resolveIndoorLuxPrefersRoomSensorAndIgnoresOutdoor() {
        val ents = mapOf(
            "sensor.outdoor_lux" to Entity("sensor.outdoor_lux", "12000", JsonObject(mapOf("device_class" to JsonPrimitive("illuminance"))), 0.0),
            "sensor.kitchen_lux" to Entity("sensor.kitchen_lux", "340", JsonObject(mapOf("device_class" to JsonPrimitive("illuminance"))), 0.0),
            "sensor.living_lux" to Entity("sensor.living_lux", "160", JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("lx"))), 0.0),
        )
        val areaOf = mapOf("sensor.kitchen_lux" to "kitchen", "sensor.living_lux" to "living")

        assertEquals(340.0, LightDynamics.resolveIndoorLux("kitchen", ents, areaOf)!!, 0.01)
        assertEquals(250.0, LightDynamics.resolveIndoorLux(null, ents, areaOf)!!, 0.01)
        assertNull(LightDynamics.resolveIndoorLux("garage", mapOf("sensor.outdoor_lux" to ents["sensor.outdoor_lux"]!!), emptyMap()))
    }
}
