package com.houseconsole.tv.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

// MARK: - Live Home Assistant Entities & Shared Config

data class TvEntity(
    val id: String,
    val state: String,
    val attrs: JsonObject = JsonObject(emptyMap()),
    val lastChangedSec: Double = 0.0,
) {
    val domain: String get() = id.substringBefore('.')
    val slug: String get() = id.substringAfter('.')
    val name: String
        get() = str("friendly_name")?.takeIf { it.isNotBlank() }
            ?: slug.replace('_', ' ').replaceFirstChar { it.uppercase() }
    val available: Boolean get() = state != "unavailable" && state != "unknown"
    val isOn: Boolean get() = state == "on"

    fun str(key: String): String? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it != "null" }
    fun dbl(key: String): Double? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    fun intVal(key: String): Int? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
    fun strings(key: String): List<String> =
        (attrs[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }.orEmpty()

    val brightnessPct: Int?
        get() = dbl("brightness")?.let { ((it / 255.0) * 100.0).roundToInt().coerceIn(0, 100) }
}

data class TvArea(
    val id: String,
    val name: String,
    val icon: String? = null,
)

data class TvHaUser(
    val id: String,
    val name: String,
    val isAdmin: Boolean,
    val isOwner: Boolean,
)

@Serializable
data class TvTariffWindow(
    val label: String = "",
    val startHour: Int = 0,
    val endHour: Int = 24,
    val ratePerKwh: Double = 0.0,
)

@Serializable
data class TvTariffConfig(
    val enabled: Boolean = false,
    val currency: String = "",
    val currencySymbol: String = "",
    val flatRate: Double = 0.34,
    val useTou: Boolean = false,
    val peakRate: Double = 0.52,
    val shoulderRate: Double = 0.32,
    val offPeakRate: Double = 0.20,
    val peakStartHour: Int = 14,
    val peakEndHour: Int = 20,
    val offPeakStartHour: Int = 22,
    val offPeakEndHour: Int = 7,
    val feedInRate: Double = 0.0,
    val exportRatePerKwh: Double = 0.0,
    val importWindows: List<TvTariffWindow> = emptyList(),
) {
    fun resolvedCurrency(): String = currencySymbol.ifBlank { currency }.ifBlank { "$" }

    private fun hourInRange(h: Int, start: Int, end: Int): Boolean =
        if (start < end) h in start until end else h >= start || h < end

    fun currentWindow(hour: Int): TvTariffWindow? {
        if (!enabled && importWindows.isEmpty()) return null
        importWindows.firstOrNull { hourInRange(hour, it.startHour, it.endHour) }?.let { return it }
        if (!enabled) return null
        if (!useTou) return TvTariffWindow("Flat", 0, 24, flatRate)
        return when {
            hourInRange(hour, peakStartHour, peakEndHour) -> TvTariffWindow("Peak", peakStartHour, peakEndHour, peakRate)
            hourInRange(hour, offPeakStartHour, offPeakEndHour) -> TvTariffWindow("Off-Peak", offPeakStartHour, offPeakEndHour, offPeakRate)
            else -> TvTariffWindow("Shoulder", 0, 24, shoulderRate)
        }
    }
}

@Serializable
data class TvEvConfig(
    val id: String = "",
    val name: String = "",
    val prefix: String = "",
    val batteryLevel: String = "",
    val range: String = "",
    val charging: String = "",
    val chargingState: String = "",
    val power: String = "",
    val cable: String = "",
    val climate: String = "",
    val insideTemp: String = "",
    val chargePort: String = "",
    val frunk: String = "",
    val trunk: String = "",
    val wake: String = "",
    val lock: String = "",
    val location: String = "",
    val deviceTracker: String = "",
) {
    fun resolvedCharging(): String = charging.ifBlank { chargingState }
    fun resolvedTracker(): String = location.ifBlank { deviceTracker }
}

@Serializable
data class TvEntityConfig(
    val weatherEntity: String = "",
    val pvPower: String = "",
    val loadPower: String = "",
    val batteryPower: String = "",
    val batterySoc: String = "",
    val batteryCapacity: String = "",
    val gridImportPower: String = "",
    val gridExportPower: String = "",
    val dailyPv: String = "",
    val dailyGridImport: String = "",
    val dailyGridExport: String = "",
    val dailyBatteryCharge: String = "",
    val dailyBatteryDischarge: String = "",
    val forecastRemaining: String = "",
    val primaryLock: String = "",
    val primaryAlarm: String = "",
    val tariff: TvTariffConfig = TvTariffConfig(),
    val evs: List<TvEvConfig> = emptyList(),
    val evVehicles: List<TvEvConfig> = emptyList(),
    val evName: String = "",
    val evPrefix: String = "",
    val evBatteryLevel: String = "",
    val evRange: String = "",
    val evCharging: String = "",
    val evPower: String = "",
    val evCable: String = "",
    val evLocation: String = "",
    val evLock: String = "",
    val evInsideTemp: String = "",
    val evClimate: String = "",
    val excludedEntities: List<String> = emptyList(),
    val userAccessPolicies: List<TvUserAccessPolicy> = emptyList(),
) {
    fun resolvedEvConfigs(): List<TvEvConfig> {
        val merged = (evs + evVehicles).filter {
            it.name.isNotBlank() || it.prefix.isNotBlank() || it.batteryLevel.isNotBlank() ||
                it.range.isNotBlank() || it.power.isNotBlank() || it.climate.isNotBlank()
        }
        if (merged.isNotEmpty()) return merged
        val hasLegacy = evName.isNotBlank() || evPrefix.isNotBlank() || evBatteryLevel.isNotBlank() ||
            evRange.isNotBlank() || evPower.isNotBlank() || evClimate.isNotBlank()
        return if (hasLegacy) {
            listOf(
                TvEvConfig(
                    name = evName,
                    prefix = evPrefix,
                    batteryLevel = evBatteryLevel,
                    range = evRange,
                    charging = evCharging,
                    power = evPower,
                    cable = evCable,
                    climate = evClimate,
                    insideTemp = evInsideTemp,
                    lock = evLock,
                    location = evLocation,
                ),
            )
        } else emptyList()
    }
}

@Serializable
data class TvUserAccessPolicy(
    val userId: String = "",
    val displayName: String = "",
    val enabled: Boolean = true,
    val allowedTabs: List<String> = emptyList(),
    val allowedAreaIds: List<String> = emptyList(),
    val allowedEntitiesByArea: Map<String, List<String>> = emptyMap(),
    val hideExactGps: Boolean = false,
    val expiresAtMs: Long = 0L,
)

