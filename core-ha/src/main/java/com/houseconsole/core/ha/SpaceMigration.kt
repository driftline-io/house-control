package com.houseconsole.core.ha

/**
 * Canonical 8-Space navigation & sub-view RBAC migration shared across Android, TV, and shared contracts.
 *
 * Consolidates the legacy 15 flat tabs into 7 primary Spaces while preserving granular capability
 * isolation (`allowedSubViews`) so legacy single-purpose policies (e.g. `Lights` only, `Network` only,
 * `Energy` without `Cars`) never silently escalate privileges into peer sub-views.
 */
object SpaceMigration {
    const val SPACE_HOME = "Overview"
    const val SPACE_ROOMS = "Areas"
    const val SPACE_FAMILY = "Family"
    const val SPACE_SECURITY = "Security"
    const val SPACE_WEATHER = "Weather"
    const val SPACE_ENERGY = "Energy"
    const val SPACE_CARS = "Cars"
    const val SPACE_MANAGE = "Devices"

    val CANONICAL_SPACES: List<String> = listOf(
        SPACE_HOME,
        SPACE_ROOMS,
        SPACE_FAMILY,
        SPACE_SECURITY,
        SPACE_WEATHER,
        SPACE_ENERGY,
        SPACE_CARS,
        SPACE_MANAGE,
    )

    val DEFAULT_SPACE_DOCK_ORDER: List<String> = CANONICAL_SPACES

    // Canonical sub-view capability tags
    const val SUBVIEW_OVERVIEW = "overview"
    const val SUBVIEW_ROOMS = "rooms"
    const val SUBVIEW_LIGHTS = "lights"
    const val SUBVIEW_COVERS = "covers"
    const val SUBVIEW_FAMILY = "family"
    const val SUBVIEW_CALENDAR = "calendar"
    const val SUBVIEW_SECURITY = "security"
    const val SUBVIEW_HOME_TODAY = "home_today"
    const val SUBVIEW_NETWORK = "network"
    const val SUBVIEW_CLIMATE = "climate"
    const val SUBVIEW_WEATHER = "weather"
    const val SUBVIEW_ENERGY = "energy"
    const val SUBVIEW_CARS = "cars"
    const val SUBVIEW_DEVICES = "devices"
    const val SUBVIEW_MEDIA = "media"
    const val SUBVIEW_FLOWS = "flows"

    val SUBVIEWS_BY_SPACE: Map<String, List<String>> = mapOf(
        SPACE_HOME to listOf(SUBVIEW_OVERVIEW),
        SPACE_ROOMS to listOf(SUBVIEW_ROOMS, SUBVIEW_LIGHTS, SUBVIEW_COVERS, SUBVIEW_CLIMATE),
        SPACE_FAMILY to listOf(SUBVIEW_FAMILY, SUBVIEW_CALENDAR),
        SPACE_SECURITY to listOf(SUBVIEW_SECURITY, SUBVIEW_HOME_TODAY, SUBVIEW_NETWORK),
        SPACE_WEATHER to listOf(SUBVIEW_WEATHER),
        SPACE_ENERGY to listOf(SUBVIEW_ENERGY),
        SPACE_CARS to listOf(SUBVIEW_CARS),
        SPACE_MANAGE to listOf(SUBVIEW_DEVICES, SUBVIEW_MEDIA, SUBVIEW_FLOWS),
    )

    private val SPACE_BY_LEGACY_KEY: Map<String, String> = mapOf(
        "overview" to SPACE_HOME,
        "home" to SPACE_HOME,
        "areas" to SPACE_ROOMS,
        "rooms" to SPACE_ROOMS,
        "lights" to SPACE_ROOMS,
        "covers" to SPACE_ROOMS,
        "blinds" to SPACE_ROOMS,
        "family" to SPACE_FAMILY,
        "calendar" to SPACE_FAMILY,
        "security" to SPACE_SECURITY,
        "cameras" to SPACE_SECURITY,
        "home_today" to SPACE_SECURITY,
        "network" to SPACE_SECURITY,
        "climate" to SPACE_ROOMS,
        "weather" to SPACE_WEATHER,
        "energy" to SPACE_ENERGY,
        "cars" to SPACE_CARS,
        "vehicles" to SPACE_CARS,
        "devices" to SPACE_MANAGE,
        "appliances" to SPACE_MANAGE,
        "media" to SPACE_MANAGE,
        "flows" to SPACE_MANAGE,
        "automations" to SPACE_MANAGE,
        "manage" to SPACE_MANAGE,
    )

