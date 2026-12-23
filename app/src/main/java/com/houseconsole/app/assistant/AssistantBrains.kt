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

/* ========================================================================== */
/* SHARED TIME HELPERS                                                        */
/* ========================================================================== */

internal fun minuteOfDay(ms: Long, zone: ZoneId): Int = Instant.ofEpochMilli(ms).atZone(zone).let { it.hour * 60 + it.minute }
internal fun localDate(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
internal fun isWeekend(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY

fun formatMinute(min: Int): String {
    val m = ((min % 1440) + 1440) % 1440
    val h = m / 60
    val mm = m % 60
    val h12 = if (h % 12 == 0) 12 else h % 12
    return if (mm == 0) "$h12${if (h < 12) "am" else "pm"}" else String.format(Locale.US, "%d:%02d%s", h12, mm, if (h < 12) "am" else "pm")
}

/** A learned typical time of day (median minute) with its usual spread and how many days it's based on. */
data class Typical(val minuteOfDay: Int, val spreadMin: Int, val samples: Int)

internal fun typicalOf(minutes: List<Int>, minSamples: Int = 3): Typical? {
    if (minutes.size < minSamples) return null
    val sorted = minutes.sorted()
    val median = sorted[sorted.size / 2]
    val mad = sorted.map { abs(it - median) }.sorted()[sorted.size / 2]
    return Typical(median, mad.coerceAtLeast(5), sorted.size)
}

/* ========================================================================== */
/* 1. ROUTINE MEMORY                                                          */
/* ========================================================================== */

@Serializable
data class PresenceEvent(val ts: Long, val arrive: Boolean)

@Serializable
data class MemoryState(
    val presence: Map<String, List<PresenceEvent>> = emptyMap(),
    val names: Map<String, String> = emptyMap(),
    /** local date ISO -> first morning activity ms. */
    val wakeByDate: Map<String, Long> = emptyMap(),
    /** night (evening date ISO) -> last "all lights off" ms. */
    val bedByNight: Map<String, Long> = emptyMap(),
    /** area id -> last activity ms (light switched on / motion). */
    val areaActivity: Map<String, Long> = emptyMap(),
    val bootstrappedAt: Long = 0L,
)

/**
 * The house's long-term memory of the family: when each person usually leaves and comes home,
 * when the household wakes and goes to bed, and when each room was last used.
 * Learned live from the entity stream and bootstrapped from Home Assistant history.
 */
class RoutineMemory(var state: MemoryState = MemoryState()) {
    private val keepMs = 60L * 24 * 3_600_000L

    fun observe(prev: Map<String, Entity>, cur: Map<String, Entity>, areaOf: Map<String, String>, nowMs: Long, zone: ZoneId) {
        if (prev.isEmpty()) return
        var s = state
        val nowZ = Instant.ofEpochMilli(nowMs).atZone(zone)
        val today = nowZ.toLocalDate()
        var lightTurnedOn = false
        var motionOn = false
        var anyLightTurnedOff = false
        val activeAreas = mutableSetOf<String>()

        for ((id, e) in cur) {
            val old = prev[id] ?: continue
            if (old.state == e.state) continue
            when (e.domain) {
                "person" -> {
                    val wasHome = old.state.equals("home", true)
                    val isHome = e.state.equals("home", true)
                    if (wasHome != isHome && old.available && e.available) {
                        val list = (s.presence[id].orEmpty() + PresenceEvent(nowMs, isHome)).filter { nowMs - it.ts < keepMs }
                        s = s.copy(presence = s.presence + (id to list), names = s.names + (id to e.name))
                    }
                }
                "light" -> if (!e.attrs.containsKey("entity_id")) {
                    if (e.on && !old.on) {
                        lightTurnedOn = true
                        areaOf[id]?.let { activeAreas += it }
                    } else if (!e.on && old.on) anyLightTurnedOff = true
                }
                "binary_sensor" -> {
                    val dc = e.str("device_class")?.lowercase()
                    if (dc in setOf("motion", "occupancy", "presence") && e.on && !old.on) {
                        motionOn = true
                        areaOf[id]?.let { activeAreas += it }
                    }
                }
            }
        }

        if (activeAreas.isNotEmpty()) s = s.copy(areaActivity = s.areaActivity + activeAreas.associateWith { nowMs })

        val minute = nowZ.hour * 60 + nowZ.minute
        if ((lightTurnedOn || motionOn) && minute in (4 * 60 + 30)..(11 * 60) && today.toString() !in s.wakeByDate) {
            s = s.copy(wakeByDate = (s.wakeByDate + (today.toString() to nowMs)).entries.sortedBy { it.key }.takeLast(45).associate { it.key to it.value })
        }
        if (anyLightTurnedOff && (minute >= 20 * 60 || minute < 3 * 60)) {
            val allOff = cur.values.none { it.domain == "light" && it.on && !it.attrs.containsKey("entity_id") }
            if (allOff) {
                val night = if (minute < 3 * 60) today.minusDays(1) else today
                s = s.copy(bedByNight = (s.bedByNight + (night.toString() to nowMs)).entries.sortedBy { it.key }.takeLast(45).associate { it.key to it.value })
            }
        }
        state = s
    }

    /** Ingests one person's HA history (entries with "s" state and "lu"/"lc" seconds). */
    fun ingestHistory(personId: String, name: String, entries: List<JsonObject>, nowMs: Long) {
        val events = mutableListOf<PresenceEvent>()
        var lastHome: Boolean? = null
        for (o in entries) {
            val st = (o["s"] as? JsonPrimitive)?.content ?: continue
            if (st in setOf("unknown", "unavailable")) continue
            val sec = (o["lu"] as? JsonPrimitive)?.doubleOrNull ?: (o["lc"] as? JsonPrimitive)?.doubleOrNull ?: continue
            val home = st.equals("home", true)
            if (lastHome != null && home != lastHome) events += PresenceEvent((sec * 1000.0).toLong(), home)
            lastHome = home
        }
        val merged = (state.presence[personId].orEmpty() + events)
            .distinctBy { it.ts / 60_000L }
            .sortedBy { it.ts }
            .filter { nowMs - it.ts < keepMs }
        state = state.copy(presence = state.presence + (personId to merged), names = state.names + (personId to name))
    }

    private fun perDay(personId: String, arrive: Boolean, zone: ZoneId, today: LocalDate, weekend: Boolean, window: IntRange): List<Int> =
        state.presence[personId].orEmpty()
            .filter { it.arrive == arrive }
            .groupBy { localDate(it.ts, zone) }
            .filterKeys { it != today && isWeekend(it) == weekend }
            .mapNotNull { (_, evs) -> evs.sortedBy { it.ts }.map { minuteOfDay(it.ts, zone) }.firstOrNull { it in window } }

    /** Usual afternoon/evening return home (first arrival after 11am). */
    fun typicalArrival(personId: String, weekend: Boolean, zone: ZoneId, today: LocalDate): Typical? =
        typicalOf(perDay(personId, true, zone, today, weekend, (11 * 60)..(23 * 60 + 59)))

    /** Usual morning departure (first departure 5am–noon). */
    fun typicalDeparture(personId: String, weekend: Boolean, zone: ZoneId, today: LocalDate): Typical? =
        typicalOf(perDay(personId, false, zone, today, weekend, (5 * 60)..(12 * 60)))

    fun typicalWake(zone: ZoneId): Typical? = typicalOf(state.wakeByDate.values.map { minuteOfDay(it, zone) })

    fun typicalBedtime(zone: ZoneId): Typical? = typicalOf(state.bedByNight.values.map {
        val m = minuteOfDay(it, zone)
        if (m < 12 * 60) m + 1440 else m // after-midnight bedtimes sort after evening ones
    })?.let { it.copy(minuteOfDay = it.minuteOfDay % 1440) }

    fun eventsToday(personId: String, arrive: Boolean, zone: ZoneId, today: LocalDate): List<Long> =
        state.presence[personId].orEmpty().filter { it.arrive == arrive && localDate(it.ts, zone) == today }.map { it.ts }

    fun lastAreaActivity(areaId: String): Long? = state.areaActivity[areaId]
}

/* ========================================================================== */
/* 2. FAMILY RHYTHM & WELLBEING                                               */
/* ========================================================================== */

data class PersonRhythm(
    val personId: String,
    val name: String,
    val home: Boolean,
    val usualLeave: Typical?,
    val usualArrive: Typical?,
    val leftToday: Long?,
    val arrivedToday: Long?,
    val status: String, // "home", "away", "on_track", "late", "learning"
    val lateByMin: Int = 0,
    val notifyService: String? = null,
)

object FamilyRhythm {

    /** The companion-app notify service for a person (notify.mobile_app_<tracker>), if they have a GPS phone tracker. */
    fun notifyServiceFor(person: Entity, entities: Map<String, Entity>): String? {
        val trackers = person.strings("device_trackers").ifEmpty { listOfNotNull(person.str("source")) }
        return trackers.firstOrNull { tid ->
            val t = entities[tid]
            tid.startsWith("device_tracker.") && (t == null || t.str("source_type") == "gps" || t.str("source_type") == null)
        }?.let { "mobile_app_" + it.substringAfter('.') }
    }

    fun build(memory: RoutineMemory, entities: Map<String, Entity>, now: ZonedDateTime): List<PersonRhythm> {
        val zone = now.zone
        val today = now.toLocalDate()
        val weekend = isWeekend(today)
        val nowMin = now.hour * 60 + now.minute
        return EntityResolver.people(entities).map { p ->
            val home = p.state.equals("home", true)
            val leave = memory.typicalDeparture(p.id, weekend, zone, today)
            val arrive = memory.typicalArrival(p.id, weekend, zone, today)
            val left = memory.eventsToday(p.id, false, zone, today).maxOrNull()
            val arrived = memory.eventsToday(p.id, true, zone, today).filter { minuteOfDay(it, zone) >= 11 * 60 }.maxOrNull()
            var late = 0
            val status = when {
                arrive == null && leave == null -> if (home) "home" else "learning"
                home -> "home"
                arrive != null && left != null && arrived == null && arrive.samples >= 4 &&
                    nowMin > arrive.minuteOfDay + maxOf(30, 2 * arrive.spreadMin) &&
                    nowMin < arrive.minuteOfDay + 240 -> {
                    late = nowMin - arrive.minuteOfDay
                    "late"
                }
                arrive != null && nowMin < arrive.minuteOfDay + maxOf(30, 2 * arrive.spreadMin) -> "on_track"
                else -> "away"
            }
            PersonRhythm(p.id, p.name, home, leave, arrive, left, arrived, status, late, notifyServiceFor(p, entities))
        }
    }

    fun deviations(rhythms: List<PersonRhythm>, now: ZonedDateTime, ownerPersonId: String?): List<FeedItem> =
        rhythms.filter { it.status == "late" && it.personId != ownerPersonId }.map { r ->
            val usual = formatMinute(r.usualArrive!!.minuteOfDay)
            val msg = "Hi ${r.name.substringBefore(' ')}, just checking you're OK — you're usually home by $usual."
            FeedItem(
                id = "rhythm_late:${r.personId}:${now.toLocalDate()}",
                kind = FeedKind.RHYTHM,
                title = "${r.name} isn't home yet",
                detail = "Usually home by $usual on ${if (isWeekend(now.toLocalDate())) "weekends" else "weekdays"} · ${r.lateByMin}m later than usual.",
                why = "Learned from ${r.usualArrive.samples} days of arrivals (usual spread ±${r.usualArrive.spreadMin}m). ${r.name} left home today and hasn't returned.",
                priority = 90,
                icon = "account-clock",
                severity = "warn",
                actions = listOfNotNull(
                    r.notifyService?.let { FeedAction("Message ${r.name.substringBefore(' ')}", handler = "message_person:$it|$msg") },
                    FeedAction("Family rhythm", handler = "open:rhythm"),
                ),
                notify = true,
            )
        }

    /** "No activity yet" check-ins for opted-in rooms (e.g. an elderly relative's room) after the chosen hour. */
    fun wellbeing(
        entities: Map<String, Entity>,
        config: AppConfig,
        areas: List<Area>,
        areaOf: Map<String, String>,
        memory: RoutineMemory,
        now: ZonedDateTime,
    ): List<FeedItem> {
        val ec = config.entities
        if (ec.wellbeingAreas.isEmpty()) return emptyList()
        if (now.hour < ec.wellbeingByHour || now.hour >= 15) return emptyList()
        val startOfDay = now.toLocalDate().atStartOfDay(now.zone).plusHours(4).toInstant().toEpochMilli()
        val areaNames = areas.associate { it.id to it.name }
        return ec.wellbeingAreas.mapNotNull { aId ->
            val roomIds = areaOf.filterValues { it == aId }.keys
            val liveActive = roomIds.any { id ->
                val e = entities[id] ?: return@any false
                val recent = (e.lastChanged * 1000.0).toLong() >= startOfDay
                when (e.domain) {
                    "light" -> e.on || recent
                    "binary_sensor" -> e.str("device_class")?.lowercase() in setOf("motion", "occupancy", "presence", "door") && (e.on || recent)
                    "media_player" -> e.state == "playing"
                    else -> false
                }
            }
            val remembered = (memory.lastAreaActivity(aId) ?: 0L) >= startOfDay
            if (liveActive || remembered) return@mapNotNull null
            val name = areaNames[aId] ?: aId
            val speaker = EntityResolver.intercomSpeakers(config, entities).firstOrNull { areaOf[it.id] == aId }
            FeedItem(
                id = "wellbeing:$aId:${now.toLocalDate()}",
                kind = FeedKind.WELLBEING,
                title = "No activity in $name yet",
                detail = "Nothing has moved in $name since 4am — it's past ${formatMinute(ec.wellbeingByHour * 60)}.",
                why = "You asked the house to check on $name each morning. No lights, motion, doors or media there today.",
                priority = 92,
                icon = "heart-pulse",
                severity = "warn",
                actions = listOfNotNull(
                    speaker?.let { FeedAction("Say good morning", handler = "announce_area:$aId|Good morning! Just checking in — hope you're well.") },
                ),
                notify = true,
            )
        }
    }
}

/* ========================================================================== */
/* 3. HABIT PREDICTOR (THE ONE BUTTON)                                        */
/* ========================================================================== */

@Serializable
data class HabitEvent(
    val key: String,
    val domain: String,
    val service: String,
    val entityId: String,
    val dataJson: String = "{}",
    val ts: Long,
    val minuteOfDay: Int,
    val weekend: Boolean,
    val areaId: String? = null,
    val home: Boolean = true,
)

@Serializable
data class HabitState(val events: List<HabitEvent> = emptyList())

class HabitPredictor(var state: HabitState = HabitState()) {
    companion object {
        private val LEARN_DOMAINS = setOf("light", "switch", "fan", "cover", "climate", "media_player", "scene", "script", "lock", "input_boolean", "vacuum")
        private val SKIP_SERVICES = setOf("unlock", "open", "toggle", "set_temperature_range")
        const val THRESHOLD = 1.6
        /** Require the same action on at least 3 distinct calendar days before calling it a habit. */
        const val MIN_DISTINCT_DAYS = 3
        /** Rapid tweaks on the same entity within this window collapse to only the final settled action. */
        private const val BURST_COLLAPSE_MS = 15 * 60_000L
    }

    fun record(domain: String, service: String, entityId: String, data: JsonObject, nowMs: Long, zone: ZoneId, areaId: String?, home: Boolean) {
        if (domain !in LEARN_DOMAINS || service in SKIP_SERVICES) return
        if (domain == "lock" && service != "lock") return
        if (data.containsKey("flash")) return
        val d = localDate(nowMs, zone)
        val cleaned = JsonObject(data.filterKeys { it != "entity_id" })
        val key = "$domain.$service|$entityId"
        val ev = HabitEvent(key, domain, service, entityId, cleaned.toString(), nowMs, minuteOfDay(nowMs, zone), isWeekend(d), areaId, home)
        // Collapse rapid tweaks/reversals on the same entity within 15m so only the final settled state is learned.
        val kept = state.events.filterNot { it.entityId == entityId && abs(nowMs - it.ts) < BURST_COLLAPSE_MS }
        state = HabitState((kept + ev).filter { nowMs - it.ts < 60L * 24 * 3_600_000L }.takeLast(800))
    }

    private fun satisfied(ev: HabitEvent, e: Entity?): Boolean {
        e ?: return true
        if (!e.available) return true
        return when (ev.service) {
            "turn_on" -> e.on || (e.domain == "climate" && e.state != "off")
            "turn_off" -> !e.on && e.state != "playing"
            "open_cover" -> e.state == "open" || (e.int("current_position") ?: 0) >= 95
            "close_cover" -> e.state == "closed" || (e.int("current_position") ?: 100) <= 5
            "lock" -> e.state == "locked"
            "media_pause" -> e.state != "playing"
            "media_play" -> e.state == "playing"
            "set_hvac_mode" -> runCatching { kotlinx.serialization.json.Json.parseToJsonElement(ev.dataJson) as JsonObject }.getOrNull()
                ?.let { (it["hvac_mode"] as? JsonPrimitive)?.content == e.state } ?: false
            else -> false
        }
    }

    fun labelFor(ev: HabitEvent, e: Entity?): Pair<String, String> {
        val n = e?.name ?: ev.entityId.substringAfter('.').replace('_', ' ')
        val data = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(ev.dataJson) as JsonObject }.getOrNull()
        return when (ev.domain to ev.service) {
            "light" to "turn_on" -> "$n on" to "lightbulb-on"
            "light" to "turn_off" -> "$n off" to "lightbulb-off-outline"
            "cover" to "open_cover" -> "Open $n" to "blinds-open"
            "cover" to "close_cover" -> "Close $n" to "blinds"
            "cover" to "set_cover_position" -> "$n to ${(data?.get("position") as? JsonPrimitive)?.content ?: ""}%" to "blinds"
            "climate" to "set_temperature" -> "$n to ${(data?.get("temperature") as? JsonPrimitive)?.content ?: ""}°" to "air-conditioner"
            "climate" to "set_hvac_mode" -> "$n ${(data?.get("hvac_mode") as? JsonPrimitive)?.content ?: ""}" to "air-conditioner"
            "lock" to "lock" -> "Lock $n" to "lock"
            "media_player" to "media_pause" -> "Pause $n" to "pause"
            "media_player" to "media_play" -> "Play $n" to "play"
            "scene" to "turn_on", "script" to "turn_on" -> n to "palette"
            "vacuum" to "start" -> "Start $n" to "robot-vacuum"
            else -> when (ev.service) {
                "toggle" -> "Toggle $n" to "gesture-tap"
                "turn_on" -> "$n on" to "power"
                "turn_off" -> "$n off" to "power"
                else -> "$n" to "gesture-tap"
            }
        }
    }

    fun predict(
        now: ZonedDateTime,
        entities: Map<String, Entity>,
        areaId: String?,
        home: Boolean,
        ruleCandidates: List<OneButtonSuggestion> = emptyList(),
        dismissedKeys: Set<String> = emptySet(),
    ): OneButtonSuggestion? {
        val nowMs = now.toInstant().toEpochMilli()
        val nowMin = now.hour * 60 + now.minute
        val weekend = isWeekend(now.toLocalDate())
        val zone = now.zone
        val recentlyDone = state.events.filter { nowMs - it.ts < 20 * 60_000L }.map { it.key }.toSet()

        // 1. Collapse rapid bursts on the same entity (within 20m) to ONLY the final settled action
        //    (fixes historical dimmer drags & Undo reversals followed by turn_off).
        val settled = mutableListOf<HabitEvent>()
        val byEntitySorted = state.events
            .filter { it.service !in SKIP_SERVICES }
            .sortedBy { it.ts }
            .groupBy { it.entityId }
        for ((_, list) in byEntitySorted) {
            var current: HabitEvent? = null
            for (ev in list) {
                val prev = current
                if (prev != null && ev.ts - prev.ts > 20 * 60_000L) {
                    settled += prev
                }
                current = ev
            }
            if (current != null) settled += current
        }

        // 2. Score each (key, calendarDay) at most once per day so single-night bursts can never look like a habit.
        val perDayWeight = mutableMapOf<String, MutableMap<LocalDate, Double>>()
        val latest = mutableMapOf<String, HabitEvent>()
        for (ev in settled) {
            if (nowMs - ev.ts < 10 * 60_000L) continue
            var dMin = abs(ev.minuteOfDay - nowMin)
            if (dMin > 720) dMin = 1440 - dMin
            if (dMin > 120) continue
            val timeW = exp(-(dMin * dMin) / (2.0 * 40.0 * 40.0))
            val dayW = if (ev.weekend == weekend) 1.0 else 0.5
            val ageDays = (nowMs - ev.ts) / 86_400_000.0
            val recency = exp(-ageDays / 21.0)
            val roomW = if (areaId != null && ev.areaId == areaId) 1.3 else 1.0
            val homeW = if (ev.home == home) 1.0 else 0.3
            val w = timeW * dayW * recency * roomW * homeW
            val day = localDate(ev.ts, zone)
            val days = perDayWeight.getOrPut(ev.key) { mutableMapOf() }
            if ((days[day] ?: 0.0) < w) days[day] = w
            if ((latest[ev.key]?.ts ?: 0L) < ev.ts) latest[ev.key] = ev
        }

        // 3. Pick the SINGLE dominant action per entity BEFORE checking `satisfied(...)`:
        //    if the user usually turns a light OFF around 9pm and it's already OFF, NEVER fall back
        //    to suggesting the opposite (`turn_on`)!
        val scoredKeys = perDayWeight.mapNotNull { (k, dayMap) ->
            val ev = latest[k] ?: return@mapNotNull null
            Triple(ev, dayMap.values.sum(), dayMap.size)
        }
        val habitBest = scoredKeys
            .groupBy { it.first.entityId }
            .values
            .mapNotNull { candidatesForEntity ->
                val dominant = candidatesForEntity.maxByOrNull { it.second } ?: return@mapNotNull null
                val (ev, score, distinctDays) = dominant
                if (distinctDays < MIN_DISTINCT_DAYS || score < THRESHOLD) return@mapNotNull null
                if (ev.key in recentlyDone || ev.key in dismissedKeys) return@mapNotNull null
                if (satisfied(ev, entities[ev.entityId])) return@mapNotNull null
                val (label, icon) = labelFor(ev, entities[ev.entityId])
                val data = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(ev.dataJson) as JsonObject }.getOrDefault(JsonObject(emptyMap()))
                OneButtonSuggestion(
                    key = ev.key,
                    label = label,
                    icon = icon,
                    calls = listOf(ServiceCallSpec(ev.domain, ev.service, ev.entityId, data)),
                    confidence = score,
                    reason = "You usually do this around ${formatMinute(ev.minuteOfDay)}${if (ev.weekend) " on weekends" else ""}.",
                )
            }
            .maxByOrNull { it.confidence }
        val ruleBest = ruleCandidates.filter { it.key !in dismissedKeys }.maxByOrNull { it.confidence }
        return listOfNotNull(habitBest, ruleBest).maxByOrNull { it.confidence }
    }
}

