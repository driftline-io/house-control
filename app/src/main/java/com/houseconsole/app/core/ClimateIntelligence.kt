package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Pure, unit-testable multi-zone climate intelligence engine:
 *  1. Quick Timed Climate Overrides (Boost, Auto-Off, Eco, Dry, Peak Shift, Pre-Condition)
 *     that work on any HA `climate.*` entity with zero HA helper YAML and auto-revert on expiry.
 *  2. Magnus-Tetens Dew Point & Mould/Condensation Risk Scanner across all indoor rooms
 *     with 1-tap `Dry 1h` or `Exhaust On` mitigation.
 *  3. Tariff- & Solar-Aware Peak Setpoint Shifting and Solar/Off-Peak Pre-Cool / Pre-Heat advisor.
 */
object ClimateIntelligence {

    const val KIND_BOOST = "boost"
    const val KIND_AUTO_OFF = "auto_off"
    const val KIND_ECO = "eco"
    const val KIND_DRY = "dry"
    const val KIND_PEAK_SHIFT = "peak_shift"
    const val KIND_PRECONDITION = "precondition"

    private val OUTDOOR_AREA_KEYWORDS = listOf(
        "outdoor", "outside", "garden", "yard", "backyard", "frontyard", "front yard",
        "porch", "patio", "deck", "balcony", "veranda", "verandah", "alfresco", "pool",
        "driveway", "courtyard", "exterior", "carport", "shed", "roof", "street",
    )

    private val NON_ROOM_AREA_EXACT = setOf(
        "house", "home", "entire_house", "entire house", "whole_house", "whole house",
        "whole_home", "whole home", "entire_home", "entire home", "property", "all",
        "general", "utility", "plant", "solar", "system", "servers", "network",
    )

    private val NON_ROOM_AREA_KEYWORDS = listOf(
        "garage", "carport", "shed", "attic", "roof_space", "roof space", "crawlspace",
        "subfloor", "plant_room", "plant room", "utility_room",
    )

    private val NON_ROOM_TEMP_KEYWORDS = listOf(
        "apparent", "feels", "dew", "min", "max", "forecast", "outdoor", "outside",
        "weather", "bom", "openmeteo", "openweathermap", "tempest", "ambient", "station",
        "battery", "cpu", "processor", "gpu", "soc", "disk", "ssd", "nvme", "chip",
        "water", "fridge", "freezer", "oven", "stove", "boiler", "coffee", "pool",
        "spa", "aquarium", "soil", "hot_water", "colour", "color", "kelvin", "car",
        "ev_", "charger", "inverter", "panel", "core", "motherboard", "board",
        "wine", "kegerator", "cellar",
    )

    private val NON_ROOM_HUMIDITY_KEYWORDS = listOf(
        "outdoor", "outside", "forecast", "soil", "plant", "moisture", "fridge",
        "freezer", "absolute", "battery", "car", "ev_", "weather", "bom",
        "openmeteo", "openweathermap", "tempest", "ambient", "station", "rain", "wind", "dew",
    )

    private val EXHAUST_FAN_KEYWORDS = listOf(
        "exhaust", "extractor", "vent", "dehumid", "bath_fan", "bathroom_fan",
        "ensuite_fan", "laundry_fan", "moisture", "humidity",
    )

    private val ACTIVE_CLIMATE_MODES = setOf("cool", "heat", "heat_cool", "auto", "dry", "fan_only")

    fun isWaterOrPoolClimate(entity: Entity, config: AppConfig = AppConfig()): Boolean {
        if (config.entities.poolHeater.isNotBlank() && entity.id == config.entities.poolHeater) return true
        val low = "${entity.id} ${entity.name}".lowercase()
        val tokens = low.split(Regex("[^a-z0-9]+"))
        return "pool" in tokens || "spa" in tokens || "hot_water" in low || "hot water" in low || "water_heater" in low || "water heater" in low
    }

    internal fun isNonLivingArea(area: Area): Boolean {
        if (isOutdoorAreaName(area.name) || isOutdoorAreaName(area.id)) return true
        val nameLow = area.name.trim().lowercase()
        val idLow = area.id.trim().lowercase()
        if (nameLow in NON_ROOM_AREA_EXACT || idLow in NON_ROOM_AREA_EXACT) return true
        return NON_ROOM_AREA_KEYWORDS.any { it in nameLow || it in idLow }
    }

    /* ------------------------------------------------------------------ */
    /* 1. QUICK TIMED CLIMATE OVERRIDES                                   */
    /* ------------------------------------------------------------------ */

    data class OverridePlan(
        val override: ClimateOverride,
        val calls: List<ServiceCallSpec>,
        val summary: String,
    )

    fun homeClimates(config: AppConfig, entities: Map<String, Entity>): List<Entity> {
        val ec = config.entities
        val excluded = ec.excludedEntities.toSet()
        return entities.values
            .filter { e ->
                e.domain == "climate" &&
                    e.available &&
                    e.id !in excluded &&
                    !EntityResolver.isEvEntity(config, e.id) &&
                    !isWaterOrPoolClimate(e, config)
            }
            .sortedBy { it.name.lowercase() }
    }

    fun activeOverrides(overrides: List<ClimateOverride>, nowMs: Long): List<ClimateOverride> =
        overrides.filter { it.untilMs > nowMs }

    fun activeOverrideFor(entityId: String, overrides: List<ClimateOverride>, nowMs: Long): ClimateOverride? =
        overrides.firstOrNull { it.entityId == entityId && it.untilMs > nowMs }

    fun expiredOverrides(overrides: List<ClimateOverride>, nowMs: Long): List<ClimateOverride> =
        overrides.filter { it.untilMs in 1L..nowMs }

