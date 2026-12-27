package com.houseconsole.app.core

import android.content.Context
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.WeatherFacts
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, unit-testable intelligence engine & local trackers for household automation magic:
 *  - 1.2 Arrival Choreography (approaching home within ~2 min)
 *  - 1.4 Zone Follow-Me Cooling (set back unoccupied AC zones after 90m–2h)
 *  - 2.1 Emergency Choreography (smoke, CO, gas, water leak, alarm triggered)
 *  - 2.2 "That's Unusual" Sentinel (fridge spike, oven >2h, late garage, night water/power)
 *  - 2.3 Dumb Appliances Become Smart (smart-plug power signature cycle tracker)
 *  - 3.4 Solar Soiling Detector (clear-day actual vs Forecast.Solar rolling trend)
 *  - 4.1 Targeted Calling (occupied rooms speakers + flash lights for headphones)
 *  - 4.3 Daily Brief & Evening Wrap (calendar, bins/deliveries, solar, security)
 *  - 4.4 Gentle Wind-Down for Bedrooms (dim lights, close blinds, sleep temp, pause media)
 *  - 6.1 Severe-Weather Autopilot (heatwave, storm, smoke/high AQI)
 *  - 6.2 Bedroom Environment Coach (overnight CO₂, temperature, humidity tracking)
 */
object HouseholdMagic {

    private val BRIEF_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    /* ------------------------------------------------------------------ */
    /* SHARED HELPERS                                                     */
    /* ------------------------------------------------------------------ */

    internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = Math.PI / 180.0
        val dLat = (lat2 - lat1) * r
        val dLon = (lon2 - lon1) * r
        val a = sin(dLat / 2).pow(2) + cos(lat1 * r) * cos(lat2 * r) * sin(dLon / 2).pow(2)
        return 2.0 * 6_371_000.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    internal fun sensorWatts(e: Entity): Double? {
        val v = e.state.toDoubleOrNull() ?: return null
        val rawUnit = e.str("unit_of_measurement")?.trim().orEmpty()
        return when {
            rawUnit == "MW" -> v * 1_000_000.0
            rawUnit == "mW" -> v / 1000.0
            rawUnit.equals("kw", ignoreCase = true) || rawUnit.equals("kilowatt", ignoreCase = true) -> v * 1000.0
            else -> v
        }
    }

    private fun isPowerSensorEntity(e: Entity): Boolean {
        if (e.domain != "sensor" || !e.available) return false
        val dc = e.str("device_class")?.lowercase()
        val unit = e.str("unit_of_measurement")?.trim()?.lowercase()
        return dc == "power" || unit in setOf("w", "kw")
    }

    /* ------------------------------------------------------------------ */
    /* 1.2 ARRIVAL CHOREOGRAPHY                                           */
    /* ------------------------------------------------------------------ */

    data class ArrivalPlan(
        val id: String,
        val personName: String,
        val distanceMeters: Int,
        val etaMinutes: Int,
        val quietMode: Boolean,
        val summary: String,
        val prepareCalls: List<ServiceCallSpec>,
        val unlockCall: ServiceCallSpec?,
        val lockName: String?,
    )

    class ArrivalTracker {
        private val lastDistanceMeters = mutableMapOf<String, Double>()

        fun evaluate(
            entities: Map<String, Entity>,
            config: AppConfig,
            areaOf: Map<String, String> = emptyMap(),
            now: ZonedDateTime = ZonedDateTime.now(),
        ): ArrivalPlan? {
            val home = entities["zone.home"] ?: return null
            val hLat = home.double("latitude") ?: return null
            val hLon = home.double("longitude") ?: return null
            val people = EntityResolver.people(entities)
            if (people.isEmpty()) return null

            val homeCount = people.count { it.state.equals("home", ignoreCase = true) }
            val sunElev = entities["sun.sun"]?.double("elevation") ?: if (now.hour in 7..18) 25.0 else -5.0
            val darkOutside = sunElev < 6.0

            var best: ArrivalPlan? = null
            for (p in people) {
                val src = p.str("source")?.let { entities[it] }
                val lat = p.double("latitude") ?: src?.double("latitude")
                val lon = p.double("longitude") ?: src?.double("longitude")
                if (lat == null || lon == null) continue
                val dist = haversineMeters(hLat, hLon, lat, lon)
                val prev = lastDistanceMeters[p.id]
                lastDistanceMeters[p.id] = dist

                if (p.state.equals("home", ignoreCase = true)) continue
                // Approaching within 1.8 km (~2 min drive / ~5 min walk) and getting closer (or first fix within 600 m)
                val approaching = (prev != null && dist < prev - 60.0 && dist in 80.0..1800.0) ||
                    (prev == null && dist in 80.0..600.0)
                if (!approaching) continue

                val etaMin = (dist / 650.0).roundToInt().coerceIn(1, 5)
                val quiet = homeCount > 0

                val entryLights = entities.values.filter { e ->
                    e.domain == "light" && e.available && !e.on && !e.attrs.containsKey("entity_id") &&
                        listOf("porch", "entry", "front", "hall", "path", "driveway", "foyer", "garage").any { kw ->
                            e.id.substringAfter('.').lowercase().contains(kw) || e.name.lowercase().contains(kw)
                        }
                }.take(3)

                val mainClimate = entities.values.firstOrNull { e ->
                    e.domain == "climate" && e.available && e.state == "off" &&
                        !EntityResolver.isEvEntity(config, e.id) && e.id != config.entities.poolHeater &&
                        listOf("living", "lounge", "kitchen", "main", "family", "downstairs").any { kw ->
                            e.id.lowercase().contains(kw) || e.name.lowercase().contains(kw) || (areaOf[e.id]?.lowercase()?.contains(kw) == true)
                        }
                }
                val indoorTemp = mainClimate?.double("current_temperature")
                val needsCool = !quiet && indoorTemp != null && indoorTemp >= 26.0
                val needsHeat = !quiet && indoorTemp != null && indoorTemp <= 18.0

                val calls = buildList {
                    if (darkOutside) {
                        entryLights.forEach { l -> add(ServiceCallSpec("light", "turn_on", l.id)) }
                    }
                    if (mainClimate != null && (needsCool || needsHeat)) {
                        val mode = if (needsCool) "cool" else "heat"
                        val target = if (needsCool) 22.0 else 21.0
                        add(
                            ServiceCallSpec(
                                "climate",
                                "set_temperature",
                                mainClimate.id,
                                JsonObject(mapOf("hvac_mode" to JsonPrimitive(mode), "temperature" to JsonPrimitive(target))),
                            ),
                        )
                    }
                }

                val lock = EntityResolver.primaryLock(config, entities)?.takeIf { it.available && it.state == "locked" }
                val unlockSpec = lock?.let { ServiceCallSpec("lock", "unlock", it.id) }

                val summaryParts = buildList {
                    add("${dist.roundToInt()} m away (~${etaMin}m)")
                    if (quiet) add("Quiet mode · $homeCount already home")
                    if (darkOutside && entryLights.isNotEmpty()) add("Entry lights ready")
                    if (needsCool) add("Pre-cool ${mainClimate.name}")
                    if (needsHeat) add("Warm ${mainClimate.name}")
                }
                val plan = ArrivalPlan(
                    id = "arrival:${p.id}:${now.toLocalDate()}:${now.hour}",
                    personName = p.name,
                    distanceMeters = dist.roundToInt(),
                    etaMinutes = etaMin,
                    quietMode = quiet,
                    summary = summaryParts.joinToString(" · "),
                    prepareCalls = calls,
                    unlockCall = unlockSpec,
                    lockName = lock?.name,
                )
                if (best == null || plan.distanceMeters < best.distanceMeters) best = plan
            }
            return best
        }
    }