@Serializable
data class TvSharedHomeConfig(
    val homeName: String = "",
    val entities: TvEntityConfig = TvEntityConfig(),
    val userAccessPolicies: List<TvUserAccessPolicy> = emptyList(),
) {
    fun resolvedUserAccessPolicies(): List<TvUserAccessPolicy> =
        (entities.userAccessPolicies + userAccessPolicies)
            .distinctBy { it.userId.ifBlank { it.displayName } }
}

enum class TvPersonRole { ADULT, CHILD, UNSPECIFIED }

// MARK: - Access Control & Hold-to-Confirm Safety Policy

object TvAccessControl {
    val ADULT_LABELS = setOf("adult", "adults", "parent", "parents")
    val CHILD_LABELS = setOf("child", "children", "kid", "kids")
    const val UNASSIGNED_AREA_KEY = "_unassigned"
    private const val EXPIRED_LOCKDOWN_AREA = "__expired_guest_pass__"

    private val SHARED_DOMAINS = setOf("person", "zone", "calendar", "weather", "sun")
    private val RESTRICTED_CONTROLLABLE = setOf(
        "light", "switch", "climate", "cover", "fan", "media_player", "lock", "camera",
        "alarm_control_panel", "vacuum", "scene", "script", "button", "number", "select",
        "input_boolean", "automation", "valve", "siren", "humidifier", "water_heater",
    )

    fun resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Boolean,
        policies: List<TvUserAccessPolicy>,
        nowMs: Long = System.currentTimeMillis(),
    ): TvUserAccessPolicy? {
        if (isAdmin) return null
        val uid = userId?.trim().orEmpty()
        val uname = userName?.trim().orEmpty()
        if (uid.isBlank() && uname.isBlank()) return null
        val matched = policies.firstOrNull { it.enabled && uid.isNotBlank() && it.userId.equals(uid, ignoreCase = true) }
            ?: policies.firstOrNull { it.enabled && it.userId.isBlank() && uname.isNotBlank() && it.displayName.equals(uname, ignoreCase = true) }
            ?: return null
        if (matched.expiresAtMs > 0L && nowMs >= matched.expiresAtMs) {
            return matched.copy(
                allowedTabs = emptyList(),
                allowedAreaIds = listOf(EXPIRED_LOCKDOWN_AREA),
                allowedEntitiesByArea = mapOf(EXPIRED_LOCKDOWN_AREA to emptyList()),
            )
        }
        return matched.takeIf { hasAnyRestriction(it) }
    }

    fun isExpiredPolicy(policy: TvUserAccessPolicy?, nowMs: Long = System.currentTimeMillis()): Boolean =
        policy != null && ((policy.expiresAtMs > 0L && nowMs >= policy.expiresAtMs) || EXPIRED_LOCKDOWN_AREA in policy.allowedAreaIds)

    fun hasAnyRestriction(policy: TvUserAccessPolicy): Boolean =
        policy.allowedTabs.isNotEmpty() ||
            policy.allowedAreaIds.isNotEmpty() ||
            policy.allowedEntitiesByArea.values.any { it.isNotEmpty() } ||
            policy.hideExactGps ||
            policy.expiresAtMs > 0L

    fun resolvePersonRole(
        personId: String?,
        labelsOf: Map<String, Set<String>>,
        entities: Map<String, TvEntity>,
    ): TvPersonRole {
        if (personId.isNullOrBlank()) return TvPersonRole.UNSPECIFIED
        val trackerId = entities[personId]?.str("source")?.takeIf { it.isNotBlank() }
        val tokens = buildSet {
            labelsOf[personId]?.forEach { add(it.trim().lowercase()) }
            if (trackerId != null) labelsOf[trackerId]?.forEach { add(it.trim().lowercase()) }
        }
        return when {
            tokens.any { it in CHILD_LABELS } -> TvPersonRole.CHILD
            tokens.any { it in ADULT_LABELS } -> TvPersonRole.ADULT
            else -> TvPersonRole.UNSPECIFIED
        }
    }

    fun personLinkedTrackers(entities: Map<String, TvEntity>): Set<String> = buildSet {
        for (e in entities.values) {
            if (e.domain != "person") continue
            e.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
            e.strings("device_trackers").filter { it.isNotBlank() }.forEach { add(it) }
        }
    }

    fun allowedTabKeys(
        policy: TvUserAccessPolicy?,
        personRole: TvPersonRole = TvPersonRole.UNSPECIFIED,
        isAdmin: Boolean = false,
    ): Set<String> {
        val all = setOf("Home", "Cameras", "Rooms", "Energy", "Climate", "Family", "Settings")
        if (isAdmin) return all
        if (isExpiredPolicy(policy)) return emptySet()
        val childRestricted = personRole == TvPersonRole.CHILD
        if (policy == null) {
            return if (childRestricted) {
                setOf("Home", "Rooms", "Climate", "Family", "Settings")
            } else {
                all
            }
        }
        if (policy.allowedTabs.isEmpty()) {
            return if (childRestricted) {
                setOf("Home", "Rooms", "Climate", "Family", "Settings")
            } else {
                all
            }
        }
        val raw = policy.allowedTabs.map { it.trim().lowercase() }.toSet()
        return buildSet {
            if ("overview" in raw || "home" in raw) add("Home")
            if ("security" in raw || "cameras" in raw) add("Cameras")
            if ("areas" in raw || "rooms" in raw || "lights" in raw || "covers" in raw || "media" in raw) add("Rooms")
            if ("energy" in raw || "vehicles" in raw || "energy & ev" in raw) add("Energy")
            if ("climate" in raw) add("Climate")
            if ("family" in raw) add("Family")
            if (isEmpty()) add("Home")
            add("Settings")
        }
    }

    fun isAreaAllowed(areaId: String, policy: TvUserAccessPolicy?): Boolean {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return true
        return areaId in policy.allowedAreaIds
    }

    fun filterAreas(areas: List<TvArea>, policy: TvUserAccessPolicy?): List<TvArea> {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return areas
        val allowed = policy.allowedAreaIds.toSet()
        return areas.filter { it.id in allowed }
    }

    fun isEntityAllowed(
        e: TvEntity,
        areaOf: Map<String, String>,
        policy: TvUserAccessPolicy?,
        personTrackerIds: Set<String> = emptySet(),
        isRestrictedChild: Boolean = false,
    ): Boolean {
        if (isRestrictedChild && e.domain in setOf("lock", "alarm_control_panel", "siren", "valve", "automation", "script", "homeassistant")) {
            return false
        }
        if (policy == null) {
            if (isRestrictedChild && e.domain == "camera") return false
            return true
        }
        val hasArea = policy.allowedAreaIds.isNotEmpty()
        val hasEnt = policy.allowedEntitiesByArea.values.any { it.isNotEmpty() }
        val hasTabs = policy.allowedTabs.isNotEmpty()
        if (!hasArea && !hasEnt && !hasTabs) return true

        val rawTabs = policy.allowedTabs.map { it.trim().lowercase() }.toSet()
        val securityTabAllowed = !hasTabs || "security" in rawTabs || "cameras" in rawTabs
        val energyTabAllowed = !hasTabs || "energy" in rawTabs || "vehicles" in rawTabs || "cars" in rawTabs || "energy & ev" in rawTabs || "overview" in rawTabs
        val anyControlTab = !hasTabs || rawTabs.any {
            it in setOf("overview", "home", "areas", "rooms", "lights", "climate", "covers", "media", "devices", "appliances", "security", "cameras", "energy", "vehicles", "cars", "energy & ev", "network")
        }

        val areaId = areaOf[e.id]
        if (areaId != null) {
            if (hasArea && areaId !in policy.allowedAreaIds) return false
            val allowInArea = policy.allowedEntitiesByArea[areaId].orEmpty()
            if (allowInArea.isNotEmpty()) {
                return e.id in allowInArea
            }
            if (e.domain in setOf("lock", "alarm_control_panel", "siren", "camera") && !securityTabAllowed) {
                return false
            }
            if (!anyControlTab && e.domain in RESTRICTED_CONTROLLABLE) {
                return false
            }
            return true
        }

        val unassigned = policy.allowedEntitiesByArea[UNASSIGNED_AREA_KEY].orEmpty()
        if (e.id in unassigned) return true
        if (e.domain in SHARED_DOMAINS) return true
        if (e.id.startsWith("sensor.house_console_") && e.id.endsWith("_location")) return true
        if (e.domain == "device_tracker") return e.id in personTrackerIds
        if (e.domain in RESTRICTED_CONTROLLABLE) {
            if (!hasArea && !hasEnt && anyControlTab) {
                if (e.domain in setOf("lock", "alarm_control_panel", "siren", "camera")) {
                    return securityTabAllowed && !isRestrictedChild
                }
                return true
            }
            return false
        }
        if (e.domain == "sensor") {
            val dc = e.str("device_class")?.lowercase().orEmpty()
            val idLower = e.id.lowercase()
            if (!energyTabAllowed && (dc in setOf("power", "energy", "current", "voltage", "monetary") || "solar" in idLower || "battery_power" in idLower || "grid_" in idLower || "tariff" in idLower)) {
                return false
            }
            if (isRestrictedChild && ("pin" in idLower || "password" in idLower || "code" in idLower)) {
                return false
            }
            return true
        }
        return false
    }

    fun filterEntities(
        entities: Map<String, TvEntity>,
        areaOf: Map<String, String>,
        policy: TvUserAccessPolicy?,
        isRestrictedChild: Boolean = false,
    ): Map<String, TvEntity> {
        if (policy == null && !isRestrictedChild) return entities
        val trackers = personLinkedTrackers(entities)
        return entities.filterValues { e -> isEntityAllowed(e, areaOf, policy, trackers, isRestrictedChild) }
    }
}

