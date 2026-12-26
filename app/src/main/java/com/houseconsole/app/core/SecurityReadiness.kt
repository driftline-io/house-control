package com.houseconsole.app.core

import kotlinx.serialization.Serializable

/**
 * `ha-security-panel`-inspired Security Readiness & Activity (#1–#6):
 *  - #1 "Is everything closed?" room-by-room readiness + Leaving / Going to Bed checks
 *  - #2 24h & 7d security activity timeline with category filters
 *  - #3 Open-duration badges + smoke/CO/gas/leak/tamper detector grouping
 *  - #4 Alarmo deep integration (arming modes, bypass flags, open-sensor arm check)
 *  - #5 Exclusions (`excludeEntities`, `excludeAreas`, `excludeFloors`, `excludeIntegrations`)
 *  - #6 `countShuttersAsOpenings` toggle
 */
@Serializable
data class SecurityPanelConfig(
    val countShuttersAsOpenings: Boolean = false,
    val excludeEntities: Set<String> = emptySet(),
    val excludeAreas: Set<String> = emptySet(),
    val excludeFloors: Set<String> = emptySet(),
    val excludeIntegrations: Set<String> = emptySet(),
    val alarmoEntityId: String = "",
)

enum class SecurityItemKind {
    DOOR,
    WINDOW,
    GARAGE,
    GATE,
    LOCK,
    SHUTTER,
    SMOKE,
    CO,
    GAS,
    LEAK,
    TAMPER,
}

data class SecuritySensorSnapshot(
    val entityId: String,
    val name: String,
    val kind: SecurityItemKind,
    val isOpenOrAlert: Boolean,
    val areaId: String = "",
    val floorId: String = "",
    val integration: String = "",
    val lastChangedMs: Long = 0L,
    /** Alarmo (#4): sensor can be bypassed when arming. */
    val alarmoBypassAllowed: Boolean = false,
)

data class SecurityReadinessReport(
    val allClosed: Boolean,
    val openItems: List<SecuritySensorSnapshot>,
    val activeDetectors: List<SecuritySensorSnapshot>,
    val openByArea: Map<String, List<SecuritySensorSnapshot>>,
    val headline: String,
)

data class SecurityTimelineEntry(
    val id: String,
    val tsMs: Long,
    val title: String,
    /** "openings" | "alarm" | "detectors" | "people" */
    val category: String,
)

object SecurityReadinessPolicy {
    private val DETECTOR_KINDS = setOf(
        SecurityItemKind.SMOKE,
        SecurityItemKind.CO,
        SecurityItemKind.GAS,
        SecurityItemKind.LEAK,
        SecurityItemKind.TAMPER,
    )

    /** #5 Applies entity, area, floor, integration, and #6 shutter exclusions. */
    fun isIncluded(item: SecuritySensorSnapshot, config: SecurityPanelConfig): Boolean {
        if (item.entityId in config.excludeEntities) return false
        if (item.areaId.isNotBlank() && item.areaId in config.excludeAreas) return false
        if (item.floorId.isNotBlank() && item.floorId in config.excludeFloors) return false
        if (item.integration.isNotBlank() && item.integration in config.excludeIntegrations) return false
        if (item.kind == SecurityItemKind.SHUTTER && !config.countShuttersAsOpenings) return false
        return true
    }

    /** #1 + #3 Evaluates "Is everything closed?" readiness and groups open items by room & detector alerts. */
    fun evaluate(
        items: List<SecuritySensorSnapshot>,
        config: SecurityPanelConfig = SecurityPanelConfig(),
    ): SecurityReadinessReport {
        val visible = items.filter { isIncluded(it, config) }
        val activeDetectors = visible.filter { it.kind in DETECTOR_KINDS && it.isOpenOrAlert }
        val openItems = visible.filter { it.kind !in DETECTOR_KINDS && it.isOpenOrAlert }
        val byArea = openItems.groupBy { it.areaId.ifBlank { "other" } }
        val allClosed = openItems.isEmpty() && activeDetectors.isEmpty()
        val headline = when {
            activeDetectors.isNotEmpty() -> "${activeDetectors.size} safety detector alert${if (activeDetectors.size == 1) "" else "s"}!"
            openItems.isEmpty() -> "Everything is closed & locked"
            openItems.size == 1 -> "1 item still open: ${openItems[0].name}"
            else -> "${openItems.size} items still open"
        }
        return SecurityReadinessReport(allClosed, openItems, activeDetectors, byArea, headline)
    }

    /** #3 Formats how long a door/window/garage has been open. */
    fun formatOpenDuration(lastChangedMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (lastChangedMs <= 0L || nowMs <= lastChangedMs) return "Open"
        val mins = ((nowMs - lastChangedMs) / 60_000L).coerceAtLeast(0L)
        return when {
            mins < 1L -> "Just opened"
            mins < 60L -> "Open ${mins}m"
            mins < 1_440L -> "Open ${mins / 60L}h ${mins % 60L}m"
            else -> "Open ${mins / 1_440L}d"
        }
    }

    /** #4 Alarmo pre-arm check: returns open non-bypassable sensors blocking arming. */
    fun alarmoBlockingSensors(
        openItems: List<SecuritySensorSnapshot>,
    ): List<SecuritySensorSnapshot> = openItems.filter { !it.alarmoBypassAllowed }
}

object SecurityTimelinePolicy {
    const val WINDOW_24H_MS = 24L * 3_600_000L
    const val WINDOW_7D_MS = 7L * 24L * 3_600_000L

    /** #2 Filters timeline entries by window (24h vs 7d) and category ("all", "openings", "alarm", "detectors", "people"). */
    fun filter(
        entries: List<SecurityTimelineEntry>,
        category: String = "all",
        sevenDayWindow: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): List<SecurityTimelineEntry> {
        val cutoff = nowMs - if (sevenDayWindow) WINDOW_7D_MS else WINDOW_24H_MS
        return entries
            .filter { it.tsMs >= cutoff }
            .filter { category.equals("all", ignoreCase = true) || it.category.equals(category, ignoreCase = true) }
            .sortedByDescending { it.tsMs }
    }
}
