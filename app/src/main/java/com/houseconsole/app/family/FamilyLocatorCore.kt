package com.houseconsole.app.family

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.FamilyAlertRule
import com.houseconsole.app.core.FamilyLocatorConfig
import com.houseconsole.app.core.FamilyPlace
import com.houseconsole.app.core.FamilyTagConfig
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, zero-Android-dependency core for the built-in Family Locator, adaptive tracker analysis,
 * automatic trip & driving-safety scoring, phone health diagnostics, smart alerts, and timed location pausing.
 */

@Serializable
data class GpsPoint(
    val lat: Double,
    val lon: Double,
    val epochSec: Double,
    val speedKmh: Double? = null,
    val accuracyM: Double? = null,
    val batteryPct: Int? = null,
    val altitudeM: Double? = null,
    val bearingDeg: Double? = null,
)

enum class MotionState(val label: String) {
    DRIVING("Driving"),
    WALKING("Walking"),
    STATIONARY("Stationary"),
    PAUSED("Paused"),
    NO_SIGNAL("No signal"),
    PHONE_DEAD("Phone dead"),
    UNKNOWN("Unknown"),
}

enum class DrivingEventKind(val label: String) {
    SPEEDING("Speeding"),
    HARD_BRAKE("Hard braking"),
    RAPID_ACCEL("Rapid accel"),
}

data class DrivingEvent(
    val kind: DrivingEventKind,
    val epochSec: Double,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double,
    val peakSpeedKmh: Double,
    val gForce: Double = 0.0,
)

data class DetectedTrip(
    val id: String,
    val startSec: Double,
    val endSec: Double,
    val distanceKm: Double,
    val durationMin: Double,
    val avgSpeedKmh: Double,
    val topSpeedKmh: Double,
    val isDrive: Boolean,
    val isLive: Boolean,
    val fromLat: Double,
    val fromLon: Double,
    val toLat: Double,
    val toLon: Double,
    val points: List<GpsPoint>,
    val gapSegments: List<Pair<GpsPoint, GpsPoint>>,
    val events: List<DrivingEvent>,
)

data class DrivingWeekSummary(
    val weekStartIso: String,
    val label: String,
    val drives: Int,
    val distanceKm: Double,
    val topSpeedKmh: Double,
    val speeding: Int,
    val hardBrake: Int,
    val rapidAccel: Int,
)

data class WeeklyDrivingReport(
    val weeks: List<DrivingWeekSummary>,
    val drivesByWeek: List<List<DetectedTrip>>,
)

data class ResolvedPlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusMeters: Double,
    val icon: String,
    val isHaZone: Boolean,
)

data class FamilyMemberStatus(
    val personId: String,
    val trackerId: String?,
    val name: String,
    val initials: String,
    val accentHex: String,
    val picturePath: String?,
    val lat: Double?,
    val lon: Double?,
    val accuracyM: Double?,
    val placeName: String?,
    val inHomeZone: Boolean,
    val motionState: MotionState,
    val speedKmh: Double?,
    val bearingDeg: Double?,
    val batteryPct: Int?,
    val isCharging: Boolean,
    val lastUpdatedSec: Double,
    val straightDistanceHomeKm: Double?,
    val healthIssue: String?,
    val pausedUntilMs: Long = 0L,
) {
    val isPaused: Boolean get() = pausedUntilMs > 0L
}

data class TrackedTagStatus(
    val id: String,
    val entityId: String,
    val name: String,
    val icon: String,
    val lat: Double?,
    val lon: Double?,
    val stateLabel: String,
    val batteryPct: Int?,
    val lastUpdatedSec: Double,
    val isVehicle: Boolean = false,
)

data class RoadEta(
    val distanceKm: Double,
    val durationMin: Int,
)

data class PlaceSearchResult(
    val name: String,
    val displayName: String,
    val lat: Double,
    val lon: Double,
)

object FamilyLocatorCore {
    const val KMH_TO_MPH = 0.621371
    const val KM_TO_MI = 0.621371
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val GRAVITY = 9.81

    // Stop / trip thresholds (aligned with family-locator driving.py, metric-native)
    const val STOP_RADIUS_M = 200.0
    const val STOP_MIN_SEC = 8 * 60.0
    const val MIN_DRIVE_KM = 0.40
    const val MIN_WALK_KM = 0.12
    const val MIN_DRIVE_TOP_KMH = 24.0 // ~15 mph
    const val DRIVING_LIVE_KMH = 15.0
    const val WALKING_LIVE_KMH = 2.5

    // Driving event thresholds
    const val SPEEDING_MIN_SEC = 10.0
    const val SPEEDING_JOIN_SEC = 30.0
    const val HARD_BRAKE_G = 0.45
    const val RAPID_ACCEL_G = 0.40
    const val MAX_BRAKE_G = 0.90
    const val EVENT_PAIR_MIN_SEC = 1.0
    const val EVENT_PAIR_MAX_SEC = 6.0
    const val EVENT_MAX_ACC_M = 40.0
    const val BRAKE_FROM_KMH = 24.0
    const val ACCEL_TO_KMH = 16.0
    const val EVENT_DEBOUNCE_SEC = 30.0

    // No-signal gap & phone health thresholds
    const val GAP_MIN_SEC = 4 * 60.0
    const val GAP_MIN_METERS = 400.0
    const val QUIET_PHONE_MIN_SEC = 25 * 60.0
    const val DEAD_BATTERY_THRESHOLD_PCT = 10

    private val MEMBER_PALETTE = listOf(
        "#4DB6F2", // Mineral Sky
        "#2FD494", // Malachite
        "#9387F7", // Iris
        "#F2AE30", // Solar Gold
        "#EC6E8A", // Berry
        "#2BC4B2", // Seafoam
        "#F2646D", // Coral Ruby
        "#649EFF", // Cerulean
    )