/**
 * Builds a transparent, human-readable summary + full per-device action list for multi-action
 * OneButton suggestions (like Goodnight) so the user always sees which lights, locks, covers,
 * or players tapping "Do it" will change.
 */
internal fun summarizeOneButtonActions(
    calls: List<ServiceCallSpec>,
    entities: Map<String, Entity>,
): Pair<String, List<String>> {
    fun nameOf(id: String): String =
        entities[id]?.name?.takeIf { it.isNotBlank() }
            ?: id.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() }

    val lightsOff = calls.filter { it.domain == "light" && it.service == "turn_off" }.map { nameOf(it.entityId) }.distinct()
    val locks = calls.filter { it.domain == "lock" && it.service == "lock" }.map { nameOf(it.entityId) }.distinct()
    val covers = calls.filter { it.domain == "cover" && it.service == "close_cover" }.map { nameOf(it.entityId) }.distinct()
    val media = calls.filter { it.domain == "media_player" && it.service == "media_pause" }.map { nameOf(it.entityId) }.distinct()
    val climates = calls.filter { it.domain == "climate" }.map { nameOf(it.entityId) }.distinct()

    fun formatList(names: List<String>, maxInline: Int = 3): String =
        if (names.size <= maxInline) names.joinToString(", ")
        else "${names.take(maxInline).joinToString(", ")} +${names.size - maxInline} more"

    val parts = mutableListOf<String>()
    if (lightsOff.isNotEmpty()) parts += "Turns off ${formatList(lightsOff)}"
    if (locks.isNotEmpty()) parts += "Locks ${formatList(locks, 2)}"
    if (covers.isNotEmpty()) parts += "Closes ${formatList(covers, 2)}"
    if (media.isNotEmpty()) parts += "Pauses ${formatList(media, 2)}"
    if (climates.isNotEmpty()) parts += "Turns off ${formatList(climates, 2)}"

    val details = buildList {
        lightsOff.forEach { add("Turn off $it") }
        locks.forEach { add("Lock $it") }
        covers.forEach { add("Close $it") }
        media.forEach { add("Pause $it") }
        climates.forEach { add("Turn off $it") }
    }
    val summary = parts.joinToString(" · ").ifBlank { "Turns off active bedtime devices." }
    return summary to details
}

/* ========================================================================== */
/* 4. HOME ADMIN BRAIN                                                        */
/* ========================================================================== */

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
