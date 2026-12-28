package com.houseconsole.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_24: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val TIME_12: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())

private val WEATHER_LABELS = mapOf(
    "clear-night" to "Clear", "cloudy" to "Cloudy", "fog" to "Foggy", "hail" to "Hail", "lightning" to "Thunderstorm",
    "lightning-rainy" to "Thunderstorms", "partlycloudy" to "Partly Cloudy", "pouring" to "Pouring Rain", "rainy" to "Rainy", "snowy" to "Snowy",
    "snowy-rainy" to "Snow and Rain", "sunny" to "Sunny", "windy" to "Windy", "windy-variant" to "Windy", "exceptional" to "Severe Weather",
)

fun weatherLabel(state: String) = WEATHER_LABELS[state] ?: state

/** The system bar's items (system-bar.js): weather, indoor temperature average, the date. */
fun topInfo(entities: Map<String, Entity>, wide: Boolean, zone: ZoneId = ZoneId.systemDefault()): List<String> {
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val w = com.houseconsole.app.core.EntityResolver.weather(cfg, entities)
    val temp = w?.double("temperature")?.let { "${Math.round(it)}°" }
    val cond = w?.let { weatherLabel(it.state).takeIf { s -> s.isNotBlank() && !s.equals("unknown", true) && !s.equals("unavailable", true) } }
    val wxText = listOfNotNull(cond, temp).joinToString(" ").ifBlank { "—" }
    val indoorAvg = entities.values
        .filter { it.domain == "climate" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) && it.id != cfg.entities.poolHeater }
        .mapNotNull { it.double("current_temperature") }
        .takeIf { it.isNotEmpty() }?.average()?.let { "${Math.round(it)}°" }
    val dateStr = DATE.format(Instant.now().atZone(zone))
    return if (wide) listOfNotNull(wxText.takeIf { it != "—" }, indoorAvg?.let { "Indoor $it" }, dateStr) else listOf(temp ?: "—", dateStr)
}

private object SharedClockTicker {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    val secondFlow: kotlinx.coroutines.flow.StateFlow<Long> = kotlinx.coroutines.flow.flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            delay(1000L - (now % 1000L) + 15L)
        }
    }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(3_000L), System.currentTimeMillis())

    val minuteFlow: kotlinx.coroutines.flow.StateFlow<Long> = kotlinx.coroutines.flow.flow {
        while (true) {
            val now = System.currentTimeMillis()
            emit(now)
            delay(60_000L - (now % 60_000L) + 50L)
        }
    }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(3_000L), System.currentTimeMillis())
}

/** Shared 1Hz clock — reserve strictly for second-level countdowns, active timers, and ambient second indicators. */
@Composable
fun clockNow(): Long = SharedClockTicker.secondFlow.collectAsStateWithLifecycle().value

/** Shared minute-aligned clock — use for HH:mm clocks, dates, hour/tariff checks, and countdowns shown in minutes (60× fewer recompositions). */
@Composable
fun clockMinute(): Long = SharedClockTicker.minuteFlow.collectAsStateWithLifecycle().value

