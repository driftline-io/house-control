package com.houseconsole.app

import com.houseconsole.app.core.BatonConfig
import com.houseconsole.app.core.DepartureArrivalConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityDoctorAdapter
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.core.HouseholdBaton
import com.houseconsole.app.core.PetGuardianConfig
import com.houseconsole.app.core.SharedLivingConfig
import com.houseconsole.app.core.SubMeterGroup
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
    }

    @Test
    fun scanCoversPetBatonsDepartureVacationAndSharedLivingSlots() {
        val cfg = EntityConfig(
            vacationModeEntity = "input_boolean.vacation_old",
            petGuardian = PetGuardianConfig(
                sunsetLightEntityId = "light.porch_old",
                petCameraId = "camera.pet_cam",
            ),
            batons = BatonConfig(
                batons = listOf(HouseholdBaton(id = "feed_dog", title = "Feed Dog", autoSensorEntityId = "binary_sensor.bowl")),
            ),
            departureArrival = DepartureArrivalConfig(
                pathwayLightIds = listOf("light.path_1"),
                welcomeLightIds = listOf("light.entry_1"),
            ),
            sharedLiving = SharedLivingConfig(
                subMeters = listOf(SubMeterGroup(id = "suite", name = "Granny Flat", entityIds = listOf("sensor.suite_power"))),
            ),
        )
        val nowMs = 1_700_000_000_000L
        val entities = mapOf(
            "input_boolean.vacation_old_2" to Entity("input_boolean.vacation_old_2", "off", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "light.porch_old_2" to Entity("light.porch_old_2", "off", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "camera.pet_cam" to Entity("camera.pet_cam", "idle", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "binary_sensor.bowl" to Entity("binary_sensor.bowl", "off", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "light.path_1" to Entity("light.path_1", "off", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "light.entry_1" to Entity("light.entry_1", "off", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
            "sensor.suite_power" to Entity("sensor.suite_power", "120", JsonObject(emptyMap()), lastChanged = nowMs / 1000.0),
        )
        val report = EntityDoctorAdapter.scan(cfg, entities, emptyMap(), nowMs = nowMs)
        assertEquals(7, report.scannedRefs)
        assertEquals(2, report.missingIssues.size)
        val patched = report.suggestedPatches.fold(cfg) { acc, patch -> EntityDoctorAdapter.applyPatch(acc, patch) }
        assertEquals("input_boolean.vacation_old_2", patched.vacationModeEntity)
        assertEquals("light.porch_old_2", patched.petGuardian.sunsetLightEntityId)
    }
}
