package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity

internal object VacationEntityResolver {
    private val VACATION_EXACT_IDS = listOf(
        "input_boolean.vacation_mode",
        "input_boolean.holiday_mode",
        "input_boolean.vacation",
        "input_boolean.holiday",
        "binary_sensor.vacation_mode",
        "binary_sensor.holiday_mode",
        "binary_sensor.vacation",
        "binary_sensor.holiday",
    )

    private val VACATION_EXCLUDE_TOKENS = listOf(
        "underfloor", "thermostat", "heater", "boiler", "climate", "hvac",
        "hot_water", "water_heater", "pool", "sprinkler", "irrigation",
        "schedule", "calendar", "public_holiday", "public holiday",
        "school_holiday", "school holiday", "bank_holiday", "bank holiday", "workday",
    )

    private val VACATION_SELECT_STATES = setOf(
        "vacation", "holiday", "on vacation", "on holiday", "on_vacation", "on_holiday",
        "vacation mode", "holiday mode", "extended away", "extended_away",
    )

    private val HOME_MODE_SELECT_TOKENS = listOf(
        "house_mode", "home_mode", "house mode", "home mode", "occupancy_mode", "presence_mode",
    )

    fun vacationModeEntity(config: AppConfig, entities: Map<String, Entity>): Entity? {
        val explicit = config.entities.vacationModeEntity.trim()
        if (explicit.isNotBlank()) return entities[explicit]
        for (id in VACATION_EXACT_IDS) {
            entities[id]?.let { return it }
        }
        val toggleCandidate = entities.values
            .filter { e ->
                if (e.domain != "input_boolean" && e.domain != "binary_sensor") return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                if (VACATION_EXCLUDE_TOKENS.any { it in slug || it in name }) return@filter false
                "vacation" in slug || "holiday" in slug || "vacation" in name || "holiday" in name
            }
            .sortedWith(
                compareBy<Entity> { if (it.domain == "input_boolean") 0 else 1 }
                    .thenBy { if ("mode" in it.id.lowercase() || "mode" in it.name.lowercase()) 0 else 1 }
                    .thenBy { it.id.lowercase() },
            )
            .firstOrNull()
        if (toggleCandidate != null) return toggleCandidate

        return entities.values
            .filter { e ->
                if (e.domain != "input_select" && e.domain != "select") return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                HOME_MODE_SELECT_TOKENS.any { it in slug || it in name }
            }
            .sortedBy { it.id.lowercase() }
            .firstOrNull()
    }

    fun isVacationModeEntityActive(entity: Entity): Boolean {
        if (!entity.available) return false
        return when (entity.domain) {
            "input_boolean", "binary_sensor", "switch" -> entity.on
            "input_select", "select" -> entity.state.trim().lowercase() in VACATION_SELECT_STATES
            else -> false
        }
    }

    fun vacationAutomations(entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { e ->
                if (e.domain != "automation" || !e.available) return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                if (VACATION_EXCLUDE_TOKENS.any { it in slug || it in name }) return@filter false
                "vacation" in slug || "holiday" in slug || "vacation" in name || "holiday" in name
            }
            .sortedBy { it.name.lowercase() }

    fun vacationStatus(
        config: AppConfig,
        entities: Map<String, Entity>,
        simulatorActive: Boolean = false,
        nowSec: Double = System.currentTimeMillis() / 1000.0,
    ): EntityResolver.VacationStatus {
        val modeEntity = vacationModeEntity(config, entities)
        val entityActive = modeEntity != null && isVacationModeEntityActive(modeEntity)
        val vacationAlarm = entities.values.firstOrNull {
            it.domain == "alarm_control_panel" && it.state.equals("armed_vacation", ignoreCase = true)
        }
        val alarmVacation = vacationAlarm != null
        val simEnabled = config.entities.vacation.enabled
        val simRunning = simulatorActive
        val anyoneHome = EntityResolver.people(entities).any { it.state.equals("home", ignoreCase = true) }
        val active = entityActive || alarmVacation || simRunning || (simEnabled && !anyoneHome)
        if (!active) return EntityResolver.VacationStatus(active = false, title = "Vacation Mode", detail = "")

        val activeEntity = modeEntity?.takeIf { entityActive }
        val title = when {
            activeEntity != null && (activeEntity.domain == "input_select" || activeEntity.domain == "select") -> {
                if ("holiday" in activeEntity.state.lowercase()) "Holiday Mode" else "Vacation Mode"
            }
            activeEntity != null -> activeEntity.name.trim().ifBlank { "Vacation Mode" }
            else -> "Vacation Mode"
        }

        val sinceSec = listOfNotNull(
            modeEntity?.takeIf { entityActive && it.lastChanged > 1_000_000_000.0 }?.lastChanged,
            vacationAlarm?.takeIf { it.lastChanged > 1_000_000_000.0 }?.lastChanged,
        ).minOrNull()

        val parts = mutableListOf<String>()
        if (sinceSec != null && nowSec >= sinceSec) {
            val totalMin = ((nowSec - sinceSec) / 60.0).toLong().coerceAtLeast(0L)
            val dur = when {
                totalMin < 1L -> "Just turned on"
                totalMin < 60L -> "Active for ${totalMin}m"
                totalMin < 24L * 60L -> {
                    val h = totalMin / 60L
                    val m = totalMin % 60L
                    if (m == 0L) "Active for ${h}h" else "Active for ${h}h ${m}m"
                }
                else -> {
                    val d = totalMin / (24L * 60L)
                    val h = (totalMin % (24L * 60L)) / 60L
                    if (h == 0L) "Active for ${d}d" else "Active for ${d}d ${h}h"
                }
            }
            parts += dur
        }
        if (alarmVacation) parts += "Alarm armed (Vacation)"
        val dryAcs = entities.values.filter { e ->
            e.domain == "climate" && e.available && e.state.equals("dry", ignoreCase = true) &&
                !EntityResolver.isEvEntity(config, e.id) && e.id != config.entities.poolHeater &&
                "underfloor" !in e.id.lowercase()
        }
        if (dryAcs.isNotEmpty()) {
            val temps = dryAcs.mapNotNull { it.double("temperature")?.let { t -> Math.round(t) } }.distinct()
            val tempSuffix = if (temps.size == 1) " ${temps.first()}°" else ""
            parts += "${dryAcs.size} ${if (dryAcs.size == 1) "AC" else "ACs"} on Dry$tempSuffix"
        }
        val haLightsReplayOn = entities["automation.house_console_vacation_lights"]?.on == true
        if (haLightsReplayOn && !anyoneHome) parts += "Replaying evening lights (HA)"
        else if (simRunning) parts += "Replaying evening lights"
        else if (simEnabled || haLightsReplayOn) parts += "Evening light simulator armed"
        if (parts.isEmpty()) parts += "Home is in ${title.lowercase()}"

        val toggleId = modeEntity?.id?.takeIf { entityActive && (modeEntity.domain == "input_boolean" || modeEntity.domain == "switch") }

        return EntityResolver.VacationStatus(
            active = true,
            title = title,
            detail = parts.joinToString(" · "),
            toggleEntityId = toggleId,
            alarmArmedVacation = alarmVacation,
            simulatorEnabled = simEnabled,
            simulatorRunning = simRunning,
            sinceSec = sinceSec,
        )
    }
}