/** Prominent Overview banner shown whenever the home is in Vacation / Holiday mode. */
@Composable
fun VacationModeBanner(
    status: com.houseconsole.app.core.EntityResolver.VacationStatus,
    onTurnOff: (() -> Unit)? = null,
    onOpenSchedule: (() -> Unit)? = null,
    onOpenSecurity: () -> Unit = {},
) {
    if (!status.active) return
    val t = LocalWc.current
    val accent = if (t.dark) Color(0xFF1C9E90) else Color(0xFF0D9488)
    val accentSecondary = t.cool
    val reduced = LocalReducedMotion.current
    val pulse = if (reduced) 0.72f else rememberInfiniteTransition(label = "vac").animateFloat(0.45f, 1.0f, infiniteRepeatable(tween(1500), RepeatMode.Reverse), label = "vac_dot").value
    val shape = RoundedCornerShape(20.dp)
    val bg = Brush.horizontalGradient(
        listOf(
            accent.copy(alpha = if (t.dark) 0.18f else 0.13f),
            accentSecondary.copy(alpha = if (t.dark) 0.11f else 0.07f),
        ),
    )

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    Column(
        modifier = Modifier
            .rise()
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(1.dp, accent.copy(alpha = if (t.dark) 0.36f else 0.30f), shape)
            .clickable { onOpenSchedule?.invoke() ?: onOpenSecurity() }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.22f else 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.BeachAccess, contentDescription = status.title, tint = accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = pulse)),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "HOME MODE · ACTIVE",
                        style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                        color = accent,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    status.title,
                    style = WcType.headlineSm.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                if (status.detail.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        status.detail,
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                        color = t.inkMuted,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        }
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth().padding(start = 55.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onOpenSchedule != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.surface.copy(alpha = if (t.dark) 0.70f else 0.88f))
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(onClick = onOpenSchedule)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Schedule",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (onTurnOff != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.surface.copy(alpha = if (t.dark) 0.85f else 0.94f))
                        .border(1.dp, accent.copy(alpha = 0.40f), RoundedCornerShape(50))
                        .clickable(onClick = onTurnOff)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Turn off",
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else if (onOpenSchedule == null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.surface.copy(alpha = if (t.dark) 0.75f else 0.90f))
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(onClick = onOpenSecurity)
                        .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Security",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = t.inkMuted, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Sleek Tunet/Apple-style editorial header for the Overview tab: spaced title, live clock, presence & glance pills. */
