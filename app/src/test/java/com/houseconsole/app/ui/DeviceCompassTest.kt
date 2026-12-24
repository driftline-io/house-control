package com.houseconsole.app.ui

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class DeviceCompassTest {

    /**
     * Builds a 3x3 row-major ENU rotation matrix (V_world = R * V_screen) for a device
     * facing [azimuthDeg] clockwise from North, pitched upright by [pitchDeg]
     * (0° = flat screen-up, 90° = vertical facing user, >90° = tilted overhead).
     */
    private fun rotationMatrix(azimuthDeg: Double, pitchDeg: Double): FloatArray {
        val h = Math.toRadians(azimuthDeg)
        val p = Math.toRadians(pitchDeg)
        // World horizontal forward = (sin h, cos h, 0); right = (cos h, -sin h, 0); up = (0, 0, 1)
        val xE = cos(h); val xN = -sin(h); val xU = 0.0
        val yE = sin(h) * cos(p); val yN = cos(h) * cos(p); val yU = sin(p)
        val zE = -sin(h) * sin(p); val zN = -cos(h) * sin(p); val zU = cos(p)
        return floatArrayOf(
            xE.toFloat(), yE.toFloat(), zE.toFloat(),
            xN.toFloat(), yN.toFloat(), zN.toFloat(),
            xU.toFloat(), yU.toFloat(), zU.toFloat(),
        )
    }

    @Test
    fun normalizeAndShortestDeltaHandleWraparound() {
        assertEquals(0.0, CompassMath.normalizeDegrees(360.0), 1e-6)
        assertEquals(350.0, CompassMath.normalizeDegrees(-10.0), 1e-6)
        assertEquals(20.0, CompassMath.shortestAngleDelta(350.0, 10.0), 1e-6)
        assertEquals(-20.0, CompassMath.shortestAngleDelta(10.0, 350.0), 1e-6)
        assertEquals(180.0, kotlin.math.abs(CompassMath.shortestAngleDelta(0.0, 180.0)), 1e-6)
    }

    @Test
    fun unwrapAngleCrossesZeroSeamWithoutBackwardSpin() {
        val cw = CompassMath.unwrapAngle(355f, 5f)
        assertEquals(365f, cw, 1e-4f)

        val ccw = CompassMath.unwrapAngle(5f, 355f)
        assertEquals(-5f, ccw, 1e-4f)

        val multiTurn = CompassMath.unwrapAngle(715f, 10f)
        assertEquals(730f, multiTurn, 1e-4f)
    }

    @Test
    fun smoothHeadingBlendsAcrossNorthBoundary() {
        assertEquals(123.0, CompassMath.smoothHeading(null, 123.0), 1e-6)
        // Moving from 355° to 5° (+10° delta) at alpha=0.5 -> 0°
        assertEquals(0.0, CompassMath.smoothHeading(355.0, 5.0, alpha = 0.5), 1e-6)
        // Moving from 5° to 355° (-10° delta) at alpha=0.2 -> 3°
        assertEquals(3.0, CompassMath.smoothHeading(5.0, 355.0, alpha = 0.2), 1e-6)
    }

    @Test
    fun screenAzimuthIsExactAcrossFlatTiltedVerticalAndOverheadPitches() {
        val headings = listOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0)
        val pitches = listOf(0.0, 35.0, 60.0, 90.0, 115.0)
        for (pitch in pitches) {
            for (expected in headings) {
                val r = rotationMatrix(expected, pitch)
                val actual = CompassMath.screenAzimuthFromRotationMatrix(r)
                assertNotNull("pitch=$pitch heading=$expected", actual)
                val err = kotlin.math.abs(CompassMath.shortestAngleDelta(expected, actual!!))
                assertEquals("pitch=$pitch heading=$expected got=$actual", 0.0, err, 0.05)
            }
        }
        assertNull(CompassMath.screenAzimuthFromRotationMatrix(FloatArray(3)))
    }

    @Test
    fun windFlowAndRelativeArrowAnglesReactToDeviceRotation() {
        // Wind from North (0°) blows South (180°)
        assertEquals(180f, CompassMath.windFlowAngle(0.0, null), 1e-4f)
        assertEquals(180f, CompassMath.windFlowAngle(0.0, 0.0), 1e-4f)
        // Turn 90° clockwise to face East -> South is now to the right (90° on screen)
        assertEquals(90f, CompassMath.windFlowAngle(0.0, 90.0), 1e-4f)
        // Turn to face South (180°) -> South is straight ahead (0° on screen)
        assertEquals(0f, CompassMath.windFlowAngle(0.0, 180.0), 1e-4f)

        // Car bearing 45° (NE) when device faces East (90°) -> arrow points 315° (front-left)
        assertEquals(315f, CompassMath.relativeArrowAngle(45.0, 90.0), 1e-4f)
    }

    @Test
    fun weatherCardinalConvertsNumericBearingsToSixteenPointCompass() {
        assertEquals("N", Wx.cardinal(0.0))
        assertEquals("N", Wx.cardinal(359.0))
        assertEquals("NNE", Wx.cardinal(22.5))
        assertEquals("E", Wx.cardinal(90.0))
        assertEquals("SSW", Wx.cardinal(202.5))
        assertEquals("NW", Wx.cardinal(-45.0))
    }

    @Test
    fun outdoorTemperatureHistorySkipsUnavailableBomAndPicksRichestVaryingSeries() {
        val entities = mapOf(
            "sensor.bom_weather_temperature" to Entity("sensor.bom_weather_temperature", "unavailable", JsonObject(emptyMap()), 0.0),
            "weather.bom" to Entity("weather.bom", "unavailable", JsonObject(emptyMap()), 0.0),
            "sensor.openweathermap_temperature" to Entity(
                "sensor.openweathermap_temperature",
                "31.9",
                JsonObject(mapOf("device_class" to JsonPrimitive("temperature"))),
                0.0,
            ),
            "sensor.outdoor_patio_temperature" to Entity(
                "sensor.outdoor_patio_temperature",
                "28.7",
                JsonObject(mapOf("device_class" to JsonPrimitive("temperature"))),
                0.0,
            ),
            "weather.forecast_home" to Entity(
                "weather.forecast_home",
                "partlycloudy",
                JsonObject(mapOf("temperature" to JsonPrimitive(28.8))),
                0.0,
            ),
        )
        val cfg = AppConfig(entities = EntityConfig(weatherEntity = "weather.bom"))

        // weatherId falls back to available weather.forecast_home instead of unavailable weather.bom
        assertEquals("weather.forecast_home", EntityResolver.weatherId(cfg, entities))

        val candidates = EntityResolver.outdoorTemperatureHistoryIds(cfg, entities)
        assertFalse(candidates.contains("sensor.bom_weather_temperature"))
        assertFalse(candidates.contains("weather.bom"))
        assertTrue(candidates.contains("sensor.openweathermap_temperature"))
        assertTrue(candidates.contains("weather.forecast_home"))

        // Even if a flat/stale sensor is in the candidate list, selectBestOutsideTimeline picks the varying higher-res one
        val rawHistory = mapOf(
            "sensor.stale" to listOf(
                JsonObject(mapOf("s" to JsonPrimitive("28"), "lu" to JsonPrimitive(1000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("28"), "lu" to JsonPrimitive(2000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("28"), "lu" to JsonPrimitive(3000.0))),
            ),
            "sensor.openweathermap_temperature" to listOf(
                JsonObject(mapOf("s" to JsonPrimitive("25.8"), "lu" to JsonPrimitive(1000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("22.2"), "lu" to JsonPrimitive(2000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("31.9"), "lu" to JsonPrimitive(3000.0))),
            ),
            "weather.forecast_home" to listOf(
                JsonObject(mapOf("s" to JsonPrimitive("cloudy"), "a" to JsonObject(mapOf("temperature" to JsonPrimitive(25.6))), "lu" to JsonPrimitive(1000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("sunny"), "a" to JsonObject(mapOf("temperature" to JsonPrimitive(32.8))), "lu" to JsonPrimitive(3000.0))),
            ),
        )
        val picked = selectBestOutsideTimeline(
            listOf("sensor.stale", "sensor.openweathermap_temperature", "weather.forecast_home"),
            rawHistory,
        ) { o -> ((o["lu"] as? JsonPrimitive)?.doubleOrNull ?: 0.0).toLong() * 1000L }

        assertNotNull(picked)
        assertEquals("sensor.openweathermap_temperature", picked!!.first)
        assertEquals(listOf(25.8, 22.2, 31.9), picked.second.map { it.second })
    }
}
