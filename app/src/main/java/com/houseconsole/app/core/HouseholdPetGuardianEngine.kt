package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

/**
 * #4 Pet Thermal & Alone-at-Home Safety Guardian evaluator (extracted from HouseholdLivingEngine
 * to keep file sizes modular while preserving the exact public `HouseholdLivingEngine` API).
 */
internal object HouseholdPetGuardianEngine {
    fun evaluate(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): HouseholdLivingEngine.PetGuardianStatus? {
        val pg = config.entities.petGuardian
        if (!pg.enabled) return null

        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) }
        val armed = pg.manualArmed || (pg.autoArmWhenAway && everyoneAway)

        val indoorClimates = ClimateIntelligence.homeClimates(config, entities)
        val areaTemps = if (pg.petAreaId.isNotBlank()) {
            entities.values.filter { e ->
                e.available && areaOf[e.id] == pg.petAreaId && (
                    (e.domain == "climate" && e.double("current_temperature") != null) ||
                        (e.domain == "sensor" && e.str("device_class") == "temperature" && e.state.toDoubleOrNull() != null)
                    )
            }.mapNotNull { it.double("current_temperature") ?: it.state.toDoubleOrNull() }
        } else emptyList()

        val allTemps = areaTemps.ifEmpty {
            val fromClimates = indoorClimates.mapNotNull { it.double("current_temperature") }.filter { it in 0.0..50.0 }
            fromClimates.ifEmpty {
                entities.values.filter { e ->
                    e.available && e.domain == "sensor" && e.str("device_class") == "temperature" &&
                        !listOf("outdoor", "outside", "exterior", "weather", "battery", "cpu", "pool").any { k ->
                            k in e.id.lowercase() || k in e.name.lowercase()
                        }
                }.mapNotNull { it.state.toDoubleOrNull() }.filter { it in 0.0..50.0 }
            }
        }
        val maxTemp = allTemps.maxOrNull()
        val minTemp = allTemps.minOrNull()
        val shownTemp = maxTemp ?: minTemp

        val petNames = pg.petNames.ifBlank { "Pets" }
        val cameraId = pg.petCameraId.takeIf { it.isNotBlank() && entities[it]?.available == true }
            ?: entities.values.firstOrNull { e ->
                e.domain == "camera" && e.available &&
                    listOf("pet", "living", "indoor", "lounge", "kitchen").any { it in e.id.lowercase() || it in e.name.lowercase() }
            }?.id

        val sun = entities["sun.sun"]
        val sunDown = sun?.state.equals("below_horizon", ignoreCase = true) ||
            (sun?.double("elevation") ?: 5.0) < -1.0
        val sunsetLight = pg.sunsetLightEntityId.takeIf { it.isNotBlank() }?.let { entities[it] }
        val sunsetLightCall = if (armed && sunDown && sunsetLight != null && sunsetLight.available && !sunsetLight.on) {
            ServiceCallSpec(sunsetLight.domain, "turn_on", sunsetLight.id)
        } else null

        if (armed && maxTemp != null && maxTemp >= pg.maxSafeTempC) {
            val coolZones = indoorClimates.filter { ClimateIntelligence.supportsMode(it, "cool") }
            val calls = coolZones.flatMap { c ->
                ClimateIntelligence.buildApplyCalls(c.id, "cool", pg.recoveryCoolTargetC, c.state, c.double("temperature"))
            }
            return HouseholdLivingEngine.PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = maxTemp,
                alertState = HouseholdLivingEngine.PetAlertState.TOO_HOT,
                headline = "$petNames alert · ${"%.1f".format(maxTemp)}° indoors!",
                detail = "Above ${pg.maxSafeTempC.roundToInt()}° safe limit while home is unattended.",
                recoveryLabel = if (calls.isNotEmpty()) "Cool to ${pg.recoveryCoolTargetC.roundToInt()}°" else null,
                recoveryCalls = calls,
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        if (armed && minTemp != null && minTemp <= pg.minSafeTempC) {
            val heatZones = indoorClimates.filter { ClimateIntelligence.supportsMode(it, "heat") }
            val calls = heatZones.flatMap { c ->
                ClimateIntelligence.buildApplyCalls(c.id, "heat", pg.recoveryHeatTargetC, c.state, c.double("temperature"))
            }
            return HouseholdLivingEngine.PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = minTemp,
                alertState = HouseholdLivingEngine.PetAlertState.TOO_COLD,
                headline = "$petNames alert · ${"%.1f".format(minTemp)}° indoors!",
                detail = "Below ${pg.minSafeTempC.roundToInt()}° safe limit while home is unattended.",
                recoveryLabel = if (calls.isNotEmpty()) "Heat to ${pg.recoveryHeatTargetC.roundToInt()}°" else null,
                recoveryCalls = calls,
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        if (sunsetLightCall != null) {
            return HouseholdLivingEngine.PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = shownTemp,
                alertState = HouseholdLivingEngine.PetAlertState.NEEDS_SUNSET_LIGHT,
                headline = "Sun down · $petNames home alone",
                detail = "${shownTemp?.let { "${"%.1f".format(it)}° safe · " }.orEmpty()}Turn on ${sunsetLight!!.name} so they aren't in the dark.",
                recoveryLabel = "Lamp On",
                recoveryCalls = listOf(sunsetLightCall),
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        return HouseholdLivingEngine.PetGuardianStatus(
            armed = armed,
            everyoneAway = everyoneAway,
            petNames = petNames,
            indoorTempC = shownTemp,
            alertState = HouseholdLivingEngine.PetAlertState.SAFE,
            headline = if (armed) "$petNames safe · ${shownTemp?.let { "${"%.1f".format(it)}°" } ?: "monitoring"}" else "Pet Guardian standby",
            detail = if (armed) {
                "Safe band ${pg.minSafeTempC.roundToInt()}°–${pg.maxSafeTempC.roundToInt()}° · active while away."
            } else {
                "Auto-arms when everyone leaves home."
            },
            cameraEntityId = cameraId,
        )
    }
}
