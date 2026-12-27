package com.houseconsole.app

import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityDoctorAdapter
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.EntityHealthDoctor
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EntityDoctorAdapterTest {

    @Test
    fun scanIsReadOnlyAndApplyPatchUpdatesOnlyTargetedSlot() {
        val cfg = EntityConfig(
            pvPower = "sensor.roof_solar_power",
            dishwasherState = "",
            evs = listOf(EvConfig(name = "Model Y", batteryLevel = "sensor.model_y_battery")),
        )
        val nowMs = 1_700_000_000_000L
        val entities = mapOf(
            "sensor.roof_solar_power_2" to Entity("sensor.roof_solar_power_2", "3100", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "sensor.model_y_battery" to Entity("sensor.model_y_battery", "82", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
        )
        val report = EntityDoctorAdapter.scan(cfg, entities, areaOf = emptyMap(), nowMs = nowMs)
        // Original cfg was not mutated by scan
        assertEquals("sensor.roof_solar_power", cfg.pvPower)
        assertEquals(2, report.scannedRefs)
        assertEquals(1, report.missingIssues.size)
        val patch = report.missingIssues.first().patch
        assertNotNull(patch)

        val updated = EntityDoctorAdapter.applyPatch(cfg, patch!!)
        assertEquals("sensor.roof_solar_power_2", updated.pvPower)
        assertEquals("sensor.model_y_battery", updated.resolvedEvs().first().batteryLevel)
        assertEquals("", updated.dishwasherState)
    }

    @Test
    fun applyPatchIgnoresEmptyReplacement() {
        val cfg = EntityConfig(pvPower = "sensor.old_pv")
        val emptyPatch = EntityHealthDoctor.DoctorPatch("field:pvPower", "Solar PV", "sensor.old_pv", "   ", "Blank", "Invalid")
        val updated = EntityDoctorAdapter.applyPatch(cfg, emptyPatch)
        assertEquals("sensor.old_pv", updated.pvPower)
        assertNull(EntityHealthDoctor.scan(emptyList(), emptyMap(), 1000L).missingIssues.firstOrNull())
    }
}