    /* ------------------------------------------------------------------ */
    /* 1.4 ZONE FOLLOW-ME COOLING                                         */
    /* ------------------------------------------------------------------ */

    fun detectUnusedClimateZones(
        entities: Map<String, Entity>,
        config: AppConfig,
        areas: List<Area>,
        areaOf: Map<String, String>,
        detectedRoomAreaId: String? = null,
        unusedThresholdMinutes: Long = 100L,
        nowMs: Long = System.currentTimeMillis(),
    ): List<HouseIntelligence.OversightAlert> {
        val ec = config.entities
        val areaNameById = areas.associate { it.id to it.name }
        val activeClimates = entities.values.filter { e ->
            e.domain == "climate" && e.available &&
                e.state in setOf("cool", "heat", "heat_cool", "auto") &&
                !EntityResolver.isEvEntity(config, e.id) &&
                e.id != ec.poolHeater
        }
        if (activeClimates.isEmpty()) return emptyList()

        val occupancySensorsByArea = entities.values
            .filter { e ->
                e.domain == "binary_sensor" && e.available &&
                    e.str("device_class")?.lowercase() in setOf("motion", "occupancy", "presence")
            }
            .groupBy { areaOf[it.id] }

        val unused = mutableListOf<Triple<Entity, String, Long>>()
        for (ac in activeClimates) {
            val aId = areaOf[ac.id] ?: continue
            // If this phone's Wi-Fi room positioning detects us in this room, it's occupied!
            if (detectedRoomAreaId != null && detectedRoomAreaId == aId) continue
            val sensors = occupancySensorsByArea[aId].orEmpty()
            // Require at least one occupancy/motion sensor in the room OR an active room-positioning fix elsewhere
            if (sensors.isEmpty() && detectedRoomAreaId == null) continue
            if (sensors.any { it.on }) continue

            val lastActivityMs = if (sensors.isNotEmpty()) {
                sensors.maxOf { (it.lastChanged * 1000.0).toLong() }
            } else {
                (ac.lastChanged * 1000.0).toLong()
            }
            val idleMins = (nowMs - lastActivityMs) / 60_000L
            if (idleMins >= unusedThresholdMinutes) {
                unused += Triple(ac, areaNameById[aId] ?: ac.name, idleMins)
            }
        }

        if (unused.isEmpty()) return emptyList()
        val roomList = unused.joinToString(", ") { it.second }
        val maxIdle = unused.maxOf { it.third }
        val offCalls = unused.map { (ac, _, _) ->
            ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))
        }
        val ecoCalls = unused.mapNotNull { (ac, _, _) ->
            val curTarget = ac.double("temperature") ?: return@mapNotNull null
            val next = if (ac.state == "heat") (curTarget - 2.0).coerceAtLeast(16.0) else (curTarget + 2.0).coerceAtMost(28.0)
            ServiceCallSpec("climate", "set_temperature", ac.id, JsonObject(mapOf("temperature" to JsonPrimitive(next))))
        }
        val actions = buildList {
            if (ecoCalls.isNotEmpty()) add(HouseIntelligence.OversightAction("Set back ±2°", ecoCalls))
            add(HouseIntelligence.OversightAction(if (unused.size == 1) "Turn off ${unused.first().first.name}" else "Turn off ${unused.size} zones", offCalls))
        }
        return listOf(
            HouseIntelligence.OversightAlert(
                id = "followme_unused:${unused.joinToString(",") { it.first.id }}",
                severity = "info",
                icon = "follow_me",
                title = "Follow-Me Cooling · $roomList empty",
                detail = "No activity for ${maxIdle / 60}h ${maxIdle % 60}m while AC is still running.",
                actions = actions,
            ),
        )
    }

    /* ------------------------------------------------------------------ */
    /* 2.1 EMERGENCY CHOREOGRAPHY                                         */
    /* ------------------------------------------------------------------ */

    data class EmergencyState(
        val id: String,
        val kind: String, // "fire", "gas", "leak", "alarm", "safety"
        val title: String,
        val sensorName: String,
        val areaId: String?,
        val areaName: String?,
        val detail: String,
        val actionLabel: String,
        val emergencyCalls: List<ServiceCallSpec>,
    )

    private val nonLeakMoistureTokens = setOf(
        "rain", "raining", "rainfall", "raindrop", "raindrops",
        "weather", "bom", "forecast", "precipitation", "precip", "drizzle", "dew",
        "outdoor", "outside",
        "soil", "plant", "plants", "lawn", "garden", "turf", "irrigation", "sprinkler", "sprinklers",
        "windshield", "wiper",
    )

    private val safetyDeviceClasses = setOf("smoke", "carbon_monoxide", "gas", "moisture", "safety")

    /**
     * Returns true if [e] is an active life-safety or indoor water-leak sensor.
     * Excludes user-excluded entities, EV/vehicle sensors, and outdoor weather/rain/soil/garden
     * `moisture` binary sensors (e.g., `BOM Weather Raining`) so rainfall never triggers a burst-pipe alert.
     */
    fun isSafetyEmergencySensor(e: Entity, config: AppConfig): Boolean {
        if (e.domain != "binary_sensor" || !e.available || !e.on) return false
        if (e.id in config.entities.excludedEntities) return false
        if (EntityResolver.isEvEntity(config, e.id)) return false
        val dc = e.str("device_class")?.lowercase() ?: return false
        if (dc !in safetyDeviceClasses) return false
        if (dc == "moisture") {
            val idLow = e.id.lowercase()
            if (idLow.contains("weather") || idLow.contains("irrigation") || idLow.contains("sprinkler")) return false
            val tokens = "${e.id} ${e.name}".lowercase()
                .split(Regex("[^a-z0-9]+"))
                .filter { it.isNotEmpty() }
                .toSet()
            if (tokens.any { it in nonLeakMoistureTokens }) return false
        }
        return true
    }

    fun resolveEmergencyArea(
        source: Entity,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): Pair<String?, String?> {
        val areaNameById = areas.associate { it.id to it.name }
        val directId = areaOf[source.id]
        if (directId != null) return directId to areaNameById[directId]

        // Fallback when a real leak/smoke sensor isn't assigned to an Area in HA:
        // match the longest area name that appears as whole words in the sensor's name or entity_id.
        val hayTokens = "${source.name} ${source.id.substringAfter('.')}".lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
        val matched = areas
            .filter { it.name.trim().length >= 3 }
            .sortedByDescending { it.name.length }
            .firstOrNull { area ->
                val areaTokens = area.name.lowercase()
                    .split(Regex("[^a-z0-9]+"))
                    .filter { it.isNotEmpty() }
                areaTokens.isNotEmpty() && containsSubsequence(hayTokens, areaTokens)
            }
        return matched?.id to matched?.name
    }

    private fun containsSubsequence(haystack: List<String>, needle: List<String>): Boolean {
        if (needle.size > haystack.size) return false
        for (i in 0..(haystack.size - needle.size)) {
            var ok = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) { ok = false; break }
            }
            if (ok) return true
        }
        return false
    }

    fun detectEmergency(
        entities: Map<String, Entity>,
        config: AppConfig,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): EmergencyState? {
        val ec = config.entities

        val triggeredSensors = entities.values.filter { isSafetyEmergencySensor(it, config) }
        val triggeredAlarms = entities.values.filter { e -> e.domain == "alarm_control_panel" && e.available && e.state == "triggered" && e.id !in ec.excludedEntities }
        val allActive = (triggeredSensors + triggeredAlarms).distinctBy { it.id }
            .sortedWith(compareBy<Entity>({ SafetyAndTruthHelpers.emergencyPriority(it) }, { it.id }))
        val source = allActive.firstOrNull() ?: return null
        val extraAlerts = allActive.drop(1)

        val dc = source.str("device_class")?.lowercase()
        val kind = when {
            source.domain == "alarm_control_panel" -> "alarm"
            dc == "smoke" -> "fire"
            dc == "carbon_monoxide" || dc == "gas" -> "gas"
            dc == "moisture" -> "leak"
            else -> "safety"
        }
        val (areaId, areaName) = resolveEmergencyArea(source, areas, areaOf)

        val allRoomLights = entities.values.filter {
            it.domain == "light" && it.available && !it.attrs.containsKey("entity_id") &&
                it.id !in ec.excludedEntities
        }
        val exteriorLocks = entities.values.filter {
            it.domain == "lock" && it.available && !EntityResolver.isEvEntity(config, it.id)
        }
        val activeClimates = entities.values.filter {
            it.domain == "climate" && it.available && it.state != "off" &&
                !EntityResolver.isEvEntity(config, it.id) && it.id != ec.poolHeater
        }
        val waterValves = entities.values.filter { e ->
            (e.domain == "valve" || (e.domain == "switch" && (e.id.lowercase().contains("water") || e.name.lowercase().contains("water valve")))) &&
                e.available && e.id !in ec.excludedEntities
        }

        // For water leaks, ONLY light the specific affected room (never fall back to lighting the whole house).
        val leakRoomLights = if (kind == "leak" && areaId != null) {
            allRoomLights.filter { areaOf[it.id] == areaId }
        } else {
            emptyList()
        }

        val calls = if (kind == "leak") {
            buildList {
                waterValves.forEach { v ->
                    if (v.domain == "valve") add(ServiceCallSpec("valve", "close_valve", v.id))
                    else add(ServiceCallSpec("switch", "turn_off", v.id))
                }
                leakRoomLights.forEach { l ->
                    add(ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100)))))
                }
            }
        } else if (kind == "alarm") {
            // Intrusion / burglar alarm: turn lights on full as a deterrent, NEVER unlock exterior doors.
            buildList {
                allRoomLights.forEach { l ->
                    add(ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100)))))
                }
            }
        } else {
            // Fire / smoke / CO / gas life-safety emergency: full lights, stop HVAC air circulation, unlock exits.
            buildList {
                allRoomLights.forEach { l ->
                    add(ServiceCallSpec("light", "turn_on", l.id, JsonObject(mapOf("brightness_pct" to JsonPrimitive(100)))))
                }
                exteriorLocks.forEach { lk -> add(ServiceCallSpec("lock", "unlock", lk.id)) }
                activeClimates.forEach { ac ->
                    add(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off")))))
                }
            }
        }

        val title = when (kind) {
            "fire" -> "SMOKE DETECTED"
            "gas" -> "GAS / CO ALERT"
            "leak" -> "WATER LEAK DETECTED"
            "alarm" -> "SECURITY ALARM TRIGGERED"
            else -> "SAFETY ALERT"
        }
        val baseDetail = when (kind) {
            "leak" -> if (areaName != null) {
                "${source.name} detected moisture in $areaName. Shut off water & inspect immediately."
            } else {
                "${source.name} detected moisture (no room assigned in Home Assistant). Shut off water & inspect immediately."
            }
            else -> if (areaName != null) {
                "${source.name} triggered in $areaName. Tap below to turn all lights to 100%, unlock exits, and stop HVAC."
            } else {
                "${source.name} triggered. Tap below to turn all lights to 100%, unlock exits, and stop HVAC."
            }
        }
        val detail = if (extraAlerts.isEmpty()) baseDetail else "$baseDetail Also active: ${extraAlerts.take(2).joinToString(", ") { it.name }}."
        val actionLabel = if (kind == "leak") {
            val roomLabel = areaName ?: "Room"
            when {
                waterValves.isNotEmpty() && leakRoomLights.isNotEmpty() -> "Shut Off Water & Light $roomLabel 100%"
                waterValves.isNotEmpty() -> "Shut Off Water Valve"
                leakRoomLights.isNotEmpty() -> "Light $roomLabel 100%"
                else -> ""
            }
        } else {
            "Lights 100% · Unlock Exits · Stop AC"
        }

        return EmergencyState(
            id = "emergency:${source.id}:${source.lastChanged.toLong()}",
            kind = kind,
            title = title,
            sensorName = source.name,
            areaId = areaId,
            areaName = areaName,
            detail = detail,
            actionLabel = actionLabel,
            emergencyCalls = calls,
        )
    }

    /* ------------------------------------------------------------------ */
    /* 2.2 "THAT'S UNUSUAL" SENTINEL                                      */
    /* ------------------------------------------------------------------ */

    private val sustainedHighSinceMs = mutableMapOf<String, Long>()
    private fun sustainedDurationMs(entity: Entity, active: Boolean, nowMs: Long): Long {
        if (!active) { sustainedHighSinceMs.remove(entity.id); return 0L }
        val fallback = if (entity.lastChanged > 1_000_000_000.0) (entity.lastChanged * 1000.0).toLong() else nowMs
        return (nowMs - sustainedHighSinceMs.getOrPut(entity.id) { minOf(nowMs, fallback) }).coerceAtLeast(0L)
    }
    fun detectAnomalies(entities: Map<String, Entity>, config: AppConfig, areaOf: Map<String, String> = emptyMap(), now: ZonedDateTime = ZonedDateTime.now(), nowMs: Long = now.toInstant().toEpochMilli()): List<HouseIntelligence.OversightAlert> {
        val alerts = mutableListOf<HouseIntelligence.OversightAlert>()
        val fridgeSensor = entities.values.firstOrNull { e ->
            isPowerSensorEntity(e) && listOf("fridge", "freezer", "refrigerator").any { e.id.lowercase().contains(it) || e.name.lowercase().contains(it) } &&
                sustainedDurationMs(e, (sensorWatts(e) ?: 0.0) >= 280.0, nowMs) >= 30 * 60_000L
        }
        if (fridgeSensor != null) {
            val w = (sensorWatts(fridgeSensor) ?: 0.0).roundToInt()
            alerts += HouseIntelligence.OversightAlert(
                id = "anomaly_fridge:${fridgeSensor.id}",
                severity = "warn",
                icon = "sentinel",
                title = "Unusual draw on ${fridgeSensor.name} (${w}W)",
                detail = "Sustained high power for 30m+ — check if the door is slightly ajar.",
            )
        }

        // B. Oven / Cooktop active for >= 2 hours with no kitchen motion
        val ovenEntity = entities.values.firstOrNull { e ->
            val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
            val isOven = listOf("oven", "cooktop", "stove", "induction_hob").any { it in hay }
            if (!isOven || !e.available) return@firstOrNull false
            val active = when (e.domain) {
                "sensor" -> isPowerSensorEntity(e) && (sensorWatts(e) ?: 0.0) >= 300.0
                "switch", "binary_sensor" -> e.on
                else -> false
            }
            sustainedDurationMs(e, active, nowMs) >= 120 * 60_000L
        }
        if (ovenEntity != null) {
            val kitchenArea = areaOf[ovenEntity.id]
            val kitchenMotionRecent = entities.values.any { m ->
                m.domain == "binary_sensor" && m.str("device_class")?.lowercase() in setOf("motion", "occupancy", "presence") &&
                    (kitchenArea == null || areaOf[m.id] == kitchenArea) &&
                    (m.on || (nowMs - (m.lastChanged * 1000.0).toLong()) < 30 * 60_000L)
            }
            if (!kitchenMotionRecent) {
                val mins = ((nowMs - (ovenEntity.lastChanged * 1000.0).toLong()) / 60_000L)
                val actions = if (ovenEntity.domain == "switch") {
                    listOf(HouseIntelligence.OversightAction("Turn off ${ovenEntity.name}", listOf(ServiceCallSpec("switch", "turn_off", ovenEntity.id))))
                } else emptyList()
                alerts += HouseIntelligence.OversightAlert(
                    id = "anomaly_oven:${ovenEntity.id}",
                    severity = "warn",
                    icon = "sentinel",
                    title = "${ovenEntity.name} active for ${mins / 60}h ${mins % 60}m",
                    detail = "Running for over 2 hours with no recent kitchen activity.",
                    actions = actions,
                )
            }
        }

        // C. Garage door / Gate open late at night (22:00–05:30)
        val lateNight = now.hour >= 22 || now.hour < 6
        if (lateNight) {
            val openGarageCover = entities.values.firstOrNull { e ->
                e.domain == "cover" && e.available &&
                    (e.str("device_class")?.lowercase() in setOf("garage", "gate") ||
                        e.id.lowercase().contains("garage") || e.name.lowercase().contains("garage")) &&
                    e.state in setOf("open", "opening") &&
                    (nowMs - (e.lastChanged * 1000.0).toLong()) >= 15 * 60_000L
            }
            if (openGarageCover != null) {
                alerts += HouseIntelligence.OversightAlert(
                    id = "anomaly_garage:${openGarageCover.id}",
                    severity = "warn",
                    icon = "sentinel",
                    title = "${openGarageCover.name} still open late at night",
                    detail = "Open past ${BRIEF_TIME.format(now)} for 15m+.",
                    actions = listOf(
                        HouseIntelligence.OversightAction("Close ${openGarageCover.name}", listOf(ServiceCallSpec("cover", "close_cover", openGarageCover.id))),
                    ),
                )
            }
        }

        // D. Continuous overnight water flow (00:00–05:00)
        if (now.hour in 0..4) {
            val waterFlow = entities.values.firstOrNull { e ->
                e.domain == "sensor" && e.available &&
                    (e.id.lowercase().contains("water_flow") || e.id.lowercase().contains("water_rate") || e.name.lowercase().contains("water flow")) &&
                    (e.state.toDoubleOrNull() ?: 0.0) >= 0.5 &&
                    (nowMs - (e.lastChanged * 1000.0).toLong()) >= 15 * 60_000L
            }
            if (waterFlow != null) {
                alerts += HouseIntelligence.OversightAlert(
                    id = "anomaly_water:${waterFlow.id}",
                    severity = "warn",
                    icon = "sentinel",
                    title = "Overnight water flow detected (${waterFlow.state})",
                    detail = "Continuous flow for 15m+ overnight — possible running tap or leak.",
                )
            }
        }

        // E. Unusual late-night whole-home power surge (>4.5 kW between 00:30–05:00 with no home EV charging)
        val deepNight = (now.hour == 0 && now.minute >= 30) || now.hour in 1..4
        if (deepNight) {
            val energy = EnergyNow(entities)
            val loadKw = energy.loadKw ?: 0.0
            val homeEvCharging = energy.vehicles.any { it.atHome && (it.charging.equals("charging", true) || (it.kw ?: 0.0) >= 0.5) }
            val battGridCharge = (energy.batteryKw ?: 0.0) >= 1.0
            if (loadKw >= 4.5 && !homeEvCharging && !battGridCharge) {
                alerts += HouseIntelligence.OversightAlert(
                    id = "anomaly_night_load:${now.toLocalDate()}",
                    severity = "warn",
                    icon = "sentinel",
                    title = "Unusual overnight load (${String.format(Locale.US, "%.1f", loadKw)} kW)",
                    detail = "High house power draw while asleep with no EV or battery charging.",
                )
            }
        }

        return alerts
    }

    /* ------------------------------------------------------------------ */
    /* 2.3 DUMB APPLIANCES BECOME SMART (POWER SIGNATURE CYCLES)          */
    /* ------------------------------------------------------------------ */

    data class PlugApplianceCycle(
        val entityId: String,
        val name: String,
        val icon: String,
        val watts: Double,
        val running: Boolean,
        val finished: Boolean,
        val startedAtMs: Long,
        val finishedAtMs: Long? = null,
    )

    class SmartPlugCycleTracker {
        private data class TrackState(
            val name: String,
            val icon: String,
            var running: Boolean = false,
            var startedAtMs: Long = -1L,
            var lowSinceMs: Long = -1L,
            var highSinceMs: Long = -1L,
            var finishedAtMs: Long? = null,
            var lastWatts: Double = 0.0,
        )

        private val states = mutableMapOf<String, TrackState>()
        private val dismissed = mutableSetOf<String>()

        private val keywords = listOf(
            "kettle" to "kettle",
            "dryer" to "tumble-dryer",
            "washer" to "washing-machine",
            "washing" to "washing-machine",
            "dishwasher" to "dishwasher",
            "coffee" to "coffee-maker",
            "espresso" to "coffee-maker",
            "air_fryer" to "pot-steam",
            "air fryer" to "pot-steam",
            "rice_cooker" to "pot-steam",
            "dehumidifier" to "air-humidifier",
            "microwave" to "microwave",
            "slow_cooker" to "pot-steam",
            "bread" to "toaster-oven",
        )

        fun dismiss(entityId: String) {
            dismissed += entityId
            states[entityId]?.finishedAtMs = null
        }

        fun update(
            entities: Map<String, Entity>,
            config: AppConfig,
            nowMs: Long = System.currentTimeMillis(),
        ): List<PlugApplianceCycle> {
            val ec = config.entities
            val dedicated = setOf(ec.pvPower, ec.loadPower, ec.batteryPower, ec.gridImportPower, ec.gridExportPower)
                .filter { it.isNotBlank() }.toSet()

            for (e in entities.values) {
                if (!isPowerSensorEntity(e)) continue
                if (e.id in dedicated || EntityResolver.isEvEntity(config, e.id)) continue
                val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
                val match = keywords.firstOrNull { (kw, _) -> kw in hay } ?: continue
                val watts = sensorWatts(e) ?: continue
                val cleanName = e.name
                    .replace(Regex("\\s*(power|wattage|watts|plug|smart plug)\\s*$", RegexOption.IGNORE_CASE), "")
                    .trim()
                    .ifBlank { e.name }
                val isKettle = match.first == "kettle"
                val startThreshold = if (isKettle) 250.0 else 40.0
                val idleThreshold = 10.0
                val startHoldMs = if (isKettle) 5_000L else 15_000L
                val finishHoldMs = if (isKettle) 10_000L else 45_000L
                val minCycleMs = if (isKettle) 20_000L else 120_000L

                val st = states.getOrPut(e.id) { TrackState(cleanName, match.second) }
                st.lastWatts = watts

                if (!st.running) {
                    if (watts >= startThreshold) {
                        if (st.highSinceMs < 0L) st.highSinceMs = nowMs
                        if (nowMs - st.highSinceMs >= startHoldMs) {
                            st.running = true
                            st.startedAtMs = st.highSinceMs
                            st.lowSinceMs = -1L
                            st.finishedAtMs = null
                            dismissed -= e.id
                        }
                    } else {
                        st.highSinceMs = -1L
                    }
                } else {
                    if (watts <= idleThreshold) {
                        if (st.lowSinceMs < 0L) st.lowSinceMs = nowMs
                        if (nowMs - st.lowSinceMs >= finishHoldMs) {
                            val runDur = st.lowSinceMs - st.startedAtMs
                            st.running = false
                            st.highSinceMs = -1L
                            st.lowSinceMs = -1L
                            if (runDur >= minCycleMs) {
                                st.finishedAtMs = nowMs
                            }
                        }
                    } else {
                        st.lowSinceMs = -1L
                    }
                }
            }

            return states.entries.mapNotNull { (id, st) ->
                if (st.running) {
                    PlugApplianceCycle(id, st.name, st.icon, st.lastWatts, running = true, finished = false, startedAtMs = st.startedAtMs)
                } else if (st.finishedAtMs != null && (nowMs - st.finishedAtMs!!) <= 60 * 60_000L && id !in dismissed) {
                    PlugApplianceCycle(id, st.name, st.icon, st.lastWatts, running = false, finished = true, startedAtMs = st.startedAtMs, finishedAtMs = st.finishedAtMs)
                } else null
            }.sortedByDescending { it.running }
        }
    }

    /* ------------------------------------------------------------------ */
    /* 3.4 SOLAR SOILING DETECTOR                                         */
    /* ------------------------------------------------------------------ */

    @Serializable
    data class ClearDaySolarSample(
        val dateIso: String,
        val actualKwh: Double,
        val forecastKwh: Double,
        val ratio: Double,
    )

    data class SolarSoilingReport(
        val dropPercent: Int,
        val sampleDays: Int,
        val avgRatio: Double,
        val message: String,
    )

    object SolarSoilingAnalyzer {
        private val json = Json { ignoreUnknownKeys = true }

        fun isClearCondition(condition: String?): Boolean {
            val c = condition?.lowercase()?.trim().orEmpty()
            return c in setOf("sunny", "clear", "clear-night", "partlycloudy", "partly_cloudy", "partly cloudy", "mostly_sunny", "mostly sunny")
        }

        fun evaluate(samples: List<ClearDaySolarSample>): SolarSoilingReport? {
            val recent = samples.sortedBy { it.dateIso }.takeLast(14)
            if (recent.size < 4) return null
            val avg = recent.map { it.ratio }.average()
            val last3 = recent.takeLast(3)
            val dropPct = ((1.0 - avg) * 100.0).roundToInt()
            if (dropPct >= 12 && last3.all { it.ratio <= 0.90 }) {
                return SolarSoilingReport(
                    dropPercent = dropPct,
                    sampleDays = recent.size,
                    avgRatio = avg,
                    message = "Clear-day solar yield is averaging ${dropPct}% below Forecast.Solar over the last ${recent.size} sunny days — panels may benefit from a rinse or check.",
                )
            }
            return null
        }

        fun loadSamples(context: Context): List<ClearDaySolarSample> {
            val raw = context.getSharedPreferences("solar_soiling", Context.MODE_PRIVATE).getString("samples", null) ?: return emptyList()
            return runCatching { json.decodeFromString<List<ClearDaySolarSample>>(raw) }.getOrDefault(emptyList())
        }

        fun recordIfEligible(
            context: Context,
            actualKwh: Double?,
            forecastKwh: Double?,
            condition: String?,
            now: ZonedDateTime = ZonedDateTime.now(),
        ): List<ClearDaySolarSample> {
            val current = loadSamples(context)
            if (now.hour < 16) return current
            if (actualKwh == null || forecastKwh == null || forecastKwh < 10.0 || actualKwh < 3.0) return current
            if (!isClearCondition(condition)) return current
            val ratio = (actualKwh / forecastKwh).coerceIn(0.3, 1.3)
            val today = now.toLocalDate().toString()
            val updated = (current.filterNot { it.dateIso == today } + ClearDaySolarSample(today, actualKwh, forecastKwh, ratio))
                .sortedBy { it.dateIso }
                .takeLast(21)
            context.getSharedPreferences("solar_soiling", Context.MODE_PRIVATE)
                .edit().putString("samples", json.encodeToString(updated)).apply()
            return updated
        }

        fun markCleaned(context: Context) {
            context.getSharedPreferences("solar_soiling", Context.MODE_PRIVATE).edit().remove("samples").apply()
        }
    }

    /* ------------------------------------------------------------------ */
    /* 4.1 TARGETED CALLING (OCCUPIED ROOMS + FLASH LIGHTS)               */
    /* ------------------------------------------------------------------ */

    data class OccupiedTargets(
        val areaIds: Set<String>,
        val areaNames: List<String>,
        val speakerIds: List<String>,
        val lightIds: List<String>,
    )

    fun resolveOccupiedTargets(
        entities: Map<String, Entity>,
        config: AppConfig,
        areas: List<Area>,
        areaOf: Map<String, String>,
        detectedRoomAreaId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        platformOf: Map<String, String> = emptyMap(),
        deviceOf: Map<String, com.houseconsole.app.ha.HaSocket.Device> = emptyMap(),
    ): OccupiedTargets {
        val occupied = mutableSetOf<String>()
        if (!detectedRoomAreaId.isNullOrBlank()) occupied += detectedRoomAreaId

        // Active or recently active motion/occupancy/presence sensors (15m window)
        entities.values.forEach { e ->
            if (e.domain == "binary_sensor" && e.available &&
                e.str("device_class")?.lowercase() in setOf("motion", "occupancy", "presence")
            ) {
                val recent = e.on || (nowMs - (e.lastChanged * 1000.0).toLong()) <= 15 * 60_000L
                if (recent) areaOf[e.id]?.let { occupied += it }
            }
            // Playing media player is also a strong occupancy cue
            if (e.domain == "media_player" && e.state == "playing") {
                areaOf[e.id]?.let { occupied += it }
            }
        }

        val allSpeakers = EntityResolver.intercomSpeakers(config, entities, platformOf, deviceOf, areaOf, includeGroups = false)
        val matchedSpeakers = allSpeakers.filter { sp -> areaOf[sp.id] in occupied }.map { it.id }
        val matchedLights = entities.values.filter { l ->
            l.domain == "light" && l.available && !l.attrs.containsKey("entity_id") && areaOf[l.id] in occupied
        }.map { it.id }
        val areaNameById = areas.associate { it.id to it.name }
        val names = occupied.mapNotNull { areaNameById[it] }.sorted()

        return OccupiedTargets(
            areaIds = occupied,
            areaNames = names,
            speakerIds = matchedSpeakers,
            lightIds = matchedLights,
        )
    }

    /* ------------------------------------------------------------------ */
    /* 4.3 DAILY BRIEF & EVENING WRAP                                     */
    /* ------------------------------------------------------------------ */

    data class DailyBrief(
        val id: String,
        val isEvening: Boolean,
        val headline: String,
        val bullets: List<String>,
        val binOrDeliveryNote: String?,
        val actionLabel: String? = null,
        val actionCalls: List<ServiceCallSpec> = emptyList(),
    )

    private val BIN_DELIVERY_KEYWORDS = listOf("bin", "bins", "rubbish", "recycling", "green waste", "garbage", "delivery", "parcel", "courier", "cleaner")

    fun buildDailyBrief(
        events: List<Event>,
        entities: Map<String, Entity>,
        config: AppConfig,
        weather: WeatherFacts?,
        lightIds: List<String>,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): DailyBrief? {
        val hour = now.hour
        val minute = now.minute
        val isMorning = (hour == 5 && minute >= 30) || hour in 6..10
        val isEvening = hour in 20..23
        if (!isMorning && !isEvening) return null

        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val energy = EnergyNow(entities)

        if (isMorning) {
            val todayEvents = events.filter { it.start.toLocalDate() == today }.sortedBy { it.start }
            val special = events.firstOrNull { ev ->
                val d = ev.start.toLocalDate()
                (d == today || d == tomorrow) && BIN_DELIVERY_KEYWORDS.any { it in ev.summary.lowercase() }
            }
            val bullets = buildList {
                if (todayEvents.isNotEmpty()) {
                    val first = todayEvents.first()
                    val tStr = if (first.allDay) "all day" else BRIEF_TIME.format(first.start)
                    val extra = if (todayEvents.size > 1) " (+${todayEvents.size - 1} more)" else ""
                    add("Calendar: ${first.summary} ($tStr)$extra")
                } else {
                    add("Calendar: Clear schedule today")
                }
                val temp = EntityResolver.currentWeatherTemp(config, entities)?.roundToInt()
                val cond = EntityResolver.currentWeatherCondition(config, entities)?.replace('-', ' ')?.replace('_', ' ')
                if (temp != null || weather != null) {
                    val rainPart = if (weather?.rainSoon == true) " · rain likely" else ""
                    val wxStr = listOfNotNull(temp?.let { "${it}°" }, cond?.replaceFirstChar(Char::uppercase)).joinToString(" ")
                    if (wxStr.isNotBlank()) add("Weather: $wxStr$rainPart")
                }
                if (energy.forecastToday != null || energy.soc != null) {
                    val parts = listOfNotNull(
                        energy.soc?.let { "Battery ${it.roundToInt()}%" },
                        energy.forecastToday?.let { "Solar forecast ${String.format(Locale.US, "%.0f", it)} kWh" },
                    )
                    if (parts.isNotEmpty()) add("Energy: ${parts.joinToString(" · ")}")
                }
                energy.vehicles.firstOrNull()?.let { ev ->
                    ev.battery?.let { bat ->
                        val rng = ev.range?.let { " (${it.roundToInt()} km)" }.orEmpty()
                        add("${ev.name}: ${bat.roundToInt()}%$rng")
                    }
                }
            }
            val specialText = special?.let {
                val whenDay = if (it.start.toLocalDate() == today) "Today" else "Tomorrow"
                "$whenDay: ${it.summary}"
            }
            return DailyBrief(
                id = "brief_morning:$today",
                isEvening = false,
                headline = "Good morning · Today's Brief",
                bullets = bullets,
                binOrDeliveryNote = specialText,
            )
        } else {
            val tomorrowEvents = events.filter { it.start.toLocalDate() == tomorrow }.sortedBy { it.start }
            val binTomorrow = tomorrowEvents.firstOrNull { ev -> BIN_DELIVERY_KEYWORDS.any { it in ev.summary.lowercase() } }
            val lock = EntityResolver.primaryLock(config, entities)?.takeIf { it.available }
            val litCount = lightIds.count { entities[it]?.on == true }
            val (_, sweepCalls) = HouseIntelligence.buildHouseSweepCalls(entities, config, lightIds)
            val bullets = buildList {
                if (tomorrowEvents.isNotEmpty()) {
                    val first = tomorrowEvents.first()
                    val tStr = if (first.allDay) "all day" else BRIEF_TIME.format(first.start)
                    add("Tomorrow: ${first.summary} ($tStr)${if (tomorrowEvents.size > 1) " · ${tomorrowEvents.size} events" else ""}")
                } else {
                    add("Tomorrow: No early events on the calendar")
                }
                energy.soc?.let { add("Battery: ${it.roundToInt()}% heading into tonight") }
                val secParts = buildList {
                    if (lock != null) add(if (lock.state == "locked") "${lock.name} locked" else "${lock.name} UNLOCKED")
                    add(if (litCount == 0) "All lights off" else "$litCount light${if (litCount == 1) "" else "s"} on")
                }
                add("Security: ${secParts.joinToString(" · ")}")
            }
            return DailyBrief(
                id = "brief_evening:$today",
                isEvening = true,
                headline = "Evening Wrap",
                bullets = bullets,
                binOrDeliveryNote = binTomorrow?.let { "Tomorrow: ${it.summary} — put bins out tonight?" },
                actionLabel = if (sweepCalls.isNotEmpty()) "Lock Up & All Off" else null,
                actionCalls = sweepCalls,
            )
        }
    }

    /* ------------------------------------------------------------------ */
    /* 4.4 GENTLE WIND-DOWN FOR BEDROOMS                                  */
    /* ------------------------------------------------------------------ */

    data class WindDownPlan(
        val areaName: String,
        val summary: String,
        val affected: List<Entity>,
        val calls: List<ServiceCallSpec>,
    )

    fun isBedroomArea(areaName: String): Boolean {
        val n = areaName.lowercase()
        return listOf("bedroom", "master", "nursery", "kids", "guest room", "bed ", "'s room").any { it in n }
    }

    fun buildBedroomWindDown(
        areaName: String,
        lights: List<Entity>,
        blinds: List<Entity>,
        climates: List<Entity>,
        players: List<Entity>,
    ): WindDownPlan? {
        val calls = mutableListOf<ServiceCallSpec>()
        val affected = mutableListOf<Entity>()
        val steps = mutableListOf<String>()

        // 1. Gently dim any lit lights to warm nightlight (12%, 2200K, 15s transition), or turn off non-dimmable lights
        val litLights = lights.filter { it.available && it.on }
        if (litLights.isNotEmpty()) {
            litLights.forEach { l ->
                affected += l
                val modes = l.strings("supported_color_modes")
                val dimmable = modes.any { it != "onoff" }
                if (dimmable) {
                    val payload = buildMap<String, kotlinx.serialization.json.JsonElement> {
                        put("brightness_pct", JsonPrimitive(12))
                        put("transition", JsonPrimitive(15))
                        if ("color_temp" in modes) {
                            val minK = l.int("min_color_temp_kelvin") ?: 2200
                            put("color_temp_kelvin", JsonPrimitive(2200.coerceAtLeast(minK)))
                        }
                    }
                    calls += ServiceCallSpec("light", "turn_on", l.id, JsonObject(payload))
                } else {
                    calls += ServiceCallSpec("light", "turn_off", l.id)
                }
            }
            steps += "dim lights"
        }

        // 2. Close open blinds
        val openBlinds = blinds.filter { it.available && (it.state in setOf("open", "opening") || (it.int("current_position") ?: 0) > 10) }
        if (openBlinds.isNotEmpty()) {
            openBlinds.forEach { b ->
                affected += b
                calls += ServiceCallSpec("cover", "close_cover", b.id)
            }
            steps += "close blinds"
        }

        // 3. Set bedroom climate to sleep temperature (20°C)
        val mainAc = climates.firstOrNull { it.available }
        if (mainAc != null) {
            val curTemp = mainAc.double("current_temperature")
            if (mainAc.state != "off" || (curTemp != null && curTemp >= 24.5)) {
                affected += mainAc
                val mode = if (mainAc.state == "heat") "heat" else "cool"
                val target = if (mode == "heat") 19.0 else 20.5
                calls += ServiceCallSpec(
                    "climate",
                    "set_temperature",
                    mainAc.id,
                    JsonObject(mapOf("hvac_mode" to JsonPrimitive(mode), "temperature" to JsonPrimitive(target))),
                )
                steps += "set sleep temp"
            }
        }

        // 4. Pause playing media in the room
        val playing = players.filter { it.available && it.state == "playing" }
        if (playing.isNotEmpty()) {
            playing.forEach { p ->
                affected += p
                calls += ServiceCallSpec("media_player", "media_pause", p.id)
            }
            steps += "pause media"
        }

        if (calls.isEmpty()) return null
        return WindDownPlan(
            areaName = areaName,
            summary = steps.joinToString(" · ").replaceFirstChar(Char::uppercase),
            affected = affected,
            calls = calls,
        )
    }

    /* ------------------------------------------------------------------ */
    /* 6.1 SEVERE-WEATHER AUTOPILOT                                       */
    /* ------------------------------------------------------------------ */

    data class SevereWeatherAlert(
        val id: String,
        val kind: String, // "heatwave", "storm", "smoke"
        val title: String,
        val detail: String,
        val actions: List<HouseIntelligence.OversightAction>,
    )

    fun detectSevereWeather(
        entities: Map<String, Entity>,
        config: AppConfig,
        weather: WeatherFacts?,
        now: ZonedDateTime = ZonedDateTime.now(),
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.resolve(config),
    ): SevereWeatherAlert? {
        val ec = config.entities
        val outTemp = EntityResolver.currentWeatherTempC(config, entities, unitPrefs.haIsFahrenheit)
        val cond = EntityResolver.currentWeatherCondition(config, entities)?.lowercase().orEmpty()
        val wxEnt = EntityResolver.weather(config, entities)
        val rawWind = wxEnt?.double("wind_speed") ?: 0.0
        val windKmh = HouseUnits.speedToKmh(rawWind, wxEnt?.str("wind_speed_unit"), unitPrefs.isImperialDistance)
        val aqi = ec.aqiEntity.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            ?: entities.values.firstOrNull { it.str("device_class") == "aqi" }?.state?.toDoubleOrNull()
        val pm25 = ec.pm25Entity.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            ?: entities.values.firstOrNull { it.str("device_class") == "pm25" }?.state?.toDoubleOrNull()

        val warningEntity = entities.values.firstOrNull { e ->
            (e.id.lowercase().contains("bom_warning") || e.id.lowercase().contains("weather_warning") || e.id.lowercase().contains("severe_weather")) &&
                e.available && e.state !in setOf("0", "off", "none", "unknown", "unavailable", "")
        }

        val rainCovers = ec.rainCovers.mapNotNull { entities[it] }.filter { it.available && it.state in setOf("open", "opening") }
        val openBlinds = entities.values.filter {
            it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) &&
                it.id !in ec.rainCovers && (it.int("current_position") ?: 100) >= 35
        }
        val purifiers = entities.values.filter { e ->
            e.domain == "fan" && e.available && !e.on &&
                listOf("purifier", "air", "filter", "dyson", "hepa").any { it in e.id.lowercase() || it in e.name.lowercase() }
        }
        val mainClimate = entities.values.firstOrNull { e ->
            e.domain == "climate" && e.available && !EntityResolver.isEvEntity(config, e.id) && e.id != ec.poolHeater &&
                listOf("living", "lounge", "main", "kitchen", "downstairs").any { it in e.id.lowercase() || it in e.name.lowercase() }
        } ?: entities.values.firstOrNull { it.domain == "climate" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.id != ec.poolHeater }

        // Priority 1: Smoke / High AQI
        if ((aqi != null && aqi >= 100.0) || (pm25 != null && pm25 >= 35.0)) {
            val calls = buildList {
                rainCovers.forEach { add(ServiceCallSpec("cover", "close_cover", it.id)) }
                purifiers.forEach { add(ServiceCallSpec("fan", "turn_on", it.id)) }
            }
            val reading = listOfNotNull(aqi?.let { "AQI ${it.roundToInt()}" }, pm25?.let { "PM2.5 ${it.roundToInt()} µg/m³" }).joinToString(" · ")
            return SevereWeatherAlert(
                id = "severe_smoke:${now.toLocalDate()}",
                kind = "smoke",
                title = "Poor Air Quality · $reading",
                detail = "Smoke or haze detected outdoors. Keep skylights closed and run indoor air filtration.",
                actions = if (calls.isNotEmpty()) listOf(HouseIntelligence.OversightAction("Seal & Run Purifiers", calls)) else emptyList(),
            )
        }

        // Priority 2: Storm / Lightning / Hail / High Wind / BOM Warning
        val isStorm = listOf("lightning", "thunder", "hail", "pouring", "storm", "exceptional").any { it in cond } ||
            windKmh >= 45.0 || warningEntity != null
        if (isStorm) {
            val calls = buildList {
                rainCovers.forEach { add(ServiceCallSpec("cover", "close_cover", it.id)) }
                openBlinds.forEach { add(ServiceCallSpec("cover", "close_cover", it.id)) }
            }
            val why = when {
                warningEntity != null -> "${warningEntity.name}: ${warningEntity.state}"
                windKmh >= 45.0 -> "High winds (${HouseUnits.formatSpeedKmh(windKmh, unitPrefs.isImperialDistance)})"
                else -> cond.replace('-', ' ').replaceFirstChar(Char::uppercase)
            }
            return SevereWeatherAlert(
                id = "severe_storm:${now.toLocalDate()}",
                kind = "storm",
                title = "Storm Guard · $why",
                detail = if (rainCovers.isNotEmpty()) "${rainCovers.size} skylight/rain cover still open." else "Secure outdoor openings and blinds ahead of rough weather.",
                actions = if (calls.isNotEmpty()) listOf(HouseIntelligence.OversightAction("Close Skylights & Blinds", calls)) else emptyList(),
            )
        }

        // Priority 3: Heatwave (outdoor >= 34°C)
        if (outTemp != null && outTemp >= 34.0) {
            val energy = EnergyNow(entities)
            val solarSurplus = (energy.solarKw ?: 0.0) >= 2.0
            val calls = buildList {
                openBlinds.forEach { add(ServiceCallSpec("cover", "set_cover_position", it.id, JsonObject(mapOf("position" to JsonPrimitive(15))))) }
                if (mainClimate != null && mainClimate.state == "off") {
                    val isF = HouseUnits.isEntityFahrenheit(mainClimate, unitPrefs.haIsFahrenheit)
                    val targetNative = HouseUnits.cToEntityUnit(23.0, if (isF) "°F" else "°C", unitPrefs.haIsFahrenheit)
                    add(
                        ServiceCallSpec(
                            "climate",
                            "set_temperature",
                            mainClimate.id,
                            JsonObject(mapOf("hvac_mode" to JsonPrimitive("cool"), "temperature" to JsonPrimitive(targetNative))),
                        ),
                    )
                }
            }
            val detail = if (solarSurplus) {
                "Free solar (${String.format(Locale.US, "%.1f", energy.solarKw)} kW) available — pre-cool now and lower blinds before evening peak."
            } else {
                "Extreme outdoor heat (${HouseUnits.formatCanonicalTempC(outTemp, unitPrefs, decimals = 0)}). Lowering blinds to 15% helps block heat gain."
            }
            return SevereWeatherAlert(
                id = "severe_heat:${now.toLocalDate()}",
                kind = "heatwave",
                title = "Heatwave Autopilot · ${HouseUnits.formatCanonicalTempC(outTemp, unitPrefs, decimals = 0)} Outside",
                detail = detail,
                actions = if (calls.isNotEmpty()) listOf(HouseIntelligence.OversightAction("Pre-cool & Shade", calls)) else emptyList(),
            )
        }

        return null
    }

    /* ------------------------------------------------------------------ */
    /* 6.2 BEDROOM ENVIRONMENT COACH                                      */
    /* ------------------------------------------------------------------ */

    @Serializable
    data class OvernightRoomMetrics(
        val areaId: String,
        val areaName: String,
        val nightDateIso: String,
        val maxCo2Ppm: Double? = null,
        val maxTempC: Double? = null,
        val minTempC: Double? = null,
        val maxHumidityPct: Double? = null,
        val minHumidityPct: Double? = null,
    )

    data class SleepCoachReport(
        val id: String,
        val roomName: String,
        val headline: String,
        val advice: String,
        val stats: List<String>,
    )

    object BedroomSleepCoach {
        private val json = Json { ignoreUnknownKeys = true }

        fun recordOvernightSample(
            context: Context,
            entities: Map<String, Entity>,
            areas: List<Area>,
            areaOf: Map<String, String>,
            now: ZonedDateTime = ZonedDateTime.now(),
        ): List<OvernightRoomMetrics> {
            // Only sample overnight (22:00–06:59) — skip SharedPreferences JSON decode during daytime ticks
            if (now.hour in 7..21) return emptyList()
            val prefs = context.getSharedPreferences("bedroom_sleep_coach", Context.MODE_PRIVATE)
            val existing = loadMetrics(context).associateBy { "${it.nightDateIso}:${it.areaId}" }.toMutableMap()

            val nightDate = if (now.hour >= 22) now.toLocalDate().plusDays(1).toString() else now.toLocalDate().toString()
            val bedrooms = areas.filter { isBedroomArea(it.name) }
            if (bedrooms.isEmpty()) return existing.values.toList()

            var changed = false
            for (room in bedrooms) {
                val roomEntities = entities.values.filter { areaOf[it.id] == room.id && it.available }
                val co2 = roomEntities.firstOrNull {
                    it.domain == "sensor" && (it.str("device_class") == "carbon_dioxide" || it.id.lowercase().contains("co2"))
                }?.state?.toDoubleOrNull()
                val temp = roomEntities.firstOrNull {
                    it.domain == "sensor" && it.str("device_class") == "temperature"
                }?.state?.toDoubleOrNull()
                    ?: roomEntities.firstOrNull { it.domain == "climate" }?.double("current_temperature")
                val hum = roomEntities.firstOrNull {
                    it.domain == "sensor" && it.str("device_class") == "humidity"
                }?.state?.toDoubleOrNull()
                if (co2 == null && temp == null && hum == null) continue

                val key = "$nightDate:${room.id}"
                val prev = existing[key] ?: OvernightRoomMetrics(room.id, room.name, nightDate)
                val updated = prev.copy(
                    maxCo2Ppm = maxOfNullable(prev.maxCo2Ppm, co2),
                    maxTempC = maxOfNullable(prev.maxTempC, temp),
                    minTempC = minOfNullable(prev.minTempC, temp),
                    maxHumidityPct = maxOfNullable(prev.maxHumidityPct, hum),
                    minHumidityPct = minOfNullable(prev.minHumidityPct, hum),
                )
                if (updated != prev) {
                    existing[key] = updated
                    changed = true
                }
            }
            if (changed) {
                val keep = existing.values.sortedByDescending { it.nightDateIso }.take(12)
                prefs.edit().putString("metrics", json.encodeToString(keep)).apply()
            }
            return existing.values.toList()
        }

        fun loadMetrics(context: Context): List<OvernightRoomMetrics> {
            val raw = context.getSharedPreferences("bedroom_sleep_coach", Context.MODE_PRIVATE).getString("metrics", null) ?: return emptyList()
            return runCatching { json.decodeFromString<List<OvernightRoomMetrics>>(raw) }.getOrDefault(emptyList())
        }

        fun evaluateMorningReport(
            metrics: List<OvernightRoomMetrics>,
            now: ZonedDateTime = ZonedDateTime.now(),
            unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
        ): SleepCoachReport? {
            if (now.hour !in 5..11) return null
            val today = now.toLocalDate().toString()
            val lastNight = metrics.filter { it.nightDateIso == today }
            if (lastNight.isEmpty()) return null

            // Prioritize the bedroom with the strongest coaching signal (CO2 > warm > cold > humidity)
            val scored = lastNight.mapNotNull { m ->
                val stats = buildList {
                    m.maxCo2Ppm?.let { add("Peak CO₂ ${it.roundToInt()} ppm") }
                    m.maxTempC?.let { add("Peak ${HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 1)}") }
                    m.maxHumidityPct?.let { add("${it.roundToInt()}% RH") }
                }
                val sleepRange = "${HouseUnits.formatCanonicalTempC(18.0, unitPrefs, decimals = 0, includeUnit = false).trimEnd('°')}–${HouseUnits.formatCanonicalTempC(21.0, unitPrefs, decimals = 0)}"
                when {
                    (m.maxCo2Ppm ?: 0.0) >= 1200.0 -> 4 to SleepCoachReport(
                        id = "sleep_coach:$today:${m.areaId}",
                        roomName = m.areaName,
                        headline = "${m.areaName} CO₂ hit ${m.maxCo2Ppm!!.roundToInt()} ppm",
                        advice = "Stuffy air overnight can hurt deep sleep — crack a window or run ventilation tonight.",
                        stats = stats,
                    )
                    (m.maxTempC ?: 0.0) >= 24.5 -> 3 to SleepCoachReport(
                        id = "sleep_coach:$today:${m.areaId}",
                        roomName = m.areaName,
                        headline = "${m.areaName} stayed warm (${HouseUnits.formatCanonicalTempC(m.maxTempC!!, unitPrefs, decimals = 1)})",
                        advice = "Ideal sleep temperature is $sleepRange — consider pre-cooling before bedtime tonight.",
                        stats = stats,
                    )
                    (m.minTempC ?: 99.0) <= 15.5 -> 2 to SleepCoachReport(
                        id = "sleep_coach:$today:${m.areaId}",
                        roomName = m.areaName,
                        headline = "${m.areaName} dropped to ${HouseUnits.formatCanonicalTempC(m.minTempC!!, unitPrefs, decimals = 1)}",
                        advice = "Chilly overnight dip — a gentle bedroom heat hold could keep sleep steadier.",
                        stats = stats,
                    )
                    (m.maxHumidityPct ?: 0.0) >= 72.0 -> 1 to SleepCoachReport(
                        id = "sleep_coach:$today:${m.areaId}",
                        roomName = m.areaName,
                        headline = "${m.areaName} was humid (${m.maxHumidityPct!!.roundToInt()}% RH)",
                        advice = "High overnight humidity — try dry mode or a dehumidifier before bed.",
                        stats = stats,
                    )
                    (m.minHumidityPct ?: 100.0) <= 30.0 -> 1 to SleepCoachReport(
                        id = "sleep_coach:$today:${m.areaId}",
                        roomName = m.areaName,
                        headline = "${m.areaName} was dry (${m.minHumidityPct!!.roundToInt()}% RH)",
                        advice = "Very dry overnight air — running a humidifier tonight may help.",
                        stats = stats,
                    )
                    else -> null
                }
            }
            return scored.maxByOrNull { it.first }?.second
        }

        private fun maxOfNullable(a: Double?, b: Double?): Double? = when {
            a == null -> b
            b == null -> a
            else -> maxOf(a, b)
        }

        private fun minOfNullable(a: Double?, b: Double?): Double? = when {
            a == null -> b
            b == null -> a
            else -> minOf(a, b)
        }
    }
}