@Composable
fun HomeHeroHeader(
    entities: Map<String, Entity>,
    lightsOn: Int,
    lightsTotal: Int,
    alert: RainAlert? = null,
    onGo: (Tab) -> Unit,
    onRun: (List<Triple<String, String, kotlinx.serialization.json.JsonObject>>) -> Unit = {},
    onOpenPreFlight: (() -> Unit)? = null,
    onOpenHomeSwitcher: (() -> Unit)? = null,
    onOpenGuestPack: (() -> Unit)? = null,
    onCustomizeOverview: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val now = Instant.ofEpochMilli(clockMinute()).atZone(homeZone)
    val x = remember(entities, cfg) { EnergyNow(entities, cfg) }
    val greeting = remember(entities, cfg) { com.houseconsole.app.core.EntityResolver.greetingText(cfg, entities).orEmpty() }
    val people = remember(entities) {
        com.houseconsole.app.core.EntityResolver.people(entities)
            .filter { it.state.isNotBlank() && !it.state.equals("unknown", true) && !it.state.equals("unavailable", true) }
            .map { it to it.name.substringBefore(' ').ifEmpty { it.name } }
    }

    Column(Modifier.rise().fillMaxWidth().padding(bottom = 2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                DATE.format(now),
                style = WcType.headlineSm.copy(fontSize = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.2).sp),
                color = t.ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onGo(Tab.Family) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
            if (onCustomizeOverview != null) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(50))
                        .background(t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(onClick = onCustomizeOverview)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Tune,
                        contentDescription = "Edit Overview grid",
                        tint = t.inkMuted,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Edit",
                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                        color = t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Presence + Live Status Glance Strip (horizontal scrollable pills, like Tunet)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            people.forEach { (p, first) ->
                val home = p.state == "home"
                item(key = p.id) {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                            .padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(if (home) t.accent2.copy(alpha = 0.18f) else t.sunken), contentAlignment = Alignment.Center) {
                            Text(first.take(1).uppercase(), style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = if (home) t.accent2 else t.inkMuted)
                        }
                        Spacer(Modifier.width(7.dp))
                        Column {
                            Text(first, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp), color = t.ink)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(5.dp).clip(CircleShape).background(if (home) t.battery else t.inkDim))
                                Spacer(Modifier.width(4.dp))
                                val stateLabel = when (p.state) {
                                    "home" -> "HOME"
                                    "not_home" -> "AWAY"
                                    else -> p.state.uppercase()
                                }
                                Text(stateLabel, style = WcType.label.copy(fontSize = 9.sp, letterSpacing = 0.8.sp), color = if (home) t.battery else t.inkDim)
                            }
                        }
                    }
                }
            }
            item(key = "glance_lights") {
                GlancePill(
                    icon = "lightbulb-group",
                    tint = if (lightsOn > 0) WcTokens.Amber else t.inkMuted,
                    title = if (lightsOn == 0) "All off" else "$lightsOn on",
                    sub = "LIGHTS",
                    onClick = { onGo(Tab.Areas) },
                )
            }
            if (x.soc != null) {
                item(key = "glance_energy") {
                    val load = x.loadKw?.let { "${"%.1f".format(it)} kW · " } ?: ""
                    GlancePill(
                        icon = "lightning-bolt",
                        tint = t.accent2,
                        title = "$load${Math.round(x.soc)}%",
                        sub = if (load.isNotEmpty()) "HOUSE · BATTERY" else "BATTERY",
                        onClick = { onGo(Tab.Energy) },
                    )
                }
            }
            activeApplianceCycles(entities).forEach { cyc ->
                item(key = cyc.key) {
                    GlancePill(
                        icon = cyc.icon,
                        tint = cyc.accent,
                        title = cyc.status,
                        sub = cyc.name,
                        onClick = { onGo(Tab.Devices) },
                    )
                }
            }
            if (onOpenPreFlight != null) {
                item(key = "glance_preflight") {
                    GlancePill(
                        icon = "shield-home",
                        tint = Color(0xFF1684C4),
                        title = "Leaving",
                        sub = "PRE-FLIGHT",
                        onClick = onOpenPreFlight,
                    )
                }
            }
            if (onOpenHomeSwitcher != null && cfg.savedHomes.size > 1) {
                item(key = "glance_homes") {
                    GlancePill(
                        icon = "home-modern",
                        tint = t.accent,
                        title = "${cfg.savedHomes.size} homes",
                        sub = "SWITCHER",
                        onClick = onOpenHomeSwitcher,
                    )
                }
            }
            if (onOpenGuestPack != null && cfg.entities.guestStay.enabled) {
                item(key = "glance_guest_pack") {
                    GlancePill(
                        icon = "qrcode",
                        tint = Color(0xFF14B8A6),
                        title = "Welcome",
                        sub = "GUEST STAY",
                        onClick = onOpenGuestPack,
                    )
                }
            }
        }

        // Rain warning banner (if active)
        if (alert != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.alert.copy(alpha = 0.14f))
                    .border(1.dp, t.alert.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                    .clickable { onRun(alert.run) }.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(alert.icon, t.alert, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(alert.text, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                if (alert.run.isNotEmpty()) MdiIcon("chevron-right", t.inkMuted, Modifier.size(18.dp))
            }
        }

        // Understated greeting line
        if (greeting.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text(
                greeting,
                style = WcType.body.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
                color = t.inkMuted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun GlancePill(icon: String, tint: Color, title: String, sub: String, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(start = 7.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            MdiIcon(icon, tint, Modifier.size(14.dp))
        }
        Spacer(Modifier.width(7.dp))
        Column {
            Text(title, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, lineHeight = 14.sp), color = t.ink)
            Text(sub, style = WcType.label.copy(fontSize = 9.sp, letterSpacing = 0.8.sp), color = t.inkDim)
        }
    }
}

/** Overview's clock card (kept for compatibility). */
@Composable
fun HeroClock(entities: Map<String, Entity>, alert: RainAlert? = null, onRun: (List<Triple<String, String, kotlinx.serialization.json.JsonObject>>) -> Unit = {}) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val timeFmt = if (unitPrefs.use12HourClock) TIME_12 else TIME_24
    val now = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current)
    val w = com.houseconsole.app.core.EntityResolver.weather(com.houseconsole.app.core.Endpoints.currentConfig(), entities)
    WcCard(padding = 20.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(timeFmt.format(now), style = WcType.headlineXl, color = t.ink, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(DATE.format(now), style = WcType.body, color = t.inkMuted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WxIcon(w?.state, t.ink, 34.dp, Modifier.padding(end = 4.dp))
                    TweenText(w?.double("temperature")?.let { "${Math.round(it)}°" } ?: "—", WcType.headlineLg, t.ink)
                }
                Text(w?.let { weatherLabel(it.state) } ?: "—", style = WcType.bodySm, color = t.inkMuted, maxLines = 1, softWrap = false)
                Text("Humidity ${w?.int("humidity")?.let { "$it%" } ?: "—"}", style = WcType.bodySm, color = t.inkMuted, maxLines = 1, softWrap = false)
            }
        }
        // the weather warning (hero-weather-alert.js): under the weather, a tap runs its fix-up calls
        if (alert != null) {
            Row(Modifier.padding(top = 14.dp).fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(t.alert.copy(alpha = 0.12f)).clickable { onRun(alert.run) }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon(alert.icon, t.alert, Modifier.size(22.dp)); Spacer(Modifier.width(10.dp))
                Text(alert.text, style = WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                if (alert.run.isNotEmpty()) MdiIcon("chevron-right", t.inkMuted, Modifier.size(20.dp))
            }
        }
        val greeting = com.houseconsole.app.core.EntityResolver.greetingText(com.houseconsole.app.core.Endpoints.currentConfig(), entities).orEmpty()
        if (greeting.isNotEmpty()) {
            Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(1.dp).background(t.border))
            RisingText(greeting, WcType.greeting.copy(fontSize = 24.sp, lineHeight = 34.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Light), t.ink, Modifier.padding(top = 16.dp), cacheKey = "hero_greeting")
        }
    }
}