    fun formatRemaining(untilMs: Long, nowMs: Long): String {
        val remMs = (untilMs - nowMs).coerceAtLeast(0L)
        if (remMs <= 0L) return "0m"
        val totalMin = ceil(remMs / 60_000.0).toLong().coerceAtLeast(1L)
        return when {
            totalMin < 60L -> "${totalMin}m"
            else -> {
                val h = totalMin / 60L
                val m = totalMin % 60L
                if (m == 0L) "${h}h" else "${h}h ${m}m"
            }
        }
    }

    fun formatClockHm(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        return "%02d:%02d".format(zdt.hour, zdt.minute)
    }

    fun supportsMode(entity: Entity, mode: String): Boolean {
        val modes = entity.strings("hvac_modes")
        if (modes.isEmpty()) return mode in setOf("off", "cool", "heat")
        return modes.any { it.equals(mode, ignoreCase = true) }
    }

    private fun climateEntityIsFahrenheit(entity: Entity, haDefaultIsF: Boolean): Boolean =
        HouseUnits.isEntityFahrenheit(entity, haDefaultIsF) ||
            ((entity.double("min_temp") ?: 0.0) > 40.0 || (entity.double("max_temp") ?: 0.0) > 45.0)

    private fun roundHalf(v: Double): Double = (v * 2.0).roundToInt() / 2.0

    private fun clampTemp(entity: Entity, v: Double, entityIsF: Boolean = false): Double {
        val lo = entity.double("min_temp") ?: if (entityIsF) 50.0 else 16.0
        val hi = (entity.double("max_temp") ?: if (entityIsF) 90.0 else 30.0).coerceAtLeast(lo + if (entityIsF) 2.0 else 1.0)
        val clamped = v.coerceIn(lo, hi)
        return if (entityIsF) clamped.roundToInt().toDouble() else roundHalf(clamped)
    }