    /** Safe default sub-views when an admin grants an entire v2 Space directly. */
    private val DEFAULT_SPACE_GRANT_SUBVIEWS: Map<String, Set<String>> = mapOf(
        SPACE_HOME to setOf(SUBVIEW_OVERVIEW),
        SPACE_ROOMS to setOf(SUBVIEW_ROOMS, SUBVIEW_LIGHTS, SUBVIEW_COVERS, SUBVIEW_CLIMATE),
        SPACE_FAMILY to setOf(SUBVIEW_FAMILY, SUBVIEW_CALENDAR),
        SPACE_SECURITY to setOf(SUBVIEW_SECURITY, SUBVIEW_HOME_TODAY), // Network stays opt-in!
        SPACE_WEATHER to setOf(SUBVIEW_WEATHER),
        SPACE_ENERGY to setOf(SUBVIEW_ENERGY),
        SPACE_CARS to setOf(SUBVIEW_CARS),
        SPACE_MANAGE to setOf(SUBVIEW_DEVICES, SUBVIEW_MEDIA, SUBVIEW_FLOWS),
    )

    /** Strictly non-escalating sub-view expansion for legacy tab tokens (`allowedTabs`). */
    private val STRICT_LEGACY_SUBVIEWS: Map<String, Set<String>> = mapOf(
        "overview" to setOf(SUBVIEW_OVERVIEW),
        "home" to setOf(SUBVIEW_OVERVIEW),
        "areas" to setOf(SUBVIEW_ROOMS, SUBVIEW_LIGHTS, SUBVIEW_COVERS),
        "rooms" to setOf(SUBVIEW_ROOMS, SUBVIEW_LIGHTS, SUBVIEW_COVERS),
        "lights" to setOf(SUBVIEW_LIGHTS),
        "covers" to setOf(SUBVIEW_COVERS),
        "blinds" to setOf(SUBVIEW_COVERS),
        "family" to setOf(SUBVIEW_FAMILY),
        "calendar" to setOf(SUBVIEW_CALENDAR),
        "security" to setOf(SUBVIEW_SECURITY, SUBVIEW_HOME_TODAY),
        "cameras" to setOf(SUBVIEW_SECURITY),
        "home_today" to setOf(SUBVIEW_HOME_TODAY),
        "network" to setOf(SUBVIEW_NETWORK),
        "climate" to setOf(SUBVIEW_CLIMATE),
        "weather" to setOf(SUBVIEW_WEATHER),
        "energy" to setOf(SUBVIEW_ENERGY),
        "cars" to setOf(SUBVIEW_CARS),
        "vehicles" to setOf(SUBVIEW_CARS),
        "devices" to setOf(SUBVIEW_DEVICES),
        "appliances" to setOf(SUBVIEW_DEVICES),
        "media" to setOf(SUBVIEW_MEDIA),
        "flows" to setOf(SUBVIEW_FLOWS),
        "automations" to setOf(SUBVIEW_FLOWS),
        "manage" to setOf(SUBVIEW_DEVICES, SUBVIEW_MEDIA, SUBVIEW_FLOWS),
    )

    /** Maps any 15-tab key, 8-space key, or deep-link alias to a canonical 8-Space key, or `null` if unknown. */
    fun migrateTabKey(raw: String?): String? {
        val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return SPACE_BY_LEGACY_KEY[clean]
    }

    /** Returns the canonical default sub-view key when deep-linking or routing via a legacy key. */
    fun defaultSubViewForKey(raw: String?): String? {
        val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when (clean) {
            "overview", "home" -> SUBVIEW_OVERVIEW
            "areas", "rooms" -> SUBVIEW_ROOMS
            "lights" -> SUBVIEW_LIGHTS
            "covers", "blinds" -> SUBVIEW_COVERS
            "family" -> SUBVIEW_FAMILY
            "calendar" -> SUBVIEW_CALENDAR
            "security", "cameras" -> SUBVIEW_SECURITY
            "home_today" -> SUBVIEW_HOME_TODAY
            "network" -> SUBVIEW_NETWORK
            "climate" -> SUBVIEW_CLIMATE
            "weather" -> SUBVIEW_WEATHER
            "energy" -> SUBVIEW_ENERGY
            "cars", "vehicles" -> SUBVIEW_CARS
            "devices", "appliances", "manage" -> SUBVIEW_DEVICES
            "media" -> SUBVIEW_MEDIA
            "flows", "automations" -> SUBVIEW_FLOWS
            else -> null
        }
    }

    /**
     * Resolves permitted Space keys from `allowedTabs`. Returns empty when [allowedTabs] is empty (all allowed)
     * OR fails closed to `[SPACE_HOME]` (empty sub-views!) when non-empty [allowedTabs] had zero valid tokens.
     */
    fun migrateAllowedSpaces(allowedTabs: List<String>): Set<String> {
        if (allowedTabs.isEmpty()) return CANONICAL_SPACES.toSet()
        val mapped = allowedTabs.mapNotNull(::migrateTabKey).toSet()
        return mapped.ifEmpty { setOf(SPACE_HOME) }
    }

