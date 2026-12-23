package com.houseconsole.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

// The console's learning (usage.js, routines.js, right-now.js): usage.json, written nightly by the usage learner, holds decayed
// per-entity hour counts, the usual direction and value per hour, and routines; from it and "now" come the Suggested tiles.

private val RIGHT_NOW_DOMAINS = setOf("light", "switch", "cover", "scene", "script", "fan", "input_boolean", "climate", "media_player")
private val VALUE_ONLY = setOf("climate", "media_player")
private val NEVER_SUGGEST = setOf("script.broadcast_message")
private val DOMAIN_ICON = mapOf("climate" to "air-conditioner", "media_player" to "speaker", "light" to "lightbulb", "switch" to "toggle-switch",
    "cover" to "window-shutter", "scene" to "palette", "script" to "script-text", "fan" to "fan", "input_boolean" to "toggle-switch-outline")
private val MODE_LABEL = mapOf("cool" to "Cool", "heat" to "Heat", "heat_cool" to "Auto", "auto" to "Auto", "dry" to "Dry", "fan_only" to "Fan")
private data class Field(val numeric: Boolean, val window: Double = 0.0)
private val VALUE_FIELDS = mapOf("position" to Field(true, 10.0), "brightness_pct" to Field(true, 10.0), "color_temp_kelvin" to Field(true, 300.0),
    "temperature" to Field(true, 1.0), "volume" to Field(true, 10.0), "percentage" to Field(true, 10.0), "hvac_mode" to Field(false), "source" to Field(false))
const val SUGGEST_MAX = 4

typealias Call = Triple<String, String, JsonObject>

/** One Suggested tile: what it says, what a tap does, and why (long press). */
data class Suggestion(val key: String, val name: String, val icon: String, val action: String, val on: Boolean, val calls: List<Call>, val why: String?, val routineId: String? = null, val entities: List<String> = emptyList())

private fun JsonElement?.o() = this as? JsonObject
private fun JsonElement?.n() = (this as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
private fun data(vararg kv: Pair<String, Any>) = JsonObject(kv.associate { (k, v) -> k to when (v) { is Number -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) } })

private fun kindOf(now: ZonedDateTime) = if (now.dayOfWeek.value >= 6) "weekend" else "weekday"
private fun dayPart(h: Int) = if (h >= 22 || h < 5) "night" else if (h < 11) "morning" else if (h < 17) "day" else "evening"
private fun hourLabel(h: Int) = if (h == 0) "12am" else if (h < 12) "${h}am" else if (h == 12) "12pm" else "${h - 12}pm"

/** usage.json is used while learning is on and it is under three days old (and newer than a reset). */
fun usageLive(usage: JsonObject?, entities: Map<String, Entity>, resetAt: Long = 0): Boolean {
    if (usage == null || entities[LEARNING_PAUSE]?.state == "off") return false
    val t = usage.s("generated")?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() } ?: return false
    return t >= resetAt && System.currentTimeMillis() - t <= 3 * 86_400_000L
}

fun scoreNow(usage: JsonObject, now: ZonedDateTime): Map<String, Double> {
    val kind = kindOf(now); val h = now.hour
    return usage["entities"].o().orEmpty().mapNotNull { (id, e) ->
        val s = (e.o()?.get(kind) as? JsonArray)?.map { it.n() ?: 0.0 }?.takeIf { it.size == 24 } ?: return@mapNotNull null
        id to s[h] + 0.5 * (s[(h + 23) % 24] + s[(h + 1) % 24])
    }.toMap()
}

private fun topShare(values: Map<String, Double>?, minCount: Double, minShare: Double): String? {
    val e = values.orEmpty().entries.filter { it.value.isFinite() }
    val total = e.sumOf { it.value }
    if (e.isEmpty() || total < minCount) return null
    val best = e.maxBy { it.value }
    return if (best.value / total >= minShare) best.key else null
}

