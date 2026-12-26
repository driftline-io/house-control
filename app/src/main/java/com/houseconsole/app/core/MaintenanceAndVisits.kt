package com.houseconsole.app.core

import com.houseconsole.app.doorbell.VisitorSnapshot
import kotlinx.serialization.Serializable

/**
 * #1 Home Maintenance Log & Recurring Chores.
 * Tracks periodic household upkeep with due-soon / overdue status and 1-tap completion.
 */
@Serializable
data class UpkeepTask(
    val id: String,
    val title: String,
    /** "hvac" | "safety" | "plumbing" | "exterior" | "appliance" | "general" */
    val category: String = CAT_GENERAL,
    val intervalDays: Int = 90,
    /** Epoch millis when last completed; 0 = never logged. */
    val lastDoneMs: Long = 0L,
    val notes: String = "",
    val icon: String = "",
) {
    val resolvedIcon: String
        get() = icon.ifBlank { MaintenanceLogPolicy.defaultIconFor(category) }

    companion object {
        const val CAT_HVAC = "hvac"
        const val CAT_SAFETY = "safety"
        const val CAT_PLUMBING = "plumbing"
        const val CAT_EXTERIOR = "exterior"
        const val CAT_APPLIANCE = "appliance"
        const val CAT_GENERAL = "general"
    }
}

enum class MaintenanceStatus(val label: String) {
    OVERDUE("Overdue"),
    DUE_SOON("Due soon"),
    NEVER_DONE("Not logged"),
    OK("On track"),
}

object MaintenanceLogPolicy {
    const val DAY_MS = 86_400_000L

    fun defaultIconFor(category: String): String = when (category.lowercase()) {
        UpkeepTask.CAT_HVAC -> "air-filter"
        UpkeepTask.CAT_SAFETY -> "smoke-detector-variant"
        UpkeepTask.CAT_PLUMBING -> "water-pump"
        UpkeepTask.CAT_EXTERIOR -> "home-roof"
        UpkeepTask.CAT_APPLIANCE -> "washing-machine"
        else -> "wrench-outline"
    }

    fun nextDueMs(task: UpkeepTask): Long? {
        if (task.lastDoneMs <= 0L) return null
        return task.lastDoneMs + task.intervalDays.coerceAtLeast(1) * DAY_MS
    }

    fun daysUntilDue(task: UpkeepTask, nowMs: Long = System.currentTimeMillis()): Int? {
        val due = nextDueMs(task) ?: return null
        val diff = due - nowMs
        return kotlin.math.floor(diff.toDouble() / DAY_MS.toDouble()).toInt()
    }

    fun statusAt(task: UpkeepTask, nowMs: Long = System.currentTimeMillis()): MaintenanceStatus {
        val days = daysUntilDue(task, nowMs) ?: return MaintenanceStatus.NEVER_DONE
        val warnWindow = minOf(7, (task.intervalDays * 0.15).toInt().coerceAtLeast(1))
        return when {
            days < 0 -> MaintenanceStatus.OVERDUE
            days <= warnWindow -> MaintenanceStatus.DUE_SOON
            else -> MaintenanceStatus.OK
        }
    }

    fun dueSummary(task: UpkeepTask, nowMs: Long = System.currentTimeMillis()): String {
        val days = daysUntilDue(task, nowMs) ?: return "Every ${task.intervalDays}d · tap Done to start"
        return when {
            days < -1 -> "Overdue by ${-days} days"
            days == -1 -> "Overdue by 1 day"
            days == 0 -> "Due today"
            days == 1 -> "Due tomorrow"
            else -> "Due in $days days"
        }
    }

    fun markDone(task: UpkeepTask, nowMs: Long = System.currentTimeMillis()): UpkeepTask =
        task.copy(lastDoneMs = nowMs)

