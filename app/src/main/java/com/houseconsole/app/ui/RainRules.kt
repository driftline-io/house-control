package com.houseconsole.app.ui

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// The wall console's rain rules (weather.js + weather-rules.js): the next three hours' forecast and the rain sensor's last three hours,
// boiled down to four facts; anything unread is UNKNOWN, and every rule treats that as "don't open".

val RAIN_SENSITIVE: List<String> get() = com.houseconsole.app.core.Endpoints.currentConfig().entities.rainCovers
const val RAIN_SENSOR = "sensor.openweathermap_rain_intensity"
private const val HEAVY_MM_PER_H = 2.5
private const val HOUR = 3_600_000L
private val RAIN_CONDITIONS = setOf("rainy", "pouring", "lightning-rainy")

data class WeatherFacts(
    val known: Boolean = false,
    val rainSoon: Boolean = false,
    val heavy: Boolean = false,
    val rainedRecently: Boolean = false,
    val maxTempNext8h: Double? = null,
    val minTempNext10h: Double? = null,
)

/** Predictive solar thermal recommendation: pre-cool or pre-heat on free solar + high battery before sunset. */
data class ThermalAdvice(
    val mode: String, // "cool", "heat", "active", "idle"
    val title: String,
    val detail: String,
    val badge: String,
    val icon: String,
    val actionable: Boolean,
    val run: List<Triple<String, String, JsonObject>> = emptyList(),
)