private fun JsonObject?.dist(): Map<String, Double> = this.orEmpty().mapNotNull { (k, v) -> v.n()?.let { k to it } }.toMap()

private fun targetFor(usage: JsonObject, id: String, now: ZonedDateTime): Int? =
    topShare(usage["targets"].o()?.get(id).o()?.get(kindOf(now)).o()?.get(dayPart(now.hour)).o().dist(), 3.0, 0.6)?.toDoubleOrNull()?.toInt()

private fun directionFor(usage: JsonObject, id: String, now: ZonedDateTime): String? {
    val kd = usage["directions"].o()?.get(id).o()?.get(kindOf(now)).o() ?: return null
    if (kd.keys.any { k -> k.all { it.isDigit() } }) {
        val mix = mutableMapOf<String, Double>()
        for ((off, w) in listOf(0 to 1.0, -1 to 0.5, 1 to 0.5)) for ((d, n) in kd[((now.hour + off + 24) % 24).toString()].o().dist()) mix[d] = (mix[d] ?: 0.0) + n * w
        return topShare(mix, 2.0, 0.6)
    }
    return topShare(kd[dayPart(now.hour)].o().dist(), 3.0, 0.6)
}

private fun habitFor(dist: Map<String, Double>, f: Field): String? {
    val e = dist.entries.filter { it.value.isFinite() && it.value > 0 }
    val total = e.sumOf { it.value }
    if (e.isEmpty() || total < 2) return null
    if (!f.numeric) { val b = e.maxBy { it.value }; return if (b.value / total >= 0.6) b.key else null }
    val pts = e.mapNotNull { (k, n) -> k.toDoubleOrNull()?.let { it to n } }.sortedBy { it.first }
    var best: Pair<Double, Double>? = null
    for ((c) in pts) { val w = pts.filter { Math.abs(it.first - c) <= f.window }.sumOf { it.second }; if (best == null || w > best.second) best = c to w }
    val b = best ?: return null
    if (b.second / total < 0.6) return null
    var acc = 0.0
    for ((v, n) in pts.filter { Math.abs(it.first - b.first) <= f.window }) { acc += n; if (acc >= b.second / 2) return if (v % 1.0 == 0.0) v.toLong().toString() else v.toString() }
    return null
}

private fun valueFor(usage: JsonObject, id: String, now: ZonedDateTime): Map<String, String>? {
    val kd = usage["values"].o()?.get(id).o()?.get(kindOf(now)).o() ?: return null
    val mix = mutableMapOf<String, MutableMap<String, Double>>()
    for ((off, w) in listOf(0 to 1.0, -1 to 0.5, 1 to 0.5)) for ((field, dist) in kd[((now.hour + off + 24) % 24).toString()].o().orEmpty())
        for ((v, n) in dist.o().dist()) mix.getOrPut(field) { mutableMapOf() }.merge(v, n * w, Double::plus)
    val out = mix.mapNotNull { (field, dist) -> habitFor(dist, VALUE_FIELDS[field] ?: Field(false))?.let { field to it } }.toMap()
    return out.ifEmpty { null }
}

private sealed interface ValuePlan
private object Met : ValuePlan
private data class Act(val action: String, val call: Call) : ValuePlan

