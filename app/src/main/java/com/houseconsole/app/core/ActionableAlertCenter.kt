package com.houseconsole.app.core

import com.houseconsole.app.audio.SoundAlertEvent
import java.time.ZonedDateTime

/**
 * #3.2 Actionable Push & Intercom Alert Center:
 * Unifies Sound Monitor alerts, doorbell visits, parcel/appliance broadcasts, and overdue upkeep
 * into a single deduplicated feed with one-tap closed-loop actions that respect Quiet Hours.
 */
enum class AlertActionKind(val label: String) {
    LISTEN("Listen"),
    OPEN_DOOR("Unlock"),
    SNOOZE_1H("Snooze 1h"),
    MARK_DONE("Done"),
    DISMISS("Dismiss"),
}

data class ActionableAlert(
    val id: String,
    val title: String,
    val subtitle: String,
    val icon: String,
    val tsMs: Long,
    val silent: Boolean,
    val actions: List<AlertActionKind>,
    val category: String,
)

class ActionableAlertCenter(private val maxItems: Int = 20) {
    private val items = LinkedHashMap<String, ActionableAlert>()
    private val snoozedUntilMs = HashMap<String, Long>()

    @Synchronized
    fun ingestSoundAlert(
        ev: SoundAlertEvent,
        quietHours: QuietHoursConfig,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Boolean {
        val silent = QuietHoursPolicy.shouldMuteIntercom(quietHours, now)
        val alert = ActionableAlert(
            id = "snd:${ev.kind.name}:${ev.ts / 10_000L}",
            title = ev.kind.label,
            subtitle = "Detected locally (${ev.dbfs.toInt()} dBFS)",
            icon = ev.kind.icon,
            tsMs = ev.ts,
            silent = silent,
            actions = listOf(AlertActionKind.LISTEN, AlertActionKind.SNOOZE_1H, AlertActionKind.DISMISS),
            category = "sound",
        )
        return offer(alert, ev.ts)
    }

    @Synchronized
    fun ingestVisit(
        visit: FrontDoorVisit,
        hasDoorOpener: Boolean,
        quietHours: QuietHoursConfig,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Boolean {
        val silent = QuietHoursPolicy.shouldMuteDoorbell(quietHours, now)
        val acts = buildList {
            if (hasDoorOpener) add(AlertActionKind.OPEN_DOOR)
            add(AlertActionKind.SNOOZE_1H)
            add(AlertActionKind.DISMISS)
        }
        return offer(
            ActionableAlert(
                id = "visit:${visit.id}",
                title = visit.label,
                subtitle = visit.classification.replaceFirstChar(Char::uppercase),
                icon = visit.icon,
                tsMs = visit.ts,
                silent = silent,
                actions = acts,
                category = "doorbell",
            ),
            visit.ts,
        )
    }

    @Synchronized
    fun ingestBroadcast(
        bc: BroadcastAlert,
        quietHours: QuietHoursConfig,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Boolean {
        val silent = QuietHoursPolicy.shouldMuteIntercom(quietHours, now)
        return offer(
            ActionableAlert(
                id = "bc:${bc.id}",
                title = bc.title,
                subtitle = bc.message,
                icon = bc.icon,
                tsMs = bc.ts,
                silent = silent,
                actions = listOf(AlertActionKind.MARK_DONE, AlertActionKind.DISMISS),
                category = bc.category,
            ),
            bc.ts,
        )
    }

    @Synchronized
    fun ingestOverdueUpkeep(task: UpkeepTask, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (MaintenanceLogPolicy.statusAt(task, nowMs) != MaintenanceStatus.OVERDUE) return false
        return offer(
            ActionableAlert(
                id = "upkeep:${task.id}",
                title = task.title,
                subtitle = MaintenanceLogPolicy.dueSummary(task, nowMs),
                icon = task.resolvedIcon,
                tsMs = nowMs,
                silent = true,
                actions = listOf(AlertActionKind.MARK_DONE, AlertActionKind.SNOOZE_1H, AlertActionKind.DISMISS),
                category = "maintenance",
            ),
            nowMs,
        )
    }

    @Synchronized
    fun applyAction(id: String, action: AlertActionKind, nowMs: Long = System.currentTimeMillis()) {
        when (action) {
            AlertActionKind.SNOOZE_1H -> {
                snoozedUntilMs[id] = nowMs + 3_600_000L
                items.remove(id)
            }
            AlertActionKind.MARK_DONE, AlertActionKind.DISMISS -> items.remove(id)
            AlertActionKind.LISTEN, AlertActionKind.OPEN_DOOR -> Unit
        }
    }

    @Synchronized
    fun active(nowMs: Long = System.currentTimeMillis()): List<ActionableAlert> =
        items.values
            .filter { (snoozedUntilMs[it.id] ?: 0L) <= nowMs }
            .sortedByDescending { it.tsMs }

    @Synchronized
    private fun offer(alert: ActionableAlert, nowMs: Long): Boolean {
        if ((snoozedUntilMs[alert.id] ?: 0L) > nowMs) return false
        if (items.containsKey(alert.id)) return false
        items[alert.id] = alert
        while (items.size > maxItems.coerceAtLeast(1)) {
            val oldest = items.keys.firstOrNull() ?: break
            items.remove(oldest)
        }
        return true
    }
}
