package com.houseconsole.app

import com.houseconsole.app.core.SecurityItemKind
import com.houseconsole.app.core.SecurityPanelConfig
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.SecurityTimelineEntry
import com.houseconsole.app.core.SecurityTimelinePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityReadinessTest {

    @Test
    fun readinessPolicy_honorsExclusionsShuttersDetectorsDurationAndAlarmo() {
        val now = 10_000_000L
        val items = listOf(
            SecuritySensorSnapshot("binary_sensor.front_door", "Front Door", SecurityItemKind.DOOR, true, areaId = "entry", lastChangedMs = now - 42 * 60_000L, alarmoBypassAllowed = false),
            SecuritySensorSnapshot("cover.bedroom_shutter", "Bedroom Shutter", SecurityItemKind.SHUTTER, true, areaId = "bedroom"),
            SecuritySensorSnapshot("binary_sensor.car_door", "Car Door", SecurityItemKind.DOOR, true, integration = "tesla"),
            SecuritySensorSnapshot("binary_sensor.kitchen_leak", "Kitchen Leak", SecurityItemKind.LEAK, true, areaId = "kitchen"),
        )
        val cfg = SecurityPanelConfig(
            countShuttersAsOpenings = false,
            excludeIntegrations = setOf("tesla"),
        )
        val rep = SecurityReadinessPolicy.evaluate(items, cfg)
        assertFalse(rep.allClosed)
        assertEquals(listOf("binary_sensor.front_door"), rep.openItems.map { it.entityId })
        assertEquals(listOf("binary_sensor.kitchen_leak"), rep.activeDetectors.map { it.entityId })
        assertEquals("Open 42m", SecurityReadinessPolicy.formatOpenDuration(now - 42 * 60_000L, now))
        assertEquals(1, SecurityReadinessPolicy.alarmoBlockingSensors(rep.openItems).size)

        val withShutters = SecurityReadinessPolicy.evaluate(items, cfg.copy(countShuttersAsOpenings = true))
        assertEquals(2, withShutters.openItems.size)
    }

    @Test
    fun timelinePolicy_filtersByWindowAndCategory() {
        val now = 10L * 24L * 3_600_000L
        val entries = listOf(
            SecurityTimelineEntry("1", now - 3_600_000L, "Front door opened", "openings"),
            SecurityTimelineEntry("2", now - 3_600_000L, "Alarm armed", "alarm"),
            SecurityTimelineEntry("3", now - 3L * 24L * 3_600_000L, "Gate opened", "openings"),
        )
        val last24 = SecurityTimelinePolicy.filter(entries, "openings", sevenDayWindow = false, nowMs = now)
        assertEquals(listOf("1"), last24.map { it.id })
        val last7 = SecurityTimelinePolicy.filter(entries, "openings", sevenDayWindow = true, nowMs = now)
        assertEquals(listOf("1", "3"), last7.map { it.id })
    }
}
