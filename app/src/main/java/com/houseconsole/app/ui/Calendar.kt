package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val AU get() = Locale.getDefault()
private val NOW_RED = Color(0xFFD93832)

private val CAL_PALETTE = listOf(
    Color(0xFF588DFF), Color(0xFF06B6D4), Color(0xFFDF840C),
    Color(0xFF6C5CE0), Color(0xFFCE4D69), Color(0xFF13A46D),
    Color(0xFFF97316), Color(0xFFD93832), Color(0xFF84CC16),
)

data class Cal(val id: String, val label: String, val color: Color)

/** Turns raw HA calendar names (often full Google email addresses) into crisp short labels. */
private fun shortCalendarLabel(raw: String, peopleNames: List<String>): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return "Calendar"
    if ('@' in trimmed) {
        val local = trimmed.substringBefore('@').lowercase()
        val matchedPerson = peopleNames.firstOrNull { p ->
            val first = p.substringBefore(' ').lowercase()
            first.length >= 2 && local.startsWith(first)
        }
        if (matchedPerson != null) return matchedPerson.substringBefore(' ')
        val token = local.split('.', '_', '-', ' ').firstOrNull { it.isNotBlank() } ?: local
        return token.replaceFirstChar(Char::uppercase)
    }
    return trimmed
}

/** Auto-discovers all Home Assistant `calendar.*` entities and assigns deterministic accent colors. */
fun discoveredCalendars(entities: Map<String, com.houseconsole.app.ha.Entity>): List<Cal> {
    val peopleNames = com.houseconsole.app.core.EntityResolver.people(entities).map { it.name }
    return com.houseconsole.app.core.EntityResolver.calendars(entities).mapIndexed { i, e ->
        Cal(e.id, shortCalendarLabel(e.name, peopleNames), CAL_PALETTE[i % CAL_PALETTE.size])
    }
}

data class Event(
    val cal: Cal,
    val summary: String,
    val allDay: Boolean,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val location: String,
    val sharedCals: List<Cal> = listOf(cal),
)

/**
 * Merges identical events shared across multiple family calendars into a single [Event]
 * whose [Event.sharedCals] carries every attendee's color & label (split-color stripe).
 */
fun deduplicateSharedEvents(events: List<Event>): List<Event> {
    if (events.size <= 1) return events
    val grouped = LinkedHashMap<String, MutableList<Event>>()
    for (e in events) {
        val key = "${e.summary.trim().lowercase()}|${e.allDay}|${e.start.toInstant().epochSecond}|${e.end.toInstant().epochSecond}"
        grouped.getOrPut(key) { mutableListOf() }.add(e)
    }
    return grouped.values.map { list ->
        val primary = list.first()
        val cals = list.flatMap { it.sharedCals }.distinctBy { it.id }
        val loc = list.firstOrNull { it.location.isNotBlank() }?.location ?: primary.location
        primary.copy(location = loc, sharedCals = cals)
    }
}

fun parseEvents(cal: Cal, json: JsonElement, zone: ZoneId = ZoneId.systemDefault()): List<Event> = (json as? JsonArray).orEmpty().mapNotNull { e ->
    runCatching {
        val o = e as? JsonObject ?: return@mapNotNull null
        fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
        val s = o["start"] as? JsonObject ?: return@mapNotNull null; val en = o["end"] as? JsonObject
        val allDay = s.s("dateTime") == null
        val start = if (allDay) {
            LocalDate.parse(s.s("date") ?: return@mapNotNull null).atStartOfDay(zone)
        } else {
            ZonedDateTime.parse(s.s("dateTime") ?: return@mapNotNull null).withZoneSameInstant(zone)
        }
        val end = if (allDay) {
            en?.s("date")?.let { LocalDate.parse(it).atStartOfDay(zone) } ?: start.plusDays(1)
        } else {
            en?.s("dateTime")?.let { ZonedDateTime.parse(it).withZoneSameInstant(zone) } ?: start
        }
        Event(cal, o.s("summary")?.ifBlank { "Untitled" } ?: "Untitled", allDay, start, end, o.s("location").orEmpty())
    }.getOrNull()
}

private val CAL_CLOCK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", AU)
private val CAL_DAY_NAME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE", AU)
private val CAL_MONTH_NAME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", AU)
private val CAL_DAY_SHORT_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", AU)
private val CAL_FULL_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", AU)
private val CAL_MONTH_YEAR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", AU)
private val CAL_SHORT_MONTH_YEAR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM yyyy", AU)
private val CAL_DAY_SHORT_MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", AU)
private val CAL_DAY_SHORT_MONTH_YEAR_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", AU)
private val CAL_WEEKDAY_DAY_MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", AU)
private val CAL_WEEKDAY_FULL_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", AU)
private val CAL_PICKER_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy", AU)
private val CAL_ISO_LOCAL_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US)

private fun clock(t: ZonedDateTime) = CAL_CLOCK_FMT.format(t).uppercase().replace(":00 ", ":00 ")
private fun shortTime(t: ZonedDateTime): String {
    val h = if (t.hour % 12 == 0) 12 else t.hour % 12
    val ampm = if (t.hour < 12) "am" else "pm"
    return if (t.minute == 0) "$h$ampm" else "$h:%02d$ampm".format(t.minute)
}
private fun hourLabel(hour: Int): String = when {
    hour == 0 || hour == 24 -> "12am"
    hour < 12 -> "${hour}am"
    hour == 12 -> "12pm"
    else -> "${hour - 12}pm"
}
fun timeRange(e: Event) = if (e.allDay) "All day" else "${shortTime(e.start)} – ${shortTime(e.end)}"

/** Events for a range, from each calendar through HA's REST API. */
suspend fun loadEvents(cals: List<Cal>, from: ZonedDateTime, to: ZonedDateTime, rest: suspend (String) -> JsonElement): List<Event> =
    cals.flatMap { c -> runCatching { parseEvents(c, rest("calendars/${c.id}?start=${from.toInstant()}&end=${to.toInstant()}"), from.zone) }.getOrDefault(emptyList()) }
        .sortedWith(compareBy({ !it.allDay }, { it.start }))

/** In-memory cache so scrolling AgendaCard off-screen or switching tabs never flashes skeletons or refetches needlessly. */
private object CalendarCache {
    private const val TTL_MS = 5 * 60_000L
    var agendaDay: LocalDate? = null
    var agendaAtMs: Long = 0L
    var agendaEvents: List<Event>? = null
    val monthEvents = mutableMapOf<LocalDate, Pair<Long, List<Event>>>()

    fun agendaFor(today: LocalDate): List<Event>? = if (agendaDay == today) agendaEvents else null
    fun agendaRemainingMs(today: LocalDate): Long {
        if (agendaDay != today || agendaEvents == null) return 0L
        return (TTL_MS - (System.currentTimeMillis() - agendaAtMs)).coerceAtLeast(0L)
    }
    fun putAgenda(today: LocalDate, list: List<Event>) {
        agendaDay = today
        agendaAtMs = System.currentTimeMillis()
        agendaEvents = list
    }

    fun monthFor(month: LocalDate): List<Event>? = monthEvents[month]?.second
    fun monthFresh(month: LocalDate): Boolean = monthEvents[month]?.let { System.currentTimeMillis() - it.first < TTL_MS } == true
    fun putMonth(month: LocalDate, list: List<Event>) {
        monthEvents[month] = System.currentTimeMillis() to list
    }
    fun invalidate() {
        agendaAtMs = 0L
        monthEvents.clear()
    }
}

