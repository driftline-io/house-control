package com.houseconsole.core.ha

/** Household role derived from tamper-proof Home Assistant Labels (`adult` / `parent` / `child` / `kid`). */
enum class AccessPersonRole {
    ADULT,
    CHILD,
    UNSPECIFIED,
}

/** Canonical representation of a per-user access policy shared across `:app`, `:wear`, and `:tv`. */
data class AccessPolicyRule(
    val userId: String = "",
    val displayName: String = "",
    val enabled: Boolean = true,
    val allowedTabs: List<String> = emptyList(),
    val allowedSubViews: List<String> = emptyList(),
    val allowedAreaIds: List<String> = emptyList(),
    val allowedEntitiesByArea: Map<String, List<String>> = emptyMap(),
    val uiMode: String = "",
    val hideExactGps: Boolean = false,
    val expiresAtMs: Long = 0L,
    val schemaVersion: Int = 1,
)

/** Minimal entity projection required for cross-module RBAC checks. */
data class AccessEntityInfo(
    val id: String,
    val domain: String,
    val areaId: String? = null,
    val deviceClass: String? = null,
    val isEv: Boolean = false,
)

/**
 * Shared RBAC engine across phone, tablet, Wear OS, and Google TV.
 * Enforces schema v1/v2 Space/Sub-View grants, area scoping, per-area device allowlists,
 * and fail-closed defaults on expired or unrecognized policies.
 */
object RoleAccessControl {
    const val UI_MODE_STANDARD = "standard"
    const val UI_MODE_SIMPLE = "simple"
    const val UI_MODE_SENIOR = "senior"
    const val EXPIRED_LOCKDOWN_AREA = "__expired_guest_pass__"
    const val UNASSIGNED_AREA_KEY = "_unassigned"

    val ADULT_LABELS = setOf("adult", "adults", "parent", "parents")
    val CHILD_LABELS = setOf("child", "children", "kid", "kids")

    val RESTRICTED_CONTROLLABLE_DOMAINS = setOf(
        "light",
        "switch",
        "climate",
        "cover",
        "fan",
        "media_player",
        "lock",
        "camera",
        "alarm_control_panel",
        "vacuum",
        "scene",
        "script",
        "button",
        "number",
        "select",
        "input_boolean",
        "automation",
        "valve",
        "siren",
        "humidifier",
        "water_heater",
        "remote",
        "lawn_mower",
        "group",
        "notify",
        "timer",
        "counter",
        "todo",
        "input_select",
        "input_number",
        "input_button",
        "input_text",
        "input_datetime",
    )

    val CHILD_HARD_BLOCKED_DOMAINS = setOf(
        "lock",
        "alarm_control_panel",
        "siren",
        "valve",
        "automation",
        "script",
        "homeassistant",
    )

    /** Child-restricted domains aligned with HaSocket (`remote` stays permitted for non-child Media access). */
    val CHILD_RESTRICTED_EXTRA_DOMAINS = setOf("camera", "scene", "button", "remote")

    val SHARED_HOUSEHOLD_DOMAINS = setOf(
        "person",
        "zone",
        "calendar",
        "weather",
        "sun",
    )

    val SECURITY_DOMAINS = setOf("lock", "alarm_control_panel", "siren", "camera")

