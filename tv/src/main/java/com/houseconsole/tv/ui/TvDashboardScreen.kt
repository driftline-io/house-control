package com.houseconsole.tv.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLinkState
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvMediaSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val DASH_TIME get() = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val DASH_DATE get() = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())

/**
 * 10-foot Google TV Home Dashboard: Living-Room Hero, Now Playing controls,
 * One-Click Scenes & Quick Actions carousel, Live Telemetry tiles, and Upcoming Schedule.
 */
@Composable
fun TvDashboardScreen(
    live: TvLiveState,
    ha: TvHaClient,
    onNavigate: (TvNavTab) -> Unit,
    onOpenWeather: () -> Unit = { onNavigate(TvNavTab.Climate) },
    onLaunchAmbient: (String?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var now by remember(live.homeZone) { mutableStateOf(ZonedDateTime.now(live.homeZone)) }
    LaunchedEffect(live.homeZone) {
        while (true) {
            now = ZonedDateTime.now(live.homeZone)
            delay(15_000L)
        }
    }

    val rooms = remember(live.visibleEntities, live.visibleAreas, live.areaOf) {
        TvDomainResolver.resolveRooms(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    val cameras = remember(live.visibleEntities, live.visibleAreas, live.areaOf) {
        TvDomainResolver.resolveCameras(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    val evs = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveEvs(live.visibleEntities, live.sharedConfig.entities)
    }
    val energy = remember(live.visibleEntities, live.sharedConfig, evs, now.hour) {
        TvDomainResolver.resolveEnergy(live.visibleEntities, live.sharedConfig.entities, evs, now.hour)
    }
    val weather = remember(live.visibleEntities, live.sharedConfig, live.forecasts) {
        TvDomainResolver.resolveWeather(live.visibleEntities, live.sharedConfig.entities, live.forecasts)
    }
    val media = remember(live.visibleEntities) { TvDomainResolver.resolveNowPlaying(live.visibleEntities) }
    val family = remember(live.visibleEntities) { TvDomainResolver.resolveFamily(live.visibleEntities) }
    val security = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveSecurity(live.visibleEntities, live.sharedConfig.entities)
    }
    val scenes = remember(live.visibleEntities) { TvDomainResolver.resolveScenes(live.visibleEntities) }
    val lightsOn = remember(rooms) { rooms.sumOf { it.lightsOn } }
    val primaryLock = security.locks.firstOrNull()
    val garageVehicles = remember(live.visibleEntities, live.sharedConfig) {
        com.houseconsole.tv.core.TvCompanionResolvers.resolveGarageVehicles(live)
    }
    val glanceItems = remember(live.visibleEntities, live.sharedConfig, live.forecasts, live.calendarEvents, live.isRestricted) {
        com.houseconsole.tv.core.TvCompanionResolvers.buildLivingGlanceStrip(live)
    }
    val primaryVehicle = garageVehicles.firstOrNull()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 20.dp, bottom = 26.dp, start = 22.dp, end = 34.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 1. Living Room Hero Banner
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFF101C32), Color(0xFF132238), Color(0xFF0E1729)),
                        ),
                    )
                    .border(1.dp, TvColors.Border, RoundedCornerShape(20.dp))
                    .padding(horizontal = 24.dp, vertical = 18.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val dotColor = when (live.link) {
                                TvLinkState.Online -> TvColors.Emerald
                                TvLinkState.Connecting -> TvColors.Amber
                                TvLinkState.Offline -> TvColors.Red
                            }
                            Box(Modifier.size(10.dp).clip(CircleShape).background(dotColor))
                            Text(
                                live.homeName.ifBlank { "House Control" }.uppercase(),
                                style = TvType.eyebrow,
                                color = TvColors.Sky,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (energy.isFreePower) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(TvColors.Emerald.copy(alpha = 0.2f))
                                        .padding(horizontal = 10.dp, vertical = 3.dp),
                                ) {
                                    Text("FREE POWER", style = TvType.eyebrow.copy(fontSize = 10.sp), color = TvColors.Emerald, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val greeting = when (now.hour) {
                            in 5..11 -> "Good morning"
                            in 12..17 -> "Good afternoon"
                            else -> "Good evening"
                        }
                        Text(greeting, style = TvType.display, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            buildString {
                                append(DASH_DATE.format(now))
                                weather?.tempC?.let { append("  ·  ${it.roundToInt()}° ${weather.conditionLabel}") }
                                energy.batterySoc?.let { append("  ·  Battery ${it.roundToInt()}%") }
                            },
                            style = TvType.body,
                            color = TvColors.InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(16.dp))

                    // Oversized right-aligned Living Room Clock
                    Column(horizontalAlignment = Alignment.End) {
                        Text(DASH_TIME.format(now), style = TvType.heroClock.copy(fontSize = 52.sp), color = TvColors.Ink)
                        if (energy.hasData) {
                            Text(
                                "Solar %.1f kW  ·  Home %.1f kW".format(energy.solarKw, energy.homeLoadKw),
                                style = TvType.bodySm,
                                color = TvColors.Amber,
                            )
                        }
                    }
                }
            }
        }

        if (glanceItems.isNotEmpty()) {
            item { TvLivingGlanceStrip(glanceItems) }
        }

        // 2. Quick Living-Room Actions & Scenes Row
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("QUICK LIVING ROOM ACTIONS", style = TvType.eyebrow, color = TvColors.InkDim)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
                ) {
                    // Ambient Screensaver Launcher
                    item {
                        TvFocusCard(
                            onClick = { onLaunchAmbient(null) },
                            accent = TvColors.Violet,
                            modifier = Modifier.width(196.dp).height(104.dp),
                        ) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(Icons.Filled.Nightlight, null, tint = TvColors.Violet, modifier = Modifier.size(26.dp))
                                Column {
                                    Text("Ambient Mode", style = TvType.h3, color = TvColors.Ink)
                                    Text("Clock · Energy · Sky", style = TvType.bodySm, color = TvColors.InkMuted)
                                }
                            }
                        }
                    }

                    // Front Door Lock (Hold OK to Unlock, 1-Click to Lock)
                    if (primaryLock != null && !live.isRestricted) {
                        val isLocked = primaryLock.state == "locked"
                        item {
                            if (isLocked) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("lock", "unlock", primaryLock.id) } },
                                    accent = TvColors.Emerald,
                                    modifier = Modifier.width(214.dp).height(104.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Lock, null, tint = TvColors.Emerald, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(primaryLock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                if (holding) "Keep holding OK…" else "Locked · Hold OK to unlock",
                                                style = TvType.bodySm,
                                                color = if (holding) TvColors.Amber else TvColors.Emerald,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("lock", "lock", primaryLock.id) } },
                                    accent = TvColors.Amber,
                                    active = true,
                                    modifier = Modifier.width(214.dp).height(104.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(primaryLock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Unlocked · Press OK to lock", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // All Lights Off (hold-to-confirm prevents accidental blackouts during movie night)
                    if (lightsOn > 0) {
                        item {
                            TvHoldToConfirmCard(
                                onConfirmed = {
                                    scope.launch {
                                        live.visibleEntities.values
                                            .filter { it.domain == "light" && it.isOn }
                                            .forEach { ha.callService("light", "turn_off", it.id) }
                                    }
                                },
                                accent = TvColors.Amber,
                                modifier = Modifier.width(204.dp).height(104.dp),
                            ) { _, holding, _ ->
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Icon(Icons.Filled.PowerSettingsNew, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                    Column {
                                        Text("All Lights Off", style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            if (holding) "Keep holding OK…" else "$lightsOn on · Hold OK",
                                            style = TvType.bodySm,
                                            color = TvColors.Amber,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // HA Scenes (Movie Night, Evening Relax, etc.)
                    items(scenes.take(6), key = { it.id }) { sc ->
                        TvFocusCard(
                            onClick = { scope.launch { ha.callService("scene", "turn_on", sc.id) } },
                            accent = TvColors.Sky,
                            modifier = Modifier.width(190.dp).height(104.dp),
                        ) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(Icons.Filled.AutoAwesome, null, tint = TvColors.Sky, modifier = Modifier.size(24.dp))
                                Column {
                                    Text(sc.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("Activate scene", style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Live Home Overview Grid (Rooms, Cameras, Energy, Climate, EV, Family)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("HOME AT A GLANCE", style = TvType.eyebrow, color = TvColors.InkDim)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    DashboardGlanceCard(
                        title = "Rooms & Lights",
                        value = if (lightsOn > 0) "$lightsOn lit" else "All off",
                        subtitle = "${rooms.size} active rooms",
                        icon = Icons.Filled.Lightbulb,
                        accent = TvColors.Amber,
                        active = lightsOn > 0,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Rooms) },
                    )
                    DashboardGlanceCard(
                        title = "Security Cameras",
                        value = "${cameras.size} camera${if (cameras.size == 1) "" else "s"}",
                        subtitle = if (cameras.isNotEmpty()) cameras.first().entity.name else "No cameras found",
                        icon = Icons.Filled.Videocam,
                        accent = TvColors.Sky,
                        active = cameras.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Cameras) },
                    )
                    DashboardGlanceCard(
                        title = "Energy & Solar",
                        value = energy.batterySoc?.let { "${it.roundToInt()}% bat" } ?: "%.1f kW".format(energy.homeLoadKw),
                        subtitle = energy.headline,
                        icon = Icons.Filled.Bolt,
                        accent = TvColors.Emerald,
                        active = energy.solarKw > 0.3,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Energy) },
                    )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val activeClimates = rooms.sumOf { it.activeClimates }
                    DashboardGlanceCard(
                        title = "Weather",
                        value = weather?.tempC?.let { "${it.roundToInt()}°" } ?: "--°",
                        subtitle = weather?.conditionLabel ?: "No weather sensor",
                        icon = Icons.Filled.WbSunny,
                        accent = TvColors.Gold,
                        active = weather != null,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenWeather,
                    )
                    DashboardGlanceCard(
                        title = "Climate",
                        value = if (activeClimates > 0) "$activeClimates active" else "Idle",
                        subtitle = "${rooms.size} rooms monitored",
                        icon = Icons.Filled.Thermostat,
                        accent = TvColors.Blue,
                        active = activeClimates > 0,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Climate) },
                    )
                    DashboardGlanceCard(
                        title = primaryVehicle?.name ?: "Vehicles & Garage",
                        value = primaryVehicle?.let { v ->
                            v.batteryPct?.let { "$it%" } ?: v.fuelPct?.let { "$it% fuel" } ?: v.statusLabel
                        } ?: "Ready",
                        subtitle = primaryVehicle?.let { v ->
                            v.reminderBadge ?: listOfNotNull(v.subtitle, v.rangeLabel).joinToString(" · ")
                        } ?: "Open Energy & Vehicles",
                        icon = Icons.Filled.ElectricCar,
                        accent = if (primaryVehicle?.reminderUrgent == true) TvColors.Red else TvColors.Pink,
                        active = primaryVehicle?.statusLabel == "Charging" || primaryVehicle?.reminderUrgent == true,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Energy) },
                    )
                    val homeCount = family.count { it.isHome }
                    val secSubtitle = when {
                        security.locks.isEmpty() && security.alarm == null -> "No locks configured"
                        security.locks.isEmpty() -> security.alarm?.state?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Alarm ready"
                        security.allLocked -> "All locks secured"
                        else -> "Check door locks"
                    }
                    DashboardGlanceCard(
                        title = "Family & Security",
                        value = if (family.isEmpty()) "No members" else "$homeCount home",
                        subtitle = secSubtitle,
                        icon = Icons.Filled.Groups,
                        accent = TvColors.Teal,
                        active = homeCount > 0,
                        modifier = Modifier.weight(1f),
                        onClick = { onNavigate(TvNavTab.Family) },
                    )
                }
            }
        }

        // 4. Now Playing + Upcoming Calendar Split Row
        if (media != null || live.calendarEvents.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (media != null) {
                        DashboardNowPlayingRow(
                            media = media,
                            ha = ha,
                            onOpenAmbient = { onLaunchAmbient("now_playing") },
                            modifier = Modifier.weight(1.25f),
                        )
                    }
                    if (live.calendarEvents.isNotEmpty()) {
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(22.dp))
                                .background(TvColors.Surface)
                                .border(1.dp, TvColors.Border, RoundedCornerShape(22.dp))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.CalendarMonth, null, tint = TvColors.Sky, modifier = Modifier.size(18.dp))
                                Text("UPCOMING SCHEDULE", style = TvType.eyebrow, color = TvColors.Sky)
                            }
                            live.calendarEvents.take(3).forEach { ev ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(ev.summary, style = TvType.h3.copy(fontSize = 16.sp), color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(10.dp))
                                    Text(ev.startTimeLabel, style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardGlanceCard(
    title: String,
    value: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: Color,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    TvFocusCard(
        onClick = onClick,
        accent = accent,
        active = active,
        modifier = modifier.height(104.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column {
                Text(value, style = TvType.h1, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun DashboardNowPlayingRow(
    media: TvMediaSummary,
    ha: TvHaClient,
    onOpenAmbient: () -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    var art by remember(media.artworkPath) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(media.artworkPath) {
        val p = media.artworkPath ?: return@LaunchedEffect
        art = withContext(Dispatchers.IO) {
            ha.proxyImage(p)?.let { b -> decodeTvSampledBitmap(b, maxW = 320, maxH = 320) }
        }
    }

    Row(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(TvColors.Surface)
            .border(1.dp, TvColors.Pink.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier
                .size(86.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(TvColors.BgElevated),
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) Image(art!!, media.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Filled.MusicNote, null, tint = TvColors.Pink, modifier = Modifier.size(36.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("NOW PLAYING · ${media.entity.name.uppercase()}", style = TvType.eyebrow.copy(fontSize = 11.sp), color = TvColors.Pink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(media.title, style = TvType.h2, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (media.artist.isNotBlank()) {
                Text(media.artist, style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        TvFocusCard(
            onClick = { scope.launch { ha.callService("media_player", "media_play_pause", media.entity.id) } },
            accent = TvColors.Pink,
            active = true,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(14.dp),
        ) {
            Icon(if (media.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = TvColors.Ink, modifier = Modifier.size(22.dp))
        }
        TvFocusCard(
            onClick = { scope.launch { ha.callService("media_player", "media_next_track", media.entity.id) } },
            accent = TvColors.Pink,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(14.dp),
        ) {
            Icon(Icons.Filled.SkipNext, "Next", tint = TvColors.Ink, modifier = Modifier.size(22.dp))
        }
        TvFocusCard(
            onClick = onOpenAmbient,
            accent = TvColors.Violet,
            shape = RoundedCornerShape(14.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Text("Full", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
        }
    }
}