    /**
     * Builds a timed climate override plan (and the exact HA service calls to apply it) for any
     * `climate.*` entity. Preserves [existingOverride]'s original restore state when chaining/extending
     * overrides on the same zone so expiry/cancel always returns to the true prior state.
     */
    fun buildOverridePlan(
        entity: Entity,
        outsideTempC: Double?,
        kind: String,
        durationMinutes: Int,
        nowMs: Long = System.currentTimeMillis(),
        existingOverride: ClimateOverride? = null,
        explicitMode: String? = null,
        explicitTargetTemp: Double? = null,
        explicitLabel: String? = null,
        haIsFahrenheit: Boolean = false,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
    ): OverridePlan? {
        if (entity.domain != "climate" || !entity.available) return null
        val mins = durationMinutes.coerceIn(5, 12 * 60)
        val untilMs = nowMs + mins * 60_000L
        val curState = entity.state.lowercase().ifBlank { "off" }
        val entityIsF = climateEntityIsFahrenheit(entity, haIsFahrenheit)
        val entityUnit = if (entityIsF) "°F" else "°C"
        val curTarget = entity.double("temperature")
        val curTargetC = curTarget?.let { HouseUnits.tempToC(it, entityUnit, entityIsF) }
        val curRoomTemp = entity.double("current_temperature")
        val curRoomTempC = curRoomTemp?.let { HouseUnits.tempToC(it, entityUnit, entityIsF) }
        val modes = entity.strings("hvac_modes").map { it.lowercase() }
        val hasCool = supportsMode(entity, "cool")
        val hasHeat = supportsMode(entity, "heat")
        val hasDry = supportsMode(entity, "dry")

        // Preserve original pre-override state if chaining onto an existing active override
        val baseRestoreMode = existingOverride?.restoreMode?.takeIf { it.isNotBlank() } ?: curState
        val baseRestoreTemp = if (existingOverride != null) existingOverride.restoreTemp else curTarget

        fun pickComfortMode(): String {
            val refTempC = curRoomTempC ?: outsideTempC ?: 23.0
            return when {
                hasCool && !hasHeat -> "cool"
                hasHeat && !hasCool -> "heat"
                hasCool && hasHeat -> if (refTempC >= 22.5) "cool" else "heat"
                "heat_cool" in modes -> "heat_cool"
                "auto" in modes -> "auto"
                else -> modes.firstOrNull { it != "off" } ?: "cool"
            }
        }

        val targetMode: String
        val targetTemp: Double?
        val restoreMode: String
        val restoreTemp: Double?
        val label: String

        when (kind) {
            KIND_BOOST -> {
                val chosenMode = explicitMode?.lowercase()?.takeIf { it.isNotBlank() } ?: when (curState) {
                    "cool", "heat" -> curState
                    else -> pickComfortMode()
                }
                if (modes.isNotEmpty() && chosenMode !in modes) return null
                targetMode = chosenMode
                targetTemp = explicitTargetTemp?.let { clampTemp(entity, it, entityIsF) } ?: when (chosenMode) {
                    "cool" -> {
                        val baseC = curTargetC ?: curRoomTempC ?: 23.0
                        val wantedC = (if (curState == "cool") baseC - 2.0 else minOf(baseC - 2.0, 21.0)).coerceIn(18.0, 22.0)
                        clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit, entityIsF), entityIsF)
                    }
                    "heat" -> {
                        val baseC = curTargetC ?: curRoomTempC ?: 20.0
                        val wantedC = (if (curState == "heat") baseC + 2.0 else maxOf(baseC + 2.0, 23.0)).coerceIn(21.0, 25.0)
                        clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit, entityIsF), entityIsF)
                    }
                    else -> clampTemp(entity, curTarget ?: HouseUnits.cToEntityUnit(22.0, entityUnit, entityIsF), entityIsF)
                }
                restoreMode = baseRestoreMode
                restoreTemp = baseRestoreTemp
                label = explicitLabel ?: when (chosenMode) {
                    "cool" -> "Cool Boost"
                    "heat" -> "Heat Boost"
                    else -> "Boost"
                }
            }

            KIND_AUTO_OFF -> {
                val activeNow = curState in ACTIVE_CLIMATE_MODES
                targetMode = explicitMode?.lowercase()?.takeIf { it.isNotBlank() } ?: if (activeNow) curState else pickComfortMode()
                targetTemp = explicitTargetTemp?.let { clampTemp(entity, it, entityIsF) } ?: if (activeNow) {
                    curTarget
                } else {
                    val defC = if (targetMode == "cool") 22.0 else 21.5
                    clampTemp(entity, HouseUnits.cToEntityUnit(defC, entityUnit, entityIsF), entityIsF)
                }
                // Auto-Off always restores to "off" at expiry!
                restoreMode = "off"
                restoreTemp = curTarget
                label = explicitLabel ?: "Auto-Off"
            }

            KIND_ECO -> {
                val chosenMode = explicitMode?.lowercase()?.takeIf { it.isNotBlank() } ?: when (curState) {
                    "cool", "heat" -> curState
                    else -> pickComfortMode()
                }
                if (modes.isNotEmpty() && chosenMode !in modes) return null
                targetMode = chosenMode
                targetTemp = explicitTargetTemp?.let { clampTemp(entity, it, entityIsF) } ?: when (chosenMode) {
                    "cool" -> {
                        val baseC = curTargetC ?: 23.0
                        val wantedC = maxOf(baseC + 2.0, 25.0).coerceAtMost(27.0)
                        clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit, entityIsF), entityIsF)
                    }
                    "heat" -> {
                        val baseC = curTargetC ?: 21.0
                        val wantedC = minOf(baseC - 2.0, 18.5).coerceAtLeast(16.5)
                        clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit, entityIsF), entityIsF)
                    }
                    else -> clampTemp(entity, curTarget ?: HouseUnits.cToEntityUnit(22.0, entityUnit, entityIsF), entityIsF)
                }
                restoreMode = baseRestoreMode
                restoreTemp = baseRestoreTemp
                label = explicitLabel ?: "Eco"
            }

            KIND_DRY -> {
                if (!hasDry) return null
                targetMode = "dry"
                targetTemp = explicitTargetTemp?.let { clampTemp(entity, it, entityIsF) }
                restoreMode = baseRestoreMode
                restoreTemp = baseRestoreTemp
                label = explicitLabel ?: "Dry"
            }

            KIND_PEAK_SHIFT, KIND_PRECONDITION -> {
                val chosenMode = explicitMode?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
                if (modes.isNotEmpty() && chosenMode !in modes) return null
                targetMode = chosenMode
                targetTemp = explicitTargetTemp?.let { clampTemp(entity, it, entityIsF) }
                restoreMode = baseRestoreMode
                restoreTemp = baseRestoreTemp
                label = explicitLabel ?: if (kind == KIND_PEAK_SHIFT) "Peak Shift" else "Pre-Condition"
            }

            else -> return null
        }

        val calls = buildApplyCalls(
            entityId = entity.id,
            targetMode = targetMode,
            targetTemp = targetTemp,
            currentState = curState,
            currentTemp = curTarget,
        )

        val ov = ClimateOverride(
            entityId = entity.id,
            zoneName = entity.name,
            kind = kind,
            label = label,
            targetTemp = targetTemp,
            targetMode = targetMode,
            restoreMode = restoreMode,
            restoreTemp = restoreTemp,
            startedAtMs = nowMs,
            untilMs = untilMs,
        )
        val tempStr = targetTemp?.let {
            " ${HouseUnits.formatEntityTemp(it, entityUnit, unitPrefs.copy(haIsFahrenheit = entityIsF), decimals = if (unitPrefs.isFahrenheit) 0 else 1, includeUnit = false)}"
        }.orEmpty()
        val durStr = formatRemaining(untilMs, nowMs)
        val summary = "${entity.name}: $label$tempStr for $durStr"
        return OverridePlan(override = ov, calls = calls, summary = summary)
    }

    fun buildApplyCalls(
        entityId: String,
        targetMode: String,
        targetTemp: Double?,
        currentState: String,
        currentTemp: Double?,
    ): List<ServiceCallSpec> = buildList {
        val modeLow = targetMode.lowercase()
        val curLow = currentState.lowercase()
        if (modeLow == "off") {
            add(ServiceCallSpec("climate", "set_hvac_mode", entityId, buildJsonObject { put("hvac_mode", "off") }))
            return@buildList
        }
        val modeChanged = modeLow.isNotBlank() && modeLow != curLow
        if (modeChanged) {
            add(ServiceCallSpec("climate", "set_hvac_mode", entityId, buildJsonObject { put("hvac_mode", modeLow) }))
        }
        val tempChanged = targetTemp != null && (currentTemp == null || abs(targetTemp - currentTemp) >= 0.25)
        if (targetTemp != null && modeLow != "dry" && modeLow != "fan_only" && (tempChanged || modeChanged)) {
            add(ServiceCallSpec("climate", "set_temperature", entityId, buildJsonObject { put("temperature", targetTemp) }))
        }
    }

    /** Generates the HA service calls to revert an expired or cancelled [ClimateOverride]. */
    fun buildRestoreCalls(override: ClimateOverride): List<ServiceCallSpec> = buildList {
        val mode = override.restoreMode.lowercase().ifBlank { "off" }
        add(ServiceCallSpec("climate", "set_hvac_mode", override.entityId, buildJsonObject { put("hvac_mode", mode) }))
        val temp = override.restoreTemp
        if (mode != "off" && mode != "dry" && mode != "fan_only" && temp != null) {
            add(ServiceCallSpec("climate", "set_temperature", override.entityId, buildJsonObject { put("temperature", temp) }))
        }
    }

    private fun formatTemp(v: Double): String =
        if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()}°" else "${"%.1f".format(v)}°"

    /* ------------------------------------------------------------------ */
    /* 2. MOULD & CONDENSATION RISK DETECTOR (MAGNUS-TETENS DEW POINT)    */
    /* ------------------------------------------------------------------ */

    enum class MouldSeverity { HIGH, WATCH }

    data class RoomMouldRisk(
        val areaId: String,
        val areaName: String,
        val tempC: Double,
        val humidityPct: Double,
        val dewPointC: Double,
        val dewSpreadC: Double,
        val severity: MouldSeverity,
        val reason: String,
        val dryClimateId: String? = null,
        val dryClimateName: String? = null,
        val exhaustEntityId: String? = null,
        val exhaustEntityName: String? = null,
        val exhaustIsOn: Boolean = false,
        val alreadyMitigating: Boolean = false,
        val outsideTempC: Double? = null,
        val humiditySourceName: String = "",
        val tempSourceName: String = "",
    ) {
        val canMitigate: Boolean get() = !alreadyMitigating && (exhaustEntityId != null || dryClimateId != null)
        val primaryActionLabel: String?
            get() = when {
                alreadyMitigating -> null
                exhaustEntityId != null && !exhaustIsOn -> "Exhaust On"
                dryClimateId != null -> "Dry 1h"
                else -> null
            }
        val guidanceText: String
            get() = when {
                alreadyMitigating -> "Dehumidification or exhaust is already running in ${areaName}."
                exhaustEntityId != null && !exhaustIsOn -> "Turn on ${exhaustEntityName ?: "exhaust fan"} or open a window to clear damp air."
                dryClimateId != null -> "Run ${dryClimateName ?: "AC"} in Dry mode for 1h or ventilate ${areaName}."
                else -> "Open a window, turn on an exhaust fan, or check ${areaName} for damp surfaces."
            }
    }

    /**
     * Magnus-Tetens dew point formula in °C (`a = 17.625`, `b = 243.04`).
     * Accurate to within ±0.1°C across indoor temperatures (0°C..50°C).
     */
    fun dewPointC(tempC: Double, rhPct: Double): Double {
        val rh = rhPct.coerceIn(1.0, 100.0)
        val a = 17.625
        val b = 243.04
        val gamma = ln(rh / 100.0) + (a * tempC) / (b + tempC)
        return (b * gamma) / (a - gamma)
    }

    internal fun isOutdoorAreaName(name: String): Boolean {
        val low = name.lowercase()
        return OUTDOOR_AREA_KEYWORDS.any { low.contains(it) }
    }

    /**
     * Scans every indoor area's temperature + humidity readings (from dedicated area sensors or
     * climate attributes) and flags rooms with condensation or mould risk, paired with any
     * available dehumidify (`dry`-mode climate) or exhaust fan mitigation in that room.
     */
    fun assessRoomMouldRisks(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        haIsFahrenheit: Boolean = false,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
    ): List<RoomMouldRisk> {
        val outsideTempC = EntityResolver.currentWeatherTempC(config, entities, haIsFahrenheit)
        val excluded = config.entities.excludedEntities.toSet()

        // Group entities by area once
        val byArea = HashMap<String, MutableList<Entity>>()
        for (e in entities.values) {
            if (!e.available || e.id in excluded || EntityResolver.isEvEntity(config, e.id)) continue
            val aid = areaOf[e.id] ?: continue
            byArea.getOrPut(aid) { mutableListOf() }.add(e)
        }

        // Compute indoor baseline temp (°C) for humidity-only rooms (e.g. bathroom hygrometer without temp sensor)
        val indoorClimates = homeClimates(config, entities)
        val avgIndoorTemp = indoorClimates.mapNotNull { c ->
            c.double("current_temperature")?.let { raw ->
                HouseUnits.tempToC(raw, c.str("temperature_unit") ?: c.str("unit_of_measurement"), climateEntityIsFahrenheit(c, haIsFahrenheit))
            }
        }
            .filter { it in 8.0..42.0 }
            .takeIf { it.isNotEmpty() }
            ?.average() ?: 21.0

        val risks = mutableListOf<RoomMouldRisk>()
        val mouldWord = if (unitPrefs.isUsEnglish) "mold" else "mould"
        for (area in areas) {
            if (isNonLivingArea(area)) continue
            val roomEntities = byArea[area.id].orEmpty()
            if (roomEntities.isEmpty()) continue

            val roomClimates = roomEntities.filter { it.domain == "climate" && !isWaterOrPoolClimate(it, config) }

            // Best room humidity (%)
            val bestHumSensor = roomEntities
                .filter { e ->
                    if (e.domain != "sensor") return@filter false
                    val idLow = e.id.lowercase()
                    val nameLow = e.name.lowercase()
                    if (NON_ROOM_HUMIDITY_KEYWORDS.any { it in idLow || it in nameLow }) return@filter false
                    val dc = e.str("device_class")?.lowercase()
                    val unit = e.str("unit_of_measurement")?.trim()
                    val isHum = dc == "humidity" || ((idLow.endsWith("_humidity") || "humidity" in nameLow) && unit == "%")
                    isHum && e.state.toDoubleOrNull()?.let { it in 5.0..100.0 } == true
                }
                .mapNotNull { e -> e.state.toDoubleOrNull()?.let { e.name to it } }
                .maxByOrNull { it.second }

            val bestClimateHum = roomClimates
                .mapNotNull { c -> c.double("current_humidity")?.takeIf { it in 5.0..100.0 }?.let { c.name to it } }
                .maxByOrNull { it.second }

            val (humSource, rh) = bestHumSensor ?: bestClimateHum ?: continue

            // Best realistic indoor room temperature (°C) — normalizes °F sensors to °C and ignores dormant probes
            val tempSensorMatches = roomEntities
                .filter { e ->
                    if (e.domain != "sensor") return@filter false
                    val idLow = e.id.lowercase()
                    val nameLow = e.name.lowercase()
                    if (NON_ROOM_TEMP_KEYWORDS.any { it in idLow || it in nameLow }) return@filter false
                    val dc = e.str("device_class")?.lowercase()
                    val isTemp = dc == "temperature" || idLow.endsWith("_temperature") || idLow.endsWith("_temp")
                    if (!isTemp) return@filter false
                    val cVal = e.state.toDoubleOrNull()?.let { HouseUnits.tempToC(it, e.str("unit_of_measurement"), haIsFahrenheit) }
                    cVal != null && cVal in 8.0..42.0
                }
                .mapNotNull { e ->
                    e.state.toDoubleOrNull()?.let { raw ->
                        e.name to HouseUnits.tempToC(raw, e.str("unit_of_measurement"), haIsFahrenheit)
                    }
                }

            val climateTempMatches = roomClimates
                .mapNotNull { c ->
                    c.double("current_temperature")?.let { raw ->
                        val cVal = HouseUnits.tempToC(raw, c.str("temperature_unit") ?: c.str("unit_of_measurement"), climateEntityIsFahrenheit(c, haIsFahrenheit))
                        if (cVal in 8.0..42.0) c.name to cVal else null
                    }
                }

            val tempSensorVal = tempSensorMatches.map { it.second }.average().takeIf { !it.isNaN() }
            val climateTempVal = climateTempMatches.map { it.second }.average().takeIf { !it.isNaN() }

            val (tempSource, tempC) = when {
                tempSensorVal != null -> (tempSensorMatches.firstOrNull()?.first.orEmpty()) to tempSensorVal
                climateTempVal != null -> (climateTempMatches.firstOrNull()?.first.orEmpty()) to climateTempVal
                rh >= 70.0 -> "Indoor average" to avgIndoorTemp
                else -> continue
            }

            val dp = dewPointC(tempC, rh)
            val spread = (tempC - dp).coerceAtLeast(0.0)

            // Estimate coldest interior surface (exterior glass/wall thermal bridge) in cool weather
            val coldWallCondensation = outsideTempC != null &&
                outsideTempC < 14.0 &&
                rh >= 65.0 &&
                dp >= (tempC - (tempC - outsideTempC) * 0.25) - 1.0

            val dpDisp = HouseUnits.formatCanonicalTempC(dp, unitPrefs, decimals = 1, includeUnit = false)
            val spreadDisp = HouseUnits.formatDisplayTemp(HouseUnits.cDeltaToDisplay(spread, unitPrefs.isFahrenheit), decimals = 1, includeUnit = false, isFahrenheit = unitPrefs.isFahrenheit)
            val outDisp = outsideTempC?.let { HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = false) } ?: "0°"

            val severity: MouldSeverity
            val reason: String
            when {
                rh >= 75.0 -> {
                    severity = MouldSeverity.HIGH
                    reason = "${rh.roundToInt()}% RH · dew point $dpDisp ($mouldWord growth zone)"
                }
                spread <= 2.5 -> {
                    severity = MouldSeverity.HIGH
                    reason = "${rh.roundToInt()}% RH · within $spreadDisp of dew point"
                }
                coldWallCondensation -> {
                    severity = MouldSeverity.HIGH
                    reason = "${rh.roundToInt()}% RH with $outDisp outside · window condensation risk"
                }
                rh >= 65.0 -> {
                    severity = MouldSeverity.WATCH
                    reason = "${rh.roundToInt()}% RH · dew point $dpDisp (elevated moisture)"
                }
                spread <= 4.5 -> {
                    severity = MouldSeverity.WATCH
                    reason = "${rh.roundToInt()}% RH · $spreadDisp above dew point"
                }
                else -> continue
            }

            val dryClimate = roomClimates.firstOrNull { supportsMode(it, "dry") }
            val exhaustEntity = roomEntities
                .filter { e ->
                    if (e.domain != "fan" && e.domain != "switch") return@filter false
                    val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
                    EXHAUST_FAN_KEYWORDS.any { hay.contains(it) }
                }
                .sortedWith(compareBy<Entity> { if (it.domain == "fan") 0 else 1 }.thenBy { it.id })
                .firstOrNull()

            val dehumidifierOn = roomEntities.any { e ->
                e.domain == "humidifier" && e.on && e.str("device_class")?.equals("dehumidifier", true) == true
            }
            val alreadyMitigating = roomClimates.any { it.state.equals("dry", ignoreCase = true) } ||
                (exhaustEntity?.on == true) ||
                dehumidifierOn

            risks += RoomMouldRisk(
                areaId = area.id,
                areaName = area.name,
                tempC = tempC,
                humidityPct = rh,
                dewPointC = dp,
                dewSpreadC = spread,
                severity = severity,
                reason = reason,
                dryClimateId = dryClimate?.id,
                dryClimateName = dryClimate?.name,
                exhaustEntityId = exhaustEntity?.id,
                exhaustEntityName = exhaustEntity?.name,
                exhaustIsOn = exhaustEntity?.on == true,
                alreadyMitigating = alreadyMitigating,
                outsideTempC = outsideTempC,
                humiditySourceName = humSource,
                tempSourceName = tempSource,
            )
        }

        return risks.sortedWith(
            compareBy<RoomMouldRisk> { if (it.severity == MouldSeverity.HIGH) 0 else 1 }
                .thenBy { if (it.alreadyMitigating) 1 else 0 }
                .thenByDescending { it.humidityPct }
                .thenBy { it.areaName.lowercase() },
        )
    }

    /** Builds a 1-hour Dry override plan for a room's mould risk, if a dry-capable climate exists. */
    fun buildDryOverrideForRisk(
        risk: RoomMouldRisk,
        entities: Map<String, Entity>,
        activeOverrides: List<ClimateOverride>,
        durationMinutes: Int = 60,
        nowMs: Long = System.currentTimeMillis(),
        haIsFahrenheit: Boolean = false,
    ): OverridePlan? {
        val cid = risk.dryClimateId ?: return null
        val climate = entities[cid] ?: return null
        val existing = activeOverrideFor(cid, activeOverrides, nowMs)
        return buildOverridePlan(
            entity = climate,
            outsideTempC = risk.outsideTempC,
            kind = KIND_DRY,
            durationMinutes = durationMinutes,
            nowMs = nowMs,
            existingOverride = existing,
            explicitLabel = "Dry (${risk.areaName})",
            haIsFahrenheit = haIsFahrenheit,
        )
    }

    /** Builds the HA service call to switch on the room's exhaust fan / dehumidifier switch. */
    fun buildExhaustOnCall(risk: RoomMouldRisk): ServiceCallSpec? {
        val eid = risk.exhaustEntityId ?: return null
        val domain = eid.substringBefore('.')
        if (domain != "fan" && domain != "switch") return null
        return ServiceCallSpec(domain, "turn_on", eid)
    }

    /* ------------------------------------------------------------------ */
    /* 3. TARIFF- & SOLAR-AWARE PEAK SHIFT & PRE-CONDITIONING ADVISOR     */
    /* ------------------------------------------------------------------ */

    enum class TariffClimateKind {
        PEAK_SHIFT,
        SOLAR_PRECOOL,
        FREE_PRECOOL,
        SOLAR_PREHEAT,
        FREE_PREHEAT,
    }

    data class TariffClimateAdvice(
        val kind: TariffClimateKind,
        val windowKey: String,
        val badge: String,
        val title: String,
        val detail: String,
        val actionLabel: String,
        val durationMinutes: Int,
        val plans: List<OverridePlan>,
        val alreadyApplied: Boolean,
        val revertAtClock: String,
    ) {
        val isPeakShift: Boolean get() = kind == TariffClimateKind.PEAK_SHIFT
        val isPrecondition: Boolean get() = !isPeakShift
    }

    private fun readPowerKw(entity: Entity?): Double? {
        if (entity == null || !entity.available) return null
        val raw = entity.state.toDoubleOrNull() ?: return null
        if (!raw.isFinite()) return null
        val rawUnit = entity.str("unit_of_measurement")?.trim().orEmpty()
        val unit = rawUnit.lowercase()
        return when {
            unit == "w" -> raw / 1000.0
            unit == "kw" -> raw
            rawUnit == "MW" -> raw * 1000.0
            rawUnit == "mW" -> raw / 1_000_000.0
            abs(raw) > 50.0 -> raw / 1000.0
            else -> raw
        }
    }

    /** Minutes until [predicate] on [TariffCalculator.currentPeriod] changes from its current value. */
    internal fun minutesUntilTariffCondition(
        tariff: TariffConfig,
        hourOfDay: Int,
        minuteOfHour: Int,
        targetMatch: Boolean,
        predicate: (TariffPeriod) -> Boolean,
    ): Int? {
        val h0 = ((hourOfDay % 24) + 24) % 24
        val m0 = minuteOfHour.coerceIn(0, 59)
        for (offset in 1..24) {
            val h = (h0 + offset) % 24
            if (predicate(TariffCalculator.currentPeriod(tariff, h)) == targetMatch) {
                return (offset - 1) * 60 + (60 - m0)
            }
        }
        return null
    }

    /**
     * Evaluates live tariff window, solar export/surplus, battery SoC, and indoor/outdoor
     * temperatures to recommend (or let the Wall Tablet Brain auto-run):
     *  - **Peak Setpoint Shift**: nudge running cool (+1.5°) / heat (−1.5°) until Peak ends.
     *  - **Solar / Free-Grid Pre-Cool or Pre-Heat**: bank thermal comfort while solar is
     *    exporting or grid power is off-peak/free before Peak arrives.
     */
    fun evaluateTariffClimateAdvice(
        config: AppConfig,
        entities: Map<String, Entity>,
        overrides: List<ClimateOverride>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
        haIsFahrenheit: Boolean = false,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
    ): TariffClimateAdvice? {
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        return evaluateTariffClimateAdviceAt(
            config = config,
            entities = entities,
            overrides = overrides,
            nowMs = nowMs,
            hourOfDay = zdt.hour,
            minuteOfHour = zdt.minute,
            dateKey = "%04d-%02d-%02d".format(zdt.year, zdt.monthValue, zdt.dayOfMonth),
            zone = zone,
            haIsFahrenheit = haIsFahrenheit,
            unitPrefs = unitPrefs,
        )
    }

    internal fun evaluateTariffClimateAdviceAt(
        config: AppConfig,
        entities: Map<String, Entity>,
        overrides: List<ClimateOverride>,
        nowMs: Long,
        hourOfDay: Int,
        minuteOfHour: Int,
        dateKey: String,
        zone: ZoneId = ZoneId.systemDefault(),
        haIsFahrenheit: Boolean = false,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
    ): TariffClimateAdvice? {
        val ec = config.entities
        val tariff = ec.tariff
        val tc = ec.tariffClimate
        val climates = homeClimates(config, entities)
        if (climates.isEmpty()) return null

        val activeOvs = activeOverrides(overrides, nowMs)
        val period = TariffCalculator.currentPeriod(tariff, hourOfDay)
        val pvKw = readPowerKw(ec.pvPower.takeIf { it.isNotBlank() }?.let { entities[it] })
        val loadKw = readPowerKw(ec.loadPower.takeIf { it.isNotBlank() }?.let { entities[it] })
        val exportKw = readPowerKw(ec.gridExportPower.takeIf { it.isNotBlank() }?.let { entities[it] })
        val batterySoc = ec.batterySoc.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
        val outsideTempC = EntityResolver.currentWeatherTempC(config, entities, haIsFahrenheit)

        val surplusKw = when {
            exportKw != null && exportKw > 0.1 -> exportKw
            pvKw != null && loadKw != null -> (pvKw - loadKw).coerceAtLeast(0.0)
            else -> 0.0
        }
        val hasSolarSurplus = surplusKw >= 1.2 || ((batterySoc ?: 0.0) >= 85.0 && (pvKw ?: 0.0) >= 1.5)
        val isCheapGrid = tariff.enabled && (period.isOffPeak || period.ratePerKwh <= 0.05)

        // A) PEAK TARIFF SETPOINT SHIFT
        if (tariff.enabled && period.isPeak && surplusKw < 1.2) {
            val minsLeft = (minutesUntilTariffCondition(tariff, hourOfDay, minuteOfHour, targetMatch = false) { it.isPeak } ?: 120)
                .coerceIn(15, 10 * 60)
            val endClock = HouseUnits.formatClockHm(nowMs + minsLeft * 60_000L, zone, unitPrefs.use12HourClock)
            val runningCoolOrHeat = climates.filter { it.state.lowercase() in setOf("cool", "heat") }
            val activePeakOvs = activeOvs.filter { it.kind == KIND_PEAK_SHIFT }

            if (activePeakOvs.isNotEmpty() && runningCoolOrHeat.all { c -> activePeakOvs.any { it.entityId == c.id } }) {
                val untilMax = activePeakOvs.maxOf { it.untilMs }
                val revClock = HouseUnits.formatClockHm(untilMax, zone, unitPrefs.use12HourClock)
                return TariffClimateAdvice(
                    kind = TariffClimateKind.PEAK_SHIFT,
                    windowKey = "$dateKey:PEAK_SHIFT:$hourOfDay",
                    badge = "PEAK SHIFT ACTIVE",
                    title = "Shifted ${activePeakOvs.size} ${if (activePeakOvs.size == 1) "zone" else "zones"} for Peak (${TariffCalculator.formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh)",
                    detail = "Auto-reverts to your original setpoints at $revClock (${formatRemaining(untilMax, nowMs)} left).",
                    actionLabel = "Revert Now",
                    durationMinutes = minsLeft,
                    plans = emptyList(),
                    alreadyApplied = true,
                    revertAtClock = revClock,
                )
            }

            if (runningCoolOrHeat.isNotEmpty()) {
                val deltaC = tc.peakShiftDeltaC.coerceIn(0.5, 4.0)
                val plans = runningCoolOrHeat.mapNotNull { c ->
                    val existing = activeOverrideFor(c.id, activeOvs, nowMs)
                    if (existing?.kind == KIND_PEAK_SHIFT) return@mapNotNull null
                    val mode = c.state.lowercase()
                    val isF = climateEntityIsFahrenheit(c, haIsFahrenheit)
                    val eUnit = if (isF) "°F" else "°C"
                    val baseTargetRaw = c.double("temperature") ?: c.double("current_temperature")
                    val baseTargetC = baseTargetRaw?.let { HouseUnits.tempToC(it, eUnit, isF) } ?: 22.0
                    val shiftedC = if (mode == "cool") minOf(baseTargetC + deltaC, 27.0) else maxOf(baseTargetC - deltaC, 17.0)
                    if (abs(shiftedC - baseTargetC) < 0.4) return@mapNotNull null
                    val shiftedNative = HouseUnits.cToEntityUnit(shiftedC, eUnit, isF)
                    buildOverridePlan(
                        entity = c,
                        outsideTempC = outsideTempC,
                        kind = KIND_PEAK_SHIFT,
                        durationMinutes = minsLeft,
                        nowMs = nowMs,
                        existingOverride = existing,
                        explicitMode = mode,
                        explicitTargetTemp = shiftedNative,
                        explicitLabel = "Peak Shift",
                        haIsFahrenheit = haIsFahrenheit,
                        unitPrefs = unitPrefs,
                    )
                }
                if (plans.isNotEmpty()) {
                    val allCool = plans.all { it.override.targetMode == "cool" }
                    val allHeat = plans.all { it.override.targetMode == "heat" }
                    val deltaDisp = HouseUnits.cDeltaToDisplay(deltaC, unitPrefs.isFahrenheit)
                    val deltaValStr = if (unitPrefs.isFahrenheit) "${deltaDisp.roundToInt()}°" else "${"%.1f".format(deltaDisp)}°"
                    val deltaTxt = when {
                        allCool -> "+$deltaValStr"
                        allHeat -> "−$deltaValStr"
                        else -> "±$deltaValStr"
                    }
                    val rateStr = "${TariffCalculator.formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh"
                    val n = plans.size
                    return TariffClimateAdvice(
                        kind = TariffClimateKind.PEAK_SHIFT,
                        windowKey = "$dateKey:PEAK_SHIFT:$endClock",
                        badge = "PEAK · $rateStr",
                        title = "Shift $n running ${if (n == 1) "zone" else "zones"} $deltaTxt until $endClock",
                        detail = "Cuts peak HVAC draw by ~15% and auto-reverts when Peak ends (${formatRemaining(nowMs + minsLeft * 60_000L, nowMs)}).",
                        actionLabel = "Shift $deltaTxt",
                        durationMinutes = minsLeft,
                        plans = plans,
                        alreadyApplied = false,
                        revertAtClock = endClock,
                    )
                }
            }
        }

        // B) SOLAR SURPLUS OR CHEAP-GRID PRE-COOL / PRE-HEAT
        if (!period.isPeak && (hasSolarSurplus || isCheapGrid)) {
            val minsToPeak = if (tariff.enabled) {
                minutesUntilTariffCondition(tariff, hourOfDay, minuteOfHour, targetMatch = true) { it.isPeak }
            } else null
            val peakSoon = minsToPeak != null && minsToPeak in 20..180
            val strongSolar = surplusKw >= 1.8 || ((batterySoc ?: 0.0) >= 90.0 && (pvKw ?: 0.0) >= 1.8)
            if (!peakSoon && !strongSolar) return null

            val targetClimates = if (ec.preconditionClimates.isNotEmpty()) {
                ec.preconditionClimates.mapNotNull { entities[it] }.filter { it.domain == "climate" && it.available }
            } else {
                climates
            }
            if (targetClimates.isEmpty()) return null

            val avgIndoorC = targetClimates.mapNotNull { c ->
                c.double("current_temperature")?.let { raw ->
                    HouseUnits.tempToC(raw, c.str("temperature_unit") ?: c.str("unit_of_measurement"), climateEntityIsFahrenheit(c, haIsFahrenheit))
                }
            }.takeIf { it.isNotEmpty() }?.average()
            val shouldPreCool = (outsideTempC != null && outsideTempC >= tc.preCoolOutsideThresholdC) ||
                (avgIndoorC != null && avgIndoorC >= tc.preCoolTargetC + 1.8 && (outsideTempC == null || outsideTempC >= 22.0))
            val shouldPreHeat = !shouldPreCool && (
                (outsideTempC != null && outsideTempC <= tc.preHeatOutsideThresholdC) ||
                    (avgIndoorC != null && avgIndoorC <= tc.preHeatTargetC - 1.8 && (outsideTempC == null || outsideTempC <= 18.0))
                )

            if (!shouldPreCool && !shouldPreHeat) return null

            val wantMode = if (shouldPreCool) "cool" else "heat"
            val wantTempC = if (shouldPreCool) tc.preCoolTargetC else tc.preHeatTargetC
            val wantTempDisp = HouseUnits.formatCanonicalTempC(wantTempC, unitPrefs, decimals = if (unitPrefs.isFahrenheit) 0 else 1, includeUnit = false)
            val durationMin = (minsToPeak ?: 90).coerceIn(30, 180)
            val endClock = HouseUnits.formatClockHm(nowMs + durationMin * 60_000L, zone, unitPrefs.use12HourClock)

            val eligible = targetClimates.filter { c ->
                supportsMode(c, wantMode) &&
                    !(shouldPreCool && "underfloor" in c.id.lowercase())
            }
            if (eligible.isEmpty()) return null

            val activePreOvs = activeOvs.filter { it.kind == KIND_PRECONDITION }
            val kind = when {
                shouldPreCool && hasSolarSurplus -> TariffClimateKind.SOLAR_PRECOOL
                shouldPreCool -> TariffClimateKind.FREE_PRECOOL
                hasSolarSurplus -> TariffClimateKind.SOLAR_PREHEAT
                else -> TariffClimateKind.FREE_PREHEAT
            }
            val verb = if (shouldPreCool) "Pre-Cool" else "Pre-Heat"
            val sourceBadge = when {
                surplusKw >= 1.2 -> "SOLAR · ${"%.1f".format(surplusKw)} kW SURPLUS"
                hasSolarSurplus -> "SOLAR & FULL BATTERY"
                period.ratePerKwh <= 0.05 -> "FREE GRID WINDOW"
                else -> "OFF-PEAK · ${TariffCalculator.formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh"
            }

            if (activePreOvs.isNotEmpty() && eligible.all { c -> activePreOvs.any { it.entityId == c.id } }) {
                val untilMax = activePreOvs.maxOf { it.untilMs }
                val revClock = HouseUnits.formatClockHm(untilMax, zone, unitPrefs.use12HourClock)
                return TariffClimateAdvice(
                    kind = kind,
                    windowKey = "$dateKey:${kind.name}:$revClock",
                    badge = "${verb.uppercase()} ACTIVE",
                    title = "${verb}ing ${activePreOvs.size} ${if (activePreOvs.size == 1) "zone" else "zones"} to $wantTempDisp",
                    detail = "Auto-reverts at $revClock (${formatRemaining(untilMax, nowMs)} left).",
                    actionLabel = "Stop & Revert",
                    durationMinutes = durationMin,
                    plans = emptyList(),
                    alreadyApplied = true,
                    revertAtClock = revClock,
                )
            }

            val plans = eligible.mapNotNull { c ->
                val existing = activeOverrideFor(c.id, activeOvs, nowMs)
                if (existing?.kind == KIND_PRECONDITION) return@mapNotNull null
                val isF = climateEntityIsFahrenheit(c, haIsFahrenheit)
                val eUnit = if (isF) "°F" else "°C"
                val curTargetC = c.double("temperature")?.let { HouseUnits.tempToC(it, eUnit, isF) }
                val alreadyComfortable = c.state.equals(wantMode, true) && curTargetC?.let { tC ->
                    if (shouldPreCool) tC <= wantTempC + 0.5 else tC >= wantTempC - 0.5
                } == true
                if (alreadyComfortable) return@mapNotNull null
                val wantNative = HouseUnits.cToEntityUnit(wantTempC, eUnit, isF)
                buildOverridePlan(
                    entity = c,
                    outsideTempC = outsideTempC,
                    kind = KIND_PRECONDITION,
                    durationMinutes = durationMin,
                    nowMs = nowMs,
                    existingOverride = existing,
                    explicitMode = wantMode,
                    explicitTargetTemp = wantNative,
                    explicitLabel = verb,
                    haIsFahrenheit = haIsFahrenheit,
                    unitPrefs = unitPrefs,
                )
            }
            if (plans.isEmpty()) return null

            val outsideNote = outsideTempC?.let { "${HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = false)} outside · " }.orEmpty()
            val peakNote = if (peakSoon) "before Peak at $endClock" else "until $endClock"
            val lowConf = com.houseconsole.core.ha.CoreReliabilityAndRules.shouldSoftenAutomation(WeatherEnsembleClient.cachedConfidence().firstOrNull())
            val detailTxt = if (lowConf) "${outsideNote}Low forecast confidence today — consider waiting before pre-conditioning." else "${outsideNote}Use cheap clean power now and coast through Peak. Auto-reverts at $endClock."
            return TariffClimateAdvice(kind, "$dateKey:${kind.name}:$endClock", if (lowConf) "LOW CONFIDENCE · $sourceBadge" else sourceBadge, "$verb ${plans.size} ${if (plans.size == 1) "zone" else "zones"} to $wantTempDisp $peakNote", detailTxt, if (lowConf) "Apply anyway" else "$verb $wantTempDisp", durationMin, plans, false, endClock)
        }

        return null
    }
}
