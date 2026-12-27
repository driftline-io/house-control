package com.houseconsole.wear.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

/** Live Home Assistant entity model for Wear OS. */
data class WearEntity(
    val id: String,
    val state: String,
    val attrs: JsonObject = JsonObject(emptyMap()),
    val lastChangedSec: Double = 0.0,
) {
    val domain: String get() = id.substringBefore('.')
    val slug: String get() = id.substringAfter('.')
    val name: String get() = str("friendly_name")?.takeIf { it.isNotBlank() } ?: slug.replace('_', ' ').replaceFirstChar { it.uppercase() }
    val available: Boolean get() = state != "unavailable" && state != "unknown"
    val isOn: Boolean get() = state == "on"

    fun str(key: String): String? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it != "null" }
    fun dbl(key: String): Double? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    fun intVal(key: String): Int? = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.intOrNull
    fun strings(key: String): List<String> = (attrs[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }.orEmpty()
}

data class WearArea(
    val id: String,
    val name: String,
    val icon: String? = null,
)

data class WearHaUser(
    val id: String,
    val name: String,
    val isAdmin: Boolean,
    val isOwner: Boolean,
)

enum class WearPersonRole { ADULT, CHILD, UNSPECIFIED }

/**
 * Pure per-user access control engine with 100% parity with `:app`'s `UserAccessControl`:
 * enforces HA `adult`/`child` labels and admin-configured `UserAccessPolicy` rules on the wrist.
 */
object WearAccessControl {
    val ADULT_LABELS = setOf("adult", "adults", "parent", "parents")
    val CHILD_LABELS = setOf("child", "children", "kid", "kids")
    const val UNASSIGNED_AREA_KEY = "_unassigned"
    private const val EXPIRED_LOCKDOWN_AREA = "__expired_guest_pass__"

    private val SHARED_DOMAINS = setOf("person", "zone", "calendar", "weather", "sun")
    private val RESTRICTED_CONTROLLABLE = setOf(
        "light", "switch", "climate", "cover", "fan", "media_player", "lock", "camera",
        "alarm_control_panel", "vacuum", "scene", "script", "button", "number", "select",
        "input_boolean", "automation", "valve", "siren", "humidifier", "water_heater",
        "remote", "lawn_mower", "group", "notify", "timer",
    )

