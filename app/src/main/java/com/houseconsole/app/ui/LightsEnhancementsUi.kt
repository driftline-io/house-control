package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreWledAndAudioDsp
import com.houseconsole.core.ha.CoreWledAndAudioDsp.FixtureRole
import com.houseconsole.core.ha.CoreWledAndAudioDsp.WledEffectCategory
import com.houseconsole.core.ha.CoreWledAndAudioDsp.WledReachability
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

internal fun sortLightRooms(
    rooms: List<AreaSummary>,
    filter: String,
    sortMode: TabSortMode,
    entities: Map<String, Entity>,
    localTouches: Map<String, Double>,
    historyTimes: Map<String, Double> = emptyMap(),
): List<AreaSummary> {
    val base = when (filter) {
        "all" -> rooms
        "on" -> rooms.filter { it.lightsOn > 0 }
        else -> rooms.filter { it.area.floor == filter }
    }
    return sortByMode(
        items = base,
        mode = sortMode,
        nameOf = { it.area.name },
        lastUsedSecOf = { effectiveGroupLastUsedSec(it.lightIds, entities, localTouches, historyTimes = historyTimes) },
    )
}

internal fun sortRoomLights(
    lightIds: List<String>,
    entities: Map<String, Entity>,
    sortMode: TabSortMode,
    localTouches: Map<String, Double>,
    historyTimes: Map<String, Double> = emptyMap(),
): List<Entity> = sortByMode(
    items = lightIds.mapNotNull { entities[it] },
    mode = sortMode,
    nameOf = { it.name },
    lastUsedSecOf = { effectiveLastUsedSec(it, localTouches, historyTimes) },
)

@Composable
internal fun LightsFilterAndSortRow(
    totalCount: Int,
    totalOn: Int,
    floors: List<String>,
    roomsWithLights: List<AreaSummary>,
    selectedFilter: String,
    onSelectFilter: (String) -> Unit,
    sortMode: TabSortMode,
    onToggleSort: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item("f_all") {
                LightsFilterPill("All ($totalCount)", selected = selectedFilter == "all") { onSelectFilter("all") }
            }
            item("f_on") {
                LightsFilterPill("On ($totalOn)", selected = selectedFilter == "on", accentDot = totalOn > 0) { onSelectFilter("on") }
            }
            if (floors.size > 1) {
                items(floors, key = { "fl_$it" }) { fl ->
                    val flOn = roomsWithLights.filter { it.area.floor == fl }.sumOf { it.lightsOn }
                    LightsFilterPill(
                        label = if (flOn > 0) "$fl · $flOn" else fl,
                        selected = selectedFilter == fl,
                        accentDot = flOn > 0,
                    ) { onSelectFilter(fl) }
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        TabSortPill(sortMode, onToggle = onToggleSort)
    }
}

/** Shared category pill extracted from Lights.kt. */
@Composable
internal fun LightsFilterPill(
    label: String,
    selected: Boolean,
    accentDot: Boolean = false,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val activeBg = WcTokens.Amber.copy(alpha = if (t.dark) 0.20f else 0.14f)
    val bg by animateColorAsState(if (selected) activeBg else t.surface, tween(160), label = "lfp_bg")
    val fg by animateColorAsState(if (selected) WcTokens.Amber else t.inkMuted, tween(160), label = "lfp_fg")
    val borderCol by animateColorAsState(if (selected) WcTokens.Amber.copy(alpha = 0.45f) else t.border, tween(160), label = "lfp_bdr")
    val shape = RoundedCornerShape(50)

    Row(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, borderCol, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (accentDot) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(WcTokens.Amber))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = label,
            style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Categorized WLED/Light Effect picker hiding aggressive strobes/sirens behind explicit opt-in. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CategorizedWledEffectsSheet(
    effects: List<String>,
    currentEffect: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var showDynamic by remember { mutableStateOf(false) }
    val groupedGentle = remember(effects) { CoreWledAndAudioDsp.groupGentleEffects(effects) }
    val dynamicEffects = remember(effects) { effects.distinct().filterNot { CoreWledAndAudioDsp.isGentleWledEffect(it) } }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = t.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("auto-fix", t.lights, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lighting Effects", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                if (dynamicEffects.isNotEmpty()) {
                    Text(if (showDynamic) "Hide flashes" else "+ Dynamic", style = WcType.label, color = t.inkMuted, modifier = Modifier.clickable { showDynamic = !showDynamic }.padding(6.dp))
                }
            }
            listOf(
                WledEffectCategory.CALM,
                WledEffectCategory.NATURE,
                WledEffectCategory.AMBIENT,
                WledEffectCategory.MUSIC_REACTIVE,
            ).forEach { cat ->
                val list = groupedGentle[cat].orEmpty()
                if (list.isNotEmpty()) {
                    Text(cat.label.uppercase(), style = WcType.label, color = t.inkMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { eff ->
                            val sel = eff == currentEffect
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.lights else t.sunken)
                                    .border(1.dp, if (sel) Color.Transparent else t.border, RoundedCornerShape(50))
                                    .clickable { onSelect(eff); onDismiss() }.padding(horizontal = 12.dp, vertical = 7.dp),
                            ) { Text(eff, style = WcType.bodySm, color = if (sel) t.onLights else t.ink) }
                        }
                    }
                }
            }
            if (showDynamic && dynamicEffects.isNotEmpty()) {
                Text("DYNAMIC & FLASHES", style = WcType.label, color = t.alert)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    dynamicEffects.forEach { eff ->
                        val sel = eff == currentEffect
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.alert else t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50)).clickable { onSelect(eff); onDismiss() }.padding(horizontal = 12.dp, vertical = 7.dp),
                        ) { Text(eff, style = WcType.bodySm, color = if (sel) Color.White else t.ink) }
                    }
                }
            }
        }
    }
}