object TvSensitiveActionPolicy {
    private val SENSITIVE_COVER_TOKENS = listOf("garage", "gate", "door", "entry", "driveway", "roller")
    private val SENSITIVE_EV_TOKENS = listOf("frunk", "trunk", "boot", "unlock")
    private val RESTRICTED_BLOCKED_DOMAINS = setOf(
        "lock", "alarm_control_panel", "siren", "valve", "automation", "script",
        "homeassistant", "camera", "scene", "button", "remote",
    )
    private val RESTRICTED_ALLOWLIST_ONLY_DOMAINS = setOf("switch", "input_boolean")
    private val RESTRICTED_COVER_SERVICES = setOf(
        "open_cover", "set_cover_position", "toggle", "open_cover_tilt", "set_cover_tilt_position",
    )

    fun requiresHoldToConfirm(
        domain: String,
        service: String,
        entityId: String = "",
        entityName: String = "",
        deviceClass: String? = null,
    ): Boolean {
        val d = domain.lowercase()
        val s = service.lowercase()
        val text = "${entityId.lowercase()} ${entityName.lowercase()}"
        val dc = deviceClass?.lowercase().orEmpty()
        return when {
            d == "lock" && s == "unlock" -> true
            d == "alarm_control_panel" && s == "alarm_disarm" -> true
            d == "cover" && s == "open_cover" && (dc == "garage" || dc == "gate" || dc == "door" || SENSITIVE_COVER_TOKENS.any { it in text }) -> true
            (d == "button" || d == "cover" || d == "switch") && SENSITIVE_EV_TOKENS.any { it in text } -> true
            else -> false
        }
    }

    fun isBlockedForRestrictedSession(
        domain: String,
        service: String,
        isRestricted: Boolean,
        explicitlyAllowed: Boolean = false,
    ): Boolean {
        if (!isRestricted) return false
        val d = domain.lowercase()
        val s = service.lowercase()
        if (d in RESTRICTED_BLOCKED_DOMAINS) return true
        if (d in RESTRICTED_ALLOWLIST_ONLY_DOMAINS && !explicitlyAllowed) return true
        if (d == "cover" && s in RESTRICTED_COVER_SERVICES) return true
        return false
    }
}

// MARK: - Resolved Living Room Domain Snapshots

data class TvRoomSummary(
    val area: TvArea,
    val lights: List<TvEntity>,
    val climates: List<TvEntity>,
    val covers: List<TvEntity>,
    val switches: List<TvEntity>,
    val fans: List<TvEntity>,
    val mediaPlayers: List<TvEntity>,
    val tempC: Double?,
) {
    val lightsOn: Int get() = lights.count { it.isOn }
    val activeClimates: Int get() = climates.count { it.available && it.state != "off" }
    val openCovers: Int get() = covers.count { it.state == "open" || it.state == "opening" }
    val totalControllable: Int get() = lights.size + climates.size + covers.size + switches.size + fans.size + mediaPlayers.size
}