fun solarThermalAdvice(
    w: WeatherFacts?,
    entities: Map<String, Entity>,
    unitPrefs: com.houseconsole.app.core.ResolvedUnitPrefs = com.houseconsole.app.core.ResolvedUnitPrefs.METRIC,
    ensembleToday: com.houseconsole.core.ha.CoreReliabilityAndRules.WeatherDayConfidence? =
        com.houseconsole.app.core.WeatherEnsembleClient.cachedConfidence().firstOrNull(),
): ThermalAdvice? {
    val lowForecastConf = com.houseconsole.core.ha.CoreReliabilityAndRules.shouldSoftenAutomation(ensembleToday)
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val x = EnergyNow(entities)
    val sunUp = entities["sun.sun"]?.state == "above_horizon"
    val solar = (x.solarKw ?: 0.0).coerceAtLeast(0.0)
    val load = (x.loadKw ?: 0.0).coerceAtLeast(0.0)
    val exportKw = (x.exportKw ?: 0.0).coerceAtLeast(0.0)
    val batChg = (x.batteryKw ?: 0.0).coerceAtLeast(0.0)
    val soc = x.soc ?: return null
    val surplus = solar - load

    val weatherEnt = com.houseconsole.app.core.EntityResolver.weather(cfg, entities)
    val wUnit = com.houseconsole.app.core.EntityResolver.currentWeatherTempUnit(cfg, entities)
    fun toC(v: Double?, ent: Entity? = null): Double? = v?.let {
        com.houseconsole.app.core.HouseUnits.tempToC(it, ent?.str("unit_of_measurement") ?: wUnit, unitPrefs.haIsFahrenheit)
    }
    val outTemp = toC(entities["sensor.bom_weather_temperature"]?.state?.toDoubleOrNull(), entities["sensor.bom_weather_temperature"])
        ?: toC(weatherEnt?.double("temperature"), weatherEnt)
    val bomMax = toC(entities["sensor.bom_weather_max_today"]?.state?.toDoubleOrNull(), entities["sensor.bom_weather_max_today"])
    val bomMin = toC(entities["sensor.bom_weather_min_today"]?.state?.toDoubleOrNull(), entities["sensor.bom_weather_min_today"])
    val peakAhead = listOfNotNull(toC(w?.maxTempNext8h), bomMax, outTemp).maxOrNull()
    val lowAhead = listOfNotNull(toC(w?.minTempNext10h), bomMin, outTemp).minOrNull()

    val configuredClimates = cfg.entities.preconditionClimates
    val acEntities = if (configuredClimates.isNotEmpty()) {
        configuredClimates.mapNotNull { id -> entities[id]?.takeIf { it.available }?.let { id to it } }
    } else {
        entities.values
            .filter {
                it.domain == "climate" && it.available &&
                    !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) &&
                    it.id != cfg.entities.poolHeater &&
                    it.strings("hvac_modes").any { m -> m == "cool" || m == "heat" }
            }
            .take(4)
            .map { it.id to it }
    }
    if (acEntities.isEmpty()) return null
    val indoorTemps = acEntities.mapNotNull { (_, e) ->
        e.double("current_temperature")?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, e, unitPrefs.haIsFahrenheit) }
    }
    val avgIndoor = indoorTemps.takeIf { it.isNotEmpty() }?.average()

    val hasSolarSurplus = sunUp && solar >= 1.2 && soc >= 75.0 && (surplus >= 0.35 || exportKw >= 0.15 || batChg >= 0.35)
    val hasFullBattery = sunUp && ((soc >= 85.0 && solar >= 0.3) || soc >= 90.0)
    val hasFreeRenewable = hasSolarSurplus || hasFullBattery
    val socPct = Math.round(soc).toInt()
    val solarTxt = powerText(solar)

    // Hot weather ahead -> Pre-cool to 21°C while solar is free or battery is reasonably full
    val hotThreshold = cfg.entities.preCoolHotTempC.coerceIn(22.0, 45.0)
    val hotDay = (peakAhead != null && peakAhead >= hotThreshold) || (outTemp != null && outTemp >= hotThreshold)
    if (hotDay && hasFreeRenewable) {
        val targetTempC = if (lowForecastConf) 22.0 else 21.0
        val targetDisp = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(targetTempC, unitPrefs, decimals = 0, includeUnit = false)
        val needsCool = acEntities.filter { (_, e) ->
            val spC = e.double("temperature")?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, e, unitPrefs.haIsFahrenheit) }
            e.state != "cool" || (spC != null && spC > targetTempC + 0.5)
        }
        val alreadyCool = avgIndoor != null && avgIndoor <= targetTempC + 0.5
        if (needsCool.isNotEmpty() && !alreadyCool) {
            val calls = needsCool.flatMap { (id, e) ->
                val isF = com.houseconsole.app.core.HouseUnits.isEntityFahrenheit(e, unitPrefs.haIsFahrenheit)
                val nativeTarget = com.houseconsole.app.core.HouseUnits.cToEntityUnit(targetTempC, entityUnit = if (isF) "°F" else "°C", haDefaultIsF = unitPrefs.haIsFahrenheit)
                listOf(
                    Triple(
                        "climate",
                        "set_hvac_mode",
                        JsonObject(mapOf(
                            "entity_id" to JsonPrimitive(id),
                            "hvac_mode" to JsonPrimitive("cool"),
                        )),
                    ),
                    Triple(
                        "climate",
                        "set_temperature",
                        JsonObject(mapOf(
                            "entity_id" to JsonPrimitive(id),
                            "temperature" to JsonPrimitive(nativeTarget),
                        )),
                    ),
                )
            }
            val names = needsCool.joinToString(" & ") { it.second.name.replace(" AC", "") }
            val peakNote = peakAhead?.let {
                " (${com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = false)} peak)"
            } ?: ""
            return ThermalAdvice(
                mode = "cool",
                title = if (hasSolarSurplus) "Pre-cool to $targetDisp on free solar" else "Pre-cool to $targetDisp on solar & battery",
                detail = (if (hasSolarSurplus) {
                    "Solar $solarTxt · Battery $socPct%$peakNote. Run $names now to bank cool air and save battery after sunset."
                } else {
                    "Battery $socPct% · Solar $solarTxt$peakNote. Plenty of stored renewable charge to cool $names now."
                }) + if (lowForecastConf) " Forecast models disagree today, so using a gentler target." else "",
                badge = if (hasSolarSurplus) "Free solar" else "Battery $socPct%",
                icon = "snowflake",
                actionable = true,
                run = calls,
            )
        }
        val indoorDisp = avgIndoor?.let { com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 1, includeUnit = false) } ?: "—"
        return ThermalAdvice(
            mode = "active",
            title = if (alreadyCool) "House pre-cooled on solar" else "Pre-cooling on renewable energy",
            detail = "Solar $solarTxt · Battery $socPct% · Indoor $indoorDisp. Maximising renewable energy.",
            badge = "Optimal",
            icon = "solar-power-variant",
            actionable = false,
        )
    }

    // Cold evening/night ahead -> Pre-heat to 22°C while solar is free or battery is reasonably full
    val coldAhead = (lowAhead != null && lowAhead <= 13.0) || (outTemp != null && outTemp <= 15.0)
    if (coldAhead && hasFreeRenewable) {
        val targetTempC = if (lowForecastConf) 21.0 else 22.0
        val targetDisp = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(targetTempC, unitPrefs, decimals = 0, includeUnit = false)
        val needsHeat = acEntities.filter { (_, e) ->
            val spC = e.double("temperature")?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, e, unitPrefs.haIsFahrenheit) }
            e.state != "heat" || (spC != null && spC < targetTempC - 0.5)
        }
        val alreadyWarm = avgIndoor != null && avgIndoor >= targetTempC - 0.5
        if (needsHeat.isNotEmpty() && !alreadyWarm) {
            val calls = needsHeat.flatMap { (id, e) ->
                val isF = com.houseconsole.app.core.HouseUnits.isEntityFahrenheit(e, unitPrefs.haIsFahrenheit)
                val nativeTarget = com.houseconsole.app.core.HouseUnits.cToEntityUnit(targetTempC, entityUnit = if (isF) "°F" else "°C", haDefaultIsF = unitPrefs.haIsFahrenheit)
                listOf(
                    Triple(
                        "climate",
                        "set_hvac_mode",
                        JsonObject(mapOf(
                            "entity_id" to JsonPrimitive(id),
                            "hvac_mode" to JsonPrimitive("heat"),
                        )),
                    ),
                    Triple(
                        "climate",
                        "set_temperature",
                        JsonObject(mapOf(
                            "entity_id" to JsonPrimitive(id),
                            "temperature" to JsonPrimitive(nativeTarget),
                        )),
                    ),
                )
            }
            val names = needsHeat.joinToString(" & ") { it.second.name.replace(" AC", "") }
            val lowNote = lowAhead?.let {
                " (${com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = false)} low ahead)"
            } ?: ""
            return ThermalAdvice(
                mode = "heat",
                title = if (hasSolarSurplus) "Pre-heat to $targetDisp on free solar" else "Pre-heat to $targetDisp on solar & battery",
                detail = (if (hasSolarSurplus) {
                    "Solar $solarTxt · Battery $socPct%$lowNote. Warm $names now on solar to save battery tonight."
                } else {
                    "Battery $socPct% · Solar $solarTxt$lowNote. Plenty of stored renewable charge to warm $names now."
                }) + if (lowForecastConf) " Forecast models disagree today, so using a gentler target." else "",
                badge = if (hasSolarSurplus) "Free solar" else "Battery $socPct%",
                icon = "fire",
                actionable = true,
                run = calls,
            )
        }
        val indoorDisp = avgIndoor?.let { com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 1, includeUnit = false) } ?: "—"
        return ThermalAdvice(
            mode = "active",
            title = if (alreadyWarm) "House pre-heated on solar" else "Pre-heating on renewable energy",
            detail = "Solar $solarTxt · Battery $socPct% · Indoor $indoorDisp. Maximising renewable energy.",
            badge = "Optimal",
            icon = "solar-power-variant",
            actionable = false,
        )
    }

    // Informative standby card on Weather tab when sun is up and hot/cold weather is expected but battery/solar isn't ready yet
    if (sunUp && (hotDay || coldAhead)) {
        val reason = when {
            soc < 75.0 -> "Battery at $socPct% (waiting for ≥75% with surplus or ≥85%)"
            solar < 1.2 -> "Solar at $solarTxt · Battery $socPct% (waiting for spare generation or ≥85% battery)"
            else -> "Solar covering current load ($solarTxt) · Battery $socPct% (waiting for spare solar or ≥85% battery)"
        }
        return ThermalAdvice(
            mode = "idle",
            title = if (hotDay) "Solar pre-cool standing by" else "Solar pre-heat standing by",
            detail = "$reason. Will recommend pre-${if (hotDay) "cooling" else "heating"} once spare solar & battery are available.",
            badge = "Standby",
            icon = "solar-power-variant",
            actionable = false,
        )
    }
    return null
}

