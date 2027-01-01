package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity

/**
 * Scans live Home Assistant entities and suggests mappings for blank [EntityConfig] fields
 * using standard HA domains, `device_class` attributes, and common naming conventions.
 * Never overwrites fields that are already configured.
 */
object EntityAutoDetector {

    data class DetectionResult(val config: EntityConfig, val filledCount: Int)

    fun detect(current: EntityConfig, entities: Map<String, Entity>): DetectionResult {
        val all = entities.values.filter { it.state != "unavailable" }
        val sensors = all.filter { it.domain == "sensor" }
        val binaries = all.filter { it.domain == "binary_sensor" }
        val switches = all.filter { it.domain == "switch" || it.domain == "input_boolean" }

        fun pick(
            candidates: List<Entity>,
            deviceClass: String? = null,
            mustContainAll: List<String> = emptyList(),
            anyOf: List<String> = emptyList(),
            exclude: List<String> = emptyList(),
            preferNumeric: Boolean = false,
        ): String {
            val filtered = candidates.filter { e ->
                val text = "${e.id} ${e.name}".lowercase()
                if (deviceClass != null && e.str("device_class") != deviceClass) return@filter false
                if (mustContainAll.any { it !in text }) return@filter false
                if (anyOf.isNotEmpty() && anyOf.none { it in text }) return@filter false
                if (exclude.any { it in text }) return@filter false
                true
            }
            if (filtered.isEmpty()) return ""
            val ranked = filtered.sortedWith(
                compareByDescending<Entity> {
                    if (!preferNumeric) 0 else if (it.state.toDoubleOrNull() != null) 1 else 0
                }.thenByDescending { e ->
                    val id = e.id.lowercase()
                    if (anyOf.any { it in id }) 1 else 0
                }.thenBy { it.id.length },
            )
            return ranked.first().id
        }

        fun pickPower(anyOf: List<String>, exclude: List<String> = emptyList()): String =
            pick(sensors, deviceClass = "power", anyOf = anyOf, exclude = exclude, preferNumeric = true)
                .ifBlank { pick(sensors, anyOf = anyOf.map { "${it}_power" } + anyOf.map { "$it power" }, exclude = exclude, preferNumeric = true) }

        fun pickEnergy(anyOf: List<String>, exclude: List<String> = emptyList()): String =
            pick(sensors, deviceClass = "energy", anyOf = anyOf, exclude = exclude, preferNumeric = true)

        var count = 0
        fun fill(existing: String, candidate: () -> String): String {
            if (existing.isNotBlank()) return existing
            val found = candidate()
            if (found.isNotBlank()) count++
            return found
        }

        // Detect all EVs whose battery + range sensors share a common slug (e.g. sensor.my_ev_battery_level + sensor.my_ev_range)
        val detectedEvSlugs = linkedSetOf<String>()
        sensors.filter { s ->
            val base = s.id.removePrefix("sensor.").removeSuffix("_battery_level")
            base != s.id.removePrefix("sensor.") && entities.keys.any { it.startsWith("sensor.${base}_") && "range" in it }
        }.forEach { s ->
            detectedEvSlugs += s.id.removePrefix("sensor.").removeSuffix("_battery_level")
        }
        val fallbackEvBattery = pick(
            sensors,
            deviceClass = "battery",
            anyOf = listOf("_ev_", "_ev", "ev_", "car", "vehicle", "tesla", "rivian", "polestar", "ioniq", "byd", "atto", "model_"),
            exclude = listOf("phone", "watch", "tablet", "ipad", "pixel", "iphone", "home_battery", "solar", "inverter"),
            preferNumeric = true,
        )
        if (fallbackEvBattery.isNotBlank()) {
            detectedEvSlugs += fallbackEvBattery.removePrefix("sensor.")
                .replace(Regex("_(battery_level|battery|soc|state_of_charge)$"), "")
        }

        fun buildEvFromSlug(slug: String, existing: EvConfig): EvConfig {
            fun pickFor(domain: String, anyOf: List<String>, exclude: List<String> = emptyList()): String {
                val pool = all.filter { it.domain == domain && slug in it.id.lowercase() }
                return pick(pool, anyOf = anyOf, exclude = exclude)
            }
            return existing.copy(
                prefix = fill(existing.prefix) { "${slug}_" },
                name = fill(existing.name) { slug.replace('_', ' ').replaceFirstChar(Char::uppercase) },
                batteryLevel = fill(existing.batteryLevel) { pickFor("sensor", listOf("battery_level", "battery", "soc")) },
                range = fill(existing.range) { pickFor("sensor", listOf("range")) },
                charging = fill(existing.charging) { pickFor("binary_sensor", listOf("charg")).ifBlank { pickFor("sensor", listOf("charging_state", "charger_state")) } },
                power = fill(existing.power) { pickFor("sensor", listOf("power", "charger_power")) },
                cable = fill(existing.cable) { pickFor("binary_sensor", listOf("plug", "cable", "charge_port")) },
                location = fill(existing.location) { pickFor("device_tracker", listOf("location", "tracker", slug)) },
                lock = fill(existing.lock) { pickFor("lock", listOf("lock", "door", slug), exclude = listOf("charge_cable", "cable", "charge_port", "child", "glovebox", "speed_limit", "valet")) },
                insideTemp = fill(existing.insideTemp) { pickFor("sensor", listOf("inside_temp", "interior_temp", "cabin_temp", "temperature")) },
                climate = fill(existing.climate) { pickFor("climate", listOf("climate", "hvac", slug)) },
            )
        }

        val mergedEvs = current.resolvedEvs().toMutableList()
        for (slug in detectedEvSlugs) {
            val matchIdx = mergedEvs.indexOfFirst {
                it.prefix.trim().trimEnd('_').equals(slug, ignoreCase = true) ||
                    slug in it.batteryLevel.lowercase()
            }
            if (matchIdx >= 0) {
                mergedEvs[matchIdx] = buildEvFromSlug(slug, mergedEvs[matchIdx])
            } else {
                mergedEvs += buildEvFromSlug(slug, EvConfig())
            }
        }

        val updated = current.copy(
            // Energy / Solar / Battery
            pvPower = fill(current.pvPower) { pickPower(listOf("pv_power", "solar_power", "total_dc_power", "pv", "solar"), exclude = listOf("pv1", "pv2", "mppt", "forecast", "daily", "today", "tomorrow")) },
            pv1Power = fill(current.pv1Power) { pickPower(listOf("pv1", "mppt1", "mppt_1", "string_1")) },
            pv2Power = fill(current.pv2Power) { pickPower(listOf("pv2", "mppt2", "mppt_2", "string_2")) },
            loadPower = fill(current.loadPower) { pickPower(listOf("load_power", "house_load", "home_load", "consumption_power", "load"), exclude = listOf("daily", "today", "car", "ev", "pool", "washer", "dryer")) },
            batteryPower = fill(current.batteryPower) { pickPower(listOf("battery_power", "batt_power", "powerwall_battery"), exclude = listOf("car", "ev", "phone")) },
            gridImportPower = fill(current.gridImportPower) { pickPower(listOf("grid_import", "import_power", "import_from_grid", "grid_power"), exclude = listOf("export", "daily", "today")) },
            gridExportPower = fill(current.gridExportPower) { pickPower(listOf("grid_export", "export_power", "export_to_grid"), exclude = listOf("import", "daily", "today")) },
            batterySoc = fill(current.batterySoc) { pick(sensors, deviceClass = "battery", anyOf = listOf("battery_level", "battery_soc", "battery_charge", "powerwall", "sungrow", "inverter", "home_battery"), exclude = listOf("phone", "watch", "tablet", "pixel", "iphone", "ipad", "car", "ev", "remote", "motion", "contact"), preferNumeric = true) },
            batteryCapacity = fill(current.batteryCapacity) { pick(sensors, anyOf = listOf("battery_capacity"), exclude = listOf("car", "ev")) },
            batterySoh = fill(current.batterySoh) { pick(sensors, anyOf = listOf("battery_soh", "state_of_health"), exclude = listOf("car", "ev")) },
            batteryTemp = fill(current.batteryTemp) { pick(sensors, deviceClass = "temperature", anyOf = listOf("battery_temp", "inverter_battery"), exclude = listOf("phone", "car", "ev")) },
            dailyPv = fill(current.dailyPv) { pickEnergy(listOf("daily_pv", "pv_today", "solar_today", "daily_solar", "daily_pv_generation")) },
            dailyGridImport = fill(current.dailyGridImport) { pickEnergy(listOf("daily_imported", "daily_grid_import", "grid_import_today")) },
            dailyGridExport = fill(current.dailyGridExport) { pickEnergy(listOf("daily_export", "daily_grid_export", "grid_export_today")) },
            dailyBatteryCharge = fill(current.dailyBatteryCharge) { pickEnergy(listOf("daily_battery_charge", "battery_charge_today")) },
            dailyBatteryDischarge = fill(current.dailyBatteryDischarge) { pickEnergy(listOf("daily_battery_discharge", "battery_discharge_today")) },
            dailyLoad = fill(current.dailyLoad) { pickEnergy(listOf("daily_load", "daily_direct_energy_consumption", "house_load_today", "daily_consumption")) },
            forecastToday = fill(current.forecastToday) { pickEnergy(listOf("solcast_pv_forecast_forecast_today", "forecast_today", "energy_production_today")) },
            forecastRemaining = fill(current.forecastRemaining) { pickEnergy(listOf("solcast_pv_forecast_forecast_remaining_today", "forecast_remaining", "remaining_today")) },
            forecastTomorrow = fill(current.forecastTomorrow) { pickEnergy(listOf("solcast_pv_forecast_forecast_tomorrow", "forecast_tomorrow", "energy_production_tomorrow")) },
            forecastNow = fill(current.forecastNow) { pickPower(listOf("solcast_pv_forecast_power_now", "power_now")) },
            forecastCurrentHour = fill(current.forecastCurrentHour) { pickEnergy(listOf("energy_current_hour", "forecast_this_hour")) },
            forecastNextHour = fill(current.forecastNextHour) { pickEnergy(listOf("energy_next_hour", "forecast_next_hour")) },

            // Pool
            poolHeater = fill(current.poolHeater) { pick(all.filter { it.domain == "climate" }, anyOf = listOf("pool", "spa")) },
            poolWaterTemp = fill(current.poolWaterTemp) { pick(sensors, deviceClass = "temperature", anyOf = listOf("pool", "spa"), preferNumeric = true) },
            poolPump = fill(current.poolPump) { pick(switches, mustContainAll = listOf("pool"), anyOf = listOf("pump", "filter")) },
            poolLights = fill(current.poolLights) { pick(all.filter { it.domain == "light" || it.domain == "switch" }, mustContainAll = listOf("pool"), anyOf = listOf("light")) },
            poolJets = fill(current.poolJets) { pick(switches, anyOf = listOf("pool_jet", "spa_jet", "jets")) },
            poolBubbles = fill(current.poolBubbles) { pick(switches, anyOf = listOf("bubble", "blower")) },
            poolPh = fill(current.poolPh) { pick(sensors, anyOf = listOf("pool_ph", "_ph"), exclude = listOf("setpoint", "phone", "phase", "photo", "graph"), preferNumeric = true) },
            poolPhSetpoint = fill(current.poolPhSetpoint) { pick(all.filter { it.domain == "number" || it.domain == "sensor" }, anyOf = listOf("ph_setpoint", "ph_target")) },
            poolOrp = fill(current.poolOrp) { pick(sensors, anyOf = listOf("orp"), preferNumeric = true) },
            poolChlorinator = fill(current.poolChlorinator) { pick(switches + sensors, anyOf = listOf("chlorinator", "chlorine")) },
            poolVacuum = fill(current.poolVacuum) { pick(all.filter { it.domain == "vacuum" || it.domain == "switch" }, anyOf = listOf("pool_vac", "pool_robot", "zodiac", "dolphin", "polaris")) },

            // Appliances
            coffeeSwitch = fill(current.coffeeSwitch) { pick(switches, anyOf = listOf("coffee", "espresso", "marzocco", "linea", "micra")) },
            coffeeSteamBoiler = fill(current.coffeeSteamBoiler) { pick(switches, anyOf = listOf("steam_boiler")) },
            coffeeBrewing = fill(current.coffeeBrewing) { pick(binaries, anyOf = listOf("brewing", "brew_active")) },
            coffeeTankEmpty = fill(current.coffeeTankEmpty) { pick(binaries, anyOf = listOf("water_tank", "tank_empty")) },
            washerSwitch = fill(current.washerSwitch) { pick(switches, anyOf = listOf("washer", "washing_machine"), exclude = listOf("dishwasher")) },
            washerPower = fill(current.washerPower) { pickPower(listOf("washer", "washing_machine"), exclude = listOf("dishwasher")) },
            washerStatus = fill(current.washerStatus) { pick(sensors, anyOf = listOf("washer_status", "washing_machine_status", "washer_state"), exclude = listOf("dishwasher")) },
            washerRemaining = fill(current.washerRemaining) { pick(sensors, anyOf = listOf("washer_remaining", "washing_machine_remaining"), exclude = listOf("dishwasher")) },
            dryerRunning = fill(current.dryerRunning) { pick(binaries + switches, anyOf = listOf("dryer_running", "clothes_dryer_running")) },
            dryerPower = fill(current.dryerPower) { pickPower(listOf("dryer")) },
            dryerStatus = fill(current.dryerStatus) { pick(sensors, anyOf = listOf("dryer_status", "dryer_state")) },
            dishwasherState = fill(current.dishwasherState) { pick(sensors, anyOf = listOf("dishwasher_operation_state", "dishwasher_state", "dishwasher_status")) },
            dishwasherPower = fill(current.dishwasherPower) { pickPower(listOf("dishwasher")) },
            dishwasherFinishTime = fill(current.dishwasherFinishTime) { pick(sensors, anyOf = listOf("dishwasher_finish", "dishwasher_remaining")) },
            dishwasherDoor = fill(current.dishwasherDoor) { pick(binaries, anyOf = listOf("dishwasher_door")) },

            // Weather & Air Quality
            weatherEntity = fill(current.weatherEntity) { all.firstOrNull { it.domain == "weather" }?.id.orEmpty() },
            aqiEntity = fill(current.aqiEntity) { pick(sensors, deviceClass = "aqi", preferNumeric = true).ifBlank { pick(sensors, anyOf = listOf("_aqi", "air_quality_index"), preferNumeric = true) } },
            pm25Entity = fill(current.pm25Entity) { pick(sensors, deviceClass = "pm25", preferNumeric = true).ifBlank { pick(sensors, anyOf = listOf("pm25", "pm2_5", "pm_2_5"), preferNumeric = true) } },
            uvEntity = fill(current.uvEntity) { pick(sensors, anyOf = listOf("uv_index", "max_uv"), preferNumeric = true) },

            // Security & Helpers
            doorbellCamera = fill(current.doorbellCamera) { pick(all.filter { it.domain == "camera" }, anyOf = listOf("doorbell", "front_door", "porch", "entry")) },
            broadcastScript = fill(current.broadcastScript) { pick(all.filter { it.domain == "script" }, anyOf = listOf("broadcast", "announce")) },
        ).withEvs(mergedEvs)

        return DetectionResult(updated, count)
    }
}
