package com.houseconsole.app.assistant

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.MaintenanceTask
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

object HomeAdmin {
    private const val DAY = 86_400_000L

    fun defaultTasks(entities: Map<String, Entity>, config: AppConfig, nowMs: Long, acHours: Double): List<MaintenanceTask> = buildList {
        val ec = config.entities
        if (entities.values.any { it.domain == "climate" && !EntityResolver.isEvEntity(config, it.id) && it.id != ec.poolHeater }) {
            add(MaintenanceTask("ac_filter", "Clean AC filters", "air-filter", 90, nowMs, runtimeHours = 300, acHoursAtDone = acHours))
        }
        if (entities.values.any { it.domain == "binary_sensor" && it.str("device_class") in setOf("smoke", "carbon_monoxide") }) {
            add(MaintenanceTask("smoke_test", "Test smoke alarms", "smoke-detector", 180, nowMs))
        }
        if (listOf(ec.poolPump, ec.poolPh, ec.poolChlorinator, ec.poolWaterTemp).any { it.isNotBlank() }) {
            add(MaintenanceTask("pool_check", "Check pool chemistry & skimmer", "pool", 7, nowMs))
        }
        if (ec.resolvedEvs().isNotEmpty()) add(MaintenanceTask("ev_service", "EV service & tyre check", "car-wrench", 365, nowMs))
        if (ec.pvPower.isNotBlank() || entities.values.any { it.id.contains("solar") || it.id.contains("pv_power") }) {
            add(MaintenanceTask("gutters", "Clear gutters & check panels", "home-roof", 180, nowMs))
        }
        add(MaintenanceTask("dryer_lint", "Clean dryer lint & washer seal", "tumble-dryer", 30, nowMs))
    }

    data class DueTask(val task: MaintenanceTask, val overdueDays: Int, val reason: String)

    fun dueTasks(tasks: List<MaintenanceTask>, nowMs: Long, acHours: Double): List<DueTask> = tasks.mapNotNull { t ->
        val ageDays = ((nowMs - t.lastDoneMs) / DAY).toInt()
        val byTime = ageDays >= t.intervalDays
        val runHours = acHours - t.acHoursAtDone
        val byRuntime = t.runtimeHours > 0 && runHours >= t.runtimeHours
        when {
            byRuntime -> DueTask(t, (ageDays - t.intervalDays).coerceAtLeast(0), "AC has run ${runHours.roundToInt()}h since last done")
            byTime -> DueTask(t, ageDays - t.intervalDays, if (t.lastDoneMs <= 0L) "Never marked done" else "Last done $ageDays days ago")
            else -> null
        }
    }

    fun daysUntilDue(t: MaintenanceTask, nowMs: Long): Int = t.intervalDays - ((nowMs - t.lastDoneMs) / DAY).toInt()

    fun lowBatteries(entities: Map<String, Entity>): List<Entity> = entities.values.filter { e ->
        val dc = e.str("device_class")
        e.available && dc == "battery" && when (e.domain) {
            "sensor" -> (e.state.toDoubleOrNull() ?: 100.0) <= 15.0 && e.str("unit_of_measurement") == "%"
            "binary_sensor" -> e.on
            else -> false
        } && !e.id.contains("phone") && !e.id.contains("pixel") && !e.id.contains("iphone") && !e.id.contains("_ev_")
    }.sortedBy { it.state.toDoubleOrNull() ?: 0.0 }

    fun isAcRunning(entities: Map<String, Entity>, config: AppConfig): Boolean = entities.values.any { e ->
        e.domain == "climate" && e.available && !EntityResolver.isEvEntity(config, e.id) && e.id != config.entities.poolHeater &&
            (e.str("hvac_action")?.let { it in setOf("cooling", "heating", "drying", "fan") }
                ?: (e.state in setOf("cool", "heat", "heat_cool", "auto", "dry")))
    }
}

/* ========================================================================== */
/* 5. COMFORT REFEREE                                                         */
/* ========================================================================== */

class ComfortReferee {
    private val changes = mutableMapOf<String, MutableList<Pair<Long, Double>>>()

    fun observe(prev: Map<String, Entity>, cur: Map<String, Entity>, nowMs: Long, ignoreIds: Set<String>) {
        if (prev.isEmpty()) return
        for ((id, e) in cur) {
            if (e.domain != "climate" || id in ignoreIds) continue
            val newT = e.double("temperature") ?: continue
            val oldT = prev[id]?.double("temperature") ?: continue
            if (abs(newT - oldT) < 0.4) continue
            val list = changes.getOrPut(id) { mutableListOf() }
            list += nowMs to newT
            list.removeAll { nowMs - it.first > 3 * 3_600_000L }
        }
    }

    fun record(id: String, ts: Long, temp: Double) {
        changes.getOrPut(id) { mutableListOf() } += ts to temp
    }