private fun valuePlan(id: String, e: Entity, v: Map<String, String>): ValuePlan? {
    val d = id.substringBefore('.'); val state = e.state
    fun num(k: String) = v[k]?.toDoubleOrNull()
    fun fmt(x: Double) = if (x % 1.0 == 0.0) x.toLong().toString() else x.toString()
    when {
        d == "cover" && num("position") != null -> {
            val p = num("position")!!.toInt(); val pos = e.int("current_position")
            if (state == "opening" || state == "closing" || pos == null) return null
            if (Math.abs(pos - p) <= 5) return Met
            if (p >= 100) return Act("Open", Call("cover", "open_cover", data()))
            if (p <= 0) return Act("Close", Call("cover", "close_cover", data()))
            return Act("${if (pos > p) "Close" else "Open"} to $p%", Call("cover", "set_cover_position", data("position" to p)))
        }
        d == "light" && num("brightness_pct") != null -> {
            val b = num("brightness_pct")!!.toInt()
            val dd = if (num("color_temp_kelvin") != null) data("brightness_pct" to b, "color_temp_kelvin" to num("color_temp_kelvin")!!.toInt()) else data("brightness_pct" to b)
            if (state == "off") return Act("On · $b%", Call("light", "turn_on", dd))
            val pct = e.int("brightness")?.let { Math.round(it * 100f / 255) }
            if (state != "on" || pct == null) return null
            return if (Math.abs(pct - b) > 10) Act("Set $b%", Call("light", "turn_on", dd)) else Met
        }
        d == "climate" && v["hvac_mode"] != null -> {
            val mode = v["hvac_mode"]!!
            if (mode == "off") return if (state != "off") Act("Turn off", Call("climate", "set_hvac_mode", data("hvac_mode" to "off"))) else Met
            val t = num("temperature")
            if (state == mode && (t == null || Math.abs((e.double("temperature") ?: Double.NaN) - t) <= 0.5)) return Met
            val label = MODE_LABEL[mode] ?: mode
            return if (t == null) Act(label, Call("climate", "set_hvac_mode", data("hvac_mode" to mode)))
                   else Act("$label to ${fmt(t)}°", Call("climate", "set_temperature", JsonObject(mapOf("hvac_mode" to JsonPrimitive(mode), "temperature" to JsonPrimitive(t)))))
        }
        d == "media_player" -> {
            if (com.houseconsole.app.core.EntityResolver.isEvEntity(com.houseconsole.app.core.Endpoints.currentConfig(), id) || state == "off") return null
            val cur = e.double("volume_level")?.times(100); val vol = num("volume")
            if (vol != null && cur != null && Math.abs(cur - vol) > 5) return Act("Volume ${fmt(vol)}%", Call("media_player", "volume_set", JsonObject(mapOf("volume_level" to JsonPrimitive(vol / 100)))))
            val src = v["source"]
            if (src != null && src != (e.attrs["source"] as? JsonPrimitive)?.content) return Act("Play $src", Call("media_player", "select_source", data("source" to src)))
            return if (vol != null || src != null) Met else null
        }
        d == "fan" && num("percentage") != null -> {
            val p = num("percentage")!!.toInt(); val cur = if (state == "off") 0 else e.int("percentage")
            if (cur != null && Math.abs(cur - p) <= 10) return Met
            return Act("Fan to $p%", Call("fan", "set_percentage", data("percentage" to p)))
        }
    }
    return null
}

private fun actionLabel(id: String, state: String) = when (id.substringBefore('.')) {
    "scene" -> "Activate"; "script" -> "Run"
    "cover" -> if (state == "opening" || state == "closing") "Stop" else if (state == "closed") "Open" else "Close"
    else -> if (state == "on") "Turn off" else "Turn on"
}
private fun atDirection(dir: String, state: String) = when (dir) { "open" -> state == "open" || state == "opening"; "closed" -> state == "closed" || state == "closing"; else -> state == dir }

private data class Plan(val action: String, val call: Call, val adjusted: Boolean = false)
private fun plan(id: String, e: Entity, target: Int?): Plan {
    val d = id.substringBefore('.'); val state = e.state
    val plain = Plan(actionLabel(id, state), Call(d, if (d == "scene" || d == "script") "turn_on" else "toggle", data()))
    if (target == null) return plain
    if (d == "cover") {
        val pos = e.int("current_position")
        if (state == "opening" || state == "closing" || pos == null || Math.abs(pos - target) < 5) return plain
        if (target >= 100) return Plan("Open", Call("cover", "open_cover", data()), true)
        if (target <= 0) return Plan("Close", Call("cover", "close_cover", data()), true)
        return Plan("${if (pos > target) "Close" else "Open"} to $target%", Call("cover", "set_cover_position", data("position" to target)), true)
    }
    if (d == "light") {
        if (state == "off") return Plan("On · $target%", Call("light", "turn_on", data("brightness_pct" to target)))
        val pct = e.int("brightness")?.let { Math.round(it * 100f / 255) }
        if (state == "on" && pct != null && Math.abs(pct - target) >= 10) return Plan("Set $target%", Call("light", "turn_on", data("brightness_pct" to target)), true)
    }
    return plain
}

