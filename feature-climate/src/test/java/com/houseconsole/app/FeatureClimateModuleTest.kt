package com.houseconsole.app

import com.houseconsole.app.core.ClimatePsychrometrics
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class FeatureClimateModuleTest {
    @Test
    fun psychrometricsFormattingModesAndSetbacksWork() {
        val dp = ClimatePsychrometrics.dewPointC(22.0, 75.0)
        assertTrue(dp in 16.5..18.0)
        assertEquals(2, ClimatePsychrometrics.mouldSeverityScore(20.0, 80.0))
        assertEquals(1, ClimatePsychrometrics.mouldSeverityScore(22.0, 68.0, outsideTempC = 18.0))
        assertEquals(0, ClimatePsychrometrics.mouldSeverityScore(22.0, 45.0, outsideTempC = 20.0))
        assertEquals(2, ClimatePsychrometrics.mouldSeverityScore(20.0, 68.0, outsideTempC = -2.0))

        assertEquals("0m", ClimatePsychrometrics.formatRemaining(1000L, 2000L))
        assertEquals("15m", ClimatePsychrometrics.formatRemaining(15L * 60_000L, 0L))
        assertEquals("2h", ClimatePsychrometrics.formatRemaining(120L * 60_000L, 0L))
        assertEquals("1h 30m", ClimatePsychrometrics.formatRemaining(90L * 60_000L, 0L))
        assertEquals("00:00", ClimatePsychrometrics.formatClockHm(0L, ZoneId.of("UTC")))

        val ac = Entity("climate.living", "cool", buildJsonObject {
            put("hvac_modes", JsonArray(listOf(JsonPrimitive("off"), JsonPrimitive("cool"), JsonPrimitive("dry"))))
        }, 0.0)
        assertTrue(ClimatePsychrometrics.supportsMode(ac, "DRY"))
        assertFalse(ClimatePsychrometrics.supportsMode(ac, "heat"))
        val fallbackAc = Entity("climate.old", "off", buildJsonObject {}, 0.0)
        assertTrue(ClimatePsychrometrics.supportsMode(fallbackAc, "heat"))

        assertEquals(24.0, ClimatePsychrometrics.effectiveSetbackTargetC(22.0, "cool", 2.0), 0.01)
        assertEquals(18.0, ClimatePsychrometrics.effectiveSetbackTargetC(20.0, "heat", 2.0), 0.01)
        assertEquals(21.0, ClimatePsychrometrics.effectiveSetbackTargetC(21.0, "fan_only", 2.0), 0.01)
    }
}
