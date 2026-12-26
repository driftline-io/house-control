package com.houseconsole.app.core

import java.time.LocalDate

/**
 * #4.5 Cross-Device Priority Glance & #3.1/#4.3 Household Ready Check Summary.
 * Computes the single highest-priority exception for Overview's Attention Strip,
 * Wear OS / watchOS complications, and Google TV Ambient corner chips.
 */
enum class GlanceSeverity {
    CRITICAL,
    WARNING,
    INFO,
    CLEAR,
}

data class GlanceAlertItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val severity: GlanceSeverity,
    val targetTab: String,
)

object GlancePriorityPolicy {
    fun collectAttentionItems(
        securityReport: SecurityReadinessReport,
        bins: List<WasteBin>,
        lowBatteries: List<BatteryWatchEntry>,
        upkeepTasks: List<UpkeepTask>,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis(),
    ): List<GlanceAlertItem> {
        val out = mutableListOf<GlanceAlertItem>()

        securityReport.activeDetectors.forEach { d ->
            out += GlanceAlertItem(
                id = "det:${d.entityId}",
                title = d.name,
                subtitle = "Safety alert",
                icon = "shield-alert-outline",
                severity = GlanceSeverity.CRITICAL,
                targetTab = "security",
            )
        }
        securityReport.openItems.forEach { item ->
            out += GlanceAlertItem(
                id = "open:${item.entityId}",
                title = item.name,
                subtitle = SecurityReadinessPolicy.formatOpenDuration(item.lastChangedMs, nowMs),
                icon = "door-open",
                severity = GlanceSeverity.WARNING,
                targetTab = "security",
            )
        }
        lowBatteries.filter { it.status == BatteryWatchStatus.CRITICAL }.forEach { b ->
            out += GlanceAlertItem(
                id = "bat:${b.entityId}",
                title = b.name,
                subtitle = "${b.percent}% battery",
                icon = "battery-alert",
                severity = GlanceSeverity.CRITICAL,
                targetTab = "security",
            )
        }
        bins.filter { (WasteCollectionPolicy.daysUntil(it, today) ?: 99) in 0..1 }.forEach { bin ->
            out += GlanceAlertItem(
                id = "bin:${bin.id}",
                title = bin.label,
                subtitle = WasteCollectionPolicy.countdownLabel(bin, today),
                icon = "trash-can-outline",
                severity = GlanceSeverity.INFO,
                targetTab = "overview",
            )
        }
        upkeepTasks.filter { MaintenanceLogPolicy.statusAt(it, nowMs) == MaintenanceStatus.OVERDUE }.forEach { t ->
            out += GlanceAlertItem(
                id = "upkeep:${t.id}",
                title = t.title,
                subtitle = MaintenanceLogPolicy.dueSummary(t, nowMs),
                icon = t.resolvedIcon,
                severity = GlanceSeverity.WARNING,
                targetTab = "settings",
            )
        }
        return out.sortedBy { it.severity.ordinal }
    }

    /** Single highest-priority item for watch complications or TV ambient corner chip. */
    fun topAlert(items: List<GlanceAlertItem>): GlanceAlertItem? =
        items.minByOrNull { it.severity.ordinal }
}