private fun withId(c: Call, id: String) = Call(c.first, c.second, JsonObject(mapOf("entity_id" to JsonPrimitive(id)) + c.third))

private fun explain(usage: JsonObject, id: String, now: ZonedDateTime): String? {
    val kind = kindOf(now); val h = now.hour
    if (valueFor(usage, id, now) != null) return "You usually do this around ${hourLabel(h)} on ${kind}s"
    val s = (usage["entities"].o()?.get(id).o()?.get(kind) as? JsonArray)?.map { it.n() ?: 0.0 } ?: return null
    return "Used about ${Math.round(s[(h + 23) % 24] + s[h] + s[(h + 1) % 24])} times around ${hourLabel(h)} on ${kind}s"
}

/** usage.js rightNowTiles: the single-entity tiles, best first. */
fun rightNowTiles(
    usage: JsonObject,
    entities: Map<String, Entity>,
    weather: WeatherFacts?,
    now: ZonedDateTime,
    max: Int = SUGGEST_MAX,
    areaOf: Map<String, String> = emptyMap(),
): List<Suggestion> {
    val cand = scoreNow(usage, now).filter { (id, score) -> score >= 1.5 && id.substringBefore('.') in RIGHT_NOW_DOMAINS && id !in NEVER_SUGGEST && entities[id]?.available == true }
    val members = cand.keys.flatMap { entities[it]!!.strings("entity_id") }.toSet()
    val rawList = cand.entries.filter { it.key !in members }.sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key }).mapNotNull { (id, _) ->
        val e = entities[id]!!; val d = e.domain
        val raw = valueFor(usage, id, now)
        val learned = if (d == "light" && raw != null && usage["directions"] != null && directionFor(usage, id, now) == "off") null else raw
        val valued = learned?.let { valuePlan(id, e, it) }
        if (valued === Met) return@mapNotNull null
        val vp = valued as? Act
        if (vp == null && d in VALUE_ONLY) return@mapNotNull null
        val p = vp?.let { Plan(it.action, it.call, true) } ?: plan(id, e, targetFor(usage, id, now))
        if (vp == null && usage["directions"] != null && d != "scene" && d != "script") {
            val dir = directionFor(usage, id, now)
            if (dir == null || (atDirection(dir, e.state) && !p.adjusted)) return@mapNotNull null
        }
        if (blocksOpening(weather, id) && wouldOpen(p.call.first, p.call.second, p.call.third, e)) return@mapNotNull null
        val on = when (d) { "cover" -> e.state == "opening" || e.state == "closing"; "climate" -> e.state != "off"; "media_player" -> e.state == "playing"; else -> e.state == "on" }
        Suggestion(id, e.name, e.str("icon")?.removePrefix("mdi:")?.takeIf { MdiIcons.has(it) } ?: DOMAIN_ICON[d] ?: "toggle-switch", p.action, on, listOf(withId(p.call, id)), explain(usage, id, now))
    }
    // Avoid contradictory light suggestions in the same room/group (e.g. "Turn off Hallway Wall Lights" + "Turn on Hallway Lights").
    val chosenLightDirByScope = mutableMapOf<String, Boolean>() // scope -> turningOn
    val out = mutableListOf<Suggestion>()
    for (s in rawList) {
        if (s.key.startsWith("light.")) {
            val turningOn = !s.on
            val areaScope = areaOf[s.key]?.let { "area:$it" }
            val nameScope = s.name.trim().substringBefore(' ').lowercase().takeIf { it.length >= 3 }?.let { "name:$it" }
            val scopes = listOfNotNull(areaScope, nameScope)
            if (scopes.any { sc -> chosenLightDirByScope[sc]?.let { it != turningOn } == true }) continue
            for (sc in scopes) chosenLightDirByScope.putIfAbsent(sc, turningOn)
        }
        out += s
        if (out.size >= max) break
    }
    return out
}