data class TvCameraSummary(
    val entity: TvEntity,
    val areaName: String?,
    val proxyPath: String,
)

data class TvEnergyFlows(
    val solarToHome: Double,
    val solarToBattery: Double,
    val solarToGrid: Double,
    val batteryToHome: Double,
    val batteryToGrid: Double,
    val gridToHome: Double,
    val gridToBattery: Double,
    val homeToEv: Double,
)

data class TvEnergySummary(
    val hasData: Boolean,
    val solarKw: Double,
    val batteryKw: Double, // positive = charging, negative = discharging
    val batterySoc: Double?,
    val batteryCapacityKwh: Double?,
    val gridImportKw: Double,
    val gridExportKw: Double,
    val homeLoadKw: Double,
    val evKw: Double,
    val dailySolarKwh: Double?,
    val dailySolarRemainingKwh: Double?,
    val dailyGridImportKwh: Double?,
    val dailyGridExportKwh: Double?,
    val dailyHomeKwh: Double?,
    val selfPoweredPct: Int?,
    val storedKwh: Double?,
    val tariffLabel: String?,
    val tariffRate: Double?,
    val currencySymbol: String = "$",
    val isFreePower: Boolean,
    val flows: TvEnergyFlows,
    val headline: String,
    val subline: String,
)

data class TvEvSummary(
    val id: String,
    val name: String,
    val socPct: Int?,
    val rangeKm: Int?,
    val rangeUnit: String = "km",
    val chargingState: String,
    val isCharging: Boolean,
    val chargerKw: Double?,
    val cablePlugged: Boolean,
    val atHome: Boolean,
    val insideTempC: Double?,
    val climateEntityId: String?,
    val climateOn: Boolean,
    val chargePortEntityId: String?,
    val chargePortOpen: Boolean,
    val frunkEntityId: String?,
    val trunkEntityId: String?,
    val wakeEntityId: String?,
    val lockEntityId: String?,
    val locked: Boolean?,
)

data class TvForecastDay(
    val datetime: String,
    val condition: String,
    val highC: Double?,
    val lowC: Double?,
    val precipPct: Int?,
)

data class TvWeatherSummary(
    val entityId: String,
    val condition: String,
    val conditionLabel: String,
    val tempC: Double?,
    val humidityPct: Int?,
    val windKmh: Double?,
    val windUnit: String = "km/h",
    val uvIndex: Double?,
    val sunElevation: Double,
    val forecasts: List<TvForecastDay>,
)

data class TvMediaSummary(
    val entity: TvEntity,
    val title: String,
    val artist: String,
    val album: String,
    val isPlaying: Boolean,
    val artworkPath: String?,
    val volumePct: Int?,
)

data class TvFamilyMember(
    val entityId: String,
    val name: String,
    val state: String,
    val isHome: Boolean,
    val batteryPct: Int?,
)

data class TvSecuritySummary(
    val locks: List<TvEntity>,
    val alarm: TvEntity?,
    val entryCovers: List<TvEntity>,
) {
    val allLocked: Boolean get() = locks.isEmpty() || locks.all { it.state == "locked" }
    val alarmArmed: Boolean get() = alarm != null && alarm.state != "disarmed" && alarm.available
}

data class TvCalendarEvent(
    val summary: String,
    val startIso: String,
    val endIso: String,
    val location: String? = null,
    val startTimeLabel: String = "",
)

// MARK: - Domain Resolver & Energy Flow Math

object TvDomainResolver {
    fun computeEnergyFlows(
        solarKw: Double,
        loadKw: Double,
        batteryKw: Double,
        importKw: Double,
        exportKw: Double,
        carKw: Double,
    ): TvEnergyFlows {
        val pv = solarKw.coerceAtLeast(0.0)
        val imp = importKw.coerceAtLeast(0.0)
        val exp = exportKw.coerceAtLeast(0.0)
        val batChg = batteryKw.coerceAtLeast(0.0)
        val batDis = (-batteryKw).coerceAtLeast(0.0)
        val load = loadKw.coerceAtLeast(0.0)

        var pvRem = pv
        var loadRem = load
        val s2h = minOf(pvRem, loadRem); pvRem -= s2h; loadRem -= s2h
        val s2b = minOf(pvRem, batChg); pvRem -= s2b
        val batChgRem = (batChg - s2b).coerceAtLeast(0.0)
        val s2g = minOf(pvRem, exp)
        val expRem = (exp - s2g).coerceAtLeast(0.0)

        val b2h = minOf(batDis, loadRem); loadRem -= b2h
        val batDisRem = (batDis - b2h).coerceAtLeast(0.0)
        val b2g = minOf(batDisRem, expRem)

        val g2h = minOf(imp, loadRem)
        val impRem = (imp - g2h).coerceAtLeast(0.0)
        val g2b = minOf(impRem, batChgRem)

        return TvEnergyFlows(
            solarToHome = s2h,
            solarToBattery = s2b,
            solarToGrid = s2g,
            batteryToHome = b2h,
            batteryToGrid = b2g,
            gridToHome = g2h,
            gridToBattery = g2b,
            homeToEv = carKw.coerceAtLeast(0.0),
        )
    }