    fun sortedByUrgency(
        tasks: List<UpkeepTask>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<UpkeepTask> = tasks.sortedWith(
        compareBy<UpkeepTask> {
            when (statusAt(it, nowMs)) {
                MaintenanceStatus.OVERDUE -> 0
                MaintenanceStatus.DUE_SOON -> 1
                MaintenanceStatus.NEVER_DONE -> 2
                MaintenanceStatus.OK -> 3
            }
        }.thenBy { daysUntilDue(it, nowMs) ?: Int.MAX_VALUE }
            .thenBy { it.title.lowercase() },
    )

    fun defaultStarterTasks(): List<UpkeepTask> = listOf(
        UpkeepTask("maint_hvac", "HVAC / AC filter", UpkeepTask.CAT_HVAC, intervalDays = 90),
        UpkeepTask("maint_smoke", "Smoke alarm battery test", UpkeepTask.CAT_SAFETY, intervalDays = 180),
        UpkeepTask("maint_water", "Water filter cartridge", UpkeepTask.CAT_PLUMBING, intervalDays = 180),
        UpkeepTask("maint_gutters", "Clean roof gutters", UpkeepTask.CAT_EXTERIOR, intervalDays = 180),
        UpkeepTask("maint_washer", "Washer drum clean cycle", UpkeepTask.CAT_APPLIANCE, intervalDays = 30),
    )
}

/**
 * #2 Front Door Visits Timeline.
 * Chronological log of doorbell rings, deliveries, visitors, and driveway arrivals.
 */
@Serializable
data class FrontDoorVisit(
    val id: String,
    val ts: Long,
    val label: String,
    /** "delivery" | "visitor" | "vehicle" | "person" | "motion" */
    val classification: String = KIND_VISITOR,
    val cameraEntity: String = "",
    val snapshotFileName: String = "",
    val answered: Boolean = false,
    val note: String = "",
) {
    val icon: String
        get() = FrontDoorVisitsPolicy.iconFor(classification)

    companion object {
        const val KIND_DELIVERY = "delivery"
        const val KIND_VISITOR = "visitor"
        const val KIND_VEHICLE = "vehicle"
        const val KIND_PERSON = "person"
        const val KIND_MOTION = "motion"
    }
}

object FrontDoorVisitsPolicy {
    const val MAX_VISITS = 50

    fun iconFor(classification: String): String = when (classification.lowercase()) {
        FrontDoorVisit.KIND_DELIVERY -> "package-variant-closed"
        FrontDoorVisit.KIND_VEHICLE -> "car-outline"
        FrontDoorVisit.KIND_PERSON -> "account-outline"
        FrontDoorVisit.KIND_MOTION -> "motion-sensor"
        else -> "doorbell-video"
    }

    /** Infers visit category from doorbell / Frigate / AI classification text. */
    fun classifyFromText(raw: String): String {
        val s = raw.lowercase()
        return when {
            s.contains("deliver") || s.contains("package") || s.contains("parcel") ||
                s.contains("courier") || s.contains("fedex") || s.contains("ups") ||
                s.contains("amazon") || s.contains("post") -> FrontDoorVisit.KIND_DELIVERY
            s.contains("car") || s.contains("vehicle") || s.contains("truck") ||
                s.contains("van") || s.contains("driveway") -> FrontDoorVisit.KIND_VEHICLE
            s.contains("ring") || s.contains("doorbell") || s.contains("visitor") ->
                FrontDoorVisit.KIND_VISITOR
            s.contains("person") || s.contains("human") -> FrontDoorVisit.KIND_PERSON
            s.contains("motion") -> FrontDoorVisit.KIND_MOTION
            else -> FrontDoorVisit.KIND_VISITOR
        }
    }

    fun fromSnapshot(
        snapshot: VisitorSnapshot,
        answered: Boolean = false,
        note: String = "",
    ): FrontDoorVisit = FrontDoorVisit(
        id = snapshot.id,
        ts = snapshot.ts,
        label = snapshot.label.ifBlank { "Doorbell ring" },
        classification = classifyFromText("$note ${snapshot.label}"),
        cameraEntity = snapshot.cameraEntity,
        snapshotFileName = snapshot.fileName,
        answered = answered,
        note = note,
    )

    fun filterByKind(visits: List<FrontDoorVisit>, kind: String): List<FrontDoorVisit> =
        if (kind.isBlank() || kind.equals("all", ignoreCase = true)) {
            visits.sortedByDescending { it.ts }
        } else {
            visits.filter { it.classification.equals(kind, ignoreCase = true) }.sortedByDescending { it.ts }
        }

    fun mergeVisits(
        existing: List<FrontDoorVisit>,
        incoming: List<FrontDoorVisit>,
        maxKeep: Int = MAX_VISITS,
    ): List<FrontDoorVisit> {
        val byId = LinkedHashMap<String, FrontDoorVisit>()
        (existing + incoming).forEach { v ->
            if (v.id.isBlank()) return@forEach
            val prev = byId[v.id]
            byId[v.id] = if (prev == null) v else v.copy(
                answered = prev.answered || v.answered,
                note = v.note.ifBlank { prev.note },
                snapshotFileName = v.snapshotFileName.ifBlank { prev.snapshotFileName },
            )
        }
        return byId.values.sortedByDescending { it.ts }.take(maxKeep.coerceAtLeast(1))
    }

    fun formatRelativeAge(ts: Long, nowMs: Long = System.currentTimeMillis()): String {
        val diffMin = ((nowMs - ts) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 1L -> "Just now"
            diffMin < 60L -> "${diffMin}m ago"
            diffMin < 1_440L -> "${diffMin / 60L}h ago"
            else -> "${diffMin / 1_440L}d ago"
        }
    }
}
