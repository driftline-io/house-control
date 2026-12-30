package com.houseconsole.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.ToggleOn
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEntity
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvRoomSummary
import com.houseconsole.tv.core.TvSensitiveActionPolicy
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 10-foot Rooms & Lights screen with drill-in Room Control Deck.
 * Uses OK to toggle and dedicated focusable − / + step pills for dimming and ±0.5°C climate tuning.
 */
@Composable
fun TvRoomsScreen(
    live: TvLiveState,
    ha: TvHaClient,
) {
    val rooms = remember(live.visibleEntities, live.visibleAreas, live.areaOf) {
        TvDomainResolver.resolveRooms(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    var selectedAreaId by remember { mutableStateOf<String?>(null) }
    val selectedRoom = remember(rooms, selectedAreaId) { rooms.firstOrNull { it.area.id == selectedAreaId } }

    if (selectedRoom != null) {
        BackHandler { selectedAreaId = null }
        TvRoomDetailView(room = selectedRoom, ha = ha, isRestricted = live.isRestricted, haIsFahrenheit = live.isFahrenheit, onBack = { selectedAreaId = null })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 20.dp, start = 22.dp, end = 34.dp, bottom = 18.dp),
    ) {
        val totalLit = rooms.sumOf { it.lightsOn }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Column {
                Text("ROOMS & LIGHTS", style = TvType.eyebrow, color = TvColors.Amber)
                Spacer(Modifier.height(2.dp))
                Text("${rooms.size} Areas · $totalLit Lights On", style = TvType.h1, color = TvColors.Ink)
            }
            Text("Press OK on any room to control lights & dimmers", style = TvType.bodySm, color = TvColors.InkMuted)
        }
        Spacer(Modifier.height(14.dp))

        if (rooms.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No controllable rooms discovered yet.", style = TvType.h2, color = TvColors.InkMuted)
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 8.dp),
            ) {
                items(rooms, key = { it.area.id }) { room ->
                    val lit = room.lightsOn > 0
                    TvFocusCard(
                        onClick = { selectedAreaId = room.area.id },
                        accent = if (lit) TvColors.Amber else TvColors.Sky,
                        active = lit,
                        modifier = Modifier.height(114.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background((if (lit) TvColors.Amber else TvColors.Sky).copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        if (lit) Icons.Filled.Lightbulb else Icons.Filled.MeetingRoom,
                                        null,
                                        tint = if (lit) TvColors.Amber else TvColors.Sky,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                room.tempC?.let { t ->
                                    Text("${t.roundToInt()}°", style = TvType.h2, color = TvColors.Ink)
                                }
                            }
                            Column {
                                Text(room.area.name, style = TvType.h2, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(3.dp))
                                val summary = buildList {
                                    if (room.lights.isNotEmpty()) {
                                        add(
                                            if (lit) "${room.lightsOn}/${room.lights.size} lit"
                                            else "${room.lights.size} ${if (room.lights.size == 1) "light" else "lights"} off",
                                        )
                                    }
                                    if (room.activeClimates > 0) add("AC active")
                                    if (room.openCovers > 0) add("${room.openCovers} open")
                                }.joinToString(" · ")
                                val fallback = "${room.totalControllable} ${if (room.totalControllable == 1) "device" else "devices"}"
                                Text(summary.ifBlank { fallback }, style = TvType.bodySm, color = if (lit) TvColors.Gold else TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvRoomDetailView(
    room: TvRoomSummary,
    ha: TvHaClient,
    isRestricted: Boolean,
    haIsFahrenheit: Boolean = false,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 28.dp, end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    TvFocusCard(
                        onClick = onBack,
                        accent = TvColors.Sky,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = TvColors.Ink, modifier = Modifier.size(20.dp))
                            Text("Rooms", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(room.area.name, style = TvType.h1, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            buildString {
                                append("${room.lightsOn} of ${room.lights.size} lights on")
                                room.tempC?.let { append(" · ${it.roundToInt()}${if (haIsFahrenheit) "°F" else "°C"}") }
                            },
                            style = TvType.bodySm,
                            color = TvColors.InkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (room.lights.isNotEmpty()) {
                    val anyOn = room.lightsOn > 0
                    if (anyOn) {
                        TvHoldToConfirmCard(
                            onConfirmed = { scope.launch { room.lights.forEach { ha.callService("light", "turn_off", it.id) } } },
                            accent = TvColors.Amber,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                        ) { _, holding, _ ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.PowerSettingsNew, null, tint = TvColors.Amber, modifier = Modifier.size(20.dp))
                                Text(if (holding) "Keep holding…" else "Hold OK: Lights Off", style = TvType.h3, color = TvColors.Ink, maxLines = 1, softWrap = false)
                            }
                        }
                    } else {
                        TvFocusCard(
                            onClick = { scope.launch { room.lights.forEach { ha.callService("light", "turn_on", it.id) } } },
                            accent = TvColors.Amber,
                            active = false,
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Filled.PowerSettingsNew, null, tint = TvColors.Amber, modifier = Modifier.size(20.dp))
                                Text("Turn All Lights On", style = TvType.h3, color = TvColors.Ink, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        // Lights Section (OK to toggle + dedicated focusable − / + step pills so D-pad Left/Right never traps focus)
        if (room.lights.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("LIGHTS  ·  OK TO TOGGLE  ·  − / + TO DIM", style = TvType.eyebrow, color = TvColors.Amber)
                    room.lights.chunked(3).forEach { rowLights ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            rowLights.forEach { light ->
                                val pct = light.brightnessPct ?: if (light.isOn) 100 else 0
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    TvFocusCard(
                                        onClick = { scope.launch { ha.callService("light", "toggle", light.id) } },
                                        accent = TvColors.Amber,
                                        active = light.isOn,
                                        modifier = Modifier.fillMaxWidth().height(104.dp),
                                    ) {
                                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.Filled.Lightbulb, null, tint = if (light.isOn) TvColors.Amber else TvColors.InkDim, modifier = Modifier.size(22.dp))
                                                Text(
                                                    if (light.isOn) "$pct%" else "Off",
                                                    style = TvType.h3,
                                                    color = if (light.isOn) TvColors.Gold else TvColors.InkDim,
                                                )
                                            }
                                            Column {
                                                Text(light.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Spacer(Modifier.height(5.dp))
                                                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))) {
                                                    Box(Modifier.fillMaxWidth(pct / 100f).fillMaxHeight().clip(RoundedCornerShape(50)).background(if (light.isOn) TvColors.Amber else TvColors.InkDim))
                                                }
                                            }
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TvStepPill("−", TvColors.Amber, Modifier.weight(1f)) {
                                            val next = com.houseconsole.core.ha.CoreWledAndAudioDsp.computeNightMinStep(pct, -10, minFloorPct = 3)
                                            scope.launch {
                                                if (next <= 0) ha.callService("light", "turn_off", light.id)
                                                else ha.callService("light", "turn_on", light.id, mapOf("brightness_pct" to JsonPrimitive(next)))
                                            }
                                        }
                                        TvStepPill("+", TvColors.Amber, Modifier.weight(1f)) {
                                            val next = (pct + 10).coerceAtMost(100)
                                            scope.launch {
                                                ha.callService("light", "turn_on", light.id, mapOf("brightness_pct" to JsonPrimitive(next)))
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(3 - rowLights.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Climates in Room
        if (room.climates.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val stepLbl = if (haIsFahrenheit) "±1°" else "±0.5°"
                    Text("CLIMATE  ·  OK TO CYCLE MODE  ·  − / + FOR $stepLbl", style = TvType.eyebrow, color = TvColors.Sky)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        room.climates.take(3).forEach { cl ->
                            TvClimateCard(entity = cl, ha = ha, haIsFahrenheit = haIsFahrenheit, modifier = Modifier.weight(1f))
                        }
                        repeat((3 - room.climates.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Covers, Fans, Switches
        val extras = room.covers + room.fans + room.switches
        if (extras.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("COVERS, FANS & SWITCHES", style = TvType.eyebrow, color = TvColors.Teal)
                    extras.chunked(3).forEach { rowItems ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            rowItems.forEach { ent ->
                                val isCover = ent.domain == "cover"
                                val isOpen = ent.state == "open" || ent.state == "opening"
                                val sensitiveOpen = isCover && !isOpen && TvSensitiveActionPolicy.requiresHoldToConfirm(
                                    domain = "cover",
                                    service = "open_cover",
                                    entityId = ent.id,
                                    entityName = ent.name,
                                    deviceClass = ent.str("device_class"),
                                )
                                if (sensitiveOpen && !isRestricted) {
                                    TvHoldToConfirmCard(
                                        onConfirmed = { scope.launch { ha.callService("cover", "open_cover", ent.id) } },
                                        accent = TvColors.Amber,
                                        modifier = Modifier.weight(1f).height(104.dp),
                                    ) { _, holding, _ ->
                                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                            Icon(Icons.Filled.Blinds, null, tint = TvColors.Amber, modifier = Modifier.size(22.dp))
                                            Column {
                                                Text(ent.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(if (holding) "Keep holding OK…" else "Closed · Hold OK to open", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                } else {
                                    val active = if (isCover) isOpen else ent.isOn
                                    TvFocusCard(
                                        onClick = {
                                            scope.launch {
                                                if (isCover) ha.callService("cover", if (isOpen) "close_cover" else "open_cover", ent.id)
                                                else ha.callService(ent.domain, "toggle", ent.id)
                                            }
                                        },
                                        accent = TvColors.Teal,
                                        active = active,
                                        modifier = Modifier.weight(1f).height(104.dp),
                                    ) {
                                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                            Icon(
                                                when (ent.domain) {
                                                    "cover" -> Icons.Filled.Blinds
                                                    "fan" -> Icons.Filled.Air
                                                    else -> Icons.Filled.ToggleOn
                                                },
                                                null,
                                                tint = if (active) TvColors.Teal else TvColors.InkDim,
                                                modifier = Modifier.size(22.dp),
                                            )
                                            Column {
                                                Text(ent.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(ent.state.replaceFirstChar { it.uppercase() }, style = TvType.bodySm, color = if (active) TvColors.Teal else TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Media Players & TVs in Room (OK Play/Pause · Vol−/Vol+ · Power)
        if (room.mediaPlayers.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("MEDIA & TV IN ROOM", style = TvType.eyebrow, color = TvColors.Pink)
                    room.mediaPlayers.forEach { mp ->
                        val isPlaying = mp.state == "playing"
                        val isOn = mp.state !in setOf("off", "standby", "unavailable")
                        val curVol = ((mp.dbl("volume_level") ?: 0.35) * 100.0).roundToInt().coerceIn(0, 100)
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(TvColors.Surface)
                                .border(1.dp, if (isPlaying) TvColors.Pink.copy(alpha = 0.5f) else TvColors.Border, RoundedCornerShape(16.dp)).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(mp.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = mp.str("media_title") ?: mp.str("app_name") ?: mp.state.replaceFirstChar { it.uppercase() }
                                Text("$sub · Vol $curVol%", style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            TvStepPill(if (isPlaying) "Pause" else "Play", TvColors.Pink) { scope.launch { ha.callService("media_player", "media_play_pause", mp.id) } }
                            TvStepPill("Vol −", TvColors.Sky) { scope.launch { ha.callService("media_player", "volume_set", mp.id, mapOf("volume_level" to JsonPrimitive(((curVol - 5).coerceIn(0, 75)) / 100.0))) } }
                            TvStepPill("Vol +", TvColors.Sky) { scope.launch { val nextVol = (curVol + 5).coerceAtMost(maxOf(curVol, 75)); ha.callService("media_player", "volume_set", mp.id, mapOf("volume_level" to JsonPrimitive(nextVol / 100.0))) } }
                            TvStepPill(if (isOn) "Off" else "On", TvColors.Amber) { scope.launch { ha.callService("media_player", if (isOn) "turn_off" else "turn_on", mp.id) } }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 10-foot Climate Zones & 7-Day Weather Forecast screen.
 */
@Composable
fun TvClimateWeatherScreen(
    live: TvLiveState,
    ha: TvHaClient,
    initialSection: String = "weather",
) {
    val weather = remember(live.visibleEntities, live.sharedConfig, live.forecasts) {
        TvDomainResolver.resolveWeather(live.visibleEntities, live.sharedConfig.entities, live.forecasts)
    }
    val climates = remember(live.visibleEntities, live.sharedConfig.entities) {
        live.visibleEntities.values
            .filter { it.domain == "climate" && !com.houseconsole.tv.core.TvAccessControl.isEvEntity(live.sharedConfig.entities, it.id) }
            .sortedBy { it.name.lowercase() }
    }
    var section by remember(initialSection, weather != null) { mutableStateOf(if (initialSection == "weather" && weather != null) "weather" else if (weather == null) "climate" else initialSection) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 28.dp, end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (weather != null) {
                    TvFocusCard(
                        onClick = { section = "weather" },
                        accent = if (section == "weather") TvColors.Sky else TvColors.InkMuted,
                        active = section == "weather",
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.WbSunny, null, tint = if (section == "weather") TvColors.Gold else TvColors.InkMuted, modifier = Modifier.size(18.dp))
                            Text("Weather", style = TvType.h3, color = TvColors.Ink)
                        }
                    }
                }
                TvFocusCard(
                    onClick = { section = "climate" },
                    accent = if (section == "climate") TvColors.Sky else TvColors.InkMuted,
                    active = section == "climate",
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Thermostat, null, tint = if (section == "climate") TvColors.Sky else TvColors.InkMuted, modifier = Modifier.size(18.dp))
                        Text("Room Climate (${climates.size})", style = TvType.h3, color = TvColors.Ink)
                    }
                }
            }
        }

        // Weather Hero + 7-Day Forecast
        if (section == "weather" && weather != null) {
            item {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFF0E2340), Color(0xFF153052), Color(0xFF0E1A30))))
                        .border(1.dp, TvColors.Sky.copy(alpha = 0.28f), RoundedCornerShape(26.dp))
                        .padding(26.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                Icon(
                                    if ("rain" in weather.condition.lowercase()) Icons.Filled.WaterDrop
                                    else if ("cloud" in weather.condition.lowercase()) Icons.Filled.Cloud
                                    else Icons.Filled.WbSunny,
                                    null,
                                    tint = TvColors.Gold,
                                    modifier = Modifier.size(56.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text("OUTSIDE WEATHER", style = TvType.eyebrow, color = TvColors.Sky)
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                        Text("${weather.tempC?.roundToInt() ?: "--"}°", style = TvType.heroClock.copy(fontSize = 62.sp), color = TvColors.Ink, maxLines = 1, softWrap = false)
                                        Text(
                                            weather.conditionLabel,
                                            style = TvType.h1,
                                            color = TvColors.InkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false).padding(bottom = 10.dp),
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                                weather.humidityPct?.let { WeatherMetric("HUMIDITY", "$it%") }
                                weather.windKmh?.let {
                                    val conv = if (live.isImperialDistance && weather.windUnit == "km/h") it * 0.621371 else it
                                    val wUnit = if (live.isImperialDistance && weather.windUnit == "km/h") "mph" else weather.windUnit
                                    WeatherMetric("WIND", "${conv.roundToInt()} $wUnit")
                                }
                                weather.uvIndex?.let { WeatherMetric("UV INDEX", "%.1f".format(it)) }
                            }
                        }

                        if (weather.forecasts.isNotEmpty()) {
                            val platformLocale = LocalLocale.current.platformLocale
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(weather.forecasts.take(7)) { day ->
                                    val dayName = runCatching {
                                        ZonedDateTime.parse(day.datetime).format(DateTimeFormatter.ofPattern("EEE", platformLocale))
                                    }.getOrDefault("Day")
                                    Column(
                                        Modifier
                                            .width(122.dp)
                                            .height(104.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(Color.Black.copy(alpha = 0.26f))
                                            .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                                            .padding(12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(dayName.uppercase(), style = TvType.eyebrow, color = TvColors.InkMuted)
                                        Text(
                                            "${day.highC?.roundToInt() ?: "--"}° / ${day.lowC?.roundToInt() ?: "--"}°",
                                            style = TvType.h3,
                                            color = TvColors.Ink,
                                        )
                                        Text(
                                            TvDomainResolver.weatherLabel(day.condition),
                                            style = TvType.bodySm.copy(fontSize = 12.sp),
                                            color = TvColors.Sky,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        day.precipPct?.takeIf { it > 0 }?.let { p ->
                                            Text("$p% rain", style = TvType.bodySm.copy(fontSize = 11.sp), color = TvColors.Blue)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Climate Zones Grid
        if (section == "climate") item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("CLIMATE ZONES  ·  OK TO CYCLE MODE  ·  − / + BELOW", style = TvType.eyebrow, color = TvColors.Sky)
                if (climates.isEmpty()) {
                    Text("No climate / AC zones discovered.", style = TvType.body, color = TvColors.InkMuted)
                } else {
                    climates.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { cl ->
                                val offText = TvDomainResolver.resolveClimateAutoOffText(cl.id, live.visibleEntities)
                                TvClimateCard(entity = cl, ha = ha, autoOffText = offText, haIsFahrenheit = live.isFahrenheit, modifier = Modifier.weight(1f))
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