    fun resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Boolean,
        policies: List<WearUserAccessPolicy>,
        nowMs: Long = System.currentTimeMillis(),
    ): WearUserAccessPolicy? {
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

    fun isExpiredPolicy(policy: WearUserAccessPolicy?, nowMs: Long = System.currentTimeMillis()): Boolean =
        policy != null && ((policy.expiresAtMs > 0L && nowMs >= policy.expiresAtMs) || EXPIRED_LOCKDOWN_AREA in policy.allowedAreaIds)

    fun hasAnyRestriction(policy: WearUserAccessPolicy): Boolean =
        policy.allowedTabs.isNotEmpty() ||
            policy.allowedAreaIds.isNotEmpty() ||
            policy.allowedEntitiesByArea.values.any { it.isNotEmpty() } ||
            policy.hideExactGps ||
            policy.expiresAtMs > 0L

    fun resolvePersonRole(
        personId: String?,
        labelsOf: Map<String, Set<String>>,
        entities: Map<String, WearEntity>,
    ): WearPersonRole {
        if (personId.isNullOrBlank()) return WearPersonRole.UNSPECIFIED
        val trackerId = entities[personId]?.str("source")?.takeIf { it.isNotBlank() }
        val tokens = buildSet {
            labelsOf[personId]?.forEach { add(it.trim().lowercase()) }
            if (trackerId != null) labelsOf[trackerId]?.forEach { add(it.trim().lowercase()) }
        }
        return when {
            tokens.any { it in CHILD_LABELS } -> WearPersonRole.CHILD
            tokens.any { it in ADULT_LABELS } -> WearPersonRole.ADULT
            else -> WearPersonRole.UNSPECIFIED
        }
    }

    fun isTabAllowed(tabName: String, policy: WearUserAccessPolicy?): Boolean {
        if (policy == null || policy.allowedTabs.isEmpty()) return true
        return policy.allowedTabs.any { it.trim().equals(tabName.trim(), ignoreCase = true) }
    }

    fun filterAreas(areas: List<WearArea>, policy: WearUserAccessPolicy?): List<WearArea> {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return areas
        val allowed = policy.allowedAreaIds.toSet()
        return areas.filter { it.id in allowed }
    }

    fun filterEntities(
        entities: Map<String, WearEntity>,
        areaOf: Map<String, String>,
        policy: WearUserAccessPolicy?,
        isRestrictedChild: Boolean = false,
    ): Map<String, WearEntity> {
        if (policy == null && !isRestrictedChild) return entities
        val hasArea = policy?.allowedAreaIds?.isNotEmpty() == true
        val hasEnt = policy?.allowedEntitiesByArea?.values?.any { it.isNotEmpty() } == true
        val hasTabs = policy?.allowedTabs?.isNotEmpty() == true
        val trackers = buildSet {
            for (e in entities.values) {
                if (e.domain != "person") continue
                e.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
                e.strings("device_trackers").forEach { if (it.isNotBlank()) add(it) }
            }
        }
        val rawTabs = policy?.allowedTabs?.map { it.trim().lowercase() }?.toSet().orEmpty()
        val securityTabAllowed = !hasTabs || "security" in rawTabs || "cameras" in rawTabs
        val energyTabAllowed = !hasTabs || "energy" in rawTabs || "vehicles" in rawTabs || "cars" in rawTabs || "overview" in rawTabs
        val anyControlTab = !hasTabs || rawTabs.any {
            it in setOf("overview", "areas", "lights", "climate", "covers", "media", "devices", "appliances", "security", "energy", "vehicles", "cars", "network")
        }
        return entities.filterValues { e ->
            if (isRestrictedChild && e.domain in setOf("lock", "alarm_control_panel", "siren", "valve", "automation", "script", "homeassistant")) {
                return@filterValues false
            }
            if (policy == null) {
                if (isRestrictedChild && e.domain == "camera") return@filterValues false
                return@filterValues true
            }
            if (!hasArea && !hasEnt && !hasTabs) return@filterValues true

            val areaId = areaOf[e.id]
            if (areaId != null) {
                if (hasArea && areaId !in policy.allowedAreaIds) return@filterValues false
                val allowInArea = policy.allowedEntitiesByArea[areaId].orEmpty()
                if (allowInArea.isNotEmpty()) return@filterValues e.id in allowInArea
                if (e.domain in setOf("lock", "alarm_control_panel", "siren", "camera") && !securityTabAllowed) {
                    return@filterValues false
                }
                if (!anyControlTab && e.domain in RESTRICTED_CONTROLLABLE) return@filterValues false
                return@filterValues true
            }
            val unassigned = policy.allowedEntitiesByArea[UNASSIGNED_AREA_KEY].orEmpty()
            if (e.id in unassigned) return@filterValues true
            if (e.domain in SHARED_DOMAINS) return@filterValues true
            if (e.id.startsWith("sensor.house_console_") && e.id.endsWith("_location")) return@filterValues true
            if (e.domain == "device_tracker") return@filterValues e.id in trackers
            if (e.domain in RESTRICTED_CONTROLLABLE) {
                if (!hasArea && !hasEnt && anyControlTab) {
                    if (e.domain in setOf("lock", "alarm_control_panel", "siren", "camera")) {
                        return@filterValues securityTabAllowed && !isRestrictedChild
                    }
                    return@filterValues true
                }
                return@filterValues false
            }
            if (e.domain == "sensor") {
                val idLower = e.id.lowercase()
                val dc = e.str("device_class")?.lowercase().orEmpty()
                if (!energyTabAllowed && (dc in setOf("power", "energy", "current", "voltage", "monetary") || "solar" in idLower || "battery_power" in idLower || "grid_" in idLower || "tariff" in idLower)) {
                    return@filterValues false
                }
                if (isRestrictedChild && ("pin" in idLower || "password" in idLower || "code" in idLower)) {
                    return@filterValues false
                }
                return@filterValues true
            }
            false
        }
    }
}

/**
 * Classifies wrist actions that require Hold-to-Confirm to prevent accidental sleeve/pocket taps:
 * unlocking doors, disarming alarms, opening garage/gate/entry covers, and EV unlock/frunk/trunk.
 */