    fun weatherLabel(raw: String?): String = when (raw?.lowercase()?.trim()) {
        null, "", "unknown", "unavailable", "none" -> "Weather"
        "sunny", "clear-night" -> if (raw.equals("clear-night", true)) "Clear night" else "Sunny"
        "partlycloudy" -> "Partly cloudy"
        "cloudy" -> "Cloudy"
        "rainy" -> "Rainy"
        "pouring" -> "Heavy rain"
        "lightning", "lightning-rainy" -> "Stormy"
        "snowy", "snowy-rainy" -> "Snow"
        "fog" -> "Foggy"
        "windy", "windy-variant" -> "Windy"
        "hail" -> "Hail"
        else -> raw.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    private fun readPowerKw(entity: TvEntity?): Double? {
        val raw = entity?.state?.toDoubleOrNull() ?: return null
        val unit = entity.str("unit_of_measurement")?.lowercase().orEmpty()
        return if (unit == "w") raw / 1000.0 else raw
    }

    fun resolveRooms(
        entities: Map<String, TvEntity>,
        areas: List<TvArea>,
        areaOf: Map<String, String>,
    ): List<TvRoomSummary> {
        val grouped = entities.values.groupBy { areaOf[it.id] }
        return areas.mapNotNull { area ->
            val list = grouped[area.id].orEmpty()
            val lights = list.filter { it.domain == "light" }.sortedBy { it.name.lowercase() }
            val climates = list.filter { it.domain == "climate" }.sortedBy { it.name.lowercase() }
            val covers = list.filter { it.domain == "cover" }.sortedBy { it.name.lowercase() }
            val switches = list.filter { it.domain == "switch" && "charging" !in it.id.lowercase() }.sortedBy { it.name.lowercase() }
            val fans = list.filter { it.domain == "fan" }.sortedBy { it.name.lowercase() }
            val media = list.filter { it.domain == "media_player" }.sortedBy { it.name.lowercase() }
            val tempC = climates.firstNotNullOfOrNull { it.dbl("current_temperature") }
                ?: list.firstOrNull { it.domain == "sensor" && it.str("device_class") == "temperature" }?.state?.toDoubleOrNull()
            val summary = TvRoomSummary(area, lights, climates, covers, switches, fans, media, tempC)
            if (summary.totalControllable > 0) summary else null
        }.sortedWith(compareByDescending<TvRoomSummary> { it.lightsOn }.thenBy { it.area.name.lowercase() })
    }

    fun resolveCameras(
        entities: Map<String, TvEntity>,
        areas: List<TvArea>,
        areaOf: Map<String, String>,
    ): List<TvCameraSummary> {
        val areaNames = areas.associate { it.id to it.name }
        return entities.values
            .filter { it.domain == "camera" && it.available }
            .sortedBy { it.name.lowercase() }
            .map { cam ->
                val proxy = cam.str("entity_picture")?.takeIf { it.isNotBlank() } ?: "/api/camera_proxy/${cam.id}"
                TvCameraSummary(cam, areaNames[areaOf[cam.id]], proxy)
            }
    }

    data class TvDoorbellPipEvent(
        val camera: TvCameraSummary,
        val triggerEntityId: String,
        val triggerLabel: String,
        val triggeredAtMs: Long,
        val primaryLock: TvEntity?,
    )

    private val DOORBELL_KEYWORDS = listOf("doorbell", "front_door", "front_porch", "porch", "entry", "driveway", "front_yard", "gate")

    /** Detects fresh doorbell / front-porch person or motion events for Google TV live PiP overlay. */
    fun resolveDoorbellPipTrigger(
        live: TvLiveState,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = 22_000L,
    ): TvDoorbellPipEvent? {
        val cameras = resolveCameras(live.visibleEntities, live.visibleAreas, live.areaOf)
        if (cameras.isEmpty()) return null
        val frontCam = cameras.firstOrNull { c ->
            val low = "${c.entity.id.lowercase()} ${c.entity.name.lowercase()}"
            listOf("doorbell", "front", "porch", "entry", "driveway").any { it in low }
        } ?: cameras.first()

        val activeTrigger = live.visibleEntities.values
            .filter { e ->
                if (!e.available) return@filter false
                val low = "${e.id.lowercase()} ${e.name.lowercase()}"
                if (DOORBELL_KEYWORDS.none { it in low }) return@filter false
                val matchesDomain = when (e.domain) {
                    "binary_sensor" -> {
                        val dc = e.str("device_class")?.lowercase().orEmpty()
                        e.isOn && (dc in setOf("motion", "occupancy", "sound", "door") ||
                            "doorbell" in low || "ding" in low || "person" in low || "ring" in low || "visitor" in low)
                    }
                    "event" -> "doorbell" in low || "chime" in low || "press" in low
                    else -> false
                }
                if (!matchesDomain) return@filter false
                val lcMs = (e.lastChangedSec * 1000.0).toLong()
                lcMs > 0L && (nowMs - lcMs) in 0L..maxAgeMs
            }
            .maxByOrNull { it.lastChangedSec }
            ?: return null

        val primaryLock = live.sharedConfig.entities.primaryLock.takeIf { it.isNotBlank() }?.let { live.visibleEntities[it] }
            ?: live.visibleEntities.values.firstOrNull { it.domain == "lock" && it.available }

        return TvDoorbellPipEvent(
            camera = frontCam,
            triggerEntityId = activeTrigger.id,
            triggerLabel = activeTrigger.name,
            triggeredAtMs = (activeTrigger.lastChangedSec * 1000.0).toLong(),
            primaryLock = primaryLock,
        )
    }

    fun resolveEvs(entities: Map<String, TvEntity>, cfg: TvEntityConfig): List<TvEvSummary> {
        fun prefixId(ev: TvEvConfig, domain: String, suffix: String): TvEntity? =
            ev.prefix.takeIf { it.isNotBlank() }?.let { p -> entities["$domain.${p}_$suffix"] }

        val configured = cfg.resolvedEvConfigs().mapNotNull { ev ->
            val batEnt = entities[ev.batteryLevel] ?: prefixId(ev, "sensor", "battery_level") ?: prefixId(ev, "sensor", "battery")
            val rngEnt = entities[ev.range] ?: prefixId(ev, "sensor", "range")
            val chgEnt = entities[ev.resolvedCharging()] ?: prefixId(ev, "sensor", "charging") ?: prefixId(ev, "binary_sensor", "charging")
            val pwrEnt = entities[ev.power] ?: prefixId(ev, "sensor", "charger_power")
            val cabEnt = entities[ev.cable] ?: prefixId(ev, "binary_sensor", "plugged_in")
            val trkEnt = entities[ev.resolvedTracker()] ?: prefixId(ev, "device_tracker", "location")
            val climateEnt = entities[ev.climate] ?: prefixId(ev, "climate", "climate")
            val insideEnt = entities[ev.insideTemp] ?: prefixId(ev, "sensor", "inside_temperature")
            val portEnt = entities[ev.chargePort] ?: prefixId(ev, "cover", "charge_port_door") ?: prefixId(ev, "lock", "charge_port_latch")
            val frunkEnt = entities[ev.frunk] ?: prefixId(ev, "cover", "frunk")
            val trunkEnt = entities[ev.trunk] ?: prefixId(ev, "cover", "trunk")
            val wakeEnt = entities[ev.wake] ?: prefixId(ev, "button", "wake_up") ?: prefixId(ev, "button", "wake")
            val lockEnt = entities[ev.lock] ?: prefixId(ev, "lock", "lock") ?: prefixId(ev, "lock", "doors")

            val soc = batEnt?.state?.toDoubleOrNull()?.roundToInt()
            val range = rngEnt?.state?.toDoubleOrNull()?.roundToInt()
            val chgState = chgEnt?.state.orEmpty()
            val kw = readPowerKw(pwrEnt)
            val cable = cabEnt?.state?.lowercase() in setOf("on", "true", "connected", "plugged")
            val trackerState = trkEnt?.state
            val atHome = trackerState == null || trackerState.equals("home", true)
            val isCharging = chgState.equals("charging", true) || chgState.equals("on", true) || (kw ?: 0.0) > 0.25
            if (soc == null && range == null && kw == null && climateEnt == null && lockEnt == null) return@mapNotNull null
            TvEvSummary(
                id = ev.id.ifBlank { ev.prefix.ifBlank { ev.name.lowercase().replace(' ', '_') } },
                name = ev.name.ifBlank { "Electric Vehicle" },
                socPct = soc,
                rangeKm = range,
                rangeUnit = rngEnt?.str("unit_of_measurement")?.takeIf { it.isNotBlank() } ?: "km",
                chargingState = chgState.replace('_', ' ').replaceFirstChar { it.uppercase() }.ifBlank { if (isCharging) "Charging" else "Parked" },
                isCharging = isCharging,
                chargerKw = kw,
                cablePlugged = cable || isCharging,
                atHome = atHome,
                insideTempC = insideEnt?.state?.toDoubleOrNull() ?: climateEnt?.dbl("current_temperature"),
                climateEntityId = climateEnt?.id,
                climateOn = climateEnt != null && climateEnt.available && climateEnt.state != "off",
                chargePortEntityId = portEnt?.id,
                chargePortOpen = portEnt?.state in setOf("open", "unlocked"),
                frunkEntityId = frunkEnt?.id,
                trunkEntityId = trunkEnt?.id,
                wakeEntityId = wakeEnt?.id,
                lockEntityId = lockEnt?.id,
                locked = lockEnt?.let { it.state == "locked" },
            )
        }
        if (configured.isNotEmpty()) return configured

        // Fallback auto-discovery for standard Tesla / EV entities
        val socEnt = entities.values.firstOrNull {
            it.domain == "sensor" && it.str("device_class") == "battery" &&
                ("ev_" in it.id.lowercase() || "tesla" in it.id.lowercase() || "model_" in it.id.lowercase())
        } ?: return emptyList()
        val soc = socEnt.state.toDoubleOrNull()?.roundToInt()
        val kwEnt = entities.values.firstOrNull { it.domain == "sensor" && "charger_power" in it.id.lowercase() }
        val kw = readPowerKw(kwEnt)
        return listOf(
            TvEvSummary(
                id = "ev_auto",
                name = socEnt.name.replace(" Battery", "").trim(),
                socPct = soc,
                rangeKm = entities.values.firstOrNull { it.domain == "sensor" && "range" in it.id.lowercase() && ("ev" in it.id.lowercase() || "model" in it.id.lowercase()) }?.state?.toDoubleOrNull()?.roundToInt(),
                chargingState = if ((kw ?: 0.0) > 0.25) "Charging" else "Parked",
                isCharging = (kw ?: 0.0) > 0.25,
                chargerKw = kw,
                cablePlugged = (kw ?: 0.0) > 0.25,
                atHome = true,
                insideTempC = null,
                climateEntityId = null,
                climateOn = false,
                chargePortEntityId = null,
                chargePortOpen = false,
                frunkEntityId = null,
                trunkEntityId = null,
                wakeEntityId = null,
                lockEntityId = null,
                locked = null,
            ),
        )
    }

    fun resolveEnergy(
        entities: Map<String, TvEntity>,
        cfg: TvEntityConfig,
        evs: List<TvEvSummary>,
        nowHour: Int,
    ): TvEnergySummary {
        val pvEnt = entities[cfg.pvPower] ?: entities.values.firstOrNull { it.domain == "sensor" && "solar_power" in it.id.lowercase() }
        val batPowEnt = entities[cfg.batteryPower] ?: entities.values.firstOrNull { it.domain == "sensor" && "battery_power" in it.id.lowercase() }
        val batSocEnt = entities[cfg.batterySoc] ?: entities.values.firstOrNull { it.domain == "sensor" && "battery_soc" in it.id.lowercase() }
        val impEnt = entities[cfg.gridImportPower] ?: entities.values.firstOrNull { it.domain == "sensor" && "grid_import_power" in it.id.lowercase() }
        val expEnt = entities[cfg.gridExportPower] ?: entities.values.firstOrNull { it.domain == "sensor" && "grid_export_power" in it.id.lowercase() }

        val hasData = pvEnt != null || batSocEnt != null || impEnt != null || expEnt != null
        val solar = (readPowerKw(pvEnt) ?: 0.0).coerceAtLeast(0.0)
        val batKw = readPowerKw(batPowEnt) ?: 0.0
        val soc = batSocEnt?.state?.toDoubleOrNull()
        val cap = entities[cfg.batteryCapacity]?.state?.toDoubleOrNull()
        val imp = (readPowerKw(impEnt) ?: 0.0).coerceAtLeast(0.0)
        val exp = (readPowerKw(expEnt) ?: 0.0).coerceAtLeast(0.0)
        val load = (solar + imp - exp - batKw).coerceAtLeast(0.0)
        val primaryEv = evs.firstOrNull { it.atHome && it.isCharging }
        val evKw = (primaryEv?.chargerKw ?: 0.0).coerceAtLeast(0.0)

        val dPv = entities[cfg.dailyPv]?.state?.toDoubleOrNull()
        val dRem = entities[cfg.forecastRemaining]?.state?.toDoubleOrNull()
        val dImp = entities[cfg.dailyGridImport]?.state?.toDoubleOrNull()
        val dExp = entities[cfg.dailyGridExport]?.state?.toDoubleOrNull()
        val dChg = entities[cfg.dailyBatteryCharge]?.state?.toDoubleOrNull() ?: 0.0
        val dDis = entities[cfg.dailyBatteryDischarge]?.state?.toDoubleOrNull() ?: 0.0
        val dHome = if (dPv != null && dImp != null && dExp != null) {
            (dPv + dImp - dExp - dChg + dDis).coerceAtLeast(0.0)
        } else null
        val selfPct = if (dHome != null && dHome > 0.1 && dImp != null) {
            (((dHome - dImp) / dHome) * 100.0).roundToInt().coerceIn(0, 100)
        } else null
        val storedKwh = if (soc != null && cap != null) (soc / 100.0) * cap else null

        val tariffWin = cfg.tariff.currentWindow(nowHour)
        val isFree = tariffWin != null && tariffWin.ratePerKwh <= 0.0001
        val flows = computeEnergyFlows(solar, load, batKw, imp, exp, evKw)

        val headline = when {
            !hasData -> "Energy telemetry not configured"
            isFree -> "Free power window active"
            solar >= load * 0.9 && solar > 0.35 -> "Solar is running the house"
            batKw < -0.15 && imp < 0.15 -> "The battery is powering the house"
            imp > 0.25 -> "Drawing power from the grid"
            else -> "Home energy balanced"
        }
        val parts = buildList {
            if (load > 0.05) add("House using %.2f kW".format(load))
            if (batKw > 0.1) add("%.2f kW into battery".format(batKw))
            else if (batKw < -0.1) add("%.2f kW from battery".format(-batKw))
            if (exp > 0.1) add("%.2f kW exporting to grid".format(exp))
            if (evKw > 0.2) add("EV charging at %.1f kW".format(evKw))
        }

        return TvEnergySummary(
            hasData = hasData,
            solarKw = solar,
            batteryKw = batKw,
            batterySoc = soc,
            batteryCapacityKwh = cap,
            gridImportKw = imp,
            gridExportKw = exp,
            homeLoadKw = load,
            evKw = evKw,
            dailySolarKwh = dPv,
            dailySolarRemainingKwh = dRem,
            dailyGridImportKwh = dImp,
            dailyGridExportKwh = dExp,
            dailyHomeKwh = dHome,
            selfPoweredPct = selfPct,
            storedKwh = storedKwh,
            tariffLabel = tariffWin?.label,
            tariffRate = tariffWin?.ratePerKwh,
            currencySymbol = cfg.tariff.resolvedCurrency(),
            isFreePower = isFree,
            flows = flows,
            headline = headline,
            subline = parts.joinToString(" · "),
        )
    }

    fun resolveWeather(
        entities: Map<String, TvEntity>,
        cfg: TvEntityConfig,
        forecasts: List<TvForecastDay>,
    ): TvWeatherSummary? {
        val ent = entities[cfg.weatherEntity]
            ?: entities.values.firstOrNull { it.domain == "weather" && it.available }
            ?: return null
        val sunElev = entities["sun.sun"]?.dbl("elevation") ?: 25.0
        return TvWeatherSummary(
            entityId = ent.id,
            condition = ent.state,
            conditionLabel = weatherLabel(ent.state),
            tempC = ent.dbl("temperature"),
            humidityPct = ent.dbl("humidity")?.roundToInt(),
            windKmh = ent.dbl("wind_speed"),
            windUnit = ent.str("wind_speed_unit")?.takeIf { it.isNotBlank() } ?: "km/h",
            uvIndex = ent.dbl("uv_index"),
            sunElevation = sunElev,
            forecasts = forecasts,
        )
    }

    fun resolveNowPlaying(entities: Map<String, TvEntity>): TvMediaSummary? {
        val players = entities.values.filter { it.domain == "media_player" && it.available }
        val chosen = players.filter { it.state == "playing" }.maxByOrNull { it.lastChangedSec }
            ?: players.filter { it.state == "paused" && !it.str("media_title").isNullOrBlank() }.maxByOrNull { it.lastChangedSec }
            ?: return null
        val title = chosen.str("media_title")?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return TvMediaSummary(
            entity = chosen,
            title = title,
            artist = chosen.str("media_artist").orEmpty().trim(),
            album = chosen.str("media_album_name").orEmpty().trim(),
            isPlaying = chosen.state == "playing",
            artworkPath = chosen.str("entity_picture")?.takeIf { it.isNotBlank() },
            volumePct = chosen.dbl("volume_level")?.let { (it * 100.0).roundToInt().coerceIn(0, 100) },
        )
    }

    fun resolveFamily(entities: Map<String, TvEntity>): List<TvFamilyMember> {
        return entities.values
            .filter { it.domain == "person" }
            .sortedBy { it.name.lowercase() }
            .map { p ->
                val src = p.str("source")
                val tracker = src?.let { entities[it] }
                val bat = tracker?.dbl("battery_level")?.roundToInt()
                    ?: entities.values.firstOrNull {
                        it.domain == "sensor" && it.str("device_class") == "battery" &&
                            p.slug.lowercase() in it.id.lowercase() && "phone" in it.id.lowercase()
                    }?.state?.toDoubleOrNull()?.roundToInt()
                val rawState = p.state
                val isHome = rawState.equals("home", true)
                val label = when {
                    isHome -> "Home"
                    rawState.equals("not_home", true) -> "Away"
                    else -> rawState
                }
                TvFamilyMember(p.id, p.name, label, isHome, bat)
            }
    }

    fun resolveSecurity(entities: Map<String, TvEntity>, cfg: TvEntityConfig): TvSecuritySummary {
        val locks = entities.values.filter { it.domain == "lock" }.sortedBy { if (it.id == cfg.primaryLock) "" else it.name.lowercase() }
        val alarm = entities[cfg.primaryAlarm] ?: entities.values.firstOrNull { it.domain == "alarm_control_panel" }
        val entryCovers = entities.values.filter {
            it.domain == "cover" && (
                it.str("device_class") in setOf("garage", "gate", "door") ||
                    "garage" in it.id.lowercase() || "gate" in it.id.lowercase()
                )
        }.sortedBy { it.name.lowercase() }
        return TvSecuritySummary(locks, alarm, entryCovers)
    }

    fun resolveScenes(entities: Map<String, TvEntity>): List<TvEntity> =
        entities.values.filter { it.domain == "scene" }.sortedBy { it.name.lowercase() }

    /** Resolves an active Home Assistant auto-off timer countdown label (`Off in 42m`) for a climate entity. */
    fun resolveClimateAutoOffText(
        climateId: String,
        entities: Map<String, TvEntity>,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val slugs = buildList {
            fun addVariants(raw: String) {
                val base = raw.lowercase()
                    .replace("'s", "")
                    .replace("’s", "")
                    .replace("'", "")
                    .replace(Regex("[^a-z0-9]+"), "_")
                    .trim('_')
                if (base.isBlank()) return
                add(base)
                val noSuf = base.removeSuffix("_air_conditioner").removeSuffix("_aircon").removeSuffix("_climate").removeSuffix("_ac").trim('_')
                if (noSuf.isNotBlank()) add(noSuf)
                val noRoom = noSuf.removeSuffix("_bedroom").removeSuffix("_room").trim('_')
                if (noRoom.length >= 3) add(noRoom)
            }
            addVariants(climateId.removePrefix("climate."))
            entities[climateId]?.name?.let { addVariants(it) }
        }.distinct()
        val te = slugs.firstNotNullOfOrNull { s ->
            listOf("timer.${s}_ac_auto_off", "timer.${s}_auto_off", "timer.${s}_ac_timer", "timer.${s}_climate_auto_off", "timer.${s}_timer")
                .firstNotNullOfOrNull { entities[it] }
        } ?: return null
        if (!te.available || te.state != "active") return null
        val finishes = te.str("finishes_at")?.let { raw ->
            runCatching { java.time.ZonedDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
                ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
        } ?: return null
        val leftSec = ((finishes - nowMs) / 1000L).coerceAtLeast(0L)
        if (leftSec <= 0L) return null
        val totalMin = (leftSec + 59L) / 60L
        val fmt = when {
            leftSec < 60L -> "<1m"
            totalMin < 60L -> "${totalMin}m"
            totalMin % 60L == 0L -> "${totalMin / 60L}h"
            else -> "${totalMin / 60L}h ${totalMin % 60L}m"
        }
        return "Off in $fmt"
    }
}

// MARK: - Lightweight Astronomical Ephemeris for TV Night Sky Screensaver

object TvNightSkyEngine {
    data class Star(val name: String, val constellation: String, val raHours: Double, val decDeg: Double, val mag: Double)
    data class HorizontalCoord(val altDeg: Double, val azDeg: Double)

    // Curated brightest stars spanning both Northern & Southern hemispheres
    val BRIGHT_STARS = listOf(
        Star("Sirius", "Canis Major", 6.752, -16.716, -1.46),
        Star("Canopus", "Carina", 6.399, -52.696, -0.74),
        Star("Rigil Kentaurus", "Centaurus", 14.660, -60.834, -0.27),
        Star("Arcturus", "Boötes", 14.261, 19.182, -0.05),
        Star("Vega", "Lyra", 18.615, 38.784, 0.03),
        Star("Capella", "Auriga", 5.278, 45.998, 0.08),
        Star("Rigel", "Orion", 5.242, -8.202, 0.13),
        Star("Procyon", "Canis Minor", 7.655, 5.225, 0.34),
        Star("Achernar", "Eridanus", 1.629, -57.237, 0.46),
        Star("Betelgeuse", "Orion", 5.919, 7.407, 0.50),
        Star("Hadar", "Centaurus", 14.064, -60.373, 0.61),
        Star("Altair", "Aquila", 19.846, 8.868, 0.77),
        Star("Acrux", "Crux", 12.443, -63.099, 0.76),
        Star("Aldebaran", "Taurus", 4.599, 16.509, 0.86),
        Star("Antares", "Scorpius", 16.490, -26.432, 0.96),
        Star("Spica", "Virgo", 13.420, -11.161, 0.97),
        Star("Pollux", "Gemini", 7.755, 28.026, 1.14),
        Star("Fomalhaut", "Piscis Austrinus", 22.961, -29.622, 1.16),
        Star("Deneb", "Cygnus", 20.690, 45.280, 1.25),
        Star("Mimosa", "Crux", 12.795, -59.689, 1.25),
        Star("Regulus", "Leo", 10.140, 11.967, 1.35),
        Star("Adhara", "Canis Major", 6.977, -28.972, 1.50),
        Star("Castor", "Gemini", 7.577, 31.888, 1.58),
        Star("Gacrux", "Crux", 12.519, -57.113, 1.64),
        Star("Shaula", "Scorpius", 17.560, -37.104, 1.62),
        Star("Bellatrix", "Orion", 5.419, 6.350, 1.64),
        Star("Alnilam", "Orion", 5.603, -1.202, 1.69),
        Star("Alnair", "Grus", 22.137, -46.961, 1.74),
        Star("Polaris", "Ursa Minor", 2.530, 89.264, 1.98),
        Star("Dubhe", "Ursa Major", 11.062, 61.751, 1.79),
    )

    fun julianDate(epochSec: Double): Double = epochSec / 86400.0 + 2440587.5

    fun localSiderealDegrees(jd: Double, lonDeg: Double): Double {
        val d = jd - 2451545.0
        val gmst = (280.46061837 + 360.98564736629 * d) % 360.0
        return ((gmst + lonDeg) % 360.0 + 360.0) % 360.0
    }

    fun equatorialToHorizontal(raHours: Double, decDeg: Double, lstDeg: Double, latDeg: Double): HorizontalCoord {
        val haRad = Math.toRadians(((lstDeg - raHours * 15.0) % 360.0 + 360.0) % 360.0)
        val decRad = Math.toRadians(decDeg)
        val latRad = Math.toRadians(latDeg)
        val sinAlt = sin(decRad) * sin(latRad) + cos(decRad) * cos(latRad) * cos(haRad)
        val altRad = asin(sinAlt.coerceIn(-1.0, 1.0))
        val y = -sin(haRad) * cos(decRad)
        val x = sin(decRad) * cos(latRad) - cos(decRad) * sin(latRad) * cos(haRad)
        val azDeg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        return HorizontalCoord(Math.toDegrees(altRad), azDeg)
    }

    fun moonPhaseName(now: ZonedDateTime): String {
        val jd = julianDate(now.toInstant().epochSecond.toDouble())
        val synodic = 29.53058867
        val cycle = (((jd - 2451550.1) / synodic) % 1.0 + 1.0) % 1.0
        return when ((floor(cycle * 8.0 + 0.5).toInt()) % 8) {
            0 -> "New Moon"
            1 -> "Waxing Crescent"
            2 -> "First Quarter"
            3 -> "Waxing Gibbous"
            4 -> "Full Moon"
            5 -> "Waning Gibbous"
            6 -> "Last Quarter"
            else -> "Waning Crescent"
        }
    }
}