/** A warning with the calls that fix it ("Rain soon: close outdoor covers"). */
data class RainAlert(val text: String, val icon: String, val run: List<Triple<String, String, JsonObject>>)

suspend fun fetchWeatherFacts(forecast: suspend () -> List<JsonObject>, history: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>, now: Long = System.currentTimeMillis()): WeatherFacts = runCatching {
    fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
    val fc = forecast().mapNotNull { f ->
        val t = runCatching { java.time.OffsetDateTime.parse(f.s("datetime")).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
        Triple(t, f, (f["precipitation_probability"] as? JsonPrimitive)?.doubleOrNull)
    }
    val readings = history(listOf(RAIN_SENSOR), now - 3 * HOUR, now)[RAIN_SENSOR].orEmpty().mapNotNull { r ->
        val t = runCatching { java.time.OffsetDateTime.parse(r.s("last_updated") ?: r.s("last_changed")).toInstant().toEpochMilli() }.getOrNull() ?: return@mapNotNull null
        val mm = r.s("state")?.toDoubleOrNull() ?: return@mapNotNull null
        t to mm
    }
    if (fc.isEmpty() && readings.isEmpty()) return@runCatching WeatherFacts()
    val upcoming = fc.filter { it.first >= now - HOUR && it.first <= now + 3 * HOUR }
    val next8hTemps = fc.filter { it.first >= now - HOUR && it.first <= now + 8 * HOUR }.mapNotNull { (it.second["temperature"] as? JsonPrimitive)?.doubleOrNull }
    val next10hTemps = fc.filter { it.first >= now - HOUR && it.first <= now + 10 * HOUR }.mapNotNull { (it.second["temperature"] as? JsonPrimitive)?.doubleOrNull }
    fun wet(f: Triple<Long, JsonObject, Double?>) = f.second.s("condition") in RAIN_CONDITIONS || (f.third != null && f.third!! >= 50)
    fun mm(f: Triple<Long, JsonObject, Double?>) = f.second.s("precipitation")?.toDoubleOrNull() ?: 0.0
    val latest = readings.maxByOrNull { it.first }?.second ?: 0.0
    WeatherFacts(
        known = true,
        rainSoon = latest > 0 || upcoming.any(::wet),
        heavy = latest >= HEAVY_MM_PER_H || upcoming.any { wet(it) && mm(it) >= HEAVY_MM_PER_H },
        rainedRecently = readings.any { it.first >= now - 3 * HOUR && it.second > 0 },
        maxTempNext8h = next8hTemps.maxOrNull(),
        minTempNext10h = next10hTemps.minOrNull(),
    )
}.getOrDefault(WeatherFacts())

fun rainWarning(w: WeatherFacts?, entities: Map<String, Entity>): RainAlert? {
    if (w == null || !w.known || !w.rainSoon) return null
    val open = RAIN_SENSITIVE.filter { entities[it]?.state in setOf("open", "opening") }
    if (open.isEmpty()) return null
    val run = open.map { Triple("cover", "close_cover", JsonObject(mapOf("entity_id" to JsonPrimitive(it)))) }
    val text = "Rain soon: close ${open.joinToString(" + ") { entities[it]?.name ?: it }}"
    return RainAlert(text, "weather-pouring", run)
}

/** Opening a rain-sensitive cover is held back while it is wet, was wet in the last 3 hours, or the weather could not be read. */
fun blocksOpening(w: WeatherFacts?, entityId: String): Boolean = entityId in RAIN_SENSITIVE && (w == null || !w.known || w.rainSoon || w.rainedRecently)

/** True when the call would raise the cover. */
fun wouldOpen(domain: String, service: String, data: JsonObject, e: Entity?): Boolean {
    if (domain != "cover") return false
    return when (service) {
        "open_cover" -> true
        "toggle" -> e?.state == "closed"
        "set_cover_position" -> { val cur = e?.int("current_position"); val p = (data["position"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0; cur == null || p > cur }
        else -> false
    }
}