    fun resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Boolean,
        policies: List<AccessPolicyRule>,
        nowMs: Long = System.currentTimeMillis(),
    ): AccessPolicyRule? {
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
                allowedSubViews = emptyList(),
                allowedAreaIds = listOf(EXPIRED_LOCKDOWN_AREA),
                allowedEntitiesByArea = mapOf(EXPIRED_LOCKDOWN_AREA to emptyList()),
            )
        }
        return matched.takeIf { hasAnyRestriction(it) }
    }

    fun isExpiredPolicy(policy: AccessPolicyRule?, nowMs: Long = System.currentTimeMillis()): Boolean =
        policy != null && ((policy.expiresAtMs > 0L && nowMs >= policy.expiresAtMs) || EXPIRED_LOCKDOWN_AREA in policy.allowedAreaIds)

    fun hasAccessRestrictions(policy: AccessPolicyRule): Boolean =
        policy.allowedTabs.isNotEmpty() ||
            policy.allowedSubViews.isNotEmpty() ||
            policy.allowedAreaIds.isNotEmpty() ||
            policy.allowedEntitiesByArea.values.any { it.isNotEmpty() } ||
            policy.hideExactGps ||
            policy.expiresAtMs > 0L

    fun hasAnyRestriction(policy: AccessPolicyRule): Boolean =
        hasAccessRestrictions(policy) || policy.uiMode.isNotBlank()

    fun effectiveUiMode(deviceMode: String, policy: AccessPolicyRule?): String {
        val raw = policy?.uiMode?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: deviceMode.trim().lowercase()
        return when (raw) {
            UI_MODE_SIMPLE, UI_MODE_SENIOR -> raw
            else -> UI_MODE_STANDARD
        }
    }

    fun allowedSubViews(policy: AccessPolicyRule?, nowMs: Long = System.currentTimeMillis()): Set<String> {
        if (policy == null) return SpaceMigration.SUBVIEWS_BY_SPACE.values.flatten().toSet()
        if (isExpiredPolicy(policy, nowMs)) return emptySet()
        return SpaceMigration.resolveAllowedSubViews(
            allowedTabs = policy.allowedTabs,
            allowedSubViews = policy.allowedSubViews,
            schemaVersion = policy.schemaVersion,
        )
    }

    fun isSubViewAllowed(subView: String, policy: AccessPolicyRule?, nowMs: Long = System.currentTimeMillis()): Boolean =
        subView.trim().lowercase() in allowedSubViews(policy, nowMs)

    fun allowedSpaces(policy: AccessPolicyRule?, nowMs: Long = System.currentTimeMillis()): Set<String> {
        if (isExpiredPolicy(policy, nowMs)) return emptySet()
        if (policy == null || (policy.allowedTabs.isEmpty() && policy.allowedSubViews.isEmpty())) {
            return SpaceMigration.CANONICAL_SPACES.toSet()
        }
        if (policy.allowedSubViews.isNotEmpty()) {
            val subViews = allowedSubViews(policy, nowMs)
            val fromSubs = SpaceMigration.SUBVIEWS_BY_SPACE.entries.mapNotNull { (space, svList) ->
                if (svList.any { it in subViews }) space else null
            }.toSet()
            return fromSubs.ifEmpty { setOf(SpaceMigration.SPACE_HOME) }
        }
        if (policy.allowedTabs.isNotEmpty()) {
            return SpaceMigration.migrateAllowedSpaces(policy.allowedTabs)
        }
        return setOf(SpaceMigration.SPACE_HOME)
    }

    fun isDomainAllowedBySubViews(domain: String, subViews: Set<String>): Boolean {
        return when (domain) {
            "light" -> SpaceMigration.SUBVIEW_LIGHTS in subViews
            "climate", "humidifier" -> SpaceMigration.SUBVIEW_CLIMATE in subViews
            "cover", "fan" -> SpaceMigration.SUBVIEW_COVERS in subViews || SpaceMigration.SUBVIEW_CLIMATE in subViews
            "media_player", "remote" -> SpaceMigration.SUBVIEW_MEDIA in subViews
            "switch", "vacuum", "water_heater" -> SpaceMigration.SUBVIEW_DEVICES in subViews
            "lock", "camera", "alarm_control_panel", "siren" -> SpaceMigration.SUBVIEW_SECURITY in subViews
            "automation", "script", "scene" -> SpaceMigration.SUBVIEW_FLOWS in subViews
            "button", "number", "select", "input_boolean", "input_button", "input_select",
            "input_number", "timer", "counter", "todo", "valve", "lawn_mower",
            "group", "notify", "input_text", "input_datetime",
            -> SpaceMigration.SUBVIEW_DEVICES in subViews || SpaceMigration.SUBVIEW_FLOWS in subViews
            else -> false
        }
    }

    fun isEntityAllowed(
        entity: AccessEntityInfo,
        policy: AccessPolicyRule?,
        personTrackerIds: Set<String> = emptySet(),
        isRestrictedChild: Boolean = false,
        enforceUnrestrictedEntityPass: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (isRestrictedChild && (entity.domain in CHILD_HARD_BLOCKED_DOMAINS || entity.domain in CHILD_RESTRICTED_EXTRA_DOMAINS)) {
            return false
        }
        if (policy == null) {
            return true
        }
        if (isExpiredPolicy(policy, nowMs)) return false
        val hasAreaRules = policy.allowedAreaIds.isNotEmpty()
        val hasEntityRules = policy.allowedEntitiesByArea.values.any { it.isNotEmpty() }
        val hasTabRules = policy.allowedTabs.isNotEmpty() || policy.allowedSubViews.isNotEmpty()
        if (!hasAreaRules && !hasEntityRules && !hasTabRules) return true

        val subViews = allowedSubViews(policy, nowMs)
        val securityTabAllowed = !hasTabRules || SpaceMigration.SUBVIEW_SECURITY in subViews
        val energyTabAllowed = !hasTabRules ||
            SpaceMigration.SUBVIEW_ENERGY in subViews ||
            SpaceMigration.SUBVIEW_CARS in subViews ||
            SpaceMigration.SUBVIEW_OVERVIEW in subViews
        val carsAllowed = !hasTabRules || SpaceMigration.SUBVIEW_CARS in subViews
        val anyControlTab = !hasTabRules ||
            (
                subViews - SpaceMigration.SUBVIEW_NETWORK - SpaceMigration.SUBVIEW_WEATHER -
                    SpaceMigration.SUBVIEW_CALENDAR - SpaceMigration.SUBVIEW_OVERVIEW -
                    SpaceMigration.SUBVIEW_HOME_TODAY
            ).isNotEmpty()

        val areaId = entity.areaId
        if (areaId != null) {
            if (hasAreaRules && areaId !in policy.allowedAreaIds) return false
            val allowInArea = policy.allowedEntitiesByArea[areaId].orEmpty()
            if (allowInArea.isNotEmpty()) {
                if (isRestrictedChild && entity.domain == "camera") return false
                return entity.id in allowInArea
            }
            if (entity.domain in SECURITY_DOMAINS && (!securityTabAllowed || (isRestrictedChild && entity.domain == "camera"))) {
                return false
            }
            if (entity.isEv && !carsAllowed) {
                return false
            }
            if (!anyControlTab && entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS) {
                return false
            }
            if (hasTabRules && entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS && !entity.isEv &&
                !isDomainAllowedBySubViews(entity.domain, subViews)
            ) {
                return false
            }
            return true
        }

        val unassignedAllow = policy.allowedEntitiesByArea[UNASSIGNED_AREA_KEY].orEmpty()
        if (entity.id in unassignedAllow) return true
        if (entity.domain in SHARED_HOUSEHOLD_DOMAINS) return true
        if (entity.id.startsWith("sensor.house_console_") && entity.id.endsWith("_location")) return true
        if (entity.id.startsWith("sensor.house_control_") && entity.id.endsWith("_location")) return true
        if (entity.domain == "device_tracker") {
            return entity.id in personTrackerIds
        }
        if (entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS) {
            if (!hasAreaRules && !hasEntityRules && anyControlTab) {
                if (entity.domain in SECURITY_DOMAINS) {
                    val secOk = securityTabAllowed && !(isRestrictedChild && entity.domain == "camera")
                    return if (entity.isEv) secOk && carsAllowed else secOk
                }
                if (entity.isEv) return carsAllowed
                return isDomainAllowedBySubViews(entity.domain, subViews)
            }
            return false
        }
        if (entity.domain == "sensor") {
            val idLower = entity.id.lowercase()
            val dc = entity.deviceClass?.lowercase().orEmpty()
            if (!energyTabAllowed && (dc in setOf("power", "energy", "current", "voltage", "monetary") ||
                    "solar" in idLower || "battery_power" in idLower || "grid_" in idLower || "tariff" in idLower)
            ) {
                return false
            }
            if ("pin" in idLower || "password" in idLower || "code" in idLower) {
                return false
            }
            return true
        }
        return !enforceUnrestrictedEntityPass && false
    }

    fun isCameraAccessPermitted(
        entityId: String,
        entityInfo: AccessEntityInfo,
        areaIds: Set<String>,
        policy: AccessPolicyRule?,
        personTrackerIds: Set<String> = emptySet(),
        isRestrictedChild: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (isRestrictedChild) return false
        if (policy == null) return true
        if (isExpiredPolicy(policy, nowMs)) return false
        val subViews = allowedSubViews(policy, nowMs)
        val hasTabRules = policy.allowedTabs.isNotEmpty() || policy.allowedSubViews.isNotEmpty()
        val securityTabAllowed = !hasTabRules || SpaceMigration.SUBVIEW_SECURITY in subViews
        val areaAllowed = isEntityAllowed(entityInfo, policy, personTrackerIds, isRestrictedChild = false, nowMs = nowMs)
        val inAllowedArea = entityInfo.areaId != null && entityInfo.areaId in areaIds
        return areaAllowed && (securityTabAllowed || !hasTabRules || inAllowedArea)
    }

    fun resolvePersonRole(
        personId: String?,
        linkedTrackerId: String?,
        labelsOf: Map<String, Set<String>>,
    ): AccessPersonRole {
        if (personId.isNullOrBlank()) return AccessPersonRole.UNSPECIFIED
        val tokens = buildSet {
            labelsOf[personId]?.forEach { add(it.trim().lowercase()) }
            if (!linkedTrackerId.isNullOrBlank()) {
                labelsOf[linkedTrackerId]?.forEach { add(it.trim().lowercase()) }
            }
        }
        return when {
            tokens.any { it in CHILD_LABELS } -> AccessPersonRole.CHILD
            tokens.any { it in ADULT_LABELS } -> AccessPersonRole.ADULT
            else -> AccessPersonRole.UNSPECIFIED
        }
    }

    fun isTabOrRouteAllowed(
        routeOrTab: String,
        policy: AccessPolicyRule?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (isExpiredPolicy(policy, nowMs)) return false
        if (policy == null || (policy.allowedTabs.isEmpty() && policy.allowedSubViews.isEmpty())) return true
        val subViews = allowedSubViews(policy, nowMs)
        val clean = routeOrTab.trim().lowercase()
        val canonicalSpace = SpaceMigration.migrateTabKey(clean)
        return when (clean) {
            "overview", "home" -> SpaceMigration.SUBVIEW_OVERVIEW in subViews || allowedSpaces(policy, nowMs).contains(SpaceMigration.SPACE_HOME)
            "areas", "rooms" -> setOf(
                SpaceMigration.SUBVIEW_ROOMS,
                SpaceMigration.SUBVIEW_LIGHTS,
                SpaceMigration.SUBVIEW_COVERS,
                SpaceMigration.SUBVIEW_CLIMATE,
                SpaceMigration.SUBVIEW_DEVICES,
                SpaceMigration.SUBVIEW_MEDIA,
            ).any { it in subViews }
            "lights" -> SpaceMigration.SUBVIEW_LIGHTS in subViews
            "covers", "blinds" -> SpaceMigration.SUBVIEW_COVERS in subViews
            "family" -> SpaceMigration.SUBVIEW_FAMILY in subViews || SpaceMigration.SUBVIEW_CALENDAR in subViews
            "calendar" -> SpaceMigration.SUBVIEW_CALENDAR in subViews
            "security", "cameras" -> SpaceMigration.SUBVIEW_SECURITY in subViews
            "home_today" -> SpaceMigration.SUBVIEW_HOME_TODAY in subViews || SpaceMigration.SUBVIEW_SECURITY in subViews
            "network" -> SpaceMigration.SUBVIEW_NETWORK in subViews
            "climate" -> SpaceMigration.SUBVIEW_CLIMATE in subViews
            "weather" -> SpaceMigration.SUBVIEW_WEATHER in subViews
            "energy" -> SpaceMigration.SUBVIEW_ENERGY in subViews
            "cars", "vehicles" -> SpaceMigration.SUBVIEW_CARS in subViews
            "devices", "appliances" -> SpaceMigration.SUBVIEW_DEVICES in subViews
            "media" -> SpaceMigration.SUBVIEW_MEDIA in subViews
            "flows", "automations" -> SpaceMigration.SUBVIEW_FLOWS in subViews
            else -> canonicalSpace != null && canonicalSpace in allowedSpaces(policy, nowMs)
        }
    }
}