    /**
     * Computes effective non-escalating sub-view capabilities from `allowedTabs` + optional `allowedSubViews`.
     * - When `allowedTabs` is empty and `allowedSubViews` is empty -> full sub-view access.
     * - When `allowedSubViews` is explicitly set (`schemaVersion >= 2`) -> strictly honors those canonical tokens
     *   intersected with spaces allowed by `allowedTabs` (if `allowedTabs` is non-empty).
     * - When `allowedSubViews` is empty on a legacy policy -> uses [STRICT_LEGACY_SUBVIEWS] so `Lights` never
     *   gains `Covers`/`Rooms`, `Network` never gains `Security`, and `Energy` never gains `Cars`.
     * - When non-empty `allowedTabs` contains only unrecognized tokens -> returns **emptySet()** (fail closed!).
     */
    fun resolveAllowedSubViews(
        allowedTabs: List<String>,
        allowedSubViews: List<String> = emptyList(),
        schemaVersion: Int = 1,
    ): Set<String> {
        val allSubViews = SUBVIEWS_BY_SPACE.values.flatten().toSet()
        if (allowedTabs.isEmpty() && allowedSubViews.isEmpty()) return allSubViews

        val cleanSubViews = allowedSubViews.mapNotNull { raw ->
            val low = raw.trim().lowercase()
            low.takeIf { it in allSubViews }
        }.toSet()

        val validSpacesFromTabs = allowedTabs.mapNotNull(::migrateTabKey).toSet()
        if (allowedTabs.isNotEmpty() && validSpacesFromTabs.isEmpty()) {
            // Unrecognized policy tokens: fail closed (zero control sub-views).
            return emptySet()
        }

        if (cleanSubViews.isNotEmpty()) {
            return if (validSpacesFromTabs.isEmpty()) {
                cleanSubViews
            } else {
                val effectiveValidSpaces = validSpacesFromTabs.toMutableSet()
                if (allowedTabs.any { it.trim().equals("climate", ignoreCase = true) } && SUBVIEW_WEATHER in cleanSubViews) {
                    effectiveValidSpaces += SPACE_WEATHER
                }
                if (allowedTabs.any { it.trim().equals("energy", ignoreCase = true) } && SUBVIEW_CARS in cleanSubViews) {
                    effectiveValidSpaces += SPACE_CARS
                }
                cleanSubViews.filterTo(LinkedHashSet()) { sv ->
                    val ownerSpace = SUBVIEWS_BY_SPACE.entries.firstOrNull { sv in it.value }?.key
                    ownerSpace != null && ownerSpace in effectiveValidSpaces
                }
            }
        }

        val out = LinkedHashSet<String>()
        for (raw in allowedTabs) {
            val low = raw.trim().lowercase()
            val mapped = if (schemaVersion >= 2 && low in setOf("family", "security", "energy", "cars", "vehicles", "devices", "weather", "areas")) {
                migrateTabKey(low)?.let { DEFAULT_SPACE_GRANT_SUBVIEWS[it] }.orEmpty()
            } else {
                STRICT_LEGACY_SUBVIEWS[low].orEmpty()
            }
            out.addAll(mapped)
        }
        return out
    }

    /** Migrates a persisted 15-tab device order list into a complete canonical 8-Space list. */
    fun migrateOrder(savedOrder: List<String>): List<String> {
        val out = LinkedHashSet<String>(CANONICAL_SPACES.size)
        savedOrder.forEach { raw -> migrateTabKey(raw)?.let(out::add) }
        CANONICAL_SPACES.forEach(out::add)
        return out.toList()
    }

    /**
     * Migrates legacy hidden tabs without accidentally hiding a merged Space unless either
     * the canonical Space key itself was hidden or every legacy constituent was hidden.
     */
    fun migrateHidden(rawHidden: List<String>): Set<String> {
        val low = rawHidden.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val out = LinkedHashSet<String>()
        if ("areas" in low || "rooms" in low || ("lights" in low && "covers" in low && "climate" in low)) out += SPACE_ROOMS
        if ("family" in low && ("calendar" in low || "family" in low && rawHidden.none { it.equals("calendar", true) })) out += SPACE_FAMILY
        if ("security" in low) out += SPACE_SECURITY
        if ("weather" in low) out += SPACE_WEATHER
        if ("energy" in low) out += SPACE_ENERGY
        if ("cars" in low || "vehicles" in low) out += SPACE_CARS
        if ("devices" in low || "manage" in low) out += SPACE_MANAGE
        out.remove(SPACE_HOME) // Home/Overview cannot be user-hidden
        return out
    }
}