object SensitiveActionPolicy {
    private val SENSITIVE_COVER_TOKENS = listOf("garage", "gate", "door", "entry", "driveway", "roller")
    private val SENSITIVE_EV_TOKENS = listOf("frunk", "trunk", "boot", "unlock")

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

    private val RESTRICTED_BLOCKED_DOMAINS = setOf(
        "lock", "alarm_control_panel", "siren", "valve", "automation", "script",
        "homeassistant", "camera", "scene", "button", "remote",
    )
    private val RESTRICTED_ALLOWLIST_ONLY_DOMAINS = setOf("switch", "input_boolean")
    private val RESTRICTED_COVER_SERVICES = setOf(
        "open_cover", "set_cover_position", "toggle", "open_cover_tilt", "set_cover_tilt_position",
    )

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

// MARK: - Resolved Watch Domain Snapshots

data class WearRoomSummary(
    val area: WearArea,
    val lights: List<WearEntity>,
    val covers: List<WearEntity>,
    val climates: List<WearEntity>,
    val switches: List<WearEntity>,
) {
    val lightsOn: Int get() = lights.count { it.isOn }
    val activeClimates: Int get() = climates.count { it.available && it.state != "off" }
    val openCovers: Int get() = covers.count { it.state == "open" || it.state == "opening" }
    val totalControllable: Int get() = lights.size + covers.size + climates.size + switches.size
}

data class WearEvSummary(
    val id: String,
    val name: String,
    val batteryPct: Double?,
    val rangeKm: Double?,
    val rangeUnit: String = "km",
    val stateLabel: String, // "Driving", "Charging", "Parked"
    val speedKmh: Double?,
    val chargeKw: Double?,
    val locked: Boolean?,
    val climateOn: Boolean?,
    val insideTempC: Double?,
    val lockEntityId: String?,
    val climateEntityId: String?,
    val chargePortEntityId: String?,
    val frunkEntityId: String?,
    val trunkEntityId: String?,
    val wakeEntityId: String?,
)

data class WearEnergySummary(
    val solarKw: Double?,
    val loadKw: Double?,
    val batterySoc: Double?,
    val batteryKw: Double?, // + charging, - discharging
    val gridImportKw: Double?,
    val gridExportKw: Double?,
    val freePower: Boolean,
) {
    val hasAnyData: Boolean
        get() = solarKw != null || loadKw != null || batterySoc != null || batteryKw != null || gridImportKw != null || gridExportKw != null

    val netGridKw: Double?
        get() = when {
            gridImportKw != null -> gridImportKw - (gridExportKw ?: 0.0)
            gridExportKw != null -> -gridExportKw
            else -> null
        }

    val batteryStateLabel: String
        get() {
            val kw = batteryKw ?: return "Idle"
            return when {
                kw > 0.1 -> "Charging"
                kw < -0.1 -> "Discharging"
                else -> "Steady"
            }
        }
}

data class WearSecuritySummary(
    val locks: List<WearEntity>,
    val alarm: WearEntity?,
    val openDoorsWindows: List<WearEntity>,
    val recentAlerts: List<WearEntity>,
) {
    val unlockedCount: Int get() = locks.count { it.available && it.state != "locked" }
    val allLocked: Boolean get() = locks.isNotEmpty() && unlockedCount == 0
}

data class WearFamilyMember(
    val id: String,
    val name: String,
    val locationLabel: String,
    val isHome: Boolean,
    val isPaused: Boolean,
    val batteryPct: Int?,
)

data class WearSceneItem(
    val entityId: String,
    val name: String,
    val domain: String,
)

data class WearTimerItem(
    val id: String,
    val label: String,
    val remainingText: String,
)

object WearDomainResolver {
    fun isEvEntity(cfg: WearSharedEntityConfig, entityId: String): Boolean {
        val slug = entityId.substringAfter('.').lowercase()
        for (ev in cfg.resolvedEvs()) {
            if (entityId == ev.climate || entityId == ev.lock || entityId == ev.batteryLevel || entityId == ev.range ||
                entityId == ev.charging || entityId == ev.power || entityId == ev.cable || entityId == ev.location || entityId == ev.insideTemp
            ) return true
            val pref = ev.prefix.trim().lowercase()
            if (pref.isNotBlank() && slug.startsWith(pref)) return true
        }
        return false
    }