/** The lighting glance (lighting-summary.js): how many lights are on, in which rooms; opens the Lights tab. */
@Composable
fun LightingGlance(rooms: List<Room>, onOpen: () -> Unit) {
    val t = LocalWc.current
    val on = rooms.flatMap { it.lights }.count { it.on }
    val where = rooms.filter { r -> r.lights.any { it.on } }.map { it.name }
    WcCard(padding = 20.dp, onClick = onOpen) {
        Text("LIGHTING", style = WcType.label, color = t.inkMuted)
        Spacer(Modifier.height(8.dp))
        Text(if (on == 0) "All lights off" else "$on light${if (on == 1) "" else "s"} on", style = WcType.headlineMd, color = t.ink)
        if (where.isNotEmpty()) Text(where.take(4).joinToString(", ") + if (where.size > 4) " +${where.size - 4}" else "", style = WcType.bodySm, color = t.inkMuted)
    }
}

/** Now playing: Tunet-style blurred album-art glass card with live equalizer & animated progress bar. */
@Composable
fun NowPlaying(
    entities: Map<String, Entity>,
    image: (suspend (String) -> ByteArray)? = null,
    onTogglePlay: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    val t = LocalWc.current
    val p = entities.values.filter { it.domain == "media_player" && it.state == "playing" }.maxByOrNull { it.lastChanged } ?: return
    val pic = (p.attrs["entity_picture"] as? kotlinx.serialization.json.JsonPrimitive)?.content
    val art = rememberArtwork(pic, image)
    val blurredArt = rememberBlurredArtwork(pic, image)
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.rise().fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.border, shape),
    ) {
        if (blurredArt != null) {
            androidx.compose.foundation.Image(
                blurredArt,
                null,
                Modifier.matchParentSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                alpha = if (t.dark) 0.45f else 0.25f,
            )
            Box(
                Modifier.matchParentSize().background(
                    Brush.horizontalGradient(
                        listOf(
                            (if (t.dark) Color(0xCC0D1119) else Color(0xDDFFFFFF)),
                            (if (t.dark) Color(0x990D1119) else Color(0xAAFFFFFF)),
                        ),
                    ),
                ),
            )
        }
        Column(
            Modifier.fillMaxWidth()
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = androidx.compose.material3.ripple(bounded = true, color = t.ink),
                    onClick = onOpen,
                )
                .padding(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (art != null) {
                    androidx.compose.foundation.Image(art, p.name, Modifier.size(62.dp).clip(RoundedCornerShape(14.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            p.name.uppercase(),
                            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp),
                            color = t.accent,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        MediaEqualizer(t.accent)
                    }
                    Spacer(Modifier.height(4.dp))
                    val title = p.str("media_title")?.trim()
                        ?.takeIf { it.isNotEmpty() && !it.equals("undefined", true) && !it.equals("null", true) && !it.equals("none", true) }
                        ?: "Playing"
                    Text(title, style = WcType.headlineSm.copy(fontSize = 17.sp), color = t.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    val artist = p.str("media_artist")?.trim()
                        ?.takeIf { it.isNotEmpty() && !it.equals("undefined", true) && !it.equals("null", true) && !it.equals("none", true) }
                    if (artist != null) Text(artist, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(t.ink)
                        .then(if (onTogglePlay != null) Modifier.clickable(onClick = onTogglePlay) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("pause", if (t.dark) Color.Black else Color.White, Modifier.size(20.dp))
                }
            }
            MediaProgressBar(p, t.accent, Modifier.padding(top = 14.dp))
        }
    }
}

/** A tab not yet carried over from the console. */
fun LazyListScope.notYet(name: String) {
    item {
        val t = LocalWc.current
        WcCard(Modifier.padding(horizontal = 16.dp), padding = 20.dp) { Text(name, style = WcType.headlineSm, color = t.ink); Text("Being carried over from the wall control.", style = WcType.bodySm, color = t.inkMuted) }
    }
}
/** An area's own sheet (area-detail.js, first part): its lights. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AreaSheet(s: AreaSummary?, entities: Map<String, Entity>, onToggle: (Entity) -> Unit, onBrightness: (Entity, Int) -> Unit, onClose: () -> Unit) {
    if (s == null) return
    val t = LocalWc.current
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onClose, containerColor = t.canvas) {
        RisingText(s.area.name, WcType.headlineMd, t.ink, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp), delayMs = 120)
        val meta = listOfNotNull(
            s.tempText?.takeIf { it.isNotBlank() },
            if (s.lights > 0) "${s.lightsOn} of ${s.lights} lights on" else null,
            s.coverText.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        if (meta.isNotBlank()) {
            Text(meta, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        val lights = s.lightIds.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() }
        if (lights.isEmpty()) {
            Text("No lights in this room.", Modifier.padding(horizontal = 20.dp, vertical = 16.dp), style = WcType.bodySm, color = t.inkMuted)
        } else {
            LazyColumn(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(lights.size, key = { lights[it].id }) { i -> LightRow(lights[i], onToggle, onBrightness) }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* IN-PLACE OVERVIEW EDIT MODE TOOLBAR, CARD CHROME & + ADD CARD SHEET        */
/* -------------------------------------------------------------------------- */

@Composable
fun OverviewEditBar(
    contextLabel: String?,
    autoContextEnabled: Boolean,
    hiddenCount: Int,
    onToggleAutoContext: () -> Unit,
    onAddCard: () -> Unit,
    onOpenListEditor: () -> Unit,
    onApplyCalmPreset: (() -> Unit)? = null,
    onDone: () -> Unit,
) {
    val t = LocalWc.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(t.accent.copy(alpha = if (t.dark) 0.16f else 0.08f))
            .border(1.dp, t.accent.copy(alpha = 0.42f), RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "EDITING OVERVIEW",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold),
                    color = t.accent,
                )
                Text(
                    "Reorder, resize (1x / Wide), or hide cards inline",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable(onClick = onDone)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Check, null, tint = t.onAccent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Done", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.onAccent)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable(onClick = onAddCard)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    if (hiddenCount > 0) "Add Card ($hiddenCount)" else "Manage Cards",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (autoContextEnabled) t.accent2.copy(alpha = 0.16f) else t.surface)
                    .border(1.dp, if (autoContextEnabled) t.accent2.copy(alpha = 0.4f) else t.border, RoundedCornerShape(50))
                    .clickable(onClick = onToggleAutoContext)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (autoContextEnabled) "Smart Order${contextLabel?.let { " · $it" }.orEmpty()}" else "Manual Order",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                    color = if (autoContextEnabled) t.accent2 else t.inkMuted,
                    maxLines = 1,
                )
            }
            if (onApplyCalmPreset != null) {
                Text("Calm", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.accent.copy(alpha = 0.4f), RoundedCornerShape(50)).clickable(onClick = onApplyCalmPreset).padding(horizontal = 10.dp, vertical = 6.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50)).clickable(onClick = onOpenListEditor).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.FormatListBulleted, null, tint = t.inkMuted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                Text("List", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }
    }
}