    fun accentHexFor(seed: String): String {
        val h = seed.fold(0) { acc, c -> (acc * 31 + c.code) }
        return MEMBER_PALETTE[abs(h) % MEMBER_PALETTE.size]
    }

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2.0).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2.0).let { it * it }
        return 2.0 * EARTH_RADIUS_M * asin(sqrt(min(1.0, max(0.0, a))))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun formatSpeed(kmh: Double, imperial: Boolean): String =
        if (imperial) "${(kmh * KMH_TO_MPH).roundToInt()} mph" else "${kmh.roundToInt()} km/h"

    fun formatSpeedUnit(imperial: Boolean): String = if (imperial) "mph" else "km/h"

    fun formatSpeedNumber(kmh: Double, imperial: Boolean): Int =
        if (imperial) (kmh * KMH_TO_MPH).roundToInt() else kmh.roundToInt()

    fun formatDistance(km: Double, imperial: Boolean): String {
        val v = if (imperial) km * KM_TO_MI else km
        val u = if (imperial) "mi" else "km"
        return when {
            v < 0.1 && !imperial -> "${(km * 1000.0).roundToInt()} m"
            v < 10.0 -> "${"%.1f".format(java.util.Locale.US, v)} $u"
            else -> "${v.roundToInt()} $u"
        }
    }

    fun formatDuration(minutes: Double): String {
        val mins = minutes.roundToInt().coerceAtLeast(1)
        val totalHours = mins / 60
        val d = totalHours / 24
        val h = totalHours % 24
        val m = mins % 60
        return when {
            d > 0 && h > 0 -> "${d}d ${h}h"
            d > 0 -> "${d}d"
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }

    fun formatRelativeAgo(epochSec: Double, nowSec: Double): String {
        if (epochSec <= 0.0) return ""
        val diffMin = ((nowSec - epochSec) / 60.0).toInt().coerceAtLeast(0)
        return when {
            diffMin < 1 -> "just now"
            diffMin < 60 -> "${diffMin}m ago"
            diffMin < 24 * 60 -> "${diffMin / 60}h ago"
            else -> "${diffMin / (24 * 60)}d ago"
        }
    }

    /** Combines HA `zone.*` entities and synced custom [FamilyPlace] geofences. */
    fun collectPlaces(entities: Map<String, Entity>, config: FamilyLocatorConfig): List<ResolvedPlace> {
        val haZones = entities.values
            .filter { it.domain == "zone" && it.double("latitude") != null && it.double("longitude") != null }
            .map { z ->
                ResolvedPlace(
                    id = z.id,
                    name = z.name,
                    lat = z.double("latitude")!!,
                    lon = z.double("longitude")!!,
                    radiusMeters = (z.double("radius") ?: 100.0).coerceAtLeast(25.0),
                    icon = z.str("icon")?.removePrefix("mdi:") ?: if (z.id == "zone.home") "home" else "map-marker",
                    isHaZone = true,
                )
            }
        val custom = config.places.map { p ->
            ResolvedPlace(
                id = p.id,
                name = p.name,
                lat = p.lat,
                lon = p.lon,
                radiusMeters = p.radiusMeters.coerceAtLeast(25.0),
                icon = p.icon.ifBlank { "map-marker" },
                isHaZone = false,
            )
        }
        return (haZones + custom).sortedWith(compareBy<ResolvedPlace> { it.id != "zone.home" }.thenBy { it.name.lowercase() })
    }

    /** Finds the tightest geofence containing (lat, lon), preferring `Home` over wider overlapping zones. */
    fun resolvePlaceName(lat: Double, lon: Double, places: List<ResolvedPlace>): ResolvedPlace? =
        places
            .filter { haversineMeters(lat, lon, it.lat, it.lon) <= it.radiusMeters }
            .minByOrNull { it.radiusMeters }

    /** Classifies a phone's live motion & connectivity health ("No signal" vs "Phone dead"). */
    fun classifyMotionAndHealth(
        lastUpdatedSec: Double,
        nowSec: Double,
        batteryPct: Int?,
        isCharging: Boolean,
        accuracyM: Double?,
        speedKmh: Double?,
        inHomeZone: Boolean = false,
    ): Pair<MotionState, String?> {
        val silentSec = if (lastUpdatedSec > 0.0) (nowSec - lastUpdatedSec).coerceAtLeast(0.0) else 0.0
        if (lastUpdatedSec > 0.0 && silentSec >= QUIET_PHONE_MIN_SEC && !inHomeZone) {
            val mins = (silentSec / 60.0).roundToInt()
            val ageStr = if (mins >= 60) "${mins / 60}h ${mins % 60}m" else "${mins}m"
            return if (batteryPct != null && batteryPct <= DEAD_BATTERY_THRESHOLD_PCT && !isCharging) {
                MotionState.PHONE_DEAD to "Phone likely dead (last battery $batteryPct%, $ageStr ago)"
            } else {
                MotionState.NO_SIGNAL to "No signal ($ageStr since last fix)"
            }
        }
        val motion = when {
            speedKmh != null && speedKmh >= DRIVING_LIVE_KMH -> MotionState.DRIVING
            speedKmh != null && speedKmh >= WALKING_LIVE_KMH -> MotionState.WALKING
            else -> MotionState.STATIONARY
        }
        val issue = when {
            batteryPct != null && batteryPct <= 15 && !isCharging -> "Low battery ($batteryPct%)"
            accuracyM != null && accuracyM >= 150.0 -> "Low GPS accuracy (${accuracyM.roundToInt()} m)"
            else -> null
        }
        return motion to issue
    }

    private val BATT_SUFFIX_REGEX = Regex("_\\d+$")
    private val PHONE_BATT_TOKENS = listOf("phone", "pixel", "iphone", "galaxy", "mobile", "battery_level", "battery_state")
    private val CHARGING_STATES = setOf("charging", "full")

    private fun partitionBatterySensors(entities: Map<String, Entity>): Pair<List<Entity>, List<Entity>> {
        val levelSensors = mutableListOf<Entity>()
        val stateSensors = mutableListOf<Entity>()
        for (e in entities.values) {
            if (e.domain != "sensor" || !e.available) continue
            val idLow = e.id.lowercase()
            val isLevel = e.str("device_class") == "battery" || idLow.contains("battery_level")
            val isState = idLow.contains("battery_state")
            if (!isLevel && !isState) continue
            val tokens = idLow.substringAfter('.').split('_')
            if ("car" in tokens || "ev" in tokens || "robot" in tokens || "vacuum" in tokens) continue
            if (isLevel) levelSensors += e
            if (isState) stateSensors += e
        }
        return levelSensors to stateSensors
    }

    /**
     * Resolves a person's phone battery sensor and charging state from Home Assistant entities,
     * matching by tracker slug first (e.g. `device_tracker.pixel_10_3` -> `sensor.pixel_10_battery_level*`)
     * then by person name tokens.
     */
    fun resolveBatteryAndCharging(
        person: Entity,
        tracker: Entity?,
        entities: Map<String, Entity>,
        prePartitionedSensors: Pair<List<Entity>, List<Entity>>? = null,
    ): Pair<Int?, Boolean> {
        val trackerBatt = tracker?.int("battery_level") ?: tracker?.int("battery")
        val trackerSlug = tracker?.id?.substringAfter('.')?.lowercase().orEmpty()
        val trackerBase = trackerSlug.replace(BATT_SUFFIX_REGEX, "")
        val trackerNameLow = tracker?.name?.trim()?.lowercase().orEmpty()
        val personFirst = person.name.trim().lowercase().substringBefore(' ')
        val personSlug = person.id.substringAfter('.').lowercase()
        val (levelCandidates, stateCandidates) = prePartitionedSensors ?: partitionBatterySensors(entities)

        fun findSensor(candidates: List<Entity>): Entity? {
            if (candidates.isEmpty()) return null
            // 1. Exact friendly-name prefix match (disambiguates two household members sharing the same phone model,
            //    e.g. "Alex Pixel 10 Battery level" vs "Pixel 10 Battery level")
            if (trackerNameLow.length >= 3) {
                candidates.firstOrNull { e ->
                    val n = e.name.trim().lowercase()
                    n.startsWith("$trackerNameLow ") || n == trackerNameLow
                }?.let { return it }
            }
            if (trackerSlug.isNotBlank()) {
                candidates.firstOrNull { it.id.lowercase().startsWith("sensor.${trackerSlug}_battery") }?.let { return it }
            }
            if (trackerBase.length >= 4) {
                val suffix = trackerSlug.removePrefix(trackerBase) // e.g. "_2" or "_3"
                if (suffix.isNotBlank()) {
                    candidates.firstOrNull {
                        it.id.lowercase().contains(trackerBase) && it.id.lowercase().endsWith(suffix)
                    }?.let { return it }
                }
                candidates.firstOrNull { it.id.lowercase().contains(trackerBase) }?.let { return it }
            }
            val tokens = listOf(personFirst, personSlug).filter { it.length >= 3 }.distinct()
            return candidates.firstOrNull { e ->
                tokens.any { tok -> tok in e.id.lowercase() || tok in e.name.lowercase() } &&
                    PHONE_BATT_TOKENS.any { it in e.id.lowercase() }
            }
        }

        val battSensor = findSensor(levelCandidates)
        val stateSensor = findSensor(stateCandidates)
        val pct = trackerBatt ?: battSensor?.state?.toDoubleOrNull()?.roundToInt()?.coerceIn(0, 100)
        val charging = stateSensor?.state?.lowercase() in CHARGING_STATES
        return pct to charging
    }

    /**
     * Builds the live family roster from:
     * 1. Home Assistant `person.*` entities (preserving temporarily unavailable trackers so "No signal" / "Phone dead" works),
     * 2. House Console built-in phone trackers (`sensor.house_console_*_location` / `device_tracker.house_console_*`),
     * 3. Standalone GPS `device_tracker.*` entities (`source_type == "gps"`, excluding configured EVs and tags),
     * 4. Immediate local fix fallback if this device's built-in tracker already has a GPS fix not yet echoed by HA.
     */
    fun buildFamilyMembers(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowSec: Double = System.currentTimeMillis() / 1000.0,
        includeHidden: Boolean = false,
        localTracker: LocalTrackerStatus? = null,
    ): List<FamilyMemberStatus> {
        val fl = config.entities.familyLocator
        val hidden = fl.hiddenPersonIds.toSet()
        val places = collectPlaces(entities, fl)
        val home = places.firstOrNull { it.id == "zone.home" }

        val evLocIds = config.entities.resolvedEvs().mapNotNull { it.location.takeIf(String::isNotBlank) }.toSet()
        val tagIds = fl.tags.map { it.entityId }.toSet()
        val partitionedBatterySensors = partitionBatterySensors(entities)

        val allPersons = entities.values
            .filter { it.domain == "person" && it.name.isNotBlank() }
            .sortedBy { it.name.lowercase() }
        val trackedPersons = allPersons.filter { p ->
            val src = p.str("source")?.takeIf { it.isNotBlank() }
            val trackers = p.strings("device_trackers")
            val hasCoords = p.double("latitude") != null && p.double("longitude") != null
            src != null || trackers.isNotEmpty() || hasCoords
        }
        val people = trackedPersons.filter { includeHidden || it.id !in hidden }

        val claimedTrackerIds = HashSet<String>()
        val claimedSlugs = HashSet<String>()
        val claimedSensorIds = HashSet<String>()
        val out = mutableListOf<FamilyMemberStatus>()
        val nowMsAll = (nowSec * 1000.0).toLong()

        fun cleanSlug(raw: String): String =
            raw.trim().lowercase().removePrefix("house_console_")

        // True when two slugs identify the same phone model (exact match or HA duplicate numeric suffix
        // like "pixel_10_3" vs "pixel_10"), without conflating distinct models like "pixel_10" vs "pixel_9".
        fun sameModelOrDupSlug(aRaw: String, bRaw: String): Boolean {
            val a = cleanSlug(aRaw)
            val b = cleanSlug(bRaw)
            if (a.isBlank() || b.isBlank()) return false
            if (a == b) return true
            if (a.startsWith("${b}_") && a.removePrefix("${b}_").let { it.isNotEmpty() && it.all(Char::isDigit) }) return true
            if (b.startsWith("${a}_") && b.removePrefix("${a}_").let { it.isNotEmpty() && it.all(Char::isDigit) }) return true
            return false
        }

        val allNativeSensors = entities.values.filter {
            val isPaused = (it.double("paused_until_ms")?.toLong() ?: 0L) > nowMsAll
            it.domain == "sensor" && it.id.startsWith("sensor.house_console_") && it.id.endsWith("_location") &&
                ((it.double("latitude") != null && it.double("longitude") != null) || isPaused)
        }.sortedBy { it.name.lowercase() }
        val allNativeTrackers = entities.values.filter {
            it.domain == "device_tracker" && it.id.startsWith("device_tracker.house_console_") &&
                it.double("latitude") != null && it.double("longitude") != null
        }.sortedBy { it.name.lowercase() }
        val trackedPersonSlugs = trackedPersons.map { it.id.substringAfter('.').lowercase() }.filter { it.length >= 2 }.toSet()

        // Pre-claim trackers owned by hidden persons so hiding a person never leaks their raw tracker.
        val personTrackerSlugsById = HashMap<String, Set<String>>()
        for (p in trackedPersons) {
            val allIds = buildSet {
                p.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
                addAll(p.strings("device_trackers"))
            }
            val slugsForPerson = allIds.map { cleanSlug(it.substringAfter('.')) }.filter { it.isNotBlank() }.toSet()
            personTrackerSlugsById[p.id] = slugsForPerson
            if (!includeHidden && p.id in hidden) {
                val pSlug = p.id.substringAfter('.').lowercase()
                claimedTrackerIds += allIds
                claimedSlugs += slugsForPerson
                allNativeSensors.forEach { ns ->
                    val linked = ns.str("person_id")
                    val nsSlug = cleanSlug(ns.id.removePrefix("sensor.house_console_").removeSuffix("_location"))
                    if (linked.equals(p.id, ignoreCase = true) || (linked.isNullOrBlank() && pSlug.length >= 2 && (nsSlug == pSlug || nsSlug.startsWith("${pSlug}_")))) {
                        claimedSensorIds += ns.id; claimedSlugs += nsSlug; claimedTrackerIds += "device_tracker.house_console_$nsSlug"
                    }
                }
                if (pSlug.length >= 2) {
                    allNativeTrackers.forEach { nt ->
                        val hcSlug = cleanSlug(nt.id.removePrefix("device_tracker.house_console_"))
                        if (hcSlug == pSlug || hcSlug.startsWith("${pSlug}_")) { claimedTrackerIds += nt.id; claimedSlugs += hcSlug }
                    }
                }
            }
        }
        val sensorPauseByKey = HashMap<String, Long>().apply {
            for (e in entities.values) {
                if (e.domain == "sensor" && e.id.startsWith("sensor.house_console_") && e.id.endsWith("_location")) {
                    val pu = e.double("paused_until_ms")?.toLong() ?: 0L
                    if (pu > nowMsAll) {
                        put(e.id, maxOf(this[e.id] ?: 0L, pu))
                        val slug = e.id.removePrefix("sensor.house_console_").removeSuffix("_location")
                        put("device_tracker.house_console_$slug", maxOf(this["device_tracker.house_console_$slug"] ?: 0L, pu))
                        e.str("person_id")?.takeIf { it.isNotBlank() }?.let { pid -> put(pid, maxOf(this[pid] ?: 0L, pu)) }
                    }
                }
            }
            if (localTracker != null && localTracker.pausedUntilMs > nowMsAll && localTracker.deviceSlug.isNotBlank()) {
                val sid = "sensor.house_console_${localTracker.deviceSlug}_location"
                put(sid, maxOf(this[sid] ?: 0L, localTracker.pausedUntilMs))
                put("device_tracker.house_console_${localTracker.deviceSlug}", maxOf(this["device_tracker.house_console_${localTracker.deviceSlug}"] ?: 0L, localTracker.pausedUntilMs))
            }
        }

        fun makeInitials(name: String): String = name.trim().split(Regex("\\s+")).take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "?" }

        fun buildStatus(
            id: String, trackerId: String?, displayName: String, picturePath: String?, rawState: String,
            lat: Double?, lon: Double?, acc: Double?, speedKmh: Double?, bearing: Double?,
            lastUpd: Double, batt: Int?, charging: Boolean,
        ): FamilyMemberStatus {
            val nowMs = (nowSec * 1000.0).toLong()
            val pauseUntil = listOfNotNull(
                fl.pausedMembers[id], trackerId?.let { fl.pausedMembers[it] },
                sensorPauseByKey[id], trackerId?.let { sensorPauseByKey[it] },
            ).maxOrNull() ?: 0L
            if (pauseUntil > nowMs) {
                return FamilyMemberStatus(
                    personId = id, trackerId = trackerId, name = displayName, initials = makeInitials(displayName),
                    accentHex = accentHexFor(id), picturePath = picturePath, lat = null, lon = null, accuracyM = null,
                    placeName = null, inHomeZone = false, motionState = MotionState.PAUSED, speedKmh = null,
                    bearingDeg = null, batteryPct = batt, isCharging = charging, lastUpdatedSec = lastUpd,
                    straightDistanceHomeKm = null, healthIssue = null, pausedUntilMs = pauseUntil,
                )
            }
            val matchedPlace = if (lat != null && lon != null) resolvePlaceName(lat, lon, places) else null
            val inHome = rawState.equals("home", ignoreCase = true) || matchedPlace?.id == "zone.home"
            val (motion, issue) = classifyMotionAndHealth(lastUpd, nowSec, batt, charging, acc, speedKmh, inHomeZone = inHome)
            val placeLabel = when {
                inHome -> "Home"
                matchedPlace != null -> matchedPlace.name
                rawState.isNotBlank() && rawState.lowercase() !in setOf("not_home", "unknown", "unavailable", "stationary", "walking", "driving") ->
                    rawState.replace('_', ' ').replaceFirstChar(Char::uppercase)
                else -> null
            }
            val straightKm = if (lat != null && lon != null && home != null) haversineMeters(lat, lon, home.lat, home.lon) / 1000.0 else null
            return FamilyMemberStatus(
                personId = id, trackerId = trackerId, name = displayName, initials = makeInitials(displayName),
                accentHex = accentHexFor(id), picturePath = picturePath, lat = lat, lon = lon, accuracyM = acc,
                placeName = placeLabel, inHomeZone = inHome, motionState = motion, speedKmh = speedKmh,
                bearingDeg = bearing, batteryPct = batt, isCharging = charging, lastUpdatedSec = lastUpd,
                straightDistanceHomeKm = straightKm, healthIssue = issue,
            )
        }

        // 1. Home Assistant person.* entities
        for (person in people) {
            val personTrackers = buildList {
                person.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
                person.strings("device_trackers").forEach { if (it !in this) add(it) }
            }
            val srcId = person.str("source")?.takeIf { it.isNotBlank() }
                ?: person.strings("device_trackers").firstOrNull { entities[it]?.available == true }
                ?: person.strings("device_trackers").firstOrNull()
            personTrackers.forEach { tid ->
                claimedTrackerIds += tid
                cleanSlug(tid.substringAfter('.')).takeIf { it.isNotBlank() }?.let { claimedSlugs += it }
            }
            val tracker = srcId?.let { entities[it] }
            val personSlug = person.id.substringAfter('.').lowercase()
            val trackerSlugs = personTrackerSlugsById[person.id].orEmpty()
            fun matchUnambiguousModel(slug: String): Boolean {
                val isLocalOwner = localTracker?.linkedPersonId.equals(person.id, ignoreCase = true) && cleanSlug(localTracker?.deviceSlug.orEmpty()) == slug
                val matchingPeopleCount = personTrackerSlugsById.values.count { ps -> ps.any { sameModelOrDupSlug(it, slug) } }
                return isLocalOwner || (trackerSlugs.any { sameModelOrDupSlug(it, slug) } && matchingPeopleCount == 1)
            }
            // Match native House Console sensor (person_id -> person-prefixed slug -> exact tracker slug -> unambiguous model slug)
            val nativeCompanion = allNativeSensors.firstOrNull { s ->
                s.id !in claimedSensorIds && s.str("person_id").equals(person.id, ignoreCase = true)
            } ?: allNativeSensors.firstOrNull { s ->
                val slug = cleanSlug(s.id.removePrefix("sensor.house_console_").removeSuffix("_location"))
                s.id !in claimedSensorIds && s.str("person_id").isNullOrBlank() && personSlug.length >= 2 && (slug == personSlug || slug.startsWith("${personSlug}_"))
            } ?: allNativeSensors.firstOrNull { s ->
                val slug = cleanSlug(s.id.removePrefix("sensor.house_console_").removeSuffix("_location"))
                s.id !in claimedSensorIds && s.str("person_id").isNullOrBlank() && slug in trackerSlugs
            } ?: allNativeSensors.firstOrNull { s ->
                val slug = cleanSlug(s.id.removePrefix("sensor.house_console_").removeSuffix("_location"))
                s.id !in claimedSensorIds && s.str("person_id").isNullOrBlank() && matchUnambiguousModel(slug)
            }
            val companionSlug = nativeCompanion?.let { cleanSlug(it.id.removePrefix("sensor.house_console_").removeSuffix("_location")) }
            if (nativeCompanion != null && companionSlug != null) {
                claimedSensorIds += nativeCompanion.id; claimedSlugs += companionSlug; claimedTrackerIds += "device_tracker.house_console_$companionSlug"
            }
            // Match native House Console device_tracker.* (even when non-admin user has no companion sensor)
            val nativeTracker = allNativeTrackers.firstOrNull { nt ->
                companionSlug != null && cleanSlug(nt.id.removePrefix("device_tracker.house_console_")) == companionSlug
            } ?: allNativeTrackers.firstOrNull { nt ->
                val slug = cleanSlug(nt.id.removePrefix("device_tracker.house_console_"))
                nt.id !in claimedTrackerIds && personSlug.length >= 2 && (slug == personSlug || slug.startsWith("${personSlug}_"))
            } ?: allNativeTrackers.firstOrNull { nt ->
                val slug = cleanSlug(nt.id.removePrefix("device_tracker.house_console_"))
                nt.id !in claimedTrackerIds && slug in trackerSlugs
            } ?: allNativeTrackers.firstOrNull { nt ->
                val slug = cleanSlug(nt.id.removePrefix("device_tracker.house_console_"))
                nt.id !in claimedTrackerIds && matchUnambiguousModel(slug)
            }
            if (nativeTracker != null) {
                val ntSlug = cleanSlug(nativeTracker.id.removePrefix("device_tracker.house_console_"))
                claimedTrackerIds += nativeTracker.id; claimedSlugs += ntSlug
            }
            fun entityTs(e: Entity?): Double = e?.let { maxOf(it.double("updated_epoch") ?: 0.0, it.lastChanged) } ?: 0.0
            val bestNative = listOfNotNull(nativeCompanion, nativeTracker)
                .filter { it.double("latitude") != null && it.double("longitude") != null }
                .maxByOrNull { entityTs(it) } ?: nativeCompanion ?: nativeTracker
            val nativeTs = entityTs(bestNative)
            val trackerTs = maxOf(tracker?.lastChanged ?: 0.0, person.lastChanged)
            val preferNative = bestNative != null && bestNative.double("latitude") != null &&
                bestNative.double("longitude") != null && (tracker?.double("latitude") == null || nativeTs >= trackerTs)

            val lat = if (preferNative) bestNative.double("latitude") else (tracker?.double("latitude") ?: person.double("latitude") ?: bestNative?.double("latitude"))
            val lon = if (preferNative) bestNative.double("longitude") else (tracker?.double("longitude") ?: person.double("longitude") ?: bestNative?.double("longitude"))
            val acc = if (preferNative) bestNative.double("gps_accuracy") else (tracker?.double("gps_accuracy") ?: person.double("gps_accuracy") ?: bestNative?.double("gps_accuracy"))
            val speedKmh = if (preferNative) extractLiveSpeedKmh(bestNative) ?: extractLiveSpeedKmh(tracker ?: person) else extractLiveSpeedKmh(tracker ?: person) ?: extractLiveSpeedKmh(bestNative)
            val bearing = if (preferNative) bestNative.double("course") ?: bestNative.double("bearing") ?: tracker?.double("course") ?: tracker?.double("bearing")
                else tracker?.double("course") ?: tracker?.double("bearing") ?: bestNative?.double("course") ?: bestNative?.double("bearing")
            val lastUpd = maxOf(nativeTs, trackerTs)
            val (battResolved, charging) = resolveBatteryAndCharging(person, tracker ?: bestNative, entities, partitionedBatterySensors)
            val nativeBatt = bestNative?.int("battery_level") ?: bestNative?.int("battery")
            val batt = if (preferNative) (nativeBatt ?: battResolved) else (battResolved ?: nativeBatt)

            out += buildStatus(
                id = person.id, trackerId = tracker?.id ?: nativeCompanion?.id ?: nativeTracker?.id,
                displayName = person.name, picturePath = person.str("entity_picture"), rawState = person.state,
                lat = lat, lon = lon, acc = acc, speedKmh = speedKmh, bearing = bearing,
                lastUpd = lastUpd, batt = batt, charging = charging,
            )
        }

        // 2. Unclaimed House Console built-in phone trackers (sensor.house_console_<slug>_location)
        for (s in allNativeSensors) {
            if (s.id in claimedSensorIds) continue
            val slug = cleanSlug(s.id.removePrefix("sensor.house_console_").removeSuffix("_location"))
            val linkedPerson = s.str("person_id")?.takeIf { it.isNotBlank() }
            if (
                slug in claimedSlugs ||
                "device_tracker.house_console_$slug" in claimedTrackerIds ||
                (!includeHidden && linkedPerson != null && linkedPerson in hidden) ||
                (linkedPerson != null && out.any { it.personId == linkedPerson }) ||
                (linkedPerson == null && claimedSlugs.any { cs -> sameModelOrDupSlug(cs, slug) })
            ) continue
            if (!includeHidden && s.id in hidden) continue
            claimedSensorIds += s.id
            claimedSlugs += slug
            claimedTrackerIds += "device_tracker.house_console_$slug"
            val label = s.name.removeSuffix(" Locator").trim().ifBlank { slug.replace('_', ' ').replaceFirstChar(Char::uppercase) }
            out += buildStatus(
                id = s.id,
                trackerId = s.id,
                displayName = label,
                picturePath = null,
                rawState = s.state,
                lat = s.double("latitude"),
                lon = s.double("longitude"),
                acc = s.double("gps_accuracy"),
                speedKmh = extractLiveSpeedKmh(s),
                bearing = s.double("course"),
                lastUpd = maxOf(s.double("updated_epoch") ?: 0.0, s.lastChanged),
                batt = s.int("battery_level"),
                charging = false,
            )
        }

        // 3. Unclaimed standalone GPS device_tracker.* entities (e.g. HA Mobile App phones not yet attached to a person.*)
        val standaloneGpsTrackers = entities.values
            .filter { dt ->
                val isHcTracker = dt.id.startsWith("device_tracker.house_console_")
                val hcSlug = if (isHcTracker) cleanSlug(dt.id.removePrefix("device_tracker.house_console_")) else ""
                val hcClaimed = isHcTracker && (
                    claimedSlugs.any { cs -> sameModelOrDupSlug(cs, hcSlug) } ||
                        trackedPersonSlugs.any { pSlug -> hcSlug == pSlug || hcSlug.startsWith("${pSlug}_") }
                    )
                dt.domain == "device_tracker" &&
                    dt.id !in claimedTrackerIds &&
                    !hcClaimed &&
                    dt.id !in evLocIds &&
                    dt.id !in tagIds &&
                    !EntityResolver.isEvEntity(config, dt.id) &&
                    dt.double("latitude") != null &&
                    dt.double("longitude") != null &&
                    (dt.str("source_type").equals("gps", ignoreCase = true) || isHcTracker)
            }
            .sortedBy { it.name.lowercase() }
        for (dt in standaloneGpsTrackers) {
            if (!includeHidden && dt.id in hidden) continue
            val (batt, charging) = resolveBatteryAndCharging(dt, dt, entities, partitionedBatterySensors)
            out += buildStatus(
                id = dt.id,
                trackerId = dt.id,
                displayName = dt.name,
                picturePath = dt.str("entity_picture"),
                rawState = dt.state,
                lat = dt.double("latitude"),
                lon = dt.double("longitude"),
                acc = dt.double("gps_accuracy"),
                speedKmh = extractLiveSpeedKmh(dt),
                bearing = dt.double("course") ?: dt.double("bearing"),
                lastUpd = dt.lastChanged,
                batt = batt,
                charging = charging,
            )
        }

        // 4. Immediate local phone fallback before the first HA state echo arrives
        val localFix = localTracker?.lastFix
        if (localTracker != null && localTracker.enabled && localFix != null) {
            val slug = localTracker.deviceSlug
            val localSensorId = "sensor.house_console_${slug}_location"
            val alreadyShown = slug in claimedSlugs ||
                (localTracker.linkedPersonId != null && out.any { it.personId == localTracker.linkedPersonId }) ||
                out.any { it.personId == localSensorId || it.trackerId == localSensorId || it.trackerId == "device_tracker.house_console_$slug" }
            if (!alreadyShown && (includeHidden || localSensorId !in hidden)) {
                val label = slug.replace('_', ' ')
                    .split(' ')
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
                    .ifBlank { "This Phone" }
                out += buildStatus(
                    id = localSensorId,
                    trackerId = localSensorId,
                    displayName = label,
                    picturePath = null,
                    rawState = "",
                    lat = localFix.lat,
                    lon = localFix.lon,
                    acc = localFix.accuracyM,
                    speedKmh = localFix.speedKmh,
                    bearing = localFix.bearingDeg,
                    lastUpd = localFix.epochSec,
                    batt = localFix.batteryPct,
                    charging = false,
                )
            }
        }

        return out.sortedWith(
            compareByDescending<FamilyMemberStatus> { it.motionState == MotionState.DRIVING }
                .thenByDescending { !it.inHomeZone && it.lat != null }
                .thenBy { it.name.lowercase() },
        )
    }

    /** Resolves the signed-in user's own `person.*` or native tracker ID for self-pause controls. */
    fun resolveSelfMemberId(
        haUserId: String?,
        haUserName: String?,
        entities: Map<String, Entity>,
        localDeviceSlug: String = "",
    ): String? {
        val uid = haUserId?.trim().orEmpty()
        if (uid.isNotBlank()) {
            entities.values.firstOrNull { it.domain == "person" && it.str("user_id").equals(uid, ignoreCase = true) }
                ?.let { return it.id }
        }
        val uname = haUserName?.trim().orEmpty()
        if (uname.isNotBlank()) {
            entities.values.firstOrNull {
                it.domain == "person" && (
                    it.name.equals(uname, ignoreCase = true) ||
                        it.name.substringBefore(' ').equals(uname.substringBefore(' '), ignoreCase = true)
                    )
            }?.let { return it.id }
        }
        if (localDeviceSlug.isNotBlank()) {
            val sensorId = "sensor.house_console_${localDeviceSlug}_location"
            if (entities.containsKey(sensorId)) return sensorId
            return sensorId
        }
        return null
    }

    /** Formats a pause expiry timestamp cleanly (e.g. "until 9:30 PM" or "until tomorrow 8:00 AM"). */
    fun formatPauseUntil(
        untilMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (untilMs <= nowMs) return ""
        val nowZ = Instant.ofEpochMilli(nowMs).atZone(zone)
        val endZ = Instant.ofEpochMilli(untilMs).atZone(zone)
        val tFmt = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.getDefault())
        return if (endZ.toLocalDate() == nowZ.toLocalDate()) {
            "until ${tFmt.format(endZ)}"
        } else {
            "until tomorrow ${tFmt.format(endZ)}"
        }
    }

    /** Builds the live list of tags & vehicles shown alongside family members on the map. */
    fun buildTrackedTags(
        config: AppConfig,
        entities: Map<String, Entity>,
        places: List<ResolvedPlace>,
    ): List<TrackedTagStatus> {
        val out = mutableListOf<TrackedTagStatus>()
        val seenIds = HashSet<String>()

        // 1. Auto-include configured vehicles with GPS trackers
        config.entities.resolvedEvs().forEachIndexed { idx, ev ->
            val locId = ev.location.takeIf { it.isNotBlank() } ?: return@forEachIndexed
            val ent = entities[locId] ?: return@forEachIndexed
            seenIds += locId
            val lat = ent.double("latitude")
            val lon = ent.double("longitude")
            val place = if (lat != null && lon != null) resolvePlaceName(lat, lon, places)?.name else null
            val batt = ev.batteryLevel.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull()?.roundToInt() }
            out += TrackedTagStatus(
                id = "ev_$idx",
                entityId = locId,
                name = ev.name.ifBlank { ent.name },
                icon = "car-electric",
                lat = lat,
                lon = lon,
                stateLabel = place ?: if (ent.state.equals("home", true)) "Home" else if (ent.state.equals("not_home", true)) "Away" else ent.state,
                batteryPct = batt,
                lastUpdatedSec = ent.lastChanged,
                isVehicle = true,
            )
        }

        // 2. User-added tags / extra trackers (keys, AirTag, Tile, SmartTag, extra cars)
        config.entities.familyLocator.tags.forEach { tag ->
            if (tag.entityId in seenIds) return@forEach
            val ent = entities[tag.entityId] ?: return@forEach
            seenIds += tag.entityId
            val lat = ent.double("latitude")
            val lon = ent.double("longitude")
            val place = if (lat != null && lon != null) resolvePlaceName(lat, lon, places)?.name else null
            val batt = ent.int("battery_level") ?: ent.int("battery")
            out += TrackedTagStatus(
                id = tag.id,
                entityId = tag.entityId,
                name = tag.name.ifBlank { ent.name },
                icon = tag.icon.ifBlank { "tag-outline" },
                lat = lat,
                lon = lon,
                stateLabel = place ?: if (ent.state.equals("home", true)) "Home" else if (ent.state.equals("not_home", true)) "Away" else ent.state,
                batteryPct = batt,
                lastUpdatedSec = ent.lastChanged,
                isVehicle = false,
            )
        }
        return out
    }

    /**
     * Extracts live speed in km/h from a tracker entity:
     * - HA Companion App (`device_tracker.*`) reports `speed` in m/s -> multiply by 3.6.
     * - Built-in Family Locator & GPS trackers that report `velocity` / `vel` use km/h.
     */
    fun extractLiveSpeedKmh(entity: Entity?): Double? {
        if (entity == null) return null
        entity.double("velocity")?.takeIf { it >= 0.0 }?.let { return it }
        entity.double("vel")?.takeIf { it >= 0.0 }?.let { return it }
        val rawSpeed = entity.double("speed")?.takeIf { it >= 0.0 } ?: return null
        val unit = entity.str("speed_unit")?.lowercase()
        return when (unit) {
            "km/h", "kmh", "kph" -> rawSpeed
            "mph" -> rawSpeed / KMH_TO_MPH
            else -> rawSpeed * 3.6 // Standard HA Mobile App Location.getSpeed() is m/s
        }
    }

    /**
     * Parses a Home Assistant `history/history_during_period` list into clean, sorted [GpsPoint]s.
     * Filters bogus (0,0) coordinates and grossly inaccurate (> 200m) points.
     */
    fun extractGpsTrackFromHaHistory(rawList: List<JsonObject>): List<GpsPoint> {
        val pts = ArrayList<GpsPoint>(rawList.size)
        for (o in rawList) {
            val lu = (o["lu"] as? JsonPrimitive)?.doubleOrNull
                ?: (o["lc"] as? JsonPrimitive)?.doubleOrNull
                ?: (o["last_updated"] as? JsonPrimitive)?.content?.let {
                    runCatching { Instant.parse(it).toEpochMilli() / 1000.0 }.getOrNull()
                }
                ?: continue
            val attrs = o["a"] as? JsonObject ?: o["attributes"] as? JsonObject ?: continue
            val lat = (attrs["latitude"] as? JsonPrimitive)?.doubleOrNull ?: continue
            val lon = (attrs["longitude"] as? JsonPrimitive)?.doubleOrNull ?: continue
            if (abs(lat) < 1e-5 && abs(lon) < 1e-5) continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

            val acc = (attrs["gps_accuracy"] as? JsonPrimitive)?.doubleOrNull
            if (acc != null && acc > 200.0) continue

            val velKmh = (attrs["velocity"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0.0 }
                ?: (attrs["vel"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0.0 }
            val rawSpeed = (attrs["speed"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0.0 }
            val speedUnit = (attrs["speed_unit"] as? JsonPrimitive)?.content?.trim()?.lowercase().orEmpty()
            val speedFromAttr = rawSpeed?.let { when (speedUnit) { "km/h", "kmh", "kph" -> it; "mph" -> it * 1.60934; else -> it * 3.6 } }
            val speedKmh = velKmh ?: speedFromAttr
            val batt = (attrs["battery_level"] as? JsonPrimitive)?.intOrNull
                ?: (attrs["battery"] as? JsonPrimitive)?.intOrNull
            val alt = (attrs["altitude"] as? JsonPrimitive)?.doubleOrNull
            val bearing = (attrs["course"] as? JsonPrimitive)?.doubleOrNull
                ?: (attrs["bearing"] as? JsonPrimitive)?.doubleOrNull

            pts += GpsPoint(
                lat = lat,
                lon = lon,
                epochSec = lu,
                speedKmh = speedKmh,
                accuracyM = acc,
                batteryPct = batt,
                altitudeM = alt,
                bearingDeg = bearing,
            )
        }
        pts.sortBy { it.epochSec }
        // Deduplicate identical timestamps
        val dedup = ArrayList<GpsPoint>(pts.size)
        for (p in pts) {
            val prev = dedup.lastOrNull()
            if (prev != null && abs(p.epochSec - prev.epochSec) < 0.5) {
                dedup[dedup.lastIndex] = p
            } else {
                dedup += p
            }
        }
        return dedup
    }

    /**
     * Detects drives and walks from a chronological GPS track by clustering stops
     * (within [STOP_RADIUS_M] for >= [STOP_MIN_SEC]) and scoring each trip's distance,
     * speed, no-signal gaps, and driving safety events (speeding, hard braking, rapid accel).
     */
    fun detectTrips(
        points: List<GpsPoint>,
        nowSec: Double,
        speedingThresholdKmh: Double = 110.0,
        includeWalks: Boolean = true,
    ): List<DetectedTrip> {
        if (points.size < 2) return emptyList()
        val pts = points.sortedBy { it.epochSec }
        val n = pts.size

        data class StopCluster(val a: Int, val b: Int, val t0: Double, val t1: Double, val open: Boolean)
        val stops = mutableListOf<StopCluster>()
        var a = 0
        for (i in 1..n) {
            val p = if (i < n) pts[i] else null
            if (p != null && haversineMeters(pts[a].lat, pts[a].lon, p.lat, p.lon) < STOP_RADIUS_M) {
                continue
            }
            val t0 = pts[a].epochSec
            val lastIn = pts[i - 1].epochSec
            var leave = lastIn
            if (p != null) {
                val gap = p.epochSec - lastIn
                val travelEst = (haversineMeters(pts[i - 1].lat, pts[i - 1].lon, p.lat, p.lon) / 1000.0 / 40.0) * 3600.0 + 60.0
                if (gap > 5 * 60.0) {
                    leave = max(lastIn, p.epochSec - travelEst)
                }
            } else {
                leave = max(lastIn, nowSec)
            }
            if (leave - t0 >= STOP_MIN_SEC) {
                stops += StopCluster(a, i - 1, t0, leave, open = p == null)
            }
            a = i
        }

        val trips = mutableListOf<DetectedTrip>()

        fun emitTrip(i0: Int, i1: Int, t0: Double, t1: Double, live: Boolean) {
            if (i1 <= i0 || i0 < 0 || i1 >= n) return
            val seg = pts.subList(i0, i1 + 1)
            if (seg.size < 2) return
            var distM = 0.0
            var topCalcKmh = 0.0
            val gaps = mutableListOf<Pair<GpsPoint, GpsPoint>>()
            for (k in 1 until seg.size) {
                val dd = haversineMeters(seg[k - 1].lat, seg[k - 1].lon, seg[k].lat, seg[k].lon)
                distM += dd
                val dt = seg[k].epochSec - seg[k - 1].epochSec
                if (dt >= 20.0) {
                    val v = (dd / 1000.0) / (dt / 3600.0)
                    if (v in 0.0..260.0) topCalcKmh = max(topCalcKmh, v)
                }
                if (dt >= GAP_MIN_SEC && dd >= GAP_MIN_METERS) {
                    gaps += seg[k - 1] to seg[k]
                }
            }
            val distKm = distM / 1000.0
            val topRepKmh = seg.mapNotNull { it.speedKmh }.maxOrNull() ?: 0.0
            val topKmh = max(topRepKmh, topCalcKmh)
            val isDrive = distKm >= MIN_DRIVE_KM && topKmh >= MIN_DRIVE_TOP_KMH
            val isWalk = !isDrive && includeWalks && distKm >= MIN_WALK_KM
            if (!isDrive && !isWalk) return

            val durSec = max(60.0, t1 - t0)
            val avgKmh = distKm / (durSec / 3600.0)
            val events = if (isDrive) scoreDrivingEvents(seg, speedingThresholdKmh) else emptyList()

            trips += DetectedTrip(
                id = "trip_${t0.toLong()}_${t1.toLong()}",
                startSec = t0,
                endSec = t1,
                distanceKm = distKm,
                durationMin = durSec / 60.0,
                avgSpeedKmh = avgKmh,
                topSpeedKmh = topKmh,
                isDrive = isDrive,
                isLive = live,
                fromLat = seg.first().lat,
                fromLon = seg.first().lon,
                toLat = seg.last().lat,
                toLon = seg.last().lon,
                points = seg.toList(),
                gapSegments = gaps,
                events = events,
            )
        }

        val last = pts.last()
        if (stops.isEmpty()) {
            emitTrip(0, n - 1, pts.first().epochSec, last.epochSec, live = (nowSec - last.epochSec) < STOP_MIN_SEC)
        } else {
            if (stops.first().a > 0) {
                emitTrip(0, stops.first().a, pts.first().epochSec, stops.first().t0, live = false)
            }
            for (k in 0 until stops.size - 1) {
                emitTrip(stops[k].b, stops[k + 1].a, stops[k].t1, stops[k + 1].t0, live = false)
            }
            val tail = stops.last()
            if (!tail.open && tail.b < n - 1) {
                emitTrip(tail.b, n - 1, tail.t1, last.epochSec, live = (nowSec - last.epochSec) < STOP_MIN_SEC)
            }
        }
        return trips.sortedByDescending { it.startSec }
    }

    /**
     * Scores a drive's GPS segment for speeding (>= [speedingThresholdKmh] for >= 10s),
     * hard braking (>= 0.45g, < 0.90g), and rapid acceleration (>= 0.40g).
     */
    fun scoreDrivingEvents(seg: List<GpsPoint>, speedingThresholdKmh: Double): List<DrivingEvent> {
        if (seg.size < 2) return emptyList()
        val events = mutableListOf<DrivingEvent>()

        // 1. Speeding episodes (>= threshold for >= 10s, merging dips < 30s)
        var epStart: GpsPoint? = null
        var epLastOver: GpsPoint? = null
        var epPeak: GpsPoint? = null
        fun closeSpeeding() {
            val s = epStart ?: return
            val e = epLastOver ?: return
            val pk = epPeak ?: e
            if (e.epochSec - s.epochSec >= SPEEDING_MIN_SEC) {
                events += DrivingEvent(
                    kind = DrivingEventKind.SPEEDING,
                    epochSec = pk.epochSec,
                    lat = pk.lat,
                    lon = pk.lon,
                    speedKmh = pk.speedKmh ?: speedingThresholdKmh,
                    peakSpeedKmh = pk.speedKmh ?: speedingThresholdKmh,
                )
            }
            epStart = null; epLastOver = null; epPeak = null
        }

        for (p in seg) {
            val spd = p.speedKmh ?: continue
            val goodAcc = p.accuracyM == null || p.accuracyM <= EVENT_MAX_ACC_M
            if (goodAcc && spd >= speedingThresholdKmh) {
                if (epStart == null) {
                    epStart = p; epLastOver = p; epPeak = p
                } else {
                    epLastOver = p
                    if (spd > (epPeak?.speedKmh ?: 0.0)) epPeak = p
                }
            } else if (epLastOver != null && (p.epochSec - epLastOver!!.epochSec) >= SPEEDING_JOIN_SEC) {
                closeSpeeding()
            }
        }
        closeSpeeding()

        // 2. Hard braking & rapid acceleration (adjacent accurate GPS pairs 1..6s apart)
        var lastBrakeSec = Double.NEGATIVE_INFINITY
        var lastAccelSec = Double.NEGATIVE_INFINITY
        for (i in 1 until seg.size) {
            val prev = seg[i - 1]
            val cur = seg[i]
            val dt = cur.epochSec - prev.epochSec
            if (dt < EVENT_PAIR_MIN_SEC || dt > EVENT_PAIR_MAX_SEC) continue
            if ((prev.accuracyM ?: 0.0) > EVENT_MAX_ACC_M || (cur.accuracyM ?: 0.0) > EVENT_MAX_ACC_M) continue
            val v0 = prev.speedKmh ?: continue
            val v1 = cur.speedKmh ?: continue
            val deltaMs = (v1 - v0) / 3.6
            val g = abs(deltaMs) / dt / GRAVITY

            if (deltaMs < 0.0 && v0 >= BRAKE_FROM_KMH && g >= HARD_BRAKE_G && g < MAX_BRAKE_G) {
                if (cur.epochSec - lastBrakeSec >= EVENT_DEBOUNCE_SEC) {
                    lastBrakeSec = cur.epochSec
                    events += DrivingEvent(
                        kind = DrivingEventKind.HARD_BRAKE,
                        epochSec = cur.epochSec,
                        lat = cur.lat,
                        lon = cur.lon,
                        speedKmh = v1,
                        peakSpeedKmh = v0,
                        gForce = g,
                    )
                }
            } else if (deltaMs > 0.0 && v1 >= ACCEL_TO_KMH && g >= RAPID_ACCEL_G) {
                if (cur.epochSec - lastAccelSec >= EVENT_DEBOUNCE_SEC) {
                    lastAccelSec = cur.epochSec
                    events += DrivingEvent(
                        kind = DrivingEventKind.RAPID_ACCEL,
                        epochSec = cur.epochSec,
                        lat = cur.lat,
                        lon = cur.lon,
                        speedKmh = v1,
                        peakSpeedKmh = v1,
                        gForce = g,
                    )
                }
            }
        }
        return events.sortedBy { it.epochSec }
    }

    /** Groups drives into the last 4 Monday–Sunday calendar weeks (oldest -> current week). */
    fun buildWeeklyDrivingReport(
        trips: List<DetectedTrip>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): WeeklyDrivingReport {
        val drives = trips.filter { it.isDrive }
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekStarts = (3 downTo 0).map { offset -> thisMonday.minusWeeks(offset.toLong()) }

        val buckets = weekStarts.map { ws ->
            val startSec = ws.atStartOfDay(zone).toEpochSecond().toDouble()
            val endSec = ws.plusWeeks(1).atStartOfDay(zone).toEpochSecond().toDouble()
            drives.filter { it.startSec >= startSec && it.startSec < endSec }
        }
        val summaries = weekStarts.mapIndexed { idx, ws ->
            val list = buckets[idx]
            val label = when (idx) {
                3 -> "This wk"
                2 -> "Last wk"
                else -> "${ws.dayOfMonth}/${ws.monthValue}"
            }
            DrivingWeekSummary(
                weekStartIso = ws.toString(),
                label = label,
                drives = list.size,
                distanceKm = list.sumOf { it.distanceKm },
                topSpeedKmh = list.maxOfOrNull { it.topSpeedKmh } ?: 0.0,
                speeding = list.sumOf { d -> d.events.count { it.kind == DrivingEventKind.SPEEDING } },
                hardBrake = list.sumOf { d -> d.events.count { it.kind == DrivingEventKind.HARD_BRAKE } },
                rapidAccel = list.sumOf { d -> d.events.count { it.kind == DrivingEventKind.RAPID_ACCEL } },
            )
        }
        return WeeklyDrivingReport(weeks = summaries, drivesByWeek = buckets)
    }
}

/* ========================================================================== */
/* SMART FAMILY ALERT EVALUATOR                                               */
/* ========================================================================== */

data class TriggeredFamilyAlert(
    val ruleId: String,
    val dedupeKey: String,
    val title: String,
    val message: String,
    val notifyServices: List<String>,
)

/**
 * Pure evaluator for smart family alerts (`arrive`, `leave`, `not_at_by`, `speeding`)
 * with stateful previous-place tracking and cooldown deduplication.
 */
class SmartAlertEvaluator {
    private val lastPlaceByPerson = HashMap<String, String?>()
    private val firedKeys = HashMap<String, Long>()

    fun evaluate(
        rules: List<FamilyAlertRule>,
        members: List<FamilyMemberStatus>,
        speedingThresholdKmh: Double,
        useImperial: Boolean,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<TriggeredFamilyAlert> {
        val out = mutableListOf<TriggeredFamilyAlert>()
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val todayIso = zdt.toLocalDate().toString()
        val dow = zdt.dayOfWeek.value // 1=Mon..7=Sun
        val nowMins = zdt.hour * 60 + zdt.minute
        val byId = members.associateBy { it.personId }

        // Prune stale dedupe keys (> 36h)
        firedKeys.entries.removeAll { nowMs - it.value > 36 * 3_600_000L }

        for (member in members) {
            if (member.isPaused) continue
            val prevPlace = lastPlaceByPerson[member.personId]
            val curPlace = member.placeName
            val hasPrior = lastPlaceByPerson.containsKey(member.personId)
            lastPlaceByPerson[member.personId] = curPlace
            if (!hasPrior) continue

            for (rule in rules) {
                if (!rule.enabled || rule.personEntityId != member.personId) continue
                if (rule.weekdays.isNotEmpty() && dow !in rule.weekdays) continue
                val targetPlace = rule.placeName.trim()

                when (rule.kind) {
                    "arrive" -> {
                        if (targetPlace.isNotBlank() &&
                            curPlace.equals(targetPlace, ignoreCase = true) &&
                            !prevPlace.equals(targetPlace, ignoreCase = true)
                        ) {
                            val key = "${rule.id}:arrive:${nowMs / (10 * 60_000L)}"
                            if (key !in firedKeys) {
                                firedKeys[key] = nowMs
                                out += TriggeredFamilyAlert(
                                    ruleId = rule.id,
                                    dedupeKey = key,
                                    title = "${member.name} arrived",
                                    message = "${member.name} arrived at $targetPlace",
                                    notifyServices = rule.notifyServices,
                                )
                            }
                        }
                    }
                    "leave" -> {
                        if (targetPlace.isNotBlank() &&
                            prevPlace.equals(targetPlace, ignoreCase = true) &&
                            !curPlace.equals(targetPlace, ignoreCase = true)
                        ) {
                            val key = "${rule.id}:leave:${nowMs / (10 * 60_000L)}"
                            if (key !in firedKeys) {
                                firedKeys[key] = nowMs
                                out += TriggeredFamilyAlert(
                                    ruleId = rule.id,
                                    dedupeKey = key,
                                    title = "${member.name} left $targetPlace",
                                    message = "${member.name} just left $targetPlace",
                                    notifyServices = rule.notifyServices,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Time-deadline & live speeding alerts (run even on steady state)
        for (rule in rules) {
            if (!rule.enabled) continue
            if (rule.weekdays.isNotEmpty() && dow !in rule.weekdays) continue
            val member = byId[rule.personEntityId] ?: continue
            if (member.isPaused) continue

            when (rule.kind) {
                "not_at_by" -> {
                    val parts = rule.byTimeHhMm.split(':')
                    val targetMins = (parts.getOrNull(0)?.toIntOrNull() ?: continue) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
                    // Trigger within a 15-minute window after deadline if not at place (and skip if far away > 80 km on vacation!)
                    val farAway = (member.straightDistanceHomeKm ?: 0.0) > 80.0
                    if (!farAway && nowMins in targetMins..(targetMins + 15) && !member.placeName.equals(rule.placeName, ignoreCase = true)) {
                        val key = "${rule.id}:not_at_by:$todayIso"
                        if (key !in firedKeys) {
                            firedKeys[key] = nowMs
                            val where = member.placeName ?: "on the way"
                            out += TriggeredFamilyAlert(
                                ruleId = rule.id,
                                dedupeKey = key,
                                title = "${member.name} not at ${rule.placeName}",
                                message = "${member.name} isn't at ${rule.placeName} by ${rule.byTimeHhMm} (currently $where)",
                                notifyServices = rule.notifyServices,
                            )
                        }
                    }
                }
                "speeding" -> {
                    val spd = member.speedKmh ?: continue
                    if (spd >= speedingThresholdKmh) {
                        val key = "${rule.id}:speed:${nowMs / (5 * 60_000L)}"
                        if (key !in firedKeys) {
                            firedKeys[key] = nowMs
                            out += TriggeredFamilyAlert(
                                ruleId = rule.id,
                                dedupeKey = key,
                                title = "${member.name} is speeding",
                                message = "${member.name} is travelling at ${FamilyLocatorCore.formatSpeed(spd, useImperial)}",
                                notifyServices = rule.notifyServices,
                            )
                        }
                    }
                }
            }
        }
        return out
    }
}

/**
 * Pure hysteresis-guarded home geofence evaluator driven by GPS fixes against HA's `zone.home`.
 */
object HomeGeofenceEvaluator {
    enum class Transition { ENTERED, EXITED, NONE }

    data class EvalResult(
        val transition: Transition,
        val insideHome: Boolean,
        val distanceM: Double,
    )

    fun evaluate(
        lat: Double,
        lon: Double,
        homeLat: Double,
        homeLon: Double,
        radiusM: Double,
        wasInsideHome: Boolean?,
    ): EvalResult {
        val safeRadius = radiusM.coerceIn(30.0, 2_000.0)
        val distM = FamilyLocatorCore.haversineMeters(lat, lon, homeLat, homeLon)
        val exitThresholdM = safeRadius + max(35.0, safeRadius * 0.25)
        val enterThresholdM = (safeRadius - 10.0).coerceAtLeast(25.0)
        return when (wasInsideHome) {
            null -> EvalResult(Transition.NONE, distM <= safeRadius, distM)
            true -> if (distM > exitThresholdM) {
                EvalResult(Transition.EXITED, false, distM)
            } else {
                EvalResult(Transition.NONE, true, distM)
            }
            false -> if (distM <= enterThresholdM) {
                EvalResult(Transition.ENTERED, true, distM)
            } else {
                EvalResult(Transition.NONE, false, distM)
            }
        }
    }
}