    fun rooms(
        areas: List<WearArea>,
        entities: Map<String, WearEntity>,
        areaOf: Map<String, String>,
        cfg: WearSharedEntityConfig,
    ): List<WearRoomSummary> {
        return areas.mapNotNull { area ->
            val inArea = entities.values.filter { areaOf[it.id] == area.id && it.available && !isEvEntity(cfg, it.id) }
            val lights = inArea.filter { it.domain == "light" && it.attrs["entity_id"] == null }.sortedBy { it.name.lowercase() }
            val covers = inArea.filter { it.domain == "cover" }.sortedBy { it.name.lowercase() }
            val climates = inArea.filter { it.domain == "climate" && it.id != cfg.poolHeater }.sortedBy { it.name.lowercase() }
            val switches = inArea.filter { it.domain == "switch" || it.domain == "fan" }.sortedBy { it.name.lowercase() }
            val summary = WearRoomSummary(area, lights, covers, climates, switches)
            summary.takeIf { it.totalControllable > 0 }
        }.sortedWith(compareByDescending<WearRoomSummary> { it.lightsOn > 0 || it.activeClimates > 0 }.thenBy { it.area.name.lowercase() })
    }

    fun climates(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): List<WearEntity> =
        entities.values
            .filter { it.domain == "climate" && it.available && !isEvEntity(cfg, it.id) && it.id != cfg.poolHeater }
            .sortedWith(compareByDescending<WearEntity> { it.state != "off" }.thenBy { it.name.lowercase() })

    fun vehicles(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): List<WearEvSummary> {
        fun rawDbl(id: String): Double? = id.takeIf { it.isNotBlank() }?.let { entities[it]?.takeIf { e -> e.available }?.state?.toDoubleOrNull() }
        fun powerKw(id: String): Double? {
            if (id.isBlank()) return null
            val e = entities[id]?.takeIf { it.available } ?: return null
            val v = e.state.toDoubleOrNull() ?: return null
            return if (e.str("unit_of_measurement")?.trim()?.equals("w", ignoreCase = true) == true) v / 1000.0 else v
        }

        return cfg.resolvedEvs().mapIndexedNotNull { idx, ev ->
            val bat = rawDbl(ev.batteryLevel)
            val rng = rawDbl(ev.range)
            if (bat == null && rng == null && ev.lock.isBlank() && ev.climate.isBlank()) return@mapIndexedNotNull null
            val pref = ev.prefix.trim().lowercase().let { if (it.isNotBlank() && !it.endsWith("_")) "${it}_" else it }
            fun findByPrefix(domains: Set<String>, vararg keywords: String): String? {
                if (pref.isBlank()) return null
                return entities.values.firstOrNull { e ->
                    e.domain in domains &&
                        e.slug.lowercase().startsWith(pref) &&
                        keywords.any { kw -> kw in e.slug.lowercase() }
                }?.id
            }

            val speedEntity = if (pref.isNotBlank()) {
                entities.values.firstOrNull { e ->
                    e.domain == "sensor" && e.available && e.slug.lowercase().startsWith(pref) &&
                        "speed" in e.slug.lowercase() && "limit" !in e.slug.lowercase() && "charge" !in e.slug.lowercase()
                }
            } else null
            val speedKmh = speedEntity?.state?.toDoubleOrNull()?.let { raw ->
                when (speedEntity.str("unit_of_measurement")?.trim()?.lowercase()) {
                    "mph", "mi/h" -> raw * 1.60934
                    "m/s" -> raw * 3.6
                    else -> raw
                }
            }
            val chargingRaw = ev.charging.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.lowercase() }.orEmpty()
            val stateLabel = when {
                (speedKmh ?: 0.0) > 2.0 -> "Driving"
                chargingRaw == "on" || chargingRaw == "charging" -> "Charging"
                else -> "Parked"
            }
            val lockId = ev.lock.takeIf { it.isNotBlank() } ?: findByPrefix(setOf("lock"), "lock", "door")
            val climateId = ev.climate.takeIf { it.isNotBlank() } ?: findByPrefix(setOf("climate"), "climate", "hvac")
            val chargePortId = findByPrefix(setOf("cover", "switch", "button", "lock"), "charge_port", "charge_flap", "charger_door")
            val frunkId = findByPrefix(setOf("cover", "button"), "frunk", "front_trunk")
            val trunkId = findByPrefix(setOf("cover", "button"), "trunk", "boot", "rear_trunk")
            val wakeId = findByPrefix(setOf("button"), "wake")

            val rngEnt = ev.range.takeIf { it.isNotBlank() }?.let { entities[it]?.takeIf { e -> e.available } }
            WearEvSummary(
                id = ev.prefix.ifBlank { "ev_$idx" },
                name = ev.name.ifBlank { "EV ${idx + 1}" },
                batteryPct = bat,
                rangeKm = rng,
                rangeUnit = rngEnt?.str("unit_of_measurement")?.takeIf { it.isNotBlank() } ?: "km",
                stateLabel = stateLabel,
                speedKmh = speedKmh,
                chargeKw = powerKw(ev.power),
                locked = lockId?.let { entities[it]?.state == "locked" },
                climateOn = climateId?.let { entities[it]?.let { e -> e.available && e.state != "off" } },
                insideTempC = rawDbl(ev.insideTemp) ?: climateId?.let { entities[it]?.dbl("current_temperature") },
                lockEntityId = lockId,
                climateEntityId = climateId,
                chargePortEntityId = chargePortId,
                frunkEntityId = frunkId,
                trunkEntityId = trunkId,
                wakeEntityId = wakeId,
            )
        }
    }

