package com.houseconsole.app.kiosk

import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.doorbell.DoorbellCallPolicy
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreWallPanelPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class WallPanelManagerTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun ent(id: String, state: String) = Entity(id, state, JsonObject(emptyMap()), 0.0)

    @Test
    fun legacyAmbientSettingsDecodeWithSafeDefaults() {
        val legacy = json.decodeFromString<AmbientSettings>("""{"enabled":true,"mode":"photos","idleTimeoutSec":120}""")
        assertFalse(legacy.luxNightEnabled)
        assertFalse(legacy.photosAtNight)
        assertFalse(legacy.knockAtNight)
        assertTrue(legacy.leaveAloneOnSensitiveViews)
        assertTrue(legacy.reloadAfterHaRestart)
        assertEquals(0, legacy.idleReturnHomeMin)
        assertEquals(5f, legacy.enterDarkBelowLux, 0.01f)
        assertEquals(15, legacy.exitHoldSec)
    }

    @Test
    fun runtimeStepEvaluatesExternalLuxAndHouseNightTrigger() {
        val amb = AmbientSettings(
            luxNightEnabled = true,
            luxEntityId = "sensor.hall_lux",
            enterDarkBelowLux = 5f,
            exitDarkAboveLux = 10f,
            exitHoldSec = 15,
            houseNightEntityId = "alarm_control_panel.house",
        )
        val zone = ZoneId.of("UTC")
        val noon = ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val entitiesDark = mapOf(
            "sensor.hall_lux" to ent("sensor.hall_lux", "3"),
            "alarm_control_panel.house" to ent("alarm_control_panel.house", "disarmed"),
        )
        val (s1, d1) = WallPanelRuntime.stepPanelState(
            amb, entitiesDark, deviceLux = 80f,
            darkState = CoreWallPanelPolicy.DarknessEvalState(),
            prevMode = CoreWallPanelPolicy.MODE_DAY, untouchedMs = 200_000L, homeZone = zone, nowMs = noon,
        )
        assertTrue(s1.isDark)
        assertTrue(s1.isNight)
        assertEquals(3f, s1.activeLux!!, 0.01f)

        // Bright light for 5s doesn't clear night yet (< 15s hold)
        val entitiesBright = mapOf(
            "sensor.hall_lux" to ent("sensor.hall_lux", "50"),
            "alarm_control_panel.house" to ent("alarm_control_panel.house", "disarmed"),
        )
        val (s2, d2) = WallPanelRuntime.stepPanelState(
            amb, entitiesBright, deviceLux = 50f,
            darkState = d1, prevMode = s1.mode, untouchedMs = 205_000L, homeZone = zone, nowMs = noon + 5_000L,
        )
        assertTrue(s2.isDark)
        assertTrue(s2.isNight)

        // After 16s sustained bright, exits dark and returns to day (unless houseNight armed_night overrides)
        val (_, _) = WallPanelRuntime.stepPanelState(
            amb, entitiesBright, deviceLux = 50f,
            darkState = d2, prevMode = s2.mode, untouchedMs = 221_000L, homeZone = zone, nowMs = noon + 21_000L,
        ).also { (s3, _) ->
            assertFalse(s3.isDark)
            assertEquals(CoreWallPanelPolicy.MODE_DAY, s3.mode)
        }

        // Doorbell knock respects knockAtNight
        val cfg = AppConfig(entities = EntityConfig(doorbellRingSound = true, whisperNightMode = false))
        val dayTime = ZonedDateTime.of(2026, 12, 28, 14, 0, 0, 0, zone)
        assertFalse(DoorbellCallPolicy.shouldRingAudibly(cfg, dayTime, panelInNightMode = true, knockAtNight = false))
        assertTrue(DoorbellCallPolicy.shouldRingAudibly(cfg, dayTime, panelInNightMode = true, knockAtNight = true))
    }
}
