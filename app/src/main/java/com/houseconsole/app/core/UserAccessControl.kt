package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.Tab
import com.houseconsole.core.ha.SpaceMigration

/** Household role derived from tamper-proof Home Assistant Labels (`adult` / `parent` / `child` / `kid`). */
enum class PersonRole {
    ADULT,
    CHILD,
    UNSPECIFIED,
}

/** Combined Home Assistant user option shown in the Admin Access Control settings UI. */
data class AccessAccountOption(
    val userId: String,
    val displayName: String,
    val isAdmin: Boolean,
    val personName: String? = null,
    val personId: String? = null,
    val personRole: PersonRole = PersonRole.UNSPECIFIED,
)

/**
 * Pure per-user access control engine enforcing admin-configured [UserAccessPolicy] restrictions:
 *  - Allowed navigation tabs (e.g. Areas, Calendar, Family)
 *  - Allowed Home Assistant areas (e.g. a single bedroom)
 *  - Optional per-area device/entity allowlists (e.g. only specific lights/switches in that room)
 *
 * Home Assistant admins always retain unrestricted access so an admin can never lock themselves out.
 */
object UserAccessControl {
    /** Domains representing controllable/sensitive devices that must belong to an allowed area when restrictions are active. */
    private val RESTRICTED_CONTROLLABLE_DOMAINS = setOf(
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

    /** Household-wide shared domains needed for Family / Calendar / Weather views even when areas are restricted. */
    private val SHARED_HOUSEHOLD_DOMAINS = setOf(
        "person",
        "zone",
        "calendar",
        "weather",
        "sun",
    )

    private const val EXPIRED_LOCKDOWN_AREA = "__expired_guest_pass__"

    /** Resolves the active [UserAccessPolicy] for the signed-in user, or `null` for admins / unrestricted users. */
    fun resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Boolean,
        policies: List<UserAccessPolicy>,
        nowMs: Long = System.currentTimeMillis(),
    ): UserAccessPolicy? {
        if (isAdmin) return null
        val uid = userId?.trim().orEmpty()
        val uname = userName?.trim().orEmpty()
        if (uid.isBlank() && uname.isBlank()) return null
        val matched = policies.firstOrNull { it.enabled && uid.isNotBlank() && it.userId.equals(uid, ignoreCase = true) }
            ?: policies.firstOrNull { it.enabled && it.userId.isBlank() && uname.isNotBlank() && it.displayName.equals(uname, ignoreCase = true) }
            ?: return null
        // Fail-closed: an expired Guest Pass / time-limited policy MUST deny all controls rather than elevating to unrestricted.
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

    fun isExpiredPolicy(policy: UserAccessPolicy?, nowMs: Long = System.currentTimeMillis()): Boolean =
        policy != null && ((policy.expiresAtMs > 0L && nowMs >= policy.expiresAtMs) || EXPIRED_LOCKDOWN_AREA in policy.allowedAreaIds)

    fun hasAccessRestrictions(policy: UserAccessPolicy): Boolean =
        policy.allowedTabs.isNotEmpty() ||
            policy.allowedSubViews.isNotEmpty() ||
            policy.allowedAreaIds.isNotEmpty() ||
            policy.allowedEntitiesByArea.values.any { it.isNotEmpty() } ||
            policy.hideExactGps ||
            policy.expiresAtMs > 0L

    fun hasAnyRestriction(policy: UserAccessPolicy): Boolean =
        hasAccessRestrictions(policy) || policy.uiMode.isNotBlank()

    /** Resolves effective ergonomic UI mode (`"standard"` | `"simple"` | `"senior"`). */
    fun effectiveUiMode(deviceMode: String, policy: UserAccessPolicy?): String {
        val raw = policy?.uiMode?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
            ?: deviceMode.trim().lowercase()
        return when (raw) {
            AppConfig.UI_MODE_SIMPLE, AppConfig.UI_MODE_SENIOR -> raw
            else -> AppConfig.UI_MODE_STANDARD
        }
    }

    /** True when the active policy requires hiding exact street coordinates / addresses on the Family map. */
    fun shouldHideExactGps(policy: UserAccessPolicy?): Boolean = policy?.hideExactGps == true

    /** Resolves granular sub-view capability tags (e.g. `lights`, `covers`, `network`, `security`, `cars`). */
    fun allowedSubViews(policy: UserAccessPolicy?): Set<String> {
        if (policy == null) return SpaceMigration.SUBVIEWS_BY_SPACE.values.flatten().toSet()
        return SpaceMigration.resolveAllowedSubViews(
            allowedTabs = policy.allowedTabs,
            allowedSubViews = policy.allowedSubViews,
            schemaVersion = policy.schemaVersion,
        )
    }

    fun isSubViewAllowed(subView: String, policy: UserAccessPolicy?): Boolean =
        subView.trim().lowercase() in allowedSubViews(policy)

    /** Returns the set of [Tab] Spaces this user is permitted to open (migrating legacy 15-tab policies, fail-closed on unknown). */
    fun allowedTabs(policy: UserAccessPolicy?): Set<Tab> {
        if (policy == null || (policy.allowedTabs.isEmpty() && policy.allowedSubViews.isEmpty())) {
            return Tab.entries.toSet()
        }
        val byName = Tab.entries.associateBy { it.name.lowercase() }
        val resolvedFromTabs = policy.allowedTabs.mapNotNull { raw ->
            SpaceMigration.migrateTabKey(raw)?.let { canon -> byName[canon.lowercase()] }
        }.toSet()
        if (resolvedFromTabs.isNotEmpty()) return resolvedFromTabs
        if (policy.allowedTabs.isEmpty() && policy.allowedSubViews.isNotEmpty()) {
            val subViews = allowedSubViews(policy)
            val fromSubs = SpaceMigration.SUBVIEWS_BY_SPACE.entries.mapNotNull { (space, svList) ->
                if (svList.any { it in subViews }) byName[space.lowercase()] else null
            }.toSet()
            return fromSubs.ifEmpty { setOf(Tab.Overview) }
        }
        return setOf(Tab.Overview)
    }

    fun isTabAllowed(tab: Tab, policy: UserAccessPolicy?): Boolean =
        tab in allowedTabs(policy)

    /** Default landing tab when a user's current tab is disallowed by their policy. */
    fun fallbackTab(policy: UserAccessPolicy?, preferredOrder: List<Tab> = Tab.entries): Tab {
        val allowed = allowedTabs(policy)
        return preferredOrder.firstOrNull { it in allowed } ?: allowed.first()
    }

    fun isAreaAllowed(areaId: String, policy: UserAccessPolicy?): Boolean {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return true
        return areaId in policy.allowedAreaIds
    }

    fun filterAreas(areas: List<Area>, policy: UserAccessPolicy?): List<Area> {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return areas
        val allowed = policy.allowedAreaIds.toSet()
        return areas.filter { it.id in allowed }
    }

    /** Extracts `device_tracker.*` IDs directly linked to `person.*` entities so vehicle/AirTag trackers stay hidden when restricted. */
    fun personLinkedTrackers(entities: Map<String, Entity>): Set<String> = buildSet {
        for (e in entities.values) {
            if (e.domain != "person") continue
            e.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
            val list = e.attrs["device_trackers"] as? kotlinx.serialization.json.JsonArray
            list?.forEach { el ->
                (el as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
    }

    /**
     * Checks whether [entity] is visible & controllable under [policy].
     * - Entities in a disallowed area are hidden.
     * - Entities in an allowed area with a non-empty per-area allowlist must be in that allowlist.
     * - Unassigned entities default to DENY whenever any area or entity restriction is active,
     *   except shared household domains, person-linked trackers, House Console location sensors,
     *   read-only `sensor` entities, or entities explicitly allowlisted under [UNASSIGNED_AREA_KEY].
     */
    fun isEntityAllowed(
        entity: Entity,
        areaOf: Map<String, String>,
        policy: UserAccessPolicy?,
        personTrackerIds: Set<String> = emptySet(),
    ): Boolean {
        if (policy == null) return true
        val hasAreaRules = policy.allowedAreaIds.isNotEmpty()
        val hasEntityRules = policy.allowedEntitiesByArea.values.any { it.isNotEmpty() }
        val hasTabRules = policy.allowedTabs.isNotEmpty() || policy.allowedSubViews.isNotEmpty()
        if (!hasAreaRules && !hasEntityRules && !hasTabRules) return true

        val subViews = allowedSubViews(policy)
        val isEv = EntityResolver.isEvEntity(Endpoints.currentConfig(), entity.id)
        val securityTabAllowed = !hasTabRules ||
            SpaceMigration.SUBVIEW_SECURITY in subViews ||
            SpaceMigration.SUBVIEW_OVERVIEW in subViews
        val energyTabAllowed = !hasTabRules ||
            SpaceMigration.SUBVIEW_ENERGY in subViews ||
            SpaceMigration.SUBVIEW_CARS in subViews ||
            SpaceMigration.SUBVIEW_OVERVIEW in subViews
        val carsAllowed = !hasTabRules ||
            SpaceMigration.SUBVIEW_CARS in subViews ||
            SpaceMigration.SUBVIEW_ROOMS in subViews ||
            SpaceMigration.SUBVIEW_OVERVIEW in subViews
        val anyControlTab = !hasTabRules ||
            (subViews - SpaceMigration.SUBVIEW_NETWORK - SpaceMigration.SUBVIEW_WEATHER - SpaceMigration.SUBVIEW_CALENDAR).isNotEmpty()

        val areaId = areaOf[entity.id]
        if (areaId != null) {
            if (hasAreaRules && areaId !in policy.allowedAreaIds) return false
            val allowInArea = policy.allowedEntitiesByArea[areaId].orEmpty()
            if (allowInArea.isNotEmpty()) {
                return entity.id in allowInArea
            }
            if (entity.domain in setOf("lock", "alarm_control_panel", "siren", "camera") && !securityTabAllowed) {
                return false
            }
            if (isEv && !carsAllowed) {
                return false
            }
            if (!anyControlTab && entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS) {
                return false
            }
            if (hasTabRules && entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS && !isEv &&
                !isDomainAllowedBySubViews(entity.domain, subViews)
            ) {
                return false
            }
            return true
        }

        // Unassigned entities (areaId == null): deny-by-default whenever any restriction is active
        val unassignedAllow = policy.allowedEntitiesByArea[UNASSIGNED_AREA_KEY].orEmpty()
        if (entity.id in unassignedAllow) return true
        if (entity.domain in SHARED_HOUSEHOLD_DOMAINS) return true
        if (entity.id.startsWith("sensor.house_console_") && entity.id.endsWith("_location")) return true
        if (entity.domain == "device_tracker") {
            return entity.id in personTrackerIds
        }
        if (entity.domain in RESTRICTED_CONTROLLABLE_DOMAINS) {
            if (!hasAreaRules && !hasEntityRules && anyControlTab) {
                if (isEv) return carsAllowed
                if (entity.domain in setOf("lock", "alarm_control_panel", "siren", "camera")) {
                    return securityTabAllowed
                }
                return isDomainAllowedBySubViews(entity.domain, subViews)
            }
            return false
        }
        // Only non-sensitive read-only `sensor` entities (outdoor temp, etc.) remain visible unassigned
        if (entity.domain == "sensor") {
            val idLower = entity.id.lowercase()
            val dc = entity.str("device_class")?.lowercase().orEmpty()
            if (!energyTabAllowed && (dc in setOf("power", "energy", "current", "voltage", "monetary") || "solar" in idLower || "battery_power" in idLower || "grid_" in idLower || "tariff" in idLower)) {
                return false
            }
            if ("pin" in idLower || "password" in idLower || "code" in idLower) {
                return false
            }
            return true
        }
        return false
    }

    private fun isDomainAllowedBySubViews(domain: String, subViews: Set<String>): Boolean {
        if (SpaceMigration.SUBVIEW_OVERVIEW in subViews || SpaceMigration.SUBVIEW_ROOMS in subViews) return true
        return when (domain) {
            "light" -> SpaceMigration.SUBVIEW_LIGHTS in subViews
            "climate", "humidifier" -> SpaceMigration.SUBVIEW_CLIMATE in subViews
            "cover", "fan" -> SpaceMigration.SUBVIEW_COVERS in subViews || SpaceMigration.SUBVIEW_CLIMATE in subViews
            "media_player", "remote" -> SpaceMigration.SUBVIEW_MEDIA in subViews
            "switch", "vacuum", "water_heater" -> SpaceMigration.SUBVIEW_DEVICES in subViews
            "lock", "camera", "alarm_control_panel", "siren" -> SpaceMigration.SUBVIEW_SECURITY in subViews
            else -> false
        }
    }

    fun filterEntities(
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        policy: UserAccessPolicy?,
    ): Map<String, Entity> {
        if (policy == null) return entities
        val hasAreaRules = policy.allowedAreaIds.isNotEmpty()
        val hasEntityRules = policy.allowedEntitiesByArea.values.any { it.isNotEmpty() }
        val hasTabRules = policy.allowedTabs.isNotEmpty() || policy.allowedSubViews.isNotEmpty()
        if (!hasAreaRules && !hasEntityRules && !hasTabRules) return entities
        val trackers = personLinkedTrackers(entities)
        return entities.filterValues { isEntityAllowed(it, areaOf, policy, trackers) }
    }

    /** Controllable devices inside [areaId] for the Admin per-area device picker UI. */
    fun controllableEntitiesForArea(
        areaId: String,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
    ): List<Entity> = entities.values
        .filter { areaOf[it.id] == areaId && it.domain in RESTRICTED_CONTROLLABLE_DOMAINS }
        .sortedWith(compareBy<Entity> { domainSortOrder(it.domain) }.thenBy { it.name.lowercase() })

    private fun domainSortOrder(domain: String): Int = when (domain) {
        "light" -> 0
        "climate" -> 1
        "cover" -> 2
        "fan" -> 3
        "media_player" -> 4
        "switch" -> 5
        "lock" -> 6
        "camera" -> 7
        else -> 8
    }

    /** Human-readable summary of a policy for the Admin Settings list. */
    fun summarize(policy: UserAccessPolicy?): String {
        if (policy == null || !policy.enabled || !hasAnyRestriction(policy)) return "Full access"
        val parts = buildList {
            if (policy.allowedTabs.isNotEmpty()) {
                val n = policy.allowedTabs.size
                add("$n ${if (n == 1) "tab" else "tabs"}")
            } else {
                add("All tabs")
            }
            if (policy.allowedAreaIds.isNotEmpty()) {
                val n = policy.allowedAreaIds.size
                add("$n ${if (n == 1) "area" else "areas"}")
            } else {
                add("All areas")
            }
            val specificDevices = policy.allowedEntitiesByArea.values.sumOf { it.size }
            if (specificDevices > 0) {
                add("$specificDevices ${if (specificDevices == 1) "device" else "devices"}")
            }
        }
        return parts.joinToString(" · ")
    }

    /** Home Assistant Labels (matched by label_id or label display name, case-insensitive) that mark an adult or child. */
    val ADULT_LABELS = setOf("adult", "adults", "parent", "parents")
    val CHILD_LABELS = setOf("child", "children", "kid", "kids")

    /**
     * Resolves a person's household role from Home Assistant Labels attached to their `person.*`
     * entity (or its linked `source` tracker entity). Labels are admin-managed in Home Assistant,
     * so non-admin users cannot alter their own role.
     */
    fun resolvePersonRole(
        personId: String?,
        labelsOf: Map<String, Set<String>>,
        entities: Map<String, Entity> = emptyMap(),
    ): PersonRole {
        if (personId.isNullOrBlank()) return PersonRole.UNSPECIFIED
        val person = entities[personId]
        val trackerId = person?.str("source")?.takeIf { it.isNotBlank() }
        val tokens = buildSet {
            labelsOf[personId]?.forEach { add(it.trim().lowercase()) }
            if (trackerId != null) labelsOf[trackerId]?.forEach { add(it.trim().lowercase()) }
        }
        return when {
            tokens.any { it in CHILD_LABELS } -> PersonRole.CHILD
            tokens.any { it in ADULT_LABELS } -> PersonRole.ADULT
            else -> PersonRole.UNSPECIFIED
        }
    }

    /**
     * Checks whether the signed-in user may pause their own Family location updates or turn off
     * the built-in GPS tracker:
     * - Guest mode, active access restriction policies, or HA `child`/`kid` labels -> NEVER allowed.
     * - Unrestricted adults and untagged unrestricted household accounts -> allowed.
     */
    fun canPauseLocation(
        isAdmin: Boolean,
        personRole: PersonRole,
        hasActiveRestriction: Boolean = false,
        isGuest: Boolean = false,
    ): Boolean = when {
        isGuest || hasActiveRestriction -> false
        personRole == PersonRole.CHILD -> false
        else -> true
    }

    /** When tagged `child` / `kid` in Home Assistant, Kid Mode is enforced automatically and cannot be disabled locally. */
    fun isForcedKidMode(personRole: PersonRole): Boolean = personRole == PersonRole.CHILD

    /**
     * Merges Home Assistant accounts (`config/auth/list`), `person.*` entities carrying `user_id`,
     * and any previously saved policies into a deduplicated list for the Admin Settings UI.
     */
    fun discoverAccounts(
        haAccounts: List<HaSocket.HaAccount>,
        entities: Map<String, Entity>,
        existingPolicies: List<UserAccessPolicy>,
        labelsOf: Map<String, Set<String>> = emptyMap(),
    ): List<AccessAccountOption> {
        val personByUserId = entities.values
            .filter { it.domain == "person" }
            .mapNotNull { p -> p.str("user_id")?.takeIf { it.isNotBlank() }?.let { it to p } }
            .toMap()

        val byId = LinkedHashMap<String, AccessAccountOption>()
        for (acc in haAccounts) {
            if (!acc.isActive) continue
            val person = personByUserId[acc.id]
            byId[acc.id] = AccessAccountOption(
                userId = acc.id,
                displayName = acc.name,
                isAdmin = acc.isAdmin,
                personName = person?.name,
                personId = person?.id,
                personRole = resolvePersonRole(person?.id, labelsOf, entities),
            )
        }
        for ((uid, person) in personByUserId) {
            if (uid !in byId) {
                byId[uid] = AccessAccountOption(
                    userId = uid,
                    displayName = person.name,
                    isAdmin = false,
                    personName = person.name,
                    personId = person.id,
                    personRole = resolvePersonRole(person.id, labelsOf, entities),
                )
            }
        }
        for (p in existingPolicies) {
            if (p.userId.isNotBlank() && p.userId !in byId) {
                val person = personByUserId[p.userId]
                byId[p.userId] = AccessAccountOption(
                    userId = p.userId,
                    displayName = p.displayName.ifBlank { p.userId.take(8) },
                    isAdmin = false,
                    personName = person?.name,
                    personId = person?.id,
                    personRole = resolvePersonRole(person?.id, labelsOf, entities),
                )
            }
        }
        return byId.values.sortedWith(compareBy<AccessAccountOption> { it.isAdmin }.thenBy { it.displayName.lowercase() })
    }

    const val UNASSIGNED_AREA_KEY = "_unassigned"
}
