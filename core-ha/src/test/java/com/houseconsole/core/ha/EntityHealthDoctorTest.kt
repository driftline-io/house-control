package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityHealthDoctorTest {

    private val nowMs = 1_700_000_000_000L
    private val nowSec = nowMs / 1000.0

    @Test
    fun blankRefsProduceZeroAlarms() {
        val refs = listOf(
            EntityHealthDoctor.DoctorRefSpec("field:dishwasher", "Dishwasher", "Appliances", ""),
            EntityHealthDoctor.DoctorRefSpec("field:pool", "Pool Temp", "Pool", "   "),
        )
        val report = EntityHealthDoctor.scan(refs, entities = emptyMap(), nowMs = nowMs, includeUnassignedAreas = true)
        assertEquals(0, report.scannedRefs)
        assertEquals(0, report.totalIssues)
        assertTrue(report.suggestedPatches.isEmpty())
    }

    @Test
    fun missingEntitySuggestsUniqueSlugOrTokenMatchAndRedactsSecrets() {
        val refs = listOf(
            EntityHealthDoctor.DoctorRefSpec("field:pvPower", "Solar PV https://secret.local/api?token=abc123", "Energy", "sensor.inverter_solar_power", setOf("sensor")),
            EntityHealthDoctor.DoctorRefSpec("field:loadPower", "Home Load", "Energy", "sensor.house_load_power_1", setOf("sensor")),
            EntityHealthDoctor.DoctorRefSpec("field:ambig", "Ambiguous", "Climate", "sensor.room_temp_old", setOf("sensor")),
            EntityHealthDoctor.DoctorRefSpec("field:stale", "Stale Sensor", "Climate", "sensor.patio_temp", setOf("sensor")),
        )
        val entities = mapOf(
            "sensor.inverter_solar_power_2" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "sensor.inverter_solar_power_2",
                name = "Solar Power " + "eyJhbGciOiJ" + "IUzI1NiJ9.payload123.sig456",
                domain = "sensor",
                state = "2400",
                lastChangedEpochSec = nowSec - 60,
                areaId = "utility",
            ),
            "sensor.house_load_power" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "sensor.house_load_power",
                name = "Main House Load Power",
                domain = "sensor",
                state = "950",
                lastChangedEpochSec = nowSec - 60,
                areaId = "utility",
            ),
            "sensor.room_temp_east" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "sensor.room_temp_east",
                name = "East Room Temp",
                domain = "sensor",
                state = "21.2",
                lastChangedEpochSec = nowSec - 60,
                areaId = "living",
            ),
            "sensor.room_temp_west" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "sensor.room_temp_west",
                name = "West Room Temp",
                domain = "sensor",
                state = "20.8",
                lastChangedEpochSec = nowSec - 60,
                areaId = "bedroom",
            ),
            "sensor.patio_temp" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "sensor.patio_temp",
                name = "Patio Temp",
                domain = "sensor",
                state = "unavailable",
                lastChangedEpochSec = nowSec - (30 * 3600.0),
                areaId = "patio",
            ),
            "light.hall_sconce" to EntityHealthDoctor.DoctorEntitySnapshot(
                id = "light.hall_sconce",
                name = "Hall Sconce",
                domain = "light",
                state = "off",
                lastChangedEpochSec = nowSec - 60,
                areaId = null,
            ),
        )
        val report = EntityHealthDoctor.scan(refs, entities, nowMs = nowMs)
        assertEquals(4, report.scannedRefs)
        assertEquals(3, report.missingIssues.size)
        assertEquals(1, report.unavailableIssues.size)
        assertEquals(1, report.unassignedAreaIssues.size)

        val pvPatch = report.missingIssues.first { it.entityId == "sensor.inverter_solar_power" }.patch
        assertNotNull(pvPatch)
        assertEquals("sensor.inverter_solar_power_2", pvPatch!!.toEntityId)
        assertFalse(pvPatch.slotLabel.contains("secret.local"))
        assertFalse(pvPatch.slotLabel.contains("abc123"))
        assertFalse(pvPatch.candidateName.contains("eyJhbG"))

        val ambigIssue = report.missingIssues.first { it.entityId == "sensor.room_temp_old" }
        assertNull(ambigIssue.patch)
        assertTrue(report.unavailableIssues.first().detail.contains("30h"))
        assertEquals("light.hall_sconce", report.unassignedAreaIssues.first().entityId)
    }
}