/** The Overview agenda (family-card.js): today's date large, today's events left to come (one row per event, with everyone it's for), a strip of who's busy. */
@Composable
fun AgendaCard(
    rest: suspend (String) -> JsonElement,
    online: Boolean = true,
    entities: Map<String, com.houseconsole.app.ha.Entity> = emptyMap(),
    onOpen: () -> Unit,
) {
    val t = LocalWc.current
    val viewerZone = LocalHomeZone.current
    val cals = remember(entities.keys) { discoveredCalendars(entities) }
    if (cals.isEmpty()) return
    val now = ZonedDateTime.now(viewerZone)
    val today = now.toLocalDate()
    val todayStart = today.atStartOfDay(viewerZone)
    val tomorrow = today.plusDays(1)
    val tomorrowStart = tomorrow.atStartOfDay(viewerZone)
    val tomorrowEnd = tomorrow.plusDays(1).atStartOfDay(viewerZone)
    var events by remember { mutableStateOf(CalendarCache.agendaFor(today)) }
    LaunchedEffect(online, cals, viewerZone) {
        if (!online || cals.isEmpty()) return@LaunchedEffect
        val wait = CalendarCache.agendaRemainingMs(LocalDate.now(viewerZone))
        if (wait > 0L) delay(wait)
        while (true) {
            val d = ZonedDateTime.now(viewerZone).truncatedTo(ChronoUnit.DAYS)
            val fetched = loadEvents(cals, d, d.plusDays(2), rest)
            CalendarCache.putAgenda(d.toLocalDate(), fetched)
            events = fetched
            delay(5 * 60_000)
        }
    }
    val todayLeft = events.orEmpty()
        .filter { it.start.isBefore(tomorrowStart) && it.end.isAfter(todayStart) && (it.allDay || it.end.isAfter(now)) }
        .groupBy { it.summary.trim().lowercase() to it.start }.values.toList()
    val tomorrowLeft = events.orEmpty()
        .filter { it.start.isBefore(tomorrowEnd) && it.end.isAfter(tomorrowStart) }
        .groupBy { it.summary.trim().lowercase() to it.start }.values.toList()

    if (events != null && todayLeft.isEmpty() && tomorrowLeft.isEmpty()) return

    val showingTomorrow = todayLeft.isEmpty() && tomorrowLeft.isNotEmpty()
    val displayDate = if (showingTomorrow) tomorrowStart else now
    val shown = if (showingTomorrow) tomorrowLeft else todayLeft
    val badgeLabel = if (showingTomorrow) "${shown.size} TOMORROW" else "${shown.size} TODAY"

    WcCard(padding = 18.dp, onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${displayDate.dayOfMonth}", style = WcType.headlineXl.copy(fontWeight = FontWeight.Light, fontSize = 48.sp), color = t.ink)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(CAL_DAY_NAME_FMT.format(displayDate), style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(CAL_MONTH_NAME_FMT.format(displayDate).uppercase(), style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
            }
            if (shown.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).background(if (showingTomorrow) t.accent.copy(alpha = 0.14f) else t.sunken).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text(badgeLabel, style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold), color = if (showingTomorrow) t.accent else t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        if (events == null) listOf(0.7f, 0.5f, 0.6f).forEach { EventSkeleton(Modifier.padding(top = 12.dp), it) }
        shown.take(4).forEach { group ->
            val e = group.first()
            Row(
                Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp).height(IntrinsicSize.Min),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(50)).background(e.cal.color))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.summary, style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(timeRange(e), style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val cals = group.map { it.cal }.distinct()
                cals.take(2).forEach { c ->
                    Text(
                        c.label,
                        style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = c.color,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 6.dp).widthIn(max = 124.dp).clip(RoundedCornerShape(50)).background(c.color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (cals.size > 2) Text("+${cals.size - 2}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
            }
        }
        val busy = shown.flatten().groupingBy { it.cal }.eachCount()
        if (busy.isNotEmpty()) Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            busy.forEach { (c, n) -> Box(Modifier.weight(n.toFloat()).height(4.dp).clip(RoundedCornerShape(50)).background(c.color)) }
        }
    }
}

private enum class CalMode { Day, Week, Month, Schedule }

private data class PlacedEvent(
    val event: Event,
    val startMin: Float,
    val endMin: Float,
    val col: Int,
    val colSpan: Int,
    val totalCols: Int,
)

/**
 * Column-packing layout for overlapping timed events on a single day.
 * Events in the same overlap cluster share horizontal space side-by-side without colliding,
 * and expand rightward across free adjacent columns when possible.
 */
private fun layoutDayEvents(
    day: LocalDate,
    events: List<Event>,
    minVisualMins: Float = 26f,
    zone: ZoneId = ZoneId.systemDefault(),
): List<PlacedEvent> {
    val dayStart = day.atStartOfDay(zone)
    val dayEnd = day.plusDays(1).atStartOfDay(zone)
    data class Raw(val e: Event, val startMin: Float, val endMin: Float, val layoutEnd: Float)

    val timed = events.filter { !it.allDay }.mapNotNull { e ->
        val s = if (e.start.isBefore(dayStart)) dayStart else e.start
        val en = if (e.end.isAfter(dayEnd)) dayEnd else e.end
        val sMin = ChronoUnit.MINUTES.between(dayStart, s).toFloat().coerceIn(0f, 1440f)
        val eMin = ChronoUnit.MINUTES.between(dayStart, en).toFloat().coerceIn(sMin, 1440f)
        if (sMin >= 1440f) return@mapNotNull null
        Raw(e, sMin, maxOf(eMin, sMin + minVisualMins), maxOf(eMin, sMin + minVisualMins))
    }.sortedWith(compareBy<Raw> { it.startMin }.thenByDescending { it.layoutEnd - it.startMin })

    val result = mutableListOf<PlacedEvent>()
    var idx = 0
    while (idx < timed.size) {
        // Connected overlap cluster
        val cluster = mutableListOf(timed[idx])
        var clusterEnd = timed[idx].layoutEnd
        idx++
        while (idx < timed.size && timed[idx].startMin < clusterEnd) {
            cluster += timed[idx]
            if (timed[idx].layoutEnd > clusterEnd) clusterEnd = timed[idx].layoutEnd
            idx++
        }
        // Greedy column assignment
        val colEnds = mutableListOf<Float>()
        val assignedCols = IntArray(cluster.size)
        for (i in cluster.indices) {
            val ev = cluster[i]
            var col = colEnds.indexOfFirst { it <= ev.startMin + 0.01f }
            if (col == -1) {
                col = colEnds.size
                colEnds += ev.layoutEnd
            } else {
                colEnds[col] = ev.layoutEnd
            }
            assignedCols[i] = col
        }
        val totalCols = colEnds.size.coerceAtLeast(1)
        // Expand rightward into adjacent unoccupied columns
        for (i in cluster.indices) {
            val ev = cluster[i]
            val col = assignedCols[i]
            var span = 1
            while (col + span < totalCols) {
                val targetCol = col + span
                val blocked = cluster.indices.any { j ->
                    assignedCols[j] == targetCol &&
                        cluster[j].startMin < ev.layoutEnd - 0.01f &&
                        cluster[j].layoutEnd > ev.startMin + 0.01f
                }
                if (blocked) break
                span++
            }
            result += PlacedEvent(ev.e, ev.startMin, ev.endMin, col, span, totalCols)
        }
    }
    return result
}

private fun eventsOnDate(events: List<Event>, enabled: Set<String>, d: LocalDate): List<Event> =
    deduplicateSharedEvents(
        events.filter { it.cal.id in enabled }.filter { e ->
            val s = e.start.toLocalDate()
            val endDate = if (e.allDay) e.end.toLocalDate().minusDays(1)
            else if (e.end.toLocalTime().toSecondOfDay() == 0 && e.end.toLocalDate().isAfter(s)) e.end.toLocalDate().minusDays(1)
            else e.end.toLocalDate()
            !d.isBefore(s) && !d.isAfter(endDate)
        },
    )

private fun weekStartOf(d: LocalDate): LocalDate = d.minusDays((d.dayOfWeek.value - 1).toLong())

