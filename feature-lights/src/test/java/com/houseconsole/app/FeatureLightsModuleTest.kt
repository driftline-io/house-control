package com.houseconsole.app

import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.QuietHoursConfig
import com.houseconsole.app.core.QuietHoursPolicy
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class FeatureLightsModuleTest {
    @Test
    fun lightDynamicsCurveFadeAndDetentsWork() {
        assertEquals("Instant", LightDynamics.fadeLabel(0))
        assertEquals("10s", LightDynamics.fadeLabel(10))
        assertEquals("2m", LightDynamics.fadeLabel(120))
        val out = LightDynamics.withTransition(mapOf("brightness_pct" to JsonPrimitive(80)), 3)
        assertEquals(JsonPrimitive(3), out["transition"])
        val objOut = LightDynamics.withTransition(buildJsonObject { put("brightness", 120) }, 0)
        assertNull(objOut["transition"])
        assertEquals("Candle", LightDynamics.kelvinLabel(2200))
        assertEquals("Daylight", LightDynamics.kelvinLabel(5500))
        assertEquals(70, LightDynamics.applyBrightnessDelta(50, 0.2f))
        assertEquals(4000, LightDynamics.applyKelvinDelta(3000, 0.5f, 2000, 4000))
        assertEquals(50, LightDynamics.crossedDetent(45, 55))
        assertNull(LightDynamics.crossedDetent(20, 20))
        val noon = LightDynamics.circadianTarget(13.0, indoorLux = 500.0)
        assertTrue(noon.daylightDimDeltaPct < 0)
        assertEquals("Daylight", noon.phaseLabel)
        val night = LightDynamics.circadianTarget(2.0)
        assertEquals("Night", night.phaseLabel)
        val luxEnt = Entity("sensor.office_lux", "320", buildJsonObject { put("device_class", "illuminance") }, 0.0)
        assertEquals(320.0, LightDynamics.resolveIndoorLux("office", mapOf(luxEnt.id to luxEnt), mapOf(luxEnt.id to "office")) ?: 0.0, 0.01)
    }

    @Test
    fun quietHoursHandlesOvernightWrapAndFormatting() {
        val cfg = QuietHoursConfig(enabled = true, startHour = 21, startMinute = 0, endHour = 7, endMinute = 0)
        val late = ZonedDateTime.of(2026, 12, 29, 22, 30, 0, 0, ZoneId.of("UTC"))
        val noon = ZonedDateTime.of(2026, 12, 29, 12, 0, 0, 0, ZoneId.of("UTC"))
        val early = ZonedDateTime.of(2026, 12, 30, 6, 15, 0, 0, ZoneId.of("UTC"))
        assertTrue(QuietHoursPolicy.shouldMuteIntercom(cfg, late))
        assertTrue(QuietHoursPolicy.shouldMuteDoorbell(cfg, early))
        assertFalse(QuietHoursPolicy.isQuietAt(cfg, noon))
        assertFalse(QuietHoursPolicy.isQuietAt(cfg.copy(enabled = false), late))
        assertEquals("21:00 – 07:00", QuietHoursPolicy.formatWindow(cfg))
        assertNotNull(LightDynamics.FADE_PRESETS_SEC)
    }
}