@Composable
fun EditableOverviewSlot(
    title: String,
    editMode: Boolean,
    wideScreen: Boolean,
    isWideCard: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleWide: () -> Unit,
    onHide: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!editMode) {
        content()
        return
    }
    val t = LocalWc.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .border(1.5.dp, t.accent.copy(alpha = 0.48f), RoundedCornerShape(24.dp))
            .padding(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(t.sunken)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                title,
                style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (wideScreen) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isWideCard) t.accent.copy(alpha = 0.16f) else t.surface)
                        .border(1.dp, if (isWideCard) t.accent.copy(alpha = 0.4f) else t.border, RoundedCornerShape(50))
                        .clickable(onClick = onToggleWide)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        if (isWideCard) "Wide" else "1x",
                        style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = if (isWideCard) t.accent else t.inkMuted,
                    )
                }
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (canMoveUp) t.surface else Color.Transparent)
                    .clickable(enabled = canMoveUp, onClick = onMoveUp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.ArrowUpward, "Move earlier", tint = if (canMoveUp) t.ink else t.inkDim, modifier = Modifier.size(14.dp))
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (canMoveDown) t.surface else Color.Transparent)
                    .clickable(enabled = canMoveDown, onClick = onMoveDown),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.ArrowDownward, "Move later", tint = if (canMoveDown) t.ink else t.inkDim, modifier = Modifier.size(14.dp))
            }
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(t.alert.copy(alpha = 0.14f))
                    .clickable(onClick = onHide),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, "Hide card", tint = t.alert, modifier = Modifier.size(14.dp))
            }
        }
        content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOverviewCardSheet(
    layout: OverviewLayout,
    onToggleVisible: (String) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheetState, containerColor = t.surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Overview Cards", style = WcType.headlineSm, color = t.ink)
                    Text("Tap any card to show or hide it on Overview", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .clickable(onClick = onReset)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) { Text("Reset", style = WcType.bodySm, color = t.accent) }
            }
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OverviewCardCategory.entries.forEach { cat ->
                    val defs = DEFAULT_OVERVIEW_CARDS.filter { it.category == cat }
                    if (defs.isNotEmpty()) {
                        item(key = "hdr_${cat.name}") {
                            Text(
                                cat.title.uppercase(),
                                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
                                color = t.inkMuted,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        items(defs.size, key = { idx -> defs[idx].key }) { idx ->
                            val def = defs[idx]
                            val shown = def.key !in layout.hidden
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (shown) t.accent.copy(alpha = if (t.dark) 0.14f else 0.08f) else t.sunken)
                                    .border(1.dp, if (shown) t.accent.copy(alpha = 0.35f) else t.border, RoundedCornerShape(14.dp))
                                    .clickable { onToggleVisible(def.key) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(def.icon, null, tint = if (shown) t.accent else t.inkMuted, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(def.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                    Text(if (shown) "Visible" else "Hidden", style = WcType.label.copy(fontSize = 9.5.sp), color = if (shown) t.accent else t.inkMuted)
                                }
                                Icon(
                                    if (shown) Icons.Filled.Check else Icons.Filled.Add,
                                    null,
                                    tint = if (shown) t.accent else t.inkMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