/** Wall-console parity Calendar tab: Day / Week / Month / Schedule views with shared-event split colors and event creation. */
@Composable
fun CalendarTab(
    rest: suspend (String) -> JsonElement,
    online: Boolean = true,
    entities: Map<String, com.houseconsole.app.ha.Entity> = emptyMap(),
    onCreateEvent: (suspend (calId: String, summary: String, start: String, end: String, allDay: Boolean, location: String, description: String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val viewerZone = LocalHomeZone.current
    val scope = rememberCoroutineScope()
    val calendars = remember(entities.keys) { discoveredCalendars(entities) }
    val nowMs = clockMinute()
    val now = remember(nowMs, viewerZone) { Instant.ofEpochMilli(nowMs).atZone(viewerZone) }
    val today = now.toLocalDate()

    var enabled by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(calendars) {
        if (enabled.isEmpty() && calendars.isNotEmpty()) enabled = calendars.map { it.id }
    }
    var modeName by rememberSaveable { mutableStateOf(CalMode.Day.name) }
    var anchorStr by rememberSaveable { mutableStateOf(today.toString()) }
    var selectedEvent by remember { mutableStateOf<Event?>(null) }
    var createOpen by remember { mutableStateOf(false) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var scrollTick by remember { mutableStateOf(0) }

    val mode = runCatching { CalMode.valueOf(modeName) }.getOrDefault(CalMode.Day)
    val anchor = LocalDate.parse(anchorStr)
    val enabledSet = remember(enabled) { enabled.toSet() }

    // Fetch a generous window covering the visible month/week/day so toggling calendars or stepping within the month is instant
    val fetchMonth = anchor.withDayOfMonth(1)
    var events by remember(fetchMonth) { mutableStateOf(CalendarCache.monthFor(fetchMonth).orEmpty()) }
    var loaded by remember(fetchMonth) { mutableStateOf(CalendarCache.monthFor(fetchMonth) != null) }

    LaunchedEffect(fetchMonth, online, calendars, reloadNonce, viewerZone) {
        if (calendars.isEmpty()) {
            loaded = true
            return@LaunchedEffect
        }
        if (!online) return@LaunchedEffect
        if (reloadNonce == 0 && CalendarCache.monthFresh(fetchMonth)) return@LaunchedEffect
        val from = fetchMonth.minusDays(7).atStartOfDay(viewerZone)
        val to = fetchMonth.plusMonths(1).plusDays(21).atStartOfDay(viewerZone)
        if (!loaded) loaded = false
        val fetched = loadEvents(calendars, from, to, rest)
        CalendarCache.putMonth(fetchMonth, fetched)
        events = fetched
        loaded = true
    }

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottom = LocalBottomDockClearance.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (wide) 16.dp else 12.dp, vertical = 10.dp),
        ) {
            CalendarHeader(
                mode = mode,
                anchor = anchor,
                today = today,
                wide = wide,
                calendars = calendars,
                enabled = enabledSet,
                onPrev = {
                    anchorStr = when (mode) {
                        CalMode.Day -> anchor.minusDays(1)
                        CalMode.Week -> anchor.minusWeeks(1)
                        CalMode.Month -> anchor.withDayOfMonth(1).minusMonths(1)
                        CalMode.Schedule -> anchor.minusDays(14)
                    }.toString()
                },
                onNext = {
                    anchorStr = when (mode) {
                        CalMode.Day -> anchor.plusDays(1)
                        CalMode.Week -> anchor.plusWeeks(1)
                        CalMode.Month -> anchor.withDayOfMonth(1).plusMonths(1)
                        CalMode.Schedule -> anchor.plusDays(14)
                    }.toString()
                },
                onToday = { anchorStr = today.toString(); scrollTick++ },
                onMode = {
                    modeName = it.name
                    if (it == CalMode.Day || it == CalMode.Week) scrollTick++
                },
                onToggleCal = { id -> enabled = if (id in enabledSet) enabled - id else enabled + id },
                onSoloCal = { id -> enabled = if (enabled == listOf(id)) calendars.map { it.id } else listOf(id) },
                onAllCals = { enabled = calendars.map { it.id } },
                onAddEvent = if (onCreateEvent != null && calendars.isNotEmpty()) { { createOpen = true } } else null,
            )

            Spacer(Modifier.height(10.dp))

            Box(Modifier.weight(1f).fillMaxWidth().padding(bottom = navBottom + dockBottom)) {
                if (calendars.isEmpty()) {
                    WcCard(Modifier.fillMaxWidth(), padding = 24.dp, enter = true) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            MdiIcon("calendar-blank-outline", LocalWc.current.inkDim, Modifier.size(32.dp))
                            Spacer(Modifier.height(8.dp))
                            Text("No calendars found", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = LocalWc.current.ink)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Add a calendar integration in Home Assistant (such as Google Calendar or Local Calendar) to view and create family events.",
                                style = WcType.bodySm,
                                color = LocalWc.current.inkMuted,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else if (!loaded && events.isEmpty()) {
                    WcCard(Modifier.fillMaxWidth(), padding = 20.dp, enter = true) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            listOf(0.75f, 0.55f, 0.65f, 0.45f).forEach { EventSkeleton(titleWidth = it) }
                        }
                    }
                } else when (mode) {
                    CalMode.Day -> if (wide) {
                        WideTimelineView(
                            days = listOf(anchor),
                            events = events,
                            enabled = enabledSet,
                            now = now,
                            showDayHeaders = false,
                            scrollTick = scrollTick,
                            onSelectDay = {},
                            onSelectEvent = { selectedEvent = it },
                        )
                    } else {
                        CompactDayAgenda(
                            day = anchor,
                            events = eventsOnDate(events, enabledSet, anchor),
                            now = now,
                            scrollTick = scrollTick,
                            onSelectEvent = { selectedEvent = it },
                        )
                    }

                    CalMode.Week -> {
                        val ws = weekStartOf(anchor)
                        val weekDays = (0 until 7).map { ws.plusDays(it.toLong()) }
                        if (wide) {
                            WideTimelineView(
                                days = weekDays,
                                events = events,
                                enabled = enabledSet,
                                now = now,
                                showDayHeaders = true,
                                scrollTick = scrollTick,
                                onSelectDay = { d -> anchorStr = d.toString(); modeName = CalMode.Day.name; scrollTick++ },
                                onSelectEvent = { selectedEvent = it },
                            )
                        } else {
                            CompactWeekAgenda(
                                days = weekDays,
                                events = events,
                                enabled = enabledSet,
                                now = now,
                                scrollTick = scrollTick,
                                onSelectDay = { d -> anchorStr = d.toString(); modeName = CalMode.Day.name; scrollTick++ },
                                onSelectEvent = { selectedEvent = it },
                            )
                        }
                    }

                    CalMode.Month -> if (wide) {
                        WideMonthGrid(
                            month = fetchMonth,
                            today = today,
                            events = events,
                            enabled = enabledSet,
                            onSelectDay = { d -> anchorStr = d.toString(); modeName = CalMode.Day.name },
                            onSelectEvent = { selectedEvent = it },
                        )
                    } else {
                        CompactMonthView(
                            month = fetchMonth,
                            selected = anchor,
                            today = today,
                            now = now,
                            events = events,
                            enabled = enabledSet,
                            onSelectDay = { d -> anchorStr = d.toString() },
                            onSelectEvent = { selectedEvent = it },
                        )
                    }

                    CalMode.Schedule -> ScheduleListView(
                        startDay = anchor,
                        today = today,
                        now = now,
                        events = events,
                        enabled = enabledSet,
                        onSelectEvent = { selectedEvent = it },
                    )
                }
            }
        }
    }

    selectedEvent?.let { ev ->
        EventDetailDialog(ev) { selectedEvent = null }
    }

    if (createOpen && onCreateEvent != null && calendars.isNotEmpty()) {
        NewCalendarEventDialog(
            calendars = calendars,
            initialDate = anchor,
            onSave = { calId, summary, start, end, allDay, location, desc ->
                onCreateEvent(calId, summary, start, end, allDay, location, desc)
                createOpen = false; CalendarCache.invalidate(); reloadNonce++
            },
            onClose = { createOpen = false },
        )
    }
}