    fun energy(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): WearEnergySummary {
        fun powerKw(id: String): Double? {
            if (id.isBlank()) return null
            val e = entities[id]?.takeIf { it.available } ?: return null
            val v = e.state.toDoubleOrNull() ?: return null
            return if (e.str("unit_of_measurement")?.trim()?.equals("w", ignoreCase = true) == true) v / 1000.0 else v
        }
        val solar = powerKw(cfg.pvPower)
        val load = powerKw(cfg.loadPower)
        val batKw = powerKw(cfg.batteryPower)
        val imp = powerKw(cfg.gridImportPower)
        val exp = powerKw(cfg.gridExportPower)
        val soc = cfg.batterySoc.takeIf { it.isNotBlank() }?.let { entities[it]?.takeIf { e -> e.available }?.state?.toDoubleOrNull() }
        val free = (solar != null && load != null && solar > load + 0.15) ||
            (exp != null && exp > 0.1) ||
            (soc != null && soc >= 95.0 && (solar ?: 0.0) > 0.3)
        return WearEnergySummary(
            solarKw = solar,
            loadKw = load,
            batterySoc = soc,
            batteryKw = batKw,
            gridImportKw = imp,
            gridExportKw = exp,
            freePower = free,
        )
    }

    fun security(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): WearSecuritySummary {
        val locks = entities.values
            .filter { it.domain == "lock" && !isEvEntity(cfg, it.id) }
            .sortedBy { if ("front" in it.id.lowercase()) 0 else 1 }
        val alarm = entities.values.filter { it.domain == "alarm_control_panel" }.minByOrNull { it.id }
        val openDoors = entities.values.filter { e ->
            e.domain == "binary_sensor" && e.available && e.isOn && !isEvEntity(cfg, e.id) &&
                e.str("device_class")?.lowercase() in setOf("door", "window", "garage_door", "opening")
        }.sortedBy { it.name.lowercase() }
        val alerts = entities.values.filter { e ->
            e.domain == "binary_sensor" && e.available && e.isOn && !isEvEntity(cfg, e.id) &&
                e.str("device_class")?.lowercase() in setOf("motion", "occupancy", "smoke", "gas", "carbon_monoxide", "moisture", "safety")
        }.sortedByDescending { it.lastChangedSec }.take(6)
        return WearSecuritySummary(locks = locks, alarm = alarm, openDoorsWindows = openDoors, recentAlerts = alerts)
    }