/** routines.js activeRoutines: what the house usually does around now, due within half an hour, not yet done. */
fun routineTiles(usage: JsonObject, entities: Map<String, Entity>, weather: WeatherFacts?, now: ZonedDateTime, hidden: Set<String>): List<Suggestion> {
    val mins = now.hour * 60 + now.minute; val wd = now.dayOfWeek.value - 1
    return (usage["routines"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { r ->
        val rid = r.s("id") ?: r.s("start") ?: return@mapNotNull null
        if (rid in hidden) return@mapNotNull null
        val startStr = r.s("start") ?: return@mapNotNull null
        val startParts = startStr.split(":")
        val h = startParts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val m = startParts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        if (h !in 0..23 || m !in 0..59) return@mapNotNull null
        val days = (r["days"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() }.orEmpty()
        if (wd !in days || Math.abs(mins - (h * 60 + m)) > 30) return@mapNotNull null
        val items = (r["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (items.isEmpty() || items.any { entities[it.s("entity")]?.available != true }) return@mapNotNull null
        val members = items.flatMap { entities[it.s("entity")]!!.strings("entity_id") }.toSet()
        val kept = items.filter { it.s("entity") !in members }
        if (kept.size < 2) return@mapNotNull null
        fun callOf(i: JsonObject): Call {
            val ent = i.s("entity")!!; val d = ent.substringBefore('.'); val v = i.s("value")
            return withId(when (i.s("kind")) {
                "position" -> Call("cover", "set_cover_position", data("position" to (v?.toIntOrNull() ?: 0)))
                "brightness" -> Call("light", "turn_on", data("brightness_pct" to (v?.toIntOrNull() ?: 100)))
                "activate" -> Call(d, "turn_on", data())
                else -> if (d == "cover") Call("cover", if (v == "open") "open_cover" else "close_cover", data()) else Call(d, if (v == "on") "turn_on" else "turn_off", data())
            }, ent)
        }
        val pending = kept.filter { i ->
            val e = entities[i.s("entity")]!!; val v = i.s("value")
            when (i.s("kind")) { "position" -> (e.int("current_position") ?: -100).let { Math.abs(it - (v?.toIntOrNull() ?: 0)) >= 5 }
                "brightness" -> !(e.on && Math.abs(((e.int("brightness") ?: 0) * 100 / 255) - (v?.toIntOrNull() ?: 0)) < 10); "activate" -> true; else -> e.state != v }
        }
        if (pending.isEmpty()) return@mapNotNull null
        if (pending.any { i -> val c = callOf(i); blocksOpening(weather, i.s("entity")!!) && wouldOpen(c.first, c.second, c.third, entities[i.s("entity")]) }) return@mapNotNull null
        val doms = kept.map { it.s("entity")!!.substringBefore('.') }
        val noun = if (doms.all { it == "cover" }) "blinds" else if (doms.all { it == "light" }) "lights" else "routine"
        val part = if (h >= 22 || h < 5) "Night" else if (h < 11) "Morning" else if (h < 17) "Afternoon" else "Evening"
        val seenNote = r.s("seen")?.takeIf { it.isNotBlank() }?.let { " (seen on $it days in the last 4 weeks)" }.orEmpty()
        Suggestion("routine:$rid", "$part $noun · ${kept.size}", "playlist-play", "Run", false, pending.map(::callOf),
            "Usually around $startStr$seenNote", rid, items.mapNotNull { it.s("entity") })
    }
}

/** "Turn off" tiles get a crossed-out icon where there is one, and then no label (right-now.js tileLook). */
private fun look(s: Suggestion): Pair<String, String> = when (s.action.lowercase()) {
    "turn on" -> s.icon to ""
    "turn off" -> when { s.icon.startsWith("lightbulb") -> "lightbulb-off-outline" to ""; s.icon.startsWith("fan") -> "fan-off" to ""
        s.icon.startsWith("television") -> "television-off" to ""; s.icon.startsWith("power") -> "power-off" to ""; else -> s.icon to s.action }
    else -> s.icon to s.action
}

/**
 * The console's Suggested row (right-now.js): up to two routines due now, then the single tiles; a tap does it, a long press says why
 * (and, for a routine, offers to hide it for good).
 */
private object UsageCache {
    private const val TTL_MS = 30 * 60_000L
    var usage: JsonObject? = null
    var fetchedAtMs: Long = 0L
    fun remainingMs(): Long = if (usage == null) 0L else (TTL_MS - (System.currentTimeMillis() - fetchedAtMs)).coerceAtLeast(0L)
    fun put(u: JsonObject) { usage = u; fetchedAtMs = System.currentTimeMillis() }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SuggestedCard(
    entities: Map<String, Entity>,
    weather: WeatherFacts?,
    resetAt: Long,
    hidden: Set<String>,
    local: suspend (String) -> JsonElement,
    onRun: (List<Call>) -> Unit,
    areaOf: Map<String, String> = emptyMap(),
    onHide: (String) -> Unit,
) {
    val t = LocalWc.current
    var usage by remember { mutableStateOf(UsageCache.usage) }
    var why by remember { mutableStateOf<Suggestion?>(null) }
    LaunchedEffect(Unit) {
        val wait = UsageCache.remainingMs()
        if (wait > 0L) delay(wait)
        while (true) {
            runCatching { local("wall-console/usage.json") as JsonObject }.getOrNull()?.takeIf { it.s("version") == "1" }?.let {
                UsageCache.put(it)
                usage = it
            }
            delay(30 * 60_000)
        }
    }
    LaunchedEffect(why) { if (why != null) { delay(6000); why = null } }
    val u = usage ?: return
    if (!usageLive(u, entities, resetAt)) return
    val now = ZonedDateTime.now(LocalHomeZone.current)
    val thermal = solarThermalAdvice(weather, entities)?.takeIf { it.actionable && it.run.isNotEmpty() }?.let { a ->
        Suggestion(
            key = "solar-thermal:${a.mode}",
            name = a.title,
            icon = a.icon,
            action = if (a.mode == "cool") "Pre-cool" else "Pre-heat",
            on = false,
            calls = a.run,
            why = a.detail,
        )
    }
    val routines = routineTiles(u, entities, weather, now, hidden).take(2)
    val covered = routines.flatMap { it.entities }.toSet()
    val tiles = (listOfNotNull(thermal) + routines + rightNowTiles(u, entities, weather, now, areaOf = areaOf).filter { it.key !in covered }).take(SUGGEST_MAX)
    if (tiles.isEmpty()) return
    WcCard(padding = 22.dp) {
        Text("SUGGESTED", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
        Spacer(Modifier.height(12.dp))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 2) {
            tiles.forEach { s ->
                val (icon, label) = look(s)
                Row(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (s.on) t.accent.copy(alpha = 0.16f) else t.sunken)
                    .combinedClickable(onLongClick = { why = s }) { onRun(s.calls) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon(icon, if (s.on) t.accent else t.ink, Modifier.size(22.dp)); Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        if (label.isNotEmpty()) Text(label, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(s.name, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
        why?.let { s ->
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(s.why ?: "", style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.weight(1f))
                if (s.routineId != null) Text(
                    "Hide for good",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = t.accent,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 10.dp).combinedClickable { onHide(s.routineId); why = null },
                )
            }
        }
    }
}