@Composable
private fun CalendarHeader(
    mode: CalMode,
    anchor: LocalDate,
    today: LocalDate,
    wide: Boolean,
    calendars: List<Cal>,
    enabled: Set<String>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onToday: () -> Unit,
    onMode: (CalMode) -> Unit,
    onToggleCal: (String) -> Unit,
    onSoloCal: (String) -> Unit,
    onAllCals: () -> Unit,
    onAddEvent: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val (primary, secondary) = remember(mode, anchor, today) {
        when (mode) {
            CalMode.Day -> {
                val p = when (anchor) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    today.plusDays(1) -> "Tomorrow"
                    else -> CAL_DAY_NAME_FMT.format(anchor)
                }
                p to CAL_FULL_DATE_FMT.format(anchor)
            }
            CalMode.Week -> {
                val ws = weekStartOf(anchor); val we = ws.plusDays(6)
                val tws = weekStartOf(today)
                val p = when (ws) {
                    tws -> "This week"
                    tws.minusWeeks(1) -> "Last week"
                    tws.plusWeeks(1) -> "Next week"
                    else -> CAL_MONTH_YEAR_FMT.format(ws)
                }
                val s = if (ws.month == we.month) {
                    "${ws.dayOfMonth} – ${we.dayOfMonth} ${CAL_SHORT_MONTH_YEAR_FMT.format(we)}"
                } else {
                    "${CAL_DAY_SHORT_MONTH_FMT.format(ws)} – ${CAL_DAY_SHORT_MONTH_YEAR_FMT.format(we)}"
                }
                p to s
            }
            CalMode.Month -> {
                val p = when {
                    anchor.year == today.year && anchor.month == today.month -> "This month"
                    else -> CAL_MONTH_NAME_FMT.format(anchor)
                }
                p to CAL_MONTH_YEAR_FMT.format(anchor)
            }
            CalMode.Schedule -> "Schedule" to "Upcoming from ${CAL_DAY_SHORT_MONTH_FMT.format(anchor)}"
        }
    }

    @Composable
    fun NavButton(icon: String, onClick: () -> Unit) {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(t.surface)
                .border(1.dp, t.border, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            MdiIcon(icon, t.ink, Modifier.size(22.dp))
        }
    }

    @Composable
    fun TitleBlock(modifier: Modifier = Modifier) {
        Column(
            modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onToday).padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(primary, style = WcType.headlineSm.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(secondary, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    @Composable
    fun ModeTabs(modifier: Modifier = Modifier) {
        val shape = RoundedCornerShape(14.dp)
        Row(
            modifier
                .clip(shape)
                .background(t.sunken)
                .border(1.dp, t.border, shape)
                .padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CalMode.entries.forEach { m ->
                val active = m == mode
                val pillShape = RoundedCornerShape(11.dp)
                Box(
                    Modifier
                        .then(if (wide) Modifier.widthIn(min = 66.dp) else Modifier.weight(1f))
                        .clip(pillShape)
                        .background(if (active) t.surface else Color.Transparent)
                        .then(if (active) Modifier.border(1.dp, t.border, pillShape) else Modifier)
                        .clickable { onMode(m) }
                        .padding(horizontal = if (wide) 14.dp else 4.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        m.name,
                        style = WcType.bodySm.copy(
                            fontSize = if (wide) 13.sp else 11.5.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (active) t.ink else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    @Composable
    fun CalendarsPicker() {
        if (calendars.isEmpty()) return
        var menuOpen by remember { mutableStateOf(false) }
        val activeCals = calendars.filter { it.id in enabled }
        Box {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { menuOpen = true }
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-4).dp), verticalAlignment = Alignment.CenterVertically) {
                    val dots = activeCals.ifEmpty { calendars.take(1) }.take(3)
                    dots.forEach { c ->
                        Box(
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(if (activeCals.isEmpty()) t.inkDim else c.color)
                                .border(1.5.dp, t.surface, CircleShape),
                        )
                    }
                }
                if (wide) {
                    Spacer(Modifier.width(8.dp))
                    Text("Calendars", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.width(4.dp))
                MdiIcon("chevron-down", t.inkMuted, Modifier.size(16.dp))
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.background(t.surface).widthIn(min = 210.dp),
            ) {
                DropdownMenuItem(
                    text = {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Show all", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, modifier = Modifier.weight(1f))
                            Text("${enabled.size}/${calendars.size}", style = WcType.bodySm, color = t.inkMuted)
                        }
                    },
                    onClick = { onAllCals() },
                )
                HorizontalDivider(color = t.border)
                calendars.forEach { c ->
                    val on = c.id in enabled
                    DropdownMenuItem(
                        text = {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(if (on) c.color else t.inkDim.copy(alpha = 0.3f)))
                                Spacer(Modifier.width(10.dp))
                                Text(c.label, style = WcType.bodySm.copy(fontWeight = if (on) FontWeight.Medium else FontWeight.Normal), color = if (on) t.ink else t.inkMuted, modifier = Modifier.weight(1f))
                                if (on) {
                                    Text(
                                        "Only",
                                        style = WcType.label.copy(fontSize = 10.sp),
                                        color = t.accent,
                                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSoloCal(c.id) }.padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        },
                        onClick = { onToggleCal(c.id) },
                    )
                }
            }
        }
    }

    if (wide) {
        Row(Modifier.rise().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            NavButton("chevron-left", onPrev)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { TitleBlock() }
            NavButton("chevron-right", onNext)
            Spacer(Modifier.width(12.dp))
            ModeTabs()
            Spacer(Modifier.width(10.dp))
            CalendarsPicker()
            if (onAddEvent != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(t.accent).clickable(onClick = onAddEvent),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("plus", Color.White, Modifier.size(20.dp)) }
            }
        }
    } else {
        Column(Modifier.rise().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                NavButton("chevron-left", onPrev)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { TitleBlock() }
                NavButton("chevron-right", onNext)
                if (onAddEvent != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(t.accent).clickable(onClick = onAddEvent),
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon("plus", Color.White, Modifier.size(20.dp)) }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeTabs(Modifier.weight(1f))
                CalendarsPicker()
            }
        }
    }
}

/** Wide Day (1 column) or Week (7 columns) hourly timeline with all-day strip, overlap column-packing, and live red current-time line. */
/**
 * Computes the vertical scroll offset (in dp) for the Day/Week timeline grid:
 * - When [days] includes [today]: scrolls to the live current-time marker (~140 dp lead context).
 * - Otherwise (tomorrow, yesterday, other days/weeks): scrolls to the earliest timed event
 *   (~28 dp top breathing room), or 0 dp (top of timeline) if no timed events exist.
 */
fun calendarTimelineScrollDp(
    days: List<LocalDate>,
    today: LocalDate,
    nowMinutesOfDay: Int,
    earliestEventStartMin: Float?,
    startHour: Int = 5,
    totalHours: Int = 19,
    hourDpValue: Float = 58f,
): Float {
    val startMin = startHour * 60f
    val maxMin = totalHours * 60f
    return if (today in days) {
        val relNow = (nowMinutesOfDay - startMin).coerceIn(0f, maxMin)
        ((relNow / 60f) * hourDpValue - 140f).coerceAtLeast(0f)
    } else if (earliestEventStartMin != null) {
        val relFirst = (earliestEventStartMin - startMin).coerceIn(0f, maxMin)
        ((relFirst / 60f) * hourDpValue - 28f).coerceAtLeast(0f)
    } else {
        0f
    }
}

@Composable
private fun WideTimelineView(
    days: List<LocalDate>,
    events: List<Event>,
    enabled: Set<String>,
    now: ZonedDateTime,
    showDayHeaders: Boolean,
    scrollTick: Int,
    onSelectDay: (LocalDate) -> Unit,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val today = now.toLocalDate()
    val startHour = 5
    val endHour = 24
    val totalHours = endHour - startHour
    val hourDp = if (days.size == 1) 58.dp else 54.dp
    val gutterW = 54.dp

    val dayAllDay = remember(days, events, enabled) {
        days.map { d -> eventsOnDate(events, enabled, d).filter { it.allDay } }
    }
    val dayPlaced = remember(days, events, enabled, now.zone) {
        days.map { d -> layoutDayEvents(d, eventsOnDate(events, enabled, d), minVisualMins = if (days.size == 1) 24f else 28f, zone = now.zone) }
    }
    val anyAllDay = dayAllDay.any { it.isNotEmpty() }

    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val firstEventStartMin = remember(dayPlaced) {
        dayPlaced.flatten().minOfOrNull { it.startMin }
    }
    val includesToday = today in days
    // Scroll to Now only when Today is shown; for other days/weeks (tomorrow, yesterday, etc.) scroll to the first item
    LaunchedEffect(scrollTick, days.firstOrNull(), days.size, firstEventStartMin) {
        val targetDp = calendarTimelineScrollDp(
            days = days,
            today = today,
            nowMinutesOfDay = now.hour * 60 + now.minute,
            earliestEventStartMin = firstEventStartMin,
            startHour = startHour,
            totalHours = totalHours,
            hourDpValue = hourDp.value,
        ).dp
        val px = with(density) { targetDp.roundToPx() }
        if (scrollTick == 0 || !includesToday) scroll.scrollTo(px) else scroll.animateScrollTo(px)
    }

    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .rise()
            .fillMaxSize()
            .clip(shape)
            .background(t.surface)
            .border(1.dp, t.border, shape),
    ) {
        // Optional 7-day header row (Week view)
        if (showDayHeaders) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp)) {
                Spacer(Modifier.width(gutterW))
                days.forEach { d ->
                    val isToday = d == today
                    Column(
                        Modifier.weight(1f).clickable { onSelectDay(d) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            CAL_DAY_SHORT_FMT.format(d).uppercase(),
                            style = WcType.label.copy(fontSize = 11.sp),
                            color = if (isToday) t.accent else t.inkMuted,
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(if (isToday) t.accent else Color.Transparent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${d.dayOfMonth}",
                                style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isToday) Color.White else t.ink,
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = t.border)
        }

        // All-day strip
        if (anyAllDay) {
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(gutterW).padding(end = 8.dp, top = 4.dp), contentAlignment = Alignment.CenterEnd) {
                    Text("All day", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
                days.forEachIndexed { idx, d ->
                    val pastDay = d.isBefore(today)
                    val isToday = d == today
                    Column(
                        Modifier.weight(1f).padding(horizontal = if (days.size == 1) 4.dp else 2.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        dayAllDay[idx].forEach { e ->
                            val pillShape = RoundedCornerShape(6.dp)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(pillShape)
                                    .background(e.cal.color.copy(alpha = if (pastDay) 0.08f else 0.16f))
                                    .border(if (isToday) 1.5.dp else 0.5.dp, e.cal.color.copy(alpha = if (isToday) 0.9f else 0.35f), pillShape)
                                    .clickable { onSelectEvent(e) }
                                    .height(IntrinsicSize.Min),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.width(3.5.dp).fillMaxHeight().background(e.cal.color))
                                Text(
                                    e.summary,
                                    style = WcType.bodySm.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        textDecoration = if (pastDay) TextDecoration.LineThrough else TextDecoration.None,
                                    ),
                                    color = if (pastDay) t.inkMuted else t.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = t.border)
        }

        // Scrollable hourly grid
        val totalHeight = hourDp * totalHours
        Row(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll),
        ) {
            // Left hour gutter
            Box(Modifier.width(gutterW).height(totalHeight)) {
                for (h in startHour until endHour) {
                    val y = hourDp * (h - startHour)
                    Text(
                        hourLabel(h),
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                        modifier = Modifier.align(Alignment.TopEnd).offset(y = (y - 7.dp).coerceAtLeast(2.dp)).padding(end = 8.dp),
                    )
                }
            }

            // Day columns area
            Box(Modifier.weight(1f).height(totalHeight)) {
                // Background horizontal hour lines + vertical day dividers
                val lineColor = t.border
                Canvas(Modifier.fillMaxSize()) {
                    val hourPx = hourDp.toPx()
                    for (h in 0 until totalHours) {
                        val y = h * hourPx
                        drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    }
                    if (days.size > 1) {
                        val colW = size.width / days.size
                        for (c in 0 until days.size) {
                            val x = c * colW
                            drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                        }
                    }
                }

                // Event columns
                Row(Modifier.fillMaxSize()) {
                    days.forEachIndexed { idx, d ->
                        val isToday = d == today
                        val pastDay = d.isBefore(today)
                        val placed = dayPlaced[idx]

                        BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(if (isToday && days.size > 1) t.accent.copy(alpha = 0.03f) else Color.Transparent),
                        ) {
                            val colAreaW = maxWidth

                            placed.forEach { pe ->
                                val topMin = (pe.startMin - startHour * 60f).coerceAtLeast(0f)
                                val endMin = (pe.endMin - startHour * 60f).coerceAtLeast(topMin + 20f)
                                if (pe.endMin <= startHour * 60f) return@forEach

                                val topDp = (topMin / 60f * hourDp.value).dp
                                val heightDp = (((endMin - topMin) / 60f) * hourDp.value).dp.coerceAtLeast(22.dp)
                                val slotW = colAreaW / pe.totalCols
                                val xDp = slotW * pe.col + 1.5.dp
                                val wDp = (slotW * pe.colSpan - 3.dp).coerceAtLeast(16.dp)

                                val ended = pastDay || (isToday && !pe.event.end.isAfter(now))
                                val liveNow = isToday && !pe.event.start.isAfter(now) && pe.event.end.isAfter(now)
                                val blockShape = RoundedCornerShape(6.dp)

                                Row(
                                    Modifier
                                        .offset(x = xDp, y = topDp + 1.dp)
                                        .width(wDp)
                                        .height((heightDp - 2.dp).coerceAtLeast(20.dp))
                                        .alpha(if (ended) 0.56f else 1f)
                                        .clip(blockShape)
                                        .background(pe.event.cal.color.copy(alpha = if (liveNow) 0.22f else 0.14f))
                                        .then(
                                            if (liveNow) Modifier.border(1.5.dp, pe.event.cal.color, blockShape)
                                            else Modifier.border(0.5.dp, pe.event.cal.color.copy(alpha = 0.25f), blockShape),
                                        )
                                        .clickable { onSelectEvent(pe.event) },
                                ) {
                                    MultiCalStripe(pe.event.sharedCals, Modifier.width(3.5.dp).fillMaxHeight())
                                    val tight = heightDp < 36.dp
                                    Column(Modifier.padding(horizontal = if (wDp < 54.dp) 3.dp else 6.dp, vertical = if (tight) 2.dp else 4.dp)) {
                                        if (!tight) {
                                            Text(
                                                pe.event.summary,
                                                style = WcType.bodySm.copy(
                                                    fontSize = if (days.size > 1) 11.sp else 12.sp,
                                                    lineHeight = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    textDecoration = if (ended) TextDecoration.LineThrough else TextDecoration.None,
                                                ),
                                                color = t.ink,
                                                maxLines = if (heightDp > 64.dp) 3 else 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                shortTime(pe.event.start),
                                                style = WcType.bodySm.copy(fontSize = 10.sp, lineHeight = 12.sp),
                                                color = t.inkMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        } else {
                                            Text(
                                                if (wDp > 110.dp) "${shortTime(pe.event.start)} ${pe.event.summary}" else shortTime(pe.event.start),
                                                style = WcType.bodySm.copy(
                                                    fontSize = 10.sp,
                                                    lineHeight = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    textDecoration = if (ended) TextDecoration.LineThrough else TextDecoration.None,
                                                ),
                                                color = t.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }

                            // Red live current-time indicator line + dot + time badge
                            val nowMinsFromStart = (now.hour * 60 + now.minute) - startHour * 60
                            if (isToday && nowMinsFromStart in 0..(totalHours * 60)) {
                                val nowY = (nowMinsFromStart / 60f * hourDp.value).dp
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .offset(y = nowY - 10.dp)
                                        .height(20.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Box(Modifier.fillMaxWidth().height(2.dp).background(NOW_RED))
                                    Box(Modifier.offset(x = (-4).dp).size(8.dp).clip(CircleShape).background(NOW_RED))
                                    Text(
                                        shortTime(now),
                                        style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
                                        color = Color.White,
                                        modifier = Modifier
                                            .padding(start = 6.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(NOW_RED)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact phone Day agenda list with ENDED / NOW badges and live red "Now · 4:59pm" divider line. */
@Composable
private fun CompactDayAgenda(
    day: LocalDate,
    events: List<Event>,
    now: ZonedDateTime,
    scrollTick: Int,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val isToday = day == now.toLocalDate()
    val allDay = events.filter { it.allDay }
    val timed = events.filter { !it.allDay }.sortedBy { it.start }
    val pastOrLive = if (isToday) timed.filter { !it.start.isAfter(now) } else timed
    val upcoming = if (isToday) timed.filter { it.start.isAfter(now) } else emptyList()

    val listState = rememberLazyListState()
    val nowIndex = allDay.size + pastOrLive.size
    LaunchedEffect(scrollTick, day, events.size) {
        val target = if (isToday && events.isNotEmpty()) (nowIndex - 2).coerceAtLeast(0) else 0
        if (scrollTick == 0 || !isToday) listState.scrollToItem(target) else listState.animateScrollToItem(target)
    }

    val shape = RoundedCornerShape(18.dp)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .rise()
            .fillMaxSize()
            .clip(shape)
            .background(t.surface)
            .border(1.dp, t.border, shape),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (events.isEmpty()) {
            item {
                if (isToday) NowDividerLine(now)
                Text(if (isToday) "Nothing on today" else "Nothing scheduled", style = WcType.body, color = t.inkMuted, modifier = Modifier.padding(vertical = 20.dp, horizontal = 4.dp))
            }
        } else {
            itemsIndexed(allDay, key = { idx, e -> "day_all_${day}_${idx}_${e.cal.id}_${e.summary}" }) { _, e ->
                AgendaEventCard(e = e, day = day, now = now, onClick = { onSelectEvent(e) })
            }
            itemsIndexed(pastOrLive, key = { idx, e -> "day_past_${day}_${idx}_${e.cal.id}_${e.start.toInstant().epochSecond}" }) { _, e ->
                AgendaEventCard(e = e, day = day, now = now, onClick = { onSelectEvent(e) })
            }
            if (isToday) {
                item(key = "day_now_divider") { NowDividerLine(now) }
            }
            itemsIndexed(upcoming, key = { idx, e -> "day_up_${day}_${idx}_${e.cal.id}_${e.start.toInstant().epochSecond}" }) { _, e ->
                AgendaEventCard(e = e, day = day, now = now, onClick = { onSelectEvent(e) })
            }
        }
    }
}

private sealed interface WeekRow {
    val day: LocalDate
    val showRail: Boolean
    data class EventRow(override val day: LocalDate, val event: Event, override val showRail: Boolean) : WeekRow
    data class NowRow(override val day: LocalDate, override val showRail: Boolean) : WeekRow
    data class EmptyRow(override val day: LocalDate, override val showRail: Boolean) : WeekRow
    data class DividerRow(override val day: LocalDate, override val showRail: Boolean = false) : WeekRow
}

/** Compact phone Week vertical agenda with left day rails and live red Now line inside Today. */
@Composable
private fun CompactWeekAgenda(
    days: List<LocalDate>,
    events: List<Event>,
    enabled: Set<String>,
    now: ZonedDateTime,
    scrollTick: Int,
    onSelectDay: (LocalDate) -> Unit,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val today = now.toLocalDate()
    val rows = remember(days, events, enabled, now.hour, now.minute) {
        buildList {
            days.forEachIndexed { di, d ->
                val dayEvents = eventsOnDate(events, enabled, d)
                val isToday = d == today
                val allDay = dayEvents.filter { it.allDay }
                val timed = dayEvents.filter { !it.allDay }.sortedBy { it.start }
                val pastOrLive = if (isToday) timed.filter { !it.start.isAfter(now) } else timed
                val upcoming = if (isToday) timed.filter { it.start.isAfter(now) } else emptyList()
                var first = true
                fun takeFirst(): Boolean = first.also { first = false }

                if (dayEvents.isEmpty()) {
                    if (isToday) add(WeekRow.NowRow(d, takeFirst()))
                    add(WeekRow.EmptyRow(d, takeFirst()))
                } else {
                    allDay.forEach { add(WeekRow.EventRow(d, it, takeFirst())) }
                    pastOrLive.forEach { add(WeekRow.EventRow(d, it, takeFirst())) }
                    if (isToday) add(WeekRow.NowRow(d, takeFirst()))
                    upcoming.forEach { add(WeekRow.EventRow(d, it, takeFirst())) }
                }
                if (di < days.lastIndex) add(WeekRow.DividerRow(d))
            }
        }
    }

    val listState = rememberLazyListState()
    val nowIndex = remember(rows) { rows.indexOfFirst { it is WeekRow.NowRow } }
    LaunchedEffect(scrollTick, days.firstOrNull(), rows.size) {
        val target = if (nowIndex >= 0) (nowIndex - 2).coerceAtLeast(0) else 0
        if (scrollTick == 0 || nowIndex < 0) listState.scrollToItem(target) else listState.animateScrollToItem(target)
    }

    val shape = RoundedCornerShape(18.dp)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .rise()
            .fillMaxSize()
            .clip(shape)
            .background(t.surface)
            .border(1.dp, t.border, shape),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(rows, key = { idx, row -> "wk_${idx}_${row::class.simpleName}_${row.day}" }) { _, row ->
            if (row is WeekRow.DividerRow) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp), color = t.border)
            } else {
                val isToday = row.day == today
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    if (row.showRail) {
                        Column(
                            Modifier.width(46.dp).clickable { onSelectDay(row.day) }.padding(top = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                CAL_DAY_SHORT_FMT.format(row.day).uppercase(),
                                style = WcType.label.copy(fontSize = 10.sp),
                                color = if (isToday) t.accent else t.inkMuted,
                            )
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(if (isToday) t.accent else Color.Transparent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "${row.day.dayOfMonth}",
                                    style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isToday) Color.White else t.ink,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.width(46.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        when (row) {
                            is WeekRow.EventRow -> AgendaEventCard(row.event, row.day, now) { onSelectEvent(row.event) }
                            is WeekRow.NowRow -> NowDividerLine(now)
                            is WeekRow.EmptyRow -> Text("No events", style = WcType.bodySm, color = t.inkDim, modifier = Modifier.padding(vertical = 8.dp))
                            is WeekRow.DividerRow -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NowDividerLine(now: ZonedDateTime) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(NOW_RED))
        Spacer(Modifier.width(6.dp))
        Text(
            "Now · ${shortTime(now)}",
            style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
            color = NOW_RED,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.5.dp).background(NOW_RED))
    }
}

@Composable
private fun AgendaEventCard(e: Event, day: LocalDate, now: ZonedDateTime, onClick: () -> Unit) {
    val t = LocalWc.current
    val today = now.toLocalDate()
    val ended = !e.allDay && (day.isBefore(today) || (day == today && !e.end.isAfter(now)))
    val liveNow = !e.allDay && day == today && !e.start.isAfter(now) && e.end.isAfter(now)
    val shape = RoundedCornerShape(12.dp)

    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (ended) 0.6f else 1f)
            .clip(shape)
            .background(e.cal.color.copy(alpha = if (liveNow) 0.16f else 0.11f))
            .then(if (liveNow) Modifier.border(1.5.dp, e.cal.color, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MultiCalStripe(e.sharedCals, Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                e.summary,
                style = WcType.body.copy(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = if (ended) TextDecoration.LineThrough else TextDecoration.None,
                ),
                color = t.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val whoLabel = e.sharedCals.joinToString(" & ") { it.label }
            Text(
                "${timeRange(e)} · $whoLabel",
                style = WcType.bodySm.copy(fontSize = 12.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (liveNow) {
            Spacer(Modifier.width(8.dp))
            Text(
                "NOW",
                style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                color = Color.White,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(e.cal.color).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        } else if (ended) {
            Spacer(Modifier.width(8.dp))
            Text(
                "ENDED",
                style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = t.inkMuted,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(t.sunken).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** Wide tablet Month grid with up to 3 colored event bars per day + "+N more". */
@Composable
private fun WideMonthGrid(
    month: LocalDate,
    today: LocalDate,
    events: List<Event>,
    enabled: Set<String>,
    onSelectDay: (LocalDate) -> Unit,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val first = weekStartOf(month)
    val weeks = (0 until 6).map { first.plusDays(it * 7L) }.filterIndexed { i, ws -> i < 5 || ws.month == month.month }
    val shape = RoundedCornerShape(18.dp)

    Column(
        Modifier
            .rise()
            .fillMaxSize()
            .clip(shape)
            .background(t.surface)
            .border(1.dp, t.border, shape),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEach { d ->
                Text(d, style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, modifier = Modifier.weight(1f).padding(start = 8.dp))
            }
        }
        HorizontalDivider(color = t.border)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            weeks.forEachIndexed { wi, ws ->
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    for (i in 0 until 7) {
                        val d = ws.plusDays(i.toLong())
                        val inMonth = d.month == month.month
                        val isToday = d == today
                        val pastDay = d.isBefore(today)
                        val dayEvents = eventsOnDate(events, enabled, d)
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .background(if (!inMonth) t.sunken.copy(alpha = 0.5f) else Color.Transparent)
                                .clickable { onSelectDay(d) }
                                .padding(horizontal = 5.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (isToday) t.accent else Color.Transparent)
                                    .padding(horizontal = if (isToday) 8.dp else 2.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "${d.dayOfMonth}",
                                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium),
                                    color = if (isToday) Color.White else if (inMonth) t.ink else t.inkDim,
                                )
                            }
                            dayEvents.take(3).forEach { e ->
                                val pillShape = RoundedCornerShape(4.dp)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .alpha(if (pastDay) 0.55f else 1f)
                                        .clip(pillShape)
                                        .background(e.cal.color.copy(alpha = 0.16f))
                                        .then(if (isToday) Modifier.border(1.dp, e.cal.color.copy(alpha = 0.8f), pillShape) else Modifier)
                                        .clickable { onSelectEvent(e) }
                                        .height(IntrinsicSize.Min),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.width(3.dp).fillMaxHeight().background(e.cal.color))
                                    Text(
                                        e.summary,
                                        style = WcType.bodySm.copy(
                                            fontSize = 11.sp,
                                            lineHeight = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            textDecoration = if (pastDay) TextDecoration.LineThrough else TextDecoration.None,
                                        ),
                                        color = t.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (dayEvents.size > 3) {
                                Text("+${dayEvents.size - 3} more", style = WcType.bodySm.copy(fontSize = 10.sp), color = t.inkMuted, modifier = Modifier.padding(start = 2.dp))
                            }
                        }
                        if (i < 6) Box(Modifier.width(1.dp).fillMaxHeight().background(t.border))
                    }
                }
                if (wi < weeks.lastIndex) HorizontalDivider(color = t.border)
            }
        }
    }
}

/** Compact phone Month grid with colored dots per day + selected day's agenda below. */
@Composable
private fun CompactMonthView(
    month: LocalDate,
    selected: LocalDate,
    today: LocalDate,
    now: ZonedDateTime,
    events: List<Event>,
    enabled: Set<String>,
    onSelectDay: (LocalDate) -> Unit,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val first = weekStartOf(month)
    val weeks = (0 until 6).map { first.plusDays(it * 7L) }.filterIndexed { i, ws -> i < 5 || ws.month == month.month }
    val selectedEvents = eventsOnDate(events, enabled, selected)
    val isToday = selected == today
    val allDay = selectedEvents.filter { it.allDay }
    val timed = selectedEvents.filter { !it.allDay }.sortedBy { it.start }
    val pastOrLive = if (isToday) timed.filter { !it.start.isAfter(now) } else timed
    val upcoming = if (isToday) timed.filter { it.start.isAfter(now) } else emptyList()

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        item {
            val shape = RoundedCornerShape(18.dp)
            Column(
                Modifier
                    .rise()
                    .fillMaxWidth()
                    .clip(shape)
                    .background(t.surface)
                    .border(1.dp, t.border, shape)
                    .padding(vertical = 8.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN").forEach { d ->
                        Text(d, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                    }
                }
                HorizontalDivider(color = t.border)
                weeks.forEachIndexed { wi, ws ->
                    Row(Modifier.fillMaxWidth()) {
                        for (i in 0 until 7) {
                            val d = ws.plusDays(i.toLong())
                            val inMonth = d.month == month.month
                            val dToday = d == today
                            val sel = d == selected
                            val dots = eventsOnDate(events, enabled, d).map { it.cal.color }.distinct().take(4)
                            Column(
                                Modifier
                                    .weight(1f)
                                    .aspectRatio(0.95f)
                                    .background(if (!inMonth) t.sunken.copy(alpha = 0.45f) else Color.Transparent)
                                    .then(if (sel && !dToday) Modifier.border(1.5.dp, t.accent, RoundedCornerShape(10.dp)) else Modifier)
                                    .clickable { onSelectDay(d) }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (dToday) t.accent else Color.Transparent)
                                        .padding(horizontal = if (dToday) 9.dp else 4.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        "${d.dayOfMonth}",
                                        style = WcType.bodySm.copy(fontWeight = if (dToday || sel) FontWeight.Bold else FontWeight.Medium),
                                        color = if (dToday) Color.White else if (inMonth) t.ink else t.inkDim,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
                                    dots.forEach { c -> Box(Modifier.size(5.dp).clip(CircleShape).background(c)) }
                                }
                            }
                        }
                    }
                    if (wi < weeks.lastIndex) HorizontalDivider(color = t.border.copy(alpha = 0.5f))
                }
            }
        }

        item {
            Text(
                CAL_WEEKDAY_DAY_MONTH_FMT.format(selected).uppercase(),
                style = WcType.label.copy(fontSize = 12.sp),
                color = t.inkMuted,
                modifier = Modifier.rise().padding(start = 4.dp, top = 2.dp),
            )
        }
        if (selectedEvents.isEmpty()) {
            item { Text("Nothing on", style = WcType.body, color = t.inkMuted, modifier = Modifier.rise().padding(start = 4.dp)) }
        } else {
            itemsIndexed(allDay, key = { idx, e -> "panel_all_${selected}_${idx}_${e.cal.id}_${e.summary}" }) { _, e -> Box(Modifier.rise()) { AgendaEventCard(e, selected, now) { onSelectEvent(e) } } }
            itemsIndexed(pastOrLive, key = { idx, e -> "panel_past_${selected}_${idx}_${e.cal.id}_${e.start.toInstant().epochSecond}" }) { _, e -> Box(Modifier.rise()) { AgendaEventCard(e, selected, now) { onSelectEvent(e) } } }
            if (isToday) item(key = "panel_now_divider") { Box(Modifier.rise()) { NowDividerLine(now) } }
            itemsIndexed(upcoming, key = { idx, e -> "panel_up_${selected}_${idx}_${e.cal.id}_${e.start.toInstant().epochSecond}" }) { _, e -> Box(Modifier.rise()) { AgendaEventCard(e, selected, now) { onSelectEvent(e) } } }
        }
    }
}

@Composable
private fun EventDetailDialog(e: Event, onDismiss: () -> Unit) {
    val t = LocalWc.current
    val shape = RoundedCornerShape(22.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(t.surface)
                .border(1.dp, t.border, shape)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    e.sharedCals.forEach { c ->
                        Box(Modifier.size(11.dp).clip(CircleShape).background(c.color))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    e.sharedCals.joinToString(" · ") { it.label },
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = e.cal.color,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.inkMuted, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(e.summary, style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(8.dp))
            Text(
                "${CAL_WEEKDAY_FULL_DATE_FMT.format(e.start)} · ${timeRange(e)}",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
            if (e.location.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(e.location, style = WcType.bodySm, color = t.inkMuted)
            }
        }
    }
}

/** Stacked multi-color vertical stripe showing every family member sharing an event. */
@Composable
private fun MultiCalStripe(cals: List<Cal>, modifier: Modifier) {
    val list = cals.ifEmpty { listOf(Cal("", "", Color(0xFF588DFF))) }
    if (list.size == 1) {
        Box(modifier.background(list.first().color))
    } else {
        Column(modifier) {
            list.forEach { c ->
                Box(Modifier.weight(1f).fillMaxWidth().background(c.color))
            }
        }
    }
}

/** Chronological Schedule view showing the next 21 days grouped by day with countdown tags. */
@Composable
private fun ScheduleListView(
    startDay: LocalDate,
    today: LocalDate,
    now: ZonedDateTime,
    events: List<Event>,
    enabled: Set<String>,
    onSelectEvent: (Event) -> Unit,
) {
    val t = LocalWc.current
    val days = remember(startDay) { (0 until 21).map { startDay.plusDays(it.toLong()) } }
    val populated = remember(days, events, enabled) {
        days.mapNotNull { d ->
            val evs = eventsOnDate(events, enabled, d)
            if (evs.isEmpty()) null else d to evs
        }
    }
    if (populated.isEmpty()) {
        WcCard(Modifier.fillMaxWidth(), padding = 20.dp) {
            Text("No upcoming events in the next 3 weeks.", style = WcType.bodySm, color = t.inkMuted)
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        populated.forEach { (d, dayEvents) ->
            item(key = "hdr_$d") {
                val delta = ChronoUnit.DAYS.between(today, d)
                val badge = when (delta) {
                    0L -> "Today"
                    1L -> "Tomorrow"
                    -1L -> "Yesterday"
                    in 2L..30L -> "In $delta days"
                    else -> null
                }
                Row(
                    Modifier.rise().fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        CAL_WEEKDAY_DAY_MONTH_FMT.format(d),
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = if (d == today) t.accent else t.ink,
                        modifier = Modifier.weight(1f),
                    )
                    if (badge != null) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (d == today) t.accent.copy(alpha = 0.14f) else t.sunken).padding(horizontal = 9.dp, vertical = 3.dp)) {
                            Text(badge, style = WcType.label.copy(fontSize = 10.sp), color = if (d == today) t.accent else t.inkMuted)
                        }
                    }
                }
            }
            itemsIndexed(dayEvents, key = { idx, e -> "ev_${d}_${idx}_${e.cal.id}_${e.summary}_${e.start.toInstant().epochSecond}" }) { _, ev ->
                Box(Modifier.rise()) { AgendaEventCard(ev, d, now) { onSelectEvent(ev) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewCalendarEventDialog(
    calendars: List<Cal>,
    initialDate: LocalDate,
    onSave: suspend (calId: String, summary: String, start: String, end: String, allDay: Boolean, location: String, description: String) -> Unit,
    onClose: () -> Unit,
) {
    if (calendars.isEmpty()) { onClose(); return }
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var calId by remember { mutableStateOf(calendars.first().id) }
    var summary by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(initialDate) }
    var allDay by remember { mutableStateOf(false) }
    var startHour by remember { mutableIntStateOf(9) }
    var startMin by remember { mutableIntStateOf(0) }
    var durationMin by remember { mutableIntStateOf(60) }
    var location by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }

    val shape = RoundedCornerShape(22.dp)
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.border, shape).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("New Calendar Event", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.inkMuted, Modifier.size(18.dp))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                calendars.forEach { c ->
                    val sel = c.id == calId
                    Row(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) c.color else t.sunken)
                            .border(1.dp, if (sel) c.color else t.border, RoundedCornerShape(50))
                            .clickable { calId = c.id }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!sel) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(c.color))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(c.label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                    }
                }
            }
            OutlinedTextField(value = summary, onValueChange = { summary = it }, label = { Text("Event title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { date = date.minusDays(1) }, contentAlignment = Alignment.Center) {
                    MdiIcon("chevron-left", t.ink, Modifier.size(18.dp))
                }
                Text(CAL_PICKER_DATE_FMT.format(date), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { date = date.plusDays(1) }, contentAlignment = Alignment.Center) {
                    MdiIcon("chevron-right", t.ink, Modifier.size(18.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("All-day event", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                Switch(checked = allDay, onCheckedChange = { allDay = it })
            }
            if (!allDay) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Start:", style = WcType.bodySm, color = t.inkMuted)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(30.dp).clip(CircleShape).background(t.sunken).clickable { startHour = (startHour + 23) % 24 }, contentAlignment = Alignment.Center) { Text("−", color = t.ink) }
                        Text("%02d:%02d".format(Locale.US, startHour, startMin), style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                        Box(Modifier.size(30.dp).clip(CircleShape).background(t.sunken).clickable { startHour = (startHour + 1) % 24 }, contentAlignment = Alignment.Center) { Text("+", color = t.ink) }
                        Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { startMin = (startMin + 15) % 60 }.padding(horizontal = 8.dp, vertical = 4.dp)) {
                            Text("+15m", style = WcType.label.copy(fontSize = 10.sp), color = t.accent, maxLines = 1, softWrap = false)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(30 to "30m", 60 to "1h", 90 to "1.5h", 120 to "2h", 180 to "3h").forEach { (mins, lbl) ->
                        val sel = durationMin == mins
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken)
                                .clickable { durationMin = mins }.padding(horizontal = 11.dp, vertical = 5.dp),
                        ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                    }
                }
            }
            OutlinedTextField(value = location, onValueChange = { location = it; saveError = null }, label = { Text("Location (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = description, onValueChange = { description = it; saveError = null }, label = { Text("Notes (optional)") }, maxLines = 2, modifier = Modifier.fillMaxWidth())
            saveError?.let { Text(it, style = WcType.bodySm, color = t.alert) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !saving, onClick = onClose) { Text("Cancel") }
                TextButton(
                    enabled = summary.isNotBlank() && !saving,
                    onClick = {
                        saving = true; saveError = null
                        scope.launch {
                            val res = runCatching {
                                if (allDay) onSave(calId, summary.trim(), date.toString(), date.plusDays(1).toString(), true, location.trim(), description.trim())
                                else {
                                    val st = date.atTime(startHour, startMin)
                                    val en = st.plusMinutes(durationMin.toLong())
                                    onSave(calId, summary.trim(), CAL_ISO_LOCAL_FMT.format(st), CAL_ISO_LOCAL_FMT.format(en), false, location.trim(), description.trim())
                                }
                            }
                            saving = false
                            res.onFailure { err -> saveError = err.message ?: "Could not create calendar event" }
                        }
                    },
                ) { Text(if (saving) "Creating…" else "Create Event") }
            }
        }
    }
}