    fun family(
        entities: Map<String, WearEntity>,
        cfg: WearSharedEntityConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WearFamilyMember> {
        val hidden = cfg.familyLocator.hiddenPersonIds.toSet()
        val paused = cfg.familyLocator.pausedMembers
        return entities.values
            .filter { p ->
                if (p.domain != "person" || !p.available || p.id in hidden) return@filter false
                val src = p.str("source")?.takeIf { it.isNotBlank() }
                src != null || p.strings("device_trackers").isNotEmpty()
            }
            .map { p ->
                val src = p.str("source")
                val pauseUntil = listOfNotNull(paused[p.id], src?.let { paused[it] }).maxOrNull() ?: 0L
                val isPaused = pauseUntil > nowMs
                val home = !isPaused && p.state.equals("home", ignoreCase = true)
                val locLabel = when {
                    isPaused -> "Location paused"
                    home -> "Home"
                    p.state.equals("not_home", ignoreCase = true) -> "Away"
                    else -> p.state.replace('_', ' ').replaceFirstChar { it.uppercase() }
                }
                val bat = findPersonBattery(p, entities)
                WearFamilyMember(
                    id = p.id,
                    name = p.name,
                    locationLabel = locLabel,
                    isHome = home,
                    isPaused = isPaused,
                    batteryPct = bat,
                )
            }
            .sortedWith(compareByDescending<WearFamilyMember> { it.isHome }.thenBy { it.name.lowercase() })
    }

    private fun findPersonBattery(person: WearEntity, entities: Map<String, WearEntity>): Int? {
        val src = person.str("source")
        src?.let { entities[it]?.intVal("battery_level") }?.let { return it }
        val token = person.slug.lowercase().substringBefore('_')
        if (token.length < 2) return null
        return entities.values.firstOrNull { e ->
            e.domain == "sensor" && e.available &&
                e.str("device_class") == "battery" &&
                token in e.slug.lowercase() &&
                ("phone" in e.slug.lowercase() || "pixel" in e.slug.lowercase() || "iphone" in e.slug.lowercase() || "mobile" in e.slug.lowercase() || "battery" in e.slug.lowercase())
        }?.state?.toDoubleOrNull()?.roundToInt()
    }

    fun scenes(entities: Map<String, WearEntity>): List<WearSceneItem> =
        entities.values
            .filter { it.domain == "scene" && it.available }
            .map { WearSceneItem(it.id, it.name, "scene") }
            .sortedBy { it.name.lowercase() }
            .take(12)

    fun timers(
        entities: Map<String, WearEntity>,
        cfg: WearSharedEntityConfig,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WearTimerItem> {
        val out = mutableListOf<WearTimerItem>()
        for (t in cfg.sharedTimers) {
            val remSec = ((t.endEpochMs - nowMs) / 1000L).coerceAtLeast(0L)
            if (remSec > 0L) {
                out += WearTimerItem(t.id, t.label.ifBlank { "Timer" }, formatDuration(remSec))
            }
        }
        for (e in entities.values) {
            if (e.domain == "timer" && e.state == "active") {
                val rem = e.str("remaining") ?: "Active"
                out += WearTimerItem(e.id, e.name, rem)
            }
        }
        return out
    }

    fun formatDuration(totalSec: Long): String {
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m ${s}s" else "${s}s"
    }

    fun formatKw(kw: Double?): String {
        if (kw == null) return "—"
        val a = kotlin.math.abs(kw)
        return if (a < 1.0) "${(kw * 1000.0).roundToInt()} W" else String.format(java.util.Locale.US, "%.1f kW", kw)
    }

    fun indoorTemp(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): Double? {
        val temps = climates(entities, cfg).mapNotNull { it.dbl("current_temperature") }
        return if (temps.isEmpty()) null else temps.average()
    }

    fun weatherTemp(entities: Map<String, WearEntity>, cfg: WearSharedEntityConfig): Double? {
        entities["sensor.bom_weather_temperature"]?.takeIf { it.available }?.state?.toDoubleOrNull()?.let { return it }
        val explicit = cfg.weatherEntity.trim().takeIf { it.isNotBlank() }?.let { entities[it] }
        val w = explicit ?: entities["weather.forecast_home"] ?: entities.values.firstOrNull { it.domain == "weather" && it.available }
        return w?.dbl("temperature")
    }

    /** Resolves an active Home Assistant auto-off timer label (`Off in 42m`) for a climate entity on the watch. */
    fun climateAutoOffText(
        climateId: String,
        entities: Map<String, WearEntity>,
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