    fun detect(entities: Map<String, Entity>, nowMs: Long): List<FeedItem> = changes.mapNotNull { (id, list) ->
        val recent = list.filter { nowMs - it.first <= 2 * 3_600_000L }.sortedBy { it.first }
        if (recent.size < 4) return@mapNotNull null
        var reversals = 0
        for (i in 2 until recent.size) {
            val d1 = recent[i - 1].second - recent[i - 2].second
            val d2 = recent[i].second - recent[i - 1].second
            if (d1 * d2 < 0) reversals++
        }
        val lo = recent.minOf { it.second }
        val hi = recent.maxOf { it.second }
        if (reversals < 2 || hi - lo < 1.5) return@mapNotNull null
        val e = entities[id] ?: return@mapNotNull null
        val compromise = (Math.round(recent.map { it.second }.average() * 2.0) / 2.0)
        FeedItem(
            id = "comfort:$id:${recent.first().first / 3_600_000L}",
            kind = FeedKind.COMFORT,
            title = "Thermostat tug-of-war on ${e.name}",
            detail = "Changed ${recent.size} times in 2h (${fmtT(lo)}↔${fmtT(hi)}). Settle on ${fmtT(compromise)}?",
            why = "The setpoint keeps flipping between warmer and cooler — usually two people with different comfort. A midpoint keeps both closer to happy.",
            priority = 45,
            icon = "thermometer-lines",
            actions = listOf(
                FeedAction(
                    "Set ${fmtT(compromise)} compromise",
                    listOf(ServiceCallSpec("climate", "set_temperature", id, JsonObject(mapOf("temperature" to JsonPrimitive(compromise))))),
                ),
            ),
        )
    }

    private fun fmtT(t: Double) = if (t % 1.0 == 0.0) "${t.toInt()}°" else "$t°"
}

/* ========================================================================== */
/* 6. WEEKLY DIGEST & ON THIS DAY                                             */
/* ========================================================================== */

object WeeklyDigest {
    data class Digest(
        val id: String,
        val headline: String,
        val savings: Double,
        val handled: Int,
        val lines: List<String>,
        val weekAhead: List<String>,
    )

    fun isWindow(now: ZonedDateTime): Boolean =
        (now.dayOfWeek == DayOfWeek.SUNDAY && now.hour >= 17) || (now.dayOfWeek == DayOfWeek.MONDAY && now.hour < 12)

    fun weekKey(now: ZonedDateTime): String {
        val sunday = if (now.dayOfWeek == DayOfWeek.MONDAY) now.toLocalDate().minusDays(1) else now.toLocalDate()
        return sunday.toString()
    }

    fun build(log: List<AssistantLogEntry>, weekAheadEvents: List<Pair<ZonedDateTime, String>>, now: ZonedDateTime, currency: String = "$"): Digest {
        val since = now.minusDays(7).toInstant().toEpochMilli()
        val week = log.filter { it.ts >= since }
        val savings = week.sumOf { it.savedDollars }
        val handled = week.count { it.kind in setOf("auto", "plan", "accepted") }
        val byKind = week.groupBy { it.kind }
        val thingWord = if (handled == 1) "thing" else "things"
        val lines = buildList {
            if (handled > 0) add("$handled $thingWord handled for the family (${byKind["auto"]?.size ?: 0} automatically)")
            if (savings >= 0.05) add("About $currency${String.format(Locale.US, "%.2f", savings)} saved by timing energy use")
            byKind["anomaly"]?.let { add("${it.size} unusual thing${if (it.size == 1) "" else "s"} caught (${it.take(2).joinToString(", ") { a -> a.title }})") }
            byKind["appliance"]?.let { add("${it.size} appliance cycle${if (it.size == 1) "" else "s"} tracked") }
            byKind["emergency"]?.let { add("${it.size} safety alert${if (it.size == 1) "" else "s"}") }
            if (isEmpty()) add("A quiet week — nothing needed your attention.")
        }
        val ahead = weekAheadEvents.sortedBy { it.first }.take(6).map { (t, s) ->
            "${t.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${formatMinute(t.hour * 60 + t.minute)} · $s"
        }
        val headline = when {
            savings >= 1.0 -> "The house saved you $currency${String.format(Locale.US, "%.2f", savings)} this week"
            handled > 0 -> "The house handled $handled $thingWord this week"
            else -> "Your week at home"
        }
        return Digest("digest:${weekKey(now)}", headline, savings, handled, lines, ahead)
    }

    fun onThisDay(scrapbook: List<Pair<Long, String>>, log: List<AssistantLogEntry>, now: ZonedDateTime): FeedItem? {
        val zone = now.zone
        val md = now.monthValue to now.dayOfMonth
        fun matches(ts: Long): Int? {
            val d = Instant.ofEpochMilli(ts).atZone(zone)
            return if ((d.monthValue to d.dayOfMonth) == md && d.year < now.year) now.year - d.year else null
        }
        val snap = scrapbook.firstNotNullOfOrNull { (ts, label) -> matches(ts)?.let { it to label } }
        val logHit = log.firstNotNullOfOrNull { e -> matches(e.ts)?.let { it to e.title } }
        val (years, what) = snap ?: logHit ?: return null
        return FeedItem(
            id = "onthisday:${now.toLocalDate()}",
            kind = FeedKind.ON_THIS_DAY,
            title = "On this day, $years year${if (years == 1) "" else "s"} ago",
            detail = what,
            why = "A memory from the house's history.",
            priority = 20,
            icon = "calendar-heart",
            severity = "good",
        )
    }
}