/**
 * Lighting & ambient sync cards: WLED mDNS discovery & Identify flash, session-only Music Sync DDP,
 * Room Music Mood Sync opt-in, and Fixture Role tags (`Overhead` vs `TV Bias` vs `Strip`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoomFixtureRoleAndMusicSyncCard(
    areas: List<Area>,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    isAdmin: Boolean,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val app = remember { ctx.house }
    val scope = rememberCoroutineScope()
    val cfg by app.config.config.collectAsStateWithLifecycle()
    val discovered by app.wled.discovered.collectAsStateWithLifecycle()
    val scanning by app.wled.scanning.collectAsStateWithLifecycle()
    val syncIp by app.wled.musicSyncTargetIp.collectAsStateWithLifecycle()
    val dsp by app.wled.lastDspFrame.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    var advancedNetOpen by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("") }
    var ipError by remember { mutableStateOf<String?>(null) }
    var lanPermNotice by remember { mutableStateOf<String?>(null) }
    val probedStates = remember { mutableStateMapOf<String, com.houseconsole.app.ha.DiscoveredWledController>() }
    val lanPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            lanPermNotice = null
            app.wled.startDiscovery()
        } else {
            lanPermNotice = "Local network access is needed to scan Wi-Fi for WLED controllers."
        }
    }
    DisposableEffect(Unit) {
        onDispose { app.wled.stopDiscovery() }
    }

    val allIps = remember(discovered, cfg.entities.wledControllers) {
        (discovered.map { it.ipv4 } + cfg.entities.wledControllers).distinct()
    }
    LaunchedEffect(expanded, allIps) {
        if (!expanded) return@LaunchedEffect
        allIps.forEach { ip ->
            scope.launch {
                app.wled.probeController(ip)?.let { probedStates[ip] = it }
            }
        }
    }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("waveform", if (syncIp != null || cfg.entities.musicMoodSyncAreaIds.isNotEmpty()) t.lights else t.inkMuted, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Light Strips & Mood Sync", style = WcType.headlineSm, color = t.ink)
                Text(
                    listOfNotNull(
                        if (allIps.isEmpty()) "No light strips found" else "${allIps.size} light strip(s)",
                        if (syncIp != null) "Party lights active" else null,
                        if (cfg.entities.musicMoodSyncAreaIds.isNotEmpty()) "${cfg.entities.musicMoodSyncAreaIds.size} mood room(s)" else null,
                    ).joinToString(" · "),
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
            PlainExplainerButton("Light Strips & Mood Sync", "Discovers local Wi-Fi LED strips and lets chosen rooms softly match the album art currently playing.")
            MdiIcon(if (expanded) "chevron-up" else "chevron-down", t.inkMuted, Modifier.size(20.dp))
        }
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            // 1. WLED controllers + Identify + Tri-state Online/Off/Offline + DDP Music Sync
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("LOCAL WLED CONTROLLERS", style = WcType.label, color = t.inkMuted, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (scanning) t.lights.copy(alpha = if (t.dark) 0.22f else 0.14f) else t.sunken)
                        .border(1.dp, if (scanning) t.lights.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                        .clickable {
                            lanPermNotice = null
                            if (scanning) {
                                app.wled.stopDiscovery()
                            } else if (Endpoints.hasLocalNetworkPermission(ctx)) {
                                app.wled.startDiscovery()
                            } else {
                                lanPermLauncher.launch(Endpoints.PERMISSION_ACCESS_LOCAL_NETWORK)
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(if (scanning) "Stop scan" else "Scan LAN", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = if (scanning) t.lights else t.ink)
                }
            }
            if (!lanPermNotice.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(lanPermNotice.orEmpty(), style = WcType.label, color = t.alert)
            }
            Spacer(Modifier.height(6.dp))
            if (allIps.isEmpty()) {
                Text(
                    if (scanning) "Scanning local Wi-Fi for _wled._tcp. controllers…" else "Tap Scan LAN to discover WLED controllers on Wi-Fi.",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
            allIps.forEach { ip ->
                val info = probedStates[ip] ?: discovered.firstOrNull { it.ipv4 == ip }
                val reach = info?.reachability ?: WledReachability.OFFLINE_UNREACHABLE
                val reachLabel = when (reach) {
                    WledReachability.ONLINE_ON -> "Online · On"
                    WledReachability.ONLINE_OFF -> "Online · Off"
                    WledReachability.OFFLINE_UNREACHABLE -> "Offline · Check power"
                }
                val isSync = syncIp == ip
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(info?.name ?: "WLED ($ip)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text("$ip · $reachLabel", style = WcType.label.copy(fontSize = 10.5.sp), color = if (reach == WledReachability.OFFLINE_UNREACHABLE) t.alert else t.inkMuted)
                    }
                    if (isAdmin) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { scope.launch { app.wled.identifyWledOrLight(app.ha, null, ip, info?.ledCount ?: 60) } }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text("Identify", style = WcType.label, color = t.ink) }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(if (isSync) t.lights else t.surface)
                                .border(1.dp, if (isSync) Color.Transparent else t.border, RoundedCornerShape(50))
                                .clickable { app.wled.toggleMusicSyncSession(scope, ip, info?.ledCount ?: 60) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text(if (isSync) "Stop Sync" else "Music Sync", style = WcType.label, color = if (isSync) t.onLights else t.ink) }
                    }
                }
            }
            if ((cfg.showDeveloperTools || advancedNetOpen) && syncIp != null && dsp != null) {
                val f = dsp!!
                Text(
                    "DSP Bass ${(f.bass * 100).toInt()}% · Mid ${(f.mid * 100).toInt()}% · Treb ${(f.treble * 100).toInt()}% · Gain ${"%.1f".format(f.gain)}x",
                    style = WcType.label.copy(fontFeatureSettings = "tnum"),
                    color = t.lights,
                )
            }
            if (isAdmin) {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (advancedNetOpen || cfg.showDeveloperTools) "Hide advanced network setup" else "Advanced network setup (manual IP)",
                    style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                    color = t.inkMuted,
                    modifier = Modifier.clickable { advancedNetOpen = !advancedNetOpen }.padding(vertical = 4.dp),
                )
            }
            if (isAdmin && (advancedNetOpen || cfg.showDeveloperTools)) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = manualIp, onValueChange = { manualIp = it; ipError = null }, label = { Text("Add WLED LAN IP") }, singleLine = true, modifier = Modifier.weight(1f))
                    Box(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(t.lights).clickable {
                            val clean = manualIp.trim()
                            if (CoreWledAndAudioDsp.isStrictPrivateIpv4(clean)) {
                                app.config.update { cur -> cur.copy(entities = cur.entities.copy(wledControllers = (cur.entities.wledControllers + clean).distinct())) }
                                manualIp = ""
                            } else ipError = "Enter private LAN IPv4 (e.g. 192.168.1.50)"
                        }.padding(horizontal = 14.dp, vertical = 14.dp),
                    ) { Text("Add", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onLights) }
                }
                ipError?.let { Text(it, style = WcType.bodySm, color = t.alert) }
            }

            // 2. Room Music Mood Sync opt-in (syncs accent bulbs calmly to album artwork)
            Spacer(Modifier.height(10.dp))
            Text("ALBUM ARTWORK MOOD SYNC (OPT-IN ROOMS)", style = WcType.label, color = t.inkMuted)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                areas.take(12).forEach { area ->
                    val enabled = area.id in cfg.entities.musicMoodSyncAreaIds
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (enabled) t.ev else t.sunken)
                            .border(1.dp, if (enabled) Color.Transparent else t.border, RoundedCornerShape(50))
                            .clickable(enabled = isAdmin) {
                                val next = if (enabled) cfg.entities.musicMoodSyncAreaIds - area.id else cfg.entities.musicMoodSyncAreaIds + area.id
                                app.config.update { cur -> cur.copy(entities = cur.entities.copy(musicMoodSyncAreaIds = next)) }
                            }.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text(area.name, style = WcType.bodySm, color = if (enabled) Color.White else t.ink) }
                }
            }

            // 3. Fixture Roles (keeps Overheads low while Bias & Strips carry color)
            if (isAdmin) {
                val sampleLights = remember(entities) { entities.values.filter { it.domain == "light" && it.available }.sortedBy { it.name.lowercase() }.take(8) }
                if (sampleLights.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text("FIXTURE ROLES & IDENTIFY", style = WcType.label, color = t.inkMuted)
                    sampleLights.forEach { light ->
                        val role = CoreWledAndAudioDsp.inferFixtureRole(light.id, light.name, emptySet(), cfg.entities.fixtureRoles)
                        val areaName = areaOf[light.id]?.let { aid -> areas.firstOrNull { it.id == aid }?.name }.orEmpty()
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(light.name, style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (areaName.isNotBlank()) Text(areaName, style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable {
                                    scope.launch { app.wled.identifyWledOrLight(app.ha, light.id) }
                                }.padding(horizontal = 9.dp, vertical = 5.dp),
                            ) { Text("Flash", style = WcType.label, color = t.ink) }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(t.lights.copy(alpha = 0.16f)).clickable {
                                    val allRoles = FixtureRole.entries
                                    val nextRole = allRoles[(allRoles.indexOf(role) + 1) % allRoles.size]
                                    val nextMap = cfg.entities.fixtureRoles + (light.id to nextRole.key)
                                    app.config.update { cur -> cur.copy(entities = cur.entities.copy(fixtureRoles = nextMap)) }
                                }.padding(horizontal = 10.dp, vertical = 5.dp),
                            ) { Text(role.label, style = WcType.label, color = t.lights) }
                        }
                    }
                }
            }
        }
    }
}

/** Compatibility wrappers moved from Lights.kt. */
@Composable
fun LightsScreen(
    rooms: List<Room>,
    focus: String?,
    contentPadding: PaddingValues,
    onToggle: (Entity) -> Unit,
    onBrightness: (Entity, Int) -> Unit,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
) {
    val shown = if (focus != null) rooms.filter { it.id == focus }.ifEmpty { rooms } else rooms
    val t = LocalWc.current
    LazyColumn(contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        shown.forEach { room ->
            item(key = "h-${room.id}") {
                val on = room.lights.count { it.on }
                Row(
                    Modifier.rise().fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(room.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (on > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text("$on of ${room.lights.size} on", color = t.inkMuted, style = WcType.bodySm, maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.weight(1f))
                    room.floor?.let {
                        Spacer(Modifier.width(8.dp))
                        Text(it.uppercase(), color = t.inkMuted, style = WcType.label, maxLines = 1, softWrap = false)
                    }
                }
            }
            items(room.lights, key = { it.id }) { LightRow(it, onToggle, onBrightness, onLightData) }
        }
    }
}

@Composable
internal fun LightRow(
    e: Entity,
    onToggle: (Entity) -> Unit,
    onBrightness: (Entity, Int) -> Unit,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
) {
    Box(Modifier.padding(horizontal = 16.dp)) { LightCard(e, onToggle, onBrightness, onLightData) }
}
