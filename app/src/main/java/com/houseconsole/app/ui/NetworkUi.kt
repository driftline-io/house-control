package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/* ========================================================================== */
/* ADAPTIVE OPTICAL TELEMETRY DESIGN SYSTEM (LIGHT & DARK MODE NATIVE)        */
/* ========================================================================== */

private data class NetColors(
    val dark: Boolean,
    val bg: Color,
    val stage: Color,
    val card: Color,
    val tile: Color,
    val pillTrack: Color,
    val pillActive: Color,
    val inspectorBg: Color,
    val border: Color,
    val borderStrong: Color,
    val ringLine: Color,
    val spokeLine: Color,
    val coreDisc: Color,
    val coreBorder: Color,
    val arcTrack: Color,
    val ink: Color,
    val inkSub: Color,
    val inkMuted: Color,
    val inkFaint: Color,
    val cyan: Color,
    val emerald: Color,
    val indigo: Color,
    val rose: Color,
    val magenta: Color,
    val amber: Color,
    val danger: Color,
)

private fun netColorsOf(t: WcTokens): NetColors = if (t.dark) {
    NetColors(
        dark = true,
        bg = t.canvas,
        stage = Color(0xFF0A0E15),
        card = t.surface,
        tile = t.sunken,
        pillTrack = t.surface,
        pillActive = Color(0xFF1E2636),
        inspectorBg = Color(0xF00D121B),
        border = t.border,
        borderStrong = Color(0x2EFFFFFF),
        ringLine = Color(0x14FFFFFF),
        spokeLine = Color(0x09FFFFFF),
        coreDisc = Color(0xFF080B10),
        coreBorder = Color(0x24FFFFFF),
        arcTrack = Color(0x14FFFFFF),
        ink = t.ink,
        inkSub = t.inkMuted,
        inkMuted = Color(0xFF7B8BA3),
        inkFaint = Color(0xFF383B42),
        cyan = Color(0xFF1684C4),
        emerald = Color(0xFF34D399),
        indigo = Color(0xFF818CF8),
        rose = Color(0xFFEC6E8A),
        magenta = Color(0xFFCE4D69),
        amber = Color(0xFFDF840C),
        danger = Color(0xFFD93832),
    )
} else {
    NetColors(
        dark = false,
        bg = t.canvas,
        stage = t.surface,
        card = t.surface,
        tile = t.sunken,
        pillTrack = t.sunken,
        pillActive = t.surface,
        inspectorBg = Color(0xF7FFFFFF),
        border = t.border,
        borderStrong = Color(0x24111315),
        ringLine = Color(0x16111315),
        spokeLine = Color(0x0B111315),
        coreDisc = Color(0xFFFFFFFF),
        coreBorder = Color(0x1A111315),
        arcTrack = Color(0x16111315),
        ink = t.ink,
        inkSub = t.inkMuted,
        inkMuted = Color(0xFF63625D),
        inkFaint = Color(0xFFC5C8CE),
        cyan = Color(0xFF1272AC),
        emerald = Color(0xFF0E8256),
        indigo = Color(0xFF4F46E5),
        rose = Color(0xFFE11D48),
        magenta = Color(0xFFDB2777),
        amber = Color(0xFFC8740A),
        danger = Color(0xFFC22F29),
    )
}

private object NetObsidian {
    val current: NetColors @Composable get() = netColorsOf(LocalWc.current)
    val Bg: Color @Composable get() = current.bg
    val Stage: Color @Composable get() = current.stage
    val Card: Color @Composable get() = current.card
    val Tile: Color @Composable get() = current.tile
    val PillTrack: Color @Composable get() = current.pillTrack
    val PillActive: Color @Composable get() = current.pillActive
    val InspectorBg: Color @Composable get() = current.inspectorBg
    val Border: Color @Composable get() = current.border
    val BorderStrong: Color @Composable get() = current.borderStrong
    val Ink: Color @Composable get() = current.ink
    val InkSub: Color @Composable get() = current.inkSub
    val InkMuted: Color @Composable get() = current.inkMuted
    val InkFaint: Color @Composable get() = current.inkFaint
    val Cyan: Color @Composable get() = current.cyan
    val Emerald: Color @Composable get() = current.emerald
    val Indigo: Color @Composable get() = current.indigo
    val Rose: Color @Composable get() = current.rose
    val Magenta: Color @Composable get() = current.magenta
    val Amber: Color @Composable get() = current.amber
    val Danger: Color @Composable get() = current.danger
}

private enum class NetViewMode(val label: String) {
    Constellation("Constellation"),
    Infrastructure("Infrastructure"),
    Clients("Clients"),
}

private enum class HubId(val title: String, val angleDeg: Double) {
    CORE("Gateway Core", 0.0),
    SWITCHES("Switches & PoE", -90.0),
    ACCESS_POINTS("Access Points", -20.0),
    INTERNET("Internet / WAN", 46.0),
    CLIENTS("Client Bands", 134.0),
    WIFI("Wi-Fi Networks", -160.0),
    ;

    fun accent(p: NetColors): Color = when (this) {
        CORE -> p.emerald
        SWITCHES -> p.indigo
        ACCESS_POINTS -> p.cyan
        INTERNET -> p.rose
        CLIENTS -> p.emerald
        WIFI -> p.magenta
    }
}

private data class ConstellationLeaf(
    val id: String,
    val label: String,
    val sub: String?,
    val accent: Color,
    val online: Boolean = true,
    val nodeSlug: String? = null,
    val band: RadioBand? = null,
    val ssid: WifiSsid? = null,
)

private data class ConstellationBranch(
    val hub: HubId,
    val metricText: String,
    val subLabel: String,
    val active: Boolean,
    val leaves: List<ConstellationLeaf>,
)

/* ========================================================================== */
/* NETWORK TAB ENTRYPOINT                                                     */
/* ========================================================================== */

@Composable
fun NetworkTab(
    entities: Map<String, Entity>,
    wide: Boolean,
    imageLoader: (suspend (String) -> ByteArray)?,
    onService: (domain: String, service: String, data: JsonObject) -> Unit,
    historyLoader: (suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>)? = null,
) {
    val snap = remember(entities) { NetworkDiscovery.discover(entities) }

    var viewMode by remember { mutableStateOf(NetViewMode.Constellation) }
    var selectedHub by remember { mutableStateOf<HubId?>(null) }
    var selectedNodeSlug by remember { mutableStateOf<String?>(null) }
    var clientApFilter by remember { mutableStateOf<String?>(null) }
    var clientBandFilter by remember { mutableStateOf<RadioBand?>(null) }
    var pendingConfirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }
    var activeQrSsid by remember { mutableStateOf<WifiSsid?>(null) }
    var throughputHistory by remember { mutableStateOf<List<ThroughputSample>>(emptyList()) }

    // Seed real 30-minute throughput history from Home Assistant recorder when rate sensors exist
    val downHistId = snap.throughput.downloadEntityId
    val upHistId = snap.throughput.uploadEntityId
    LaunchedEffect(downHistId, upHistId, historyLoader) {
        if (historyLoader == null) return@LaunchedEffect
        val ids = listOfNotNull(downHistId, upHistId).distinct()
        if (ids.isEmpty()) return@LaunchedEffect
        val nowMs = System.currentTimeMillis()
        val raw = runCatching { historyLoader(ids, nowMs - 30L * 60L * 1000L, nowMs) }.getOrNull() ?: return@LaunchedEffect
        val parsed = parseThroughputHistory(
            downRaw = downHistId?.let { raw[it] }.orEmpty(),
            upRaw = upHistId?.let { raw[it] }.orEmpty(),
            downUnit = snap.throughput.downloadUnit,
            upUnit = snap.throughput.uploadUnit,
        )
        if (parsed.isNotEmpty()) {
            throughputHistory = parsed
        }
    }

    // Stream live throughput updates onto the sparkline buffer as Home Assistant pushes new values
    LaunchedEffect(snap.throughput.downloadMbps, snap.throughput.uploadMbps, snap.throughput.isLiveRate) {
        val d = snap.throughput.downloadMbps
        val u = snap.throughput.uploadMbps
        if (d == null && u == null) return@LaunchedEffect
        val nowSec = System.currentTimeMillis() / 1000.0
        val nextPt = ThroughputSample(nowSec, d ?: 0.0, u ?: 0.0)
        val cur = throughputHistory
        val last = cur.lastOrNull()
        val changed = last == null ||
            kotlin.math.abs(last.downloadMbps - nextPt.downloadMbps) > 0.01 ||
            kotlin.math.abs(last.uploadMbps - nextPt.uploadMbps) > 0.01 ||
            (nowSec - last.epochSec) >= 5.0
        if (changed) {
            throughputHistory = (cur + nextPt).takeLast(48)
        }
    }

    fun callEntity(domain: String, service: String, entityId: String) {
        onService(domain, service, buildJsonObject { put("entity_id", entityId) })
    }

    if (!snap.hasAnyData) {
        Box(
            Modifier
                .fillMaxSize()
                .background(NetObsidian.Bg)
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .rise()
                    .widthIn(max = 460.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(NetObsidian.Card)
                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(22.dp))
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(NetObsidian.Cyan.copy(alpha = 0.14f))
                            .border(1.dp, NetObsidian.Cyan.copy(alpha = 0.38f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        MdiIcon("router-network", NetObsidian.Cyan, Modifier.size(20.dp))
                    }
                    Column {
                        Text("No network telemetry", style = WcType.headlineSm, color = NetObsidian.Ink)
                        Text("Connect a router or mesh Wi-Fi integration in Home Assistant", style = WcType.bodySm, color = NetObsidian.InkSub)
                    }
                }
                Text(
                    "Gateways, switches, access points, PoE draw, Wi-Fi SSIDs, and live clients are discovered automatically.",
                    style = WcType.bodySm,
                    color = NetObsidian.InkMuted,
                )
            }
        }
        return
    }

    val gateway = remember(snap) { snap.nodes.firstOrNull { it.kind == NetworkNodeKind.GATEWAY } ?: snap.nodes.firstOrNull() }
    val latencyMetric = remember(snap) { snap.wanMetrics.firstOrNull { "latency" in it.label.lowercase() || "ping" in it.label.lowercase() || it.unit.equals("ms", true) } }
    val downMetric = remember(snap) { snap.wanMetrics.firstOrNull { "down" in it.label.lowercase() || "rx" in it.label.lowercase() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(NetObsidian.Bg)
            .padding(horizontal = if (wide) 20.dp else 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Precision Top Command Bar (matching reference's minimal obsidian header + centered mode pill)
        NetCommandHeader(
            snap = snap,
            gateway = gateway,
            latencyMetric = latencyMetric,
            downMetric = downMetric,
            viewMode = viewMode,
            wide = wide,
            onSelectMode = { mode ->
                viewMode = mode
                if (mode != NetViewMode.Clients) {
                    clientApFilter = null
                    clientBandFilter = null
                }
            },
        )

        AnimatedContent(
            targetState = viewMode,
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "network_view_mode",
        ) { mode ->
            when (mode) {
                NetViewMode.Constellation -> {
                    if (wide) {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(Modifier.weight(1.48f).fillMaxHeight()) {
                                OpticalConstellationStage(
                                    snap = snap,
                                    throughputHistory = throughputHistory,
                                    wide = true,
                                    selectedHub = selectedHub,
                                    selectedNodeSlug = selectedNodeSlug,
                                    onSelectHub = { hub, slug ->
                                        if (selectedHub == hub && selectedNodeSlug == slug) {
                                            selectedHub = null
                                            selectedNodeSlug = null
                                        } else {
                                            selectedHub = hub
                                            selectedNodeSlug = slug
                                        }
                                    },
                                    onInspectClientsForAp = { apMac ->
                                        clientApFilter = apMac
                                        clientBandFilter = null
                                        viewMode = NetViewMode.Clients
                                    },
                                    onInspectBand = { band ->
                                        clientBandFilter = band
                                        clientApFilter = null
                                        viewMode = NetViewMode.Clients
                                    },
                                    onShowQr = { activeQrSsid = it },
                                    onToggleEntity = { d, s, id -> callEntity(d, s, id) },
                                    onRequestRestart = { node ->
                                        val btn = node.restartButton ?: return@OpticalConstellationStage
                                        pendingConfirm = Triple(
                                            "Restart ${node.name}?",
                                            "Devices connected to ${node.name} will briefly disconnect while it reboots.",
                                        ) { callEntity("button", "press", btn.id) }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                TelemetryBentoPanel(
                                    snap = snap,
                                    throughputHistory = throughputHistory,
                                    onJumpToBand = { band ->
                                        clientBandFilter = band
                                        clientApFilter = null
                                        viewMode = NetViewMode.Clients
                                    },
                                    onShowQr = { activeQrSsid = it },
                                    onToggleSsid = { sw -> callEntity("switch", if (sw.on) "turn_off" else "turn_on", sw.id) },
                                    onOpenInfrastructure = { viewMode = NetViewMode.Infrastructure },
                                )
                            }
                        }
                    } else {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OpticalConstellationStage(
                                snap = snap,
                                throughputHistory = throughputHistory,
                                wide = false,
                                selectedHub = selectedHub,
                                selectedNodeSlug = selectedNodeSlug,
                                onSelectHub = { hub, slug ->
                                    if (selectedHub == hub && selectedNodeSlug == slug) {
                                        selectedHub = null
                                        selectedNodeSlug = null
                                    } else {
                                        selectedHub = hub
                                        selectedNodeSlug = slug
                                    }
                                },
                                onInspectClientsForAp = { apMac ->
                                    clientApFilter = apMac
                                    clientBandFilter = null
                                    viewMode = NetViewMode.Clients
                                },
                                onInspectBand = { band ->
                                    clientBandFilter = band
                                    clientApFilter = null
                                    viewMode = NetViewMode.Clients
                                },
                                onShowQr = { activeQrSsid = it },
                                onToggleEntity = { d, s, id -> callEntity(d, s, id) },
                                onRequestRestart = { node ->
                                    val btn = node.restartButton ?: return@OpticalConstellationStage
                                    pendingConfirm = Triple(
                                        "Restart ${node.name}?",
                                        "Devices connected to ${node.name} will briefly disconnect while it reboots.",
                                    ) { callEntity("button", "press", btn.id) }
                                },
                                modifier = Modifier.fillMaxWidth().height(420.dp),
                            )
                            TelemetryBentoPanel(
                                snap = snap,
                                throughputHistory = throughputHistory,
                                onJumpToBand = { band ->
                                    clientBandFilter = band
                                    clientApFilter = null
                                    viewMode = NetViewMode.Clients
                                },
                                onShowQr = { activeQrSsid = it },
                                onToggleSsid = { sw -> callEntity("switch", if (sw.on) "turn_off" else "turn_on", sw.id) },
                                onOpenInfrastructure = { viewMode = NetViewMode.Infrastructure },
                            )
                            Spacer(Modifier.height(12.dp + LocalBottomDockClearance.current))
                        }
                    }
                }

                NetViewMode.Infrastructure -> {
                    InfrastructureDeck(
                        snap = snap,
                        wide = wide,
                        onShowQr = { activeQrSsid = it },
                        onToggleEntity = { d, s, id -> callEntity(d, s, id) },
                        onInspectClients = { apMac ->
                            clientApFilter = apMac
                            clientBandFilter = null
                            viewMode = NetViewMode.Clients
                        },
                        onRequestRestart = { node ->
                            val btn = node.restartButton ?: return@InfrastructureDeck
                            pendingConfirm = Triple(
                                "Restart ${node.name}?",
                                "Devices connected to ${node.name} will briefly disconnect while it reboots.",
                            ) { callEntity("button", "press", btn.id) }
                        },
                        onRequestPoeToggle = { poe, turnOn ->
                            val sw = poe.poeSwitch ?: return@InfrastructureDeck
                            if (!turnOn) {
                                pendingConfirm = Triple(
                                    "Turn off PoE on ${poe.label}?",
                                    "This will cut power to the device connected to this port.",
                                ) { callEntity("switch", "turn_off", sw.id) }
                            } else {
                                callEntity("switch", "turn_on", sw.id)
                            }
                        },
                    )
                }

                NetViewMode.Clients -> {
                    ClientsDirectoryDeck(
                        snap = snap,
                        wide = wide,
                        apFilter = clientApFilter,
                        bandFilter = clientBandFilter,
                        onApFilter = { clientApFilter = it },
                        onBandFilter = { clientBandFilter = it },
                    )
                }
            }
        }
    }

    pendingConfirm?.let { (title, body, run) ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            containerColor = NetObsidian.Card,
            titleContentColor = NetObsidian.Ink,
            textContentColor = NetObsidian.InkSub,
            title = { Text(title, style = WcType.headlineSm) },
            text = { Text(body, style = WcType.bodySm) },
            confirmButton = {
                TextButton(onClick = { pendingConfirm = null; run() }) {
                    Text("Confirm", color = NetObsidian.Rose)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("Cancel", color = NetObsidian.InkSub)
                }
            },
        )
    }

    activeQrSsid?.let { ssid ->
        WifiQrDialog(ssid = ssid, imageLoader = imageLoader) { activeQrSsid = null }
    }
}

/* ========================================================================== */
/* PRECISION COMMAND HEADER                                                   */
/* ========================================================================== */

@Composable
private fun NetCommandHeader(
    snap: NetworkSnapshot,
    gateway: NetworkNode?,
    latencyMetric: WanMetric?,
    downMetric: WanMetric?,
    viewMode: NetViewMode,
    wide: Boolean,
    onSelectMode: (NetViewMode) -> Unit,
) {
    val internetOk = snap.internetOk ?: (snap.onlineNodes > 0)
    val statusColor = if (internetOk) NetObsidian.Emerald else NetObsidian.Danger
    val totalClients = maxOf(snap.onlineClients, snap.totalWifiClients)

    if (wide) {
        Row(
            Modifier.rise().fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Left identity + live optical pulse dot
            Row(
                Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(statusColor.copy(alpha = 0.14f))
                        .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(9.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("router-network", statusColor, Modifier.size(16.dp))
                }
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            gateway?.name ?: "Network Telemetry",
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
                            color = NetObsidian.Ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(NetObsidian.Tile)
                                .border(1.dp, NetObsidian.Border, RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor))
                                Text(
                                    if (internetOk) "Operational" else "Degraded",
                                    style = WcType.label.copy(fontSize = 10.sp),
                                    color = NetObsidian.InkSub,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    val tp = snap.throughput
                    val sub = listOfNotNull(
                        tp.downloadMbps?.let { "↓ ${formatThroughputCompact(it)}" } ?: downMetric?.let { "${it.value} ${it.unit}".trim() },
                        tp.uploadMbps?.let { "↑ ${formatThroughputCompact(it)}" },
                        latencyMetric?.let { "${it.value} ${it.unit}".trim() },
                        gateway?.uptimeIso?.let { formatUptimeAgo(it)?.let { u -> "Up $u" } },
                    ).joinToString("  ·  ")
                    if (sub.isNotBlank()) {
                        Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Center mode switcher (matching reference's subtle obsidian segmented control)
            NetSegmentedPill(viewMode = viewMode, onSelect = onSelectMode)

            // Right micro counters
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HeaderMicroChip(
                    dotColor = NetObsidian.Cyan,
                    text = "${snap.onlineNodes}/${snap.nodes.size} nodes",
                )
                HeaderMicroChip(
                    dotColor = NetObsidian.Emerald,
                    text = "$totalClients clients",
                )
                if (snap.updatesPending > 0) {
                    HeaderMicroChip(
                        dotColor = NetObsidian.Amber,
                        text = "${snap.updatesPending} update",
                    )
                }
            }
        }
    } else {
        Column(Modifier.rise(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
                Spacer(Modifier.width(8.dp))
                Text(
                    gateway?.name ?: "Network",
                    style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                    color = NetObsidian.Ink,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HeaderMicroChip(dotColor = NetObsidian.Cyan, text = "${snap.onlineNodes}/${snap.nodes.size}")
                Spacer(Modifier.width(6.dp))
                HeaderMicroChip(dotColor = NetObsidian.Emerald, text = "$totalClients online")
            }
            NetSegmentedPill(
                viewMode = viewMode,
                onSelect = onSelectMode,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NetSegmentedPill(
    viewMode: NetViewMode,
    onSelect: (NetViewMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NetObsidian.PillTrack)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        NetViewMode.entries.forEach { m ->
            val active = m == viewMode
            val fillRow = modifier != Modifier
            Box(
                Modifier
                    .then(if (!fillRow) Modifier else Modifier.weight(1f))
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) NetObsidian.PillActive else Color.Transparent)
                    .border(
                        width = if (active) 1.dp else 0.dp,
                        color = if (active) NetObsidian.BorderStrong else Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                    )
                    .clickable { onSelect(m) }
                    .padding(horizontal = if (fillRow) 6.dp else 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    m.label,
                    style = WcType.bodySm.copy(
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = if (active) NetObsidian.Ink else NetObsidian.InkMuted,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun HeaderMicroChip(dotColor: Color, text: String) {
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkSub, maxLines = 1, softWrap = false)
    }
}

/* ========================================================================== */
/* INTERACTIVE RADIAL OPTICAL CONSTELLATION STAGE                             */
/* ========================================================================== */

@Composable
private fun OpticalConstellationStage(
    snap: NetworkSnapshot,
    throughputHistory: List<ThroughputSample>,
    wide: Boolean,
    selectedHub: HubId?,
    selectedNodeSlug: String?,
    onSelectHub: (HubId, String?) -> Unit,
    onInspectClientsForAp: (String?) -> Unit,
    onInspectBand: (RadioBand) -> Unit,
    onShowQr: (WifiSsid) -> Unit,
    onToggleEntity: (String, String, String) -> Unit,
    onRequestRestart: (NetworkNode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gateway = remember(snap) { snap.nodes.firstOrNull { it.kind == NetworkNodeKind.GATEWAY } ?: snap.nodes.firstOrNull() }
    val switches = remember(snap) { snap.nodes.filter { it.kind == NetworkNodeKind.SWITCH } }
    val aps = remember(snap) { snap.nodes.filter { it.kind == NetworkNodeKind.ACCESS_POINT } }
    val totalClients = remember(snap) { maxOf(snap.onlineClients, snap.totalWifiClients) }
    val healthPct = remember(snap) {
        if (snap.nodes.isEmpty()) 100 else ((snap.onlineNodes.toDouble() / snap.nodes.size) * 100.0).roundToInt()
    }

    val latencyMetric = remember(snap) { snap.wanMetrics.firstOrNull { "latency" in it.label.lowercase() || "ping" in it.label.lowercase() || it.unit.equals("ms", true) } }
    val downMetric = remember(snap) { snap.wanMetrics.firstOrNull { "down" in it.label.lowercase() || "rx" in it.label.lowercase() } }
    val upMetric = remember(snap) { snap.wanMetrics.firstOrNull { "up" in it.label.lowercase() || "tx" in it.label.lowercase() } }

    val p = NetObsidian.current
    // Build the 5 symmetrical constellation branches around the central Gateway Core
    val branches = remember(snap, switches, aps, totalClients, p) {
        val apLeaves = aps.take(4).map { ap ->
            val cnt = ap.clientCount ?: ap.trackedClientCount
            ConstellationLeaf(
                id = "ap_${ap.slug}",
                label = ap.name.replace(Regex("^(U6|U7|UniFi|AP)[\\s-]*", RegexOption.IGNORE_CASE), "").ifBlank { ap.name }.take(11),
                sub = if (cnt > 0) "$cnt" else null,
                accent = if (ap.online) p.cyan else p.danger,
                online = ap.online,
                nodeSlug = ap.slug,
            )
        }
        val switchLeaves = if (switches.isNotEmpty()) {
            switches.take(3).map { sw ->
                ConstellationLeaf(
                    id = "sw_${sw.slug}",
                    label = sw.name.take(11),
                    sub = sw.cpuPct?.let { "${it.roundToInt()}%" },
                    accent = if (sw.online) p.indigo else p.danger,
                    online = sw.online,
                    nodeSlug = sw.slug,
                )
            } + listOfNotNull(
                snap.totalPoeWatts?.let { w ->
                    ConstellationLeaf(
                        id = "poe_total",
                        label = "PoE",
                        sub = "${String.format(Locale.US, "%.0f", w)}W",
                        accent = p.amber,
                    )
                },
            )
        } else {
            snap.poePorts.take(3).map { poe ->
                ConstellationLeaf(
                    id = "poe_${poe.id}",
                    label = poe.label.take(10),
                    sub = poe.powerWatts?.let { "${it.roundToInt()}W" },
                    accent = p.indigo,
                )
            }
        }

        val wifiLeaves = snap.ssids.take(4).map { s ->
            val on = s.enabledSwitch?.on != false
            ConstellationLeaf(
                id = "ssid_${s.slug}",
                label = s.name.take(11),
                sub = s.clients?.toString(),
                accent = if (on) p.magenta else p.inkMuted,
                online = on,
                ssid = s,
            )
        }

        val bandLeaves = snap.bandBreakdown.take(4).map { (band, cnt) ->
            ConstellationLeaf(
                id = "band_${band.name}",
                label = band.shortLabel,
                sub = "$cnt",
                accent = band.color,
                band = band,
            )
        }

        val tp = snap.throughput
        val wanLeaves = buildList {
            tp.downloadMbps?.let { add(ConstellationLeaf("wan_dn", "Down", formatThroughputCompact(it), p.cyan)) }
                ?: downMetric?.let { add(ConstellationLeaf("wan_dn", "Down", "${it.value} ${it.unit}".trim(), p.cyan)) }
            tp.uploadMbps?.let { add(ConstellationLeaf("wan_up", "Up", formatThroughputCompact(it), p.rose)) }
                ?: upMetric?.let { add(ConstellationLeaf("wan_up", "Up", "${it.value} ${it.unit}".trim(), p.rose)) }
            latencyMetric?.let { add(ConstellationLeaf("wan_lat", "Ping", "${it.value}ms", p.emerald)) }
            if (isEmpty()) {
                add(ConstellationLeaf("wan_isp", "Uplink", if (snap.internetOk != false) "UP" else "DOWN", if (snap.internetOk != false) p.emerald else p.danger))
            }
        }

        val wanHeroText = tp.downloadMbps?.let { "↓ ${formatThroughputCompact(it)}" }
            ?: downMetric?.let { "${it.value} ${it.unit}".trim() }
            ?: latencyMetric?.let { "${it.value} ${it.unit}".trim() }
            ?: if (snap.internetOk != false) "Online" else "Offline"

        listOf(
            ConstellationBranch(
                hub = HubId.SWITCHES,
                metricText = snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: "${switches.size}",
                subLabel = "SWITCHES",
                active = switches.isNotEmpty() || snap.poePorts.isNotEmpty(),
                leaves = switchLeaves,
            ),
            ConstellationBranch(
                hub = HubId.ACCESS_POINTS,
                metricText = "${aps.size}",
                subLabel = "ACCESS POINTS",
                active = aps.isNotEmpty(),
                leaves = apLeaves,
            ),
            ConstellationBranch(
                hub = HubId.INTERNET,
                metricText = wanHeroText,
                subLabel = "INTERNET",
                active = true,
                leaves = wanLeaves,
            ),
            ConstellationBranch(
                hub = HubId.CLIENTS,
                metricText = "$totalClients",
                subLabel = "CLIENTS",
                active = totalClients > 0,
                leaves = bandLeaves,
            ),
            ConstellationBranch(
                hub = HubId.WIFI,
                metricText = "${snap.ssids.count { it.enabledSwitch?.on != false }}",
                subLabel = "WI-FI",
                active = snap.ssids.isNotEmpty(),
                leaves = wifiLeaves,
            ),
        )
    }

    // Smooth continuous optical animations (60fps, calm & restrained)
    val inf = rememberInfiniteTransition(label = "optical_constellation")
    val coreSweepAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
        label = "core_sweep",
    )
    val photonPhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart),
        label = "photon_phase",
    )
    val breath by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "core_breath",
    )

    val textMeasurer = rememberTextMeasurer()
    val hitTargets = remember { ArrayList<Triple<Offset, Float, Pair<HubId, String?>>>(32) }
    val hitTargetSig = remember { arrayOf("") }
    val spokePath = remember { Path() }
    val leafPath = remember { Path() }
    val measuredTextCache = remember { HashMap<String, androidx.compose.ui.text.TextLayoutResult>(48) }

    fun cachedText(key: String, text: String, style: TextStyle): androidx.compose.ui.text.TextLayoutResult {
        measuredTextCache[key]?.let { return it }
        if (measuredTextCache.size > 96) measuredTextCache.clear()
        return textMeasurer.measure(text, style = style).also { measuredTextCache[key] = it }
    }

    Box(
        modifier
            .rise()
            .clip(RoundedCornerShape(22.dp))
            .background(NetObsidian.Stage)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(22.dp)),
    ) {
        // Main Interactive Optical Constellation Canvas
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(branches) {
                    detectTapGestures { tap ->
                        val hit = hitTargets.minByOrNull { (pos, _, _) -> hypot(tap.x - pos.x, tap.y - pos.y) }
                        if (hit != null && hypot(tap.x - hit.first.x, tap.y - hit.first.y) <= hit.second) {
                            onSelectHub(hit.third.first, hit.third.second)
                        } else if (selectedHub != null) {
                            onSelectHub(selectedHub, selectedNodeSlug)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            // Slightly shift center right-up on wide tablet so bottom-left optical HUD has breathing room
            val cx = if (wide) w * 0.53f else w * 0.50f
            val cy = if (wide) h * 0.47f else h * 0.46f
            val center = Offset(cx, cy)
            val minDim = min(w, h)
            val coreR = (minDim * 0.115f).coerceIn(34.dp.toPx(), 52.dp.toPx())
            val hubOrbitR = (minDim * 0.285f).coerceIn(82.dp.toPx(), 150.dp.toPx())
            val leafOrbitR = (minDim * 0.435f).coerceIn(124.dp.toPx(), 224.dp.toPx())

            val sig = "$w|$h|$wide|$selectedHub|${branches.size}|${gateway?.slug}"
            val rebuildHits = hitTargetSig[0] != sig
            if (rebuildHits) {
                hitTargets.clear()
                hitTargets += Triple(center, coreR * 1.25f, HubId.CORE to gateway?.slug)
            }

            // 1. Subtle atmospheric horizon glow (adapts gracefully to Light & Dark modes)
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        p.cyan.copy(alpha = if (p.dark) 0.085f else 0.075f),
                        p.indigo.copy(alpha = if (p.dark) 0.03f else 0.035f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy - minDim * 0.35f),
                    radius = minDim * 0.72f,
                ),
            )

            // 2. Ultra-fine concentric orbital radar rings + radial compass hairlines
            val ringRadii = listOf(coreR * 1.55f, hubOrbitR, leafOrbitR * 0.88f, leafOrbitR * 1.04f)
            ringRadii.forEachIndexed { idx, r ->
                drawCircle(
                    color = p.ringLine.copy(alpha = if (idx == 1) (if (p.dark) 0.08f else 0.11f) else (if (p.dark) 0.045f else 0.065f)),
                    radius = r,
                    center = center,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = if (idx == 2) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 7.dp.toPx())) else null,
                    ),
                )
            }
            for (deg in 0 until 360 step 30) {
                val rad = deg * PI / 180.0
                val p0 = Offset(cx + (coreR * 1.35f) * cos(rad).toFloat(), cy + (coreR * 1.35f) * sin(rad).toFloat())
                val p1 = Offset(cx + (leafOrbitR * 1.04f) * cos(rad).toFloat(), cy + (leafOrbitR * 1.04f) * sin(rad).toFloat())
                drawLine(p.spokeLine, p0, p1, strokeWidth = 0.8.dp.toPx())
            }

            // 3. Draw every radial branch: Core -> Hub -> Curved Leaf fibers + comet photons
            branches.forEachIndexed { bIdx, branch ->
                val isFocused = selectedHub == null || selectedHub == branch.hub || selectedHub == HubId.CORE
                val alphaMul = if (!branch.active) 0.32f else if (isFocused) 1.0f else 0.24f
                val accent = branch.hub.accent(p)
                val rad = branch.hub.angleDeg * PI / 180.0
                val dirX = cos(rad).toFloat()
                val dirY = sin(rad).toFloat()
                val perpX = -dirY
                val perpY = dirX

                val startPt = Offset(cx + dirX * (coreR + 4.dp.toPx()), cy + dirY * (coreR + 4.dp.toPx()))
                val hubPt = Offset(cx + dirX * hubOrbitR, cy + dirY * hubOrbitR)
                val hubR = (minDim * 0.044f).coerceIn(14.dp.toPx(), 21.dp.toPx())
                if (rebuildHits) hitTargets += Triple(hubPt, hubR * 1.8f, branch.hub to null)

                // Graceful slight S-curve from core to hub
                val c1 = Offset(
                    startPt.x + (hubPt.x - startPt.x) * 0.45f + perpX * 8.dp.toPx(),
                    startPt.y + (hubPt.y - startPt.y) * 0.45f + perpY * 8.dp.toPx(),
                )
                val c2 = Offset(
                    startPt.x + (hubPt.x - startPt.x) * 0.72f - perpX * 5.dp.toPx(),
                    startPt.y + (hubPt.y - startPt.y) * 0.72f - perpY * 5.dp.toPx(),
                )
                spokePath.reset()
                spokePath.apply {
                    moveTo(startPt.x, startPt.y)
                    cubicTo(c1.x, c1.y, c2.x, c2.y, hubPt.x, hubPt.y)
                }

                // Optical halo + crisp fiber strand
                drawPath(
                    spokePath,
                    color = accent.copy(alpha = (if (selectedHub == branch.hub) 0.26f else 0.13f) * alphaMul),
                    style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round),
                )
                drawPath(
                    spokePath,
                    brush = Brush.linearGradient(
                        listOf(p.emerald.copy(alpha = 0.62f * alphaMul), accent.copy(alpha = 0.92f * alphaMul)),
                        start = startPt,
                        end = hubPt,
                    ),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                )

                // Subtle luminous comet-tail photon traveling along spoke
                if (branch.active && alphaMul > 0.4f) {
                    val baseU = (photonPhase + bIdx * 0.19f) % 1f
                    drawOpticalComet(startPt, c1, c2, hubPt, baseU, accent, alphaMul, dark = p.dark)
                }

                // Signature small `+` junction node halfway along the spoke
                val midPt = bezierPoint(startPt, c1, c2, hubPt, 0.50f)
                val jR = 5.5.dp.toPx()
                drawCircle(p.stage, radius = jR, center = midPt)
                drawCircle(accent.copy(alpha = 0.50f * alphaMul), radius = jR, center = midPt, style = Stroke(1.dp.toPx()))
                val plusHalf = 2.4.dp.toPx()
                drawLine(p.inkSub.copy(alpha = 0.85f * alphaMul), Offset(midPt.x - plusHalf, midPt.y), Offset(midPt.x + plusHalf, midPt.y), 1.dp.toPx())
                drawLine(p.inkSub.copy(alpha = 0.85f * alphaMul), Offset(midPt.x, midPt.y - plusHalf), Offset(midPt.x, midPt.y + plusHalf), 1.dp.toPx())

                // Secondary curved leaf branches fanning gracefully outward from hub
                val leafCount = branch.leaves.size
                val spreadDeg = when {
                    leafCount <= 1 -> 0.0
                    leafCount == 2 -> 32.0
                    leafCount == 3 -> 52.0
                    else -> 66.0
                }
                branch.leaves.forEachIndexed { lIdx, leaf ->
                    val frac = if (leafCount <= 1) 0f else (lIdx.toFloat() / (leafCount - 1)) - 0.5f
                    val leafDeg = branch.hub.angleDeg + frac * spreadDeg
                    val lRad = leafDeg * PI / 180.0
                    val lDist = leafOrbitR * (if (lIdx % 2 == 0) 1.0f else 0.93f)
                    val leafPt = Offset(cx + cos(lRad).toFloat() * lDist, cy + sin(lRad).toFloat() * lDist)
                    val leafR = (minDim * 0.021f).coerceIn(7.dp.toPx(), 10.dp.toPx())
                    val isLeafSelected = selectedNodeSlug != null && leaf.nodeSlug == selectedNodeSlug
                    val leafAlpha = alphaMul * (if (leaf.online) 1f else 0.45f)

                    val lc1 = Offset(
                        hubPt.x + (leafPt.x - hubPt.x) * 0.45f + perpX * (frac * 14.dp.toPx()),
                        hubPt.y + (leafPt.y - hubPt.y) * 0.45f + perpY * (frac * 14.dp.toPx()),
                    )
                    val lc2 = Offset(
                        hubPt.x + (leafPt.x - hubPt.x) * 0.78f,
                        hubPt.y + (leafPt.y - hubPt.y) * 0.78f,
                    )
                    leafPath.reset()
                    leafPath.apply {
                        moveTo(hubPt.x, hubPt.y)
                        cubicTo(lc1.x, lc1.y, lc2.x, lc2.y, leafPt.x, leafPt.y)
                    }
                    drawPath(
                        leafPath,
                        color = leaf.accent.copy(alpha = (if (isLeafSelected) 0.30f else 0.11f) * leafAlpha),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                    )
                    drawPath(
                        leafPath,
                        color = leaf.accent.copy(alpha = (if (isLeafSelected) 0.95f else 0.58f) * leafAlpha),
                        style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round),
                    )

                    if (leaf.online && leafAlpha > 0.5f) {
                        val u = (photonPhase + bIdx * 0.23f + lIdx * 0.31f) % 1f
                        drawOpticalComet(hubPt, lc1, lc2, leafPt, u, leaf.accent, leafAlpha * 0.85f, tiny = true, dark = p.dark)
                    }

                    // Leaf orb
                    drawCircle(leaf.accent.copy(alpha = (if (isLeafSelected) 0.28f else 0.15f) * leafAlpha), radius = leafR * 1.65f, center = leafPt)
                    drawCircle(p.card, radius = leafR, center = leafPt)
                    drawCircle(
                        leaf.accent.copy(alpha = 0.92f * leafAlpha),
                        radius = leafR,
                        center = leafPt,
                        style = Stroke(width = (if (isLeafSelected) 1.8.dp else 1.25.dp).toPx()),
                    )
                    drawCircle(leaf.accent.copy(alpha = leafAlpha), radius = leafR * 0.36f, center = leafPt)

                    // Leaf micro-label on wide screens (or when focused)
                    if (wide || selectedHub == branch.hub) {
                        val lbl = if (leaf.sub != null) "${leaf.label} · ${leaf.sub}" else leaf.label
                        val tm = cachedText(
                            "leaf|${branch.hub}|$lIdx|$lbl|${p.dark}|$leafAlpha|$wide",
                            lbl,
                            TextStyle(
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                                color = p.inkSub.copy(alpha = 0.88f * leafAlpha),
                            ),
                        )
                        val ox = cos(lRad).toFloat()
                        val oy = sin(lRad).toFloat()
                        val lx = (leafPt.x + ox * (leafR + 6.dp.toPx()) - (if (ox < -0.25f) tm.size.width.toFloat() else if (ox > 0.25f) 0f else tm.size.width / 2f))
                            .coerceIn(6.dp.toPx(), (w - tm.size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                        val ly = (leafPt.y + oy * (leafR + 5.dp.toPx()) - tm.size.height / 2f)
                            .coerceIn(6.dp.toPx(), (h - tm.size.height - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                        drawText(tm, topLeft = Offset(lx, ly))
                    }

                    if (rebuildHits) hitTargets += Triple(leafPt, leafR * 2.2f, branch.hub to leaf.nodeSlug)
                }

                // Primary Hub Luminous Ring
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = (if (selectedHub == branch.hub) 0.32f else 0.18f) * alphaMul), Color.Transparent),
                        center = hubPt,
                        radius = hubR * 2.1f,
                    ),
                    radius = hubR * 2.1f,
                    center = hubPt,
                )
                drawCircle(p.card, radius = hubR, center = hubPt)
                drawCircle(
                    accent.copy(alpha = 0.92f * alphaMul),
                    radius = hubR,
                    center = hubPt,
                    style = Stroke(width = (if (selectedHub == branch.hub) 2.2.dp else 1.5.dp).toPx()),
                )
                // Inner luminous core glyph dot/ring
                drawCircle(accent.copy(alpha = 0.18f * alphaMul), radius = hubR * 0.54f, center = hubPt)
                drawCircle(accent.copy(alpha = 0.95f * alphaMul), radius = hubR * 0.22f, center = hubPt)

                // Hub Title & Metric (crisp uppercase micro-typography with collision-free frosted backing)
                val titleMeasure = cachedText(
                    "hub_t|${branch.hub}|${branch.subLabel}|${p.dark}|$alphaMul|$wide",
                    branch.subLabel,
                    TextStyle(
                        fontSize = if (wide) 9.5.sp else 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.85.sp,
                        color = p.ink.copy(alpha = 0.92f * alphaMul),
                    ),
                )
                val valMeasure = cachedText(
                    "hub_v|${branch.hub}|${branch.metricText}|${p.dark}|$alphaMul|$wide",
                    branch.metricText,
                    style = TextStyle(
                        fontSize = if (wide) 11.5.sp else 10.sp,
                        fontWeight = if (p.dark) FontWeight.Light else FontWeight.Medium,
                        color = accent.copy(alpha = 0.96f * alphaMul),
                    ),
                )
                val blockW = maxOf(titleMeasure.size.width, valMeasure.size.width).toFloat()
                val blockH = (titleMeasure.size.height + valMeasure.size.height + 1.dp.toPx())
                val padX = 6.dp.toPx()
                val padY = 3.dp.toPx()
                val gap = hubR + 8.dp.toPx()
                val (rawBx, rawBy) = when (branch.hub) {
                    HubId.SWITCHES -> (hubPt.x - blockW / 2f) to (hubPt.y - gap - blockH - padY)
                    HubId.ACCESS_POINTS -> (hubPt.x - blockW * 0.45f) to (hubPt.y - gap - blockH - padY)
                    HubId.WIFI -> (hubPt.x - blockW * 0.55f) to (hubPt.y - gap - blockH - padY)
                    HubId.CLIENTS -> (hubPt.x + hubR * 0.55f) to (hubPt.y + hubR * 0.45f)
                    HubId.INTERNET -> (hubPt.x - hubR * 0.55f - blockW) to (hubPt.y + hubR * 0.45f)
                    HubId.CORE -> (hubPt.x - blockW / 2f) to (hubPt.y + gap)
                }
                val bx = rawBx.coerceIn(10.dp.toPx(), (w - blockW - 10.dp.toPx()).coerceAtLeast(10.dp.toPx()))
                val by = rawBy.coerceIn(10.dp.toPx(), (h - blockH - 10.dp.toPx()).coerceAtLeast(10.dp.toPx()))

                drawRoundRect(
                    color = p.stage.copy(alpha = (if (p.dark) 0.84f else 0.90f) * alphaMul),
                    topLeft = Offset(bx - padX, by - padY),
                    size = Size(blockW + padX * 2f, blockH + padY * 2f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                )
                drawText(titleMeasure, topLeft = Offset(bx + (blockW - titleMeasure.size.width) / 2f, by))
                drawText(valMeasure, topLeft = Offset(bx + (blockW - valMeasure.size.width) / 2f, by + titleMeasure.size.height + 1.dp.toPx()))
            }

            // 4. Central Luminous Core Ring (signature multi-stop breathing sweep gradient)
            val haloR = coreR * (1.58f + breath * 0.14f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        p.cyan.copy(alpha = (if (p.dark) 0.26f else 0.20f) + breath * 0.06f),
                        p.emerald.copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = haloR,
                ),
                radius = haloR,
                center = center,
            )

            // Rotating multi-stop luminous ring
            rotate(degrees = coreSweepAngle, pivot = center) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.00f to p.emerald,
                        0.32f to p.cyan,
                        0.66f to p.indigo,
                        0.88f to Color(0xFF14B8A6),
                        1.00f to p.emerald,
                        center = center,
                    ),
                    radius = coreR,
                    center = center,
                    style = Stroke(width = (coreR * 0.28f).coerceIn(8.dp.toPx(), 13.dp.toPx())),
                )
            }
            // Crisp inner core disc
            val innerR = coreR * 0.72f
            drawCircle(p.coreDisc, radius = innerR, center = center)
            drawCircle(p.coreBorder, radius = innerR, center = center, style = Stroke(1.dp.toPx()))

            val pctText = cachedText(
                "core_pct|$healthPct|${p.dark}|$wide",
                "$healthPct%",
                TextStyle(
                    fontSize = if (wide) 18.sp else 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = p.ink,
                ),
            )
            val subCore = cachedText(
                "core_sub|${p.dark}",
                "HEALTH",
                TextStyle(
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.sp,
                    color = p.emerald,
                ),
            )
            drawText(
                pctText,
                topLeft = Offset(center.x - pctText.size.width / 2f, center.y - pctText.size.height / 2f - 4.dp.toPx()),
            )
            drawText(
                subCore,
                topLeft = Offset(center.x - subCore.size.width / 2f, center.y + pctText.size.height / 2f - 3.dp.toPx()),
            )

            if (rebuildHits) hitTargetSig[0] = sig
        }

        // Top-Left Subtle Title Stamp (Global Optical Backbone style)
        Column(
            Modifier
                .align(Alignment.TopStart)
                .padding(16.dp),
        ) {
            Text(
                "Home Optical",
                style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp),
                color = NetObsidian.Ink.copy(alpha = 0.9f),
            )
            Text(
                "Topology",
                style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.2).sp),
                color = NetObsidian.InkSub,
            )
        }

        // Bottom-Left Optical Velocity Wave + Minimalist Traceroute HUD (on wide tablet when nothing selected)
        if (wide && selectedHub == null) {
            OpticalBackboneHud(
                snap = snap,
                throughputHistory = throughputHistory,
                gateway = gateway,
                latencyMetric = latencyMetric,
                downMetric = downMetric,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(16.dp)
                    .width(240.dp),
            )
        }

        // Bottom-Right Subtle Status Legend
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LegendDot(NetObsidian.Emerald, "Healthy")
            LegendDot(NetObsidian.Cyan, "Active Link")
            if (snap.nodes.any { !it.online }) {
                LegendDot(NetObsidian.Danger, "Offline")
            }
        }

        // Floating Frosted Inspector Card (inspired by the video's sleek glowing-rim node card!)
        AnimatedVisibility(
            visible = selectedHub != null,
            enter = fadeIn(tween(180)) + expandVertically(expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(140)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
            modifier = Modifier
                .align(if (wide) Alignment.BottomStart else Alignment.BottomCenter)
                .padding(14.dp)
                .widthIn(max = if (wide) 340.dp else 440.dp),
        ) {
            selectedHub?.let { hub ->
                FrostedHubInspector(
                    hub = hub,
                    selectedNodeSlug = selectedNodeSlug,
                    snap = snap,
                    onClose = { onSelectHub(hub, selectedNodeSlug) },
                    onInspectClientsForAp = onInspectClientsForAp,
                    onInspectBand = onInspectBand,
                    onShowQr = onShowQr,
                    onToggleEntity = onToggleEntity,
                    onRequestRestart = onRequestRestart,
                )
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOpticalComet(
    p0: Offset,
    p1: Offset,
    p2: Offset,
    p3: Offset,
    uHead: Float,
    color: Color,
    alphaMul: Float,
    tiny: Boolean = false,
    dark: Boolean = true,
) {
    val tailSteps = 6
    val tailLen = if (tiny) 0.14f else 0.18f
    for (s in tailSteps downTo 1) {
        val u = (uHead - s * (tailLen / tailSteps)).coerceIn(0f, 1f)
        if (u <= 0.01f) continue
        val pt = bezierPoint(p0, p1, p2, p3, u)
        val frac = 1f - (s.toFloat() / (tailSteps + 1))
        drawCircle(
            color = color.copy(alpha = frac * (if (dark) 0.42f else 0.34f) * alphaMul),
            radius = ((if (tiny) 1.6f else 2.2f) * frac).dp.toPx(),
            center = pt,
        )
    }
    val head = bezierPoint(p0, p1, p2, p3, uHead)
    drawCircle(
        color = color.copy(alpha = (if (dark) 0.35f else 0.28f) * alphaMul),
        radius = (if (tiny) 4.2f else 5.5f).dp.toPx(),
        center = head,
    )
    drawCircle(
        color = (if (dark) Color.White else color).copy(alpha = 0.94f * alphaMul),
        radius = (if (tiny) 1.5f else 2.1f).dp.toPx(),
        center = head,
    )
}

private fun bezierPoint(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t
    return Offset(
        x = uuu * p0.x + 3f * uu * t * p1.x + 3f * u * tt * p2.x + ttt * p3.x,
        y = uuu * p0.y + 3f * uu * t * p1.y + 3f * u * tt * p2.y + ttt * p3.y,
    )
}

/* ========================================================================== */
/* BOTTOM-LEFT OPTICAL BACKBONE HUD (VELOCITY WAVE + HOP TRACEROUTE)          */
/* ========================================================================== */

@Composable
private fun OpticalBackboneHud(
    snap: NetworkSnapshot,
    throughputHistory: List<ThroughputSample>,
    gateway: NetworkNode?,
    latencyMetric: WanMetric?,
    downMetric: WanMetric?,
    modifier: Modifier = Modifier,
) {
    val inf = rememberInfiniteTransition(label = "optical_wave")
    val waveShift by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(4600, easing = LinearEasing), RepeatMode.Restart),
        label = "wave_shift",
    )

    val tp = snap.throughput
    val (heroNumber, heroUnit) = when {
        tp.downloadMbps != null -> formatThroughput(tp.downloadMbps)
        latencyMetric != null -> latencyMetric.value to latencyMetric.unit
        downMetric != null -> downMetric.value to downMetric.unit
        else -> "${snap.onlineClients.takeIf { it > 0 } ?: snap.totalWifiClients}" to "clients"
    }
    val subLine = listOfNotNull(
        tp.uploadMbps?.let { "↑ ${formatThroughputCompact(it)}" },
        if (tp.downloadMbps != null) latencyMetric?.let { "${it.value} ${it.unit}".trim() } else downMetric?.let { "${it.value} ${it.unit} ↓".trim() },
        snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W PoE" },
        gateway?.cpuPct?.let { "CPU ${it.roundToInt()}%" },
    ).joinToString(" · ")

    val hops = remember(snap, gateway, latencyMetric) {
        buildList {
            add(
                Triple(
                    "WAN Uplink",
                    latencyMetric?.let { "${it.value} ${it.unit}".trim() }
                        ?: tp.downloadMbps?.let { "↓ ${formatThroughputCompact(it)}" }
                        ?: if (snap.internetOk != false) "Online" else "Fault",
                    snap.internetOk != false,
                ),
            )
            gateway?.let { gw ->
                add(Triple(gw.name, gw.cpuPct?.let { "${it.roundToInt()}% CPU" } ?: "Online", gw.online))
            }
            snap.nodes.filter { it.kind == NetworkNodeKind.SWITCH }.take(1).forEach { sw ->
                add(Triple(sw.name, snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: "Online", sw.online))
            }
            val apCount = snap.nodes.count { it.kind == NetworkNodeKind.ACCESS_POINT }
            if (apCount > 0) {
                add(Triple("$apCount Access Point${if (apCount == 1) "" else "s"}", "${snap.totalWifiClients} Wi-Fi", true))
            }
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Ultra-light precision telemetry readout (exact Global Optical Backbone typography)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                heroNumber,
                style = WcType.headlineLg.copy(fontSize = 30.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.8).sp),
                color = NetObsidian.Ink,
            )
            Text(
                heroUnit,
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal),
                color = NetObsidian.InkMuted,
                modifier = Modifier.padding(bottom = 5.dp),
            )
            if (tp.downloadMbps != null && tp.isLiveRate) {
                Text(
                    "↓",
                    style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = NetObsidian.Cyan,
                    modifier = Modifier.padding(bottom = 5.dp),
                )
            }
        }
        if (subLine.isNotBlank()) {
            Text(subLine, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        // Live glowing optical throughput waveform (uses real throughput history when available)
        val waveP = NetObsidian.current
        val hasRealWave = throughputHistory.size >= 3 && throughputHistory.any { it.downloadMbps > 0.001 || it.uploadMbps > 0.001 }
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val w = size.width
            val h = size.height
            if (hasRealWave) {
                val maxVal = throughputHistory.maxOf { maxOf(it.downloadMbps, it.uploadMbps) }.coerceAtLeast(0.5)
                val n = throughputHistory.size
                val dnPath = Path()
                val dnFill = Path()
                val upPath = Path()
                var lastDn = Offset.Zero
                throughputHistory.forEachIndexed { i, pt ->
                    val x = w * (i.toFloat() / (n - 1).coerceAtLeast(1))
                    val yDn = h * 0.90f - (pt.downloadMbps / maxVal).toFloat().coerceIn(0f, 1f) * (h * 0.78f)
                    val yUp = h * 0.90f - (pt.uploadMbps / maxVal).toFloat().coerceIn(0f, 1f) * (h * 0.78f)
                    if (i == 0) {
                        dnPath.moveTo(x, yDn)
                        dnFill.moveTo(x, h)
                        dnFill.lineTo(x, yDn)
                        upPath.moveTo(x, yUp)
                    } else {
                        dnPath.lineTo(x, yDn)
                        dnFill.lineTo(x, yDn)
                        upPath.lineTo(x, yUp)
                    }
                    lastDn = Offset(x, yDn)
                }
                dnFill.lineTo(w, h)
                dnFill.close()
                drawPath(dnFill, brush = Brush.verticalGradient(listOf(waveP.cyan.copy(alpha = if (waveP.dark) 0.22f else 0.16f), Color.Transparent)))
                drawPath(upPath, color = waveP.rose.copy(alpha = 0.72f), style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(dnPath, color = waveP.cyan.copy(alpha = 0.24f), style = Stroke(width = 3.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(dnPath, color = waveP.cyan, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(waveP.cyan.copy(alpha = 0.30f), radius = 5.dp.toPx(), center = lastDn)
                drawCircle(if (waveP.dark) Color.White else waveP.cyan, radius = 2.dp.toPx(), center = lastDn)
            } else {
                val steps = 42
                val path = Path()
                val fillPath = Path()
                var leadPt = Offset.Zero
                val leadIdx = (steps * 0.78f).toInt()
                for (i in 0..steps) {
                    val x = w * (i.toFloat() / steps)
                    val norm = i.toFloat() / steps
                    val env = sin(norm * PI).toFloat()
                    val y = h * 0.62f - (sin(norm * 8.5f - waveShift) * 0.42f + sin(norm * 15f + waveShift * 0.7f) * 0.22f) * h * 0.46f * (0.35f + 0.65f * env)
                    if (i == 0) {
                        path.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        path.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    if (i == leadIdx) leadPt = Offset(x, y)
                }
                fillPath.lineTo(w, h)
                fillPath.close()

                drawPath(
                    fillPath,
                    brush = Brush.verticalGradient(listOf(waveP.cyan.copy(alpha = if (waveP.dark) 0.18f else 0.14f), Color.Transparent)),
                )
                drawPath(
                    path,
                    color = waveP.cyan.copy(alpha = 0.22f),
                    style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    path,
                    brush = Brush.horizontalGradient(listOf(waveP.indigo.copy(alpha = 0.45f), waveP.cyan, waveP.cyan.copy(alpha = 0.25f))),
                    style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawCircle(waveP.cyan.copy(alpha = 0.30f), radius = 5.5.dp.toPx(), center = leadPt)
                drawCircle(if (waveP.dark) Color.White else waveP.cyan, radius = 2.2.dp.toPx(), center = leadPt)
            }
        }

        // Minimalist vertical hop traceroute
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Path", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = NetObsidian.InkSub)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(NetObsidian.Tile)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text("${hops.size} hops", style = WcType.label.copy(fontSize = 9.sp), color = NetObsidian.InkMuted)
                }
            }
            hops.forEachIndexed { idx, (name, metric, ok) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (!ok) NetObsidian.Danger else if (idx == 0) NetObsidian.Cyan else NetObsidian.Emerald),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        name,
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = if (idx == 1) NetObsidian.Ink else NetObsidian.InkSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        metric,
                        style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace),
                        color = if (!ok) NetObsidian.Danger else NetObsidian.InkMuted,
                    )
                }
            }
        }
    }
}

/* ========================================================================== */
/* FLOATING FROSTED NODE INSPECTOR (GLOWING TOP RIM)                          */
/* ========================================================================== */

@Composable
private fun FrostedHubInspector(
    hub: HubId,
    selectedNodeSlug: String?,
    snap: NetworkSnapshot,
    onClose: () -> Unit,
    onInspectClientsForAp: (String?) -> Unit,
    onInspectBand: (RadioBand) -> Unit,
    onShowQr: (WifiSsid) -> Unit,
    onToggleEntity: (String, String, String) -> Unit,
    onRequestRestart: (NetworkNode) -> Unit,
) {
    val focusedNode = remember(selectedNodeSlug, hub, snap) {
        selectedNodeSlug?.let { sl -> snap.nodes.firstOrNull { it.slug == sl } }
            ?: when (hub) {
                HubId.CORE -> snap.nodes.firstOrNull { it.kind == NetworkNodeKind.GATEWAY } ?: snap.nodes.firstOrNull()
                HubId.SWITCHES -> snap.nodes.firstOrNull { it.kind == NetworkNodeKind.SWITCH }
                HubId.ACCESS_POINTS -> snap.nodes.firstOrNull { it.kind == NetworkNodeKind.ACCESS_POINT }
                else -> null
            }
    }

    val p = NetObsidian.current
    val hubAccent = hub.accent(p)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(p.inspectorBg)
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(listOf(hubAccent.copy(alpha = 0.65f), p.border)),
                shape = RoundedCornerShape(18.dp),
            )
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(hubAccent))
            Spacer(Modifier.width(8.dp))
            Text(
                focusedNode?.name ?: hub.title,
                style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                color = NetObsidian.Ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(NetObsidian.Tile)
                    .clickable(onClick = onClose),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("close", NetObsidian.InkSub, Modifier.size(14.dp))
            }
        }

        when {
            focusedNode != null && (hub == HubId.CORE || hub == HubId.SWITCHES || hub == HubId.ACCESS_POINTS) -> {
                val uptime = focusedNode.uptimeIso?.let { formatUptimeAgo(it) }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    focusedNode.cpuPct?.let { InspectorStat("${it.roundToInt()}%", "CPU") }
                    focusedNode.memPct?.let { InspectorStat("${it.roundToInt()}%", "Memory") }
                    focusedNode.temperatures.firstOrNull()?.let { (_, deg) -> InspectorStat("${deg.roundToInt()}°", "Temp") }
                    uptime?.let { InspectorStat(it, "Uptime") }
                }
                val meta = listOfNotNull(
                    focusedNode.ip,
                    focusedNode.mac?.uppercase(),
                    (focusedNode.clientCount ?: focusedNode.trackedClientCount).takeIf { it > 0 }?.let { "$it clients" },
                ).joinToString("  ·  ")
                if (meta.isNotBlank()) {
                    Text(meta, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (focusedNode.kind == NetworkNodeKind.ACCESS_POINT && !focusedNode.mac.isNullOrBlank()) {
                        ObsidianActionBtn("View Clients", NetObsidian.Cyan) { onInspectClientsForAp(focusedNode.mac) }
                    }
                    if (focusedNode.restartButton != null) {
                        ObsidianActionBtn("Restart Node", NetObsidian.Rose) { onRequestRestart(focusedNode) }
                    }
                }
            }

            hub == HubId.WIFI -> {
                if (snap.ssids.isEmpty()) {
                    Text("No Wi-Fi SSIDs reported by Home Assistant.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted)
                }
                snap.ssids.take(3).forEach { s ->
                    val on = s.enabledSwitch?.on != false
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(NetObsidian.Tile)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${s.clients ?: 0} connected · ${if (on) "Active" else "Paused"}",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = NetObsidian.InkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (s.qrImageEntity != null) {
                            ObsidianActionBtn("QR", NetObsidian.Cyan) { onShowQr(s) }
                            Spacer(Modifier.width(6.dp))
                        }
                        s.enabledSwitch?.let { sw ->
                            Switch(
                                checked = sw.on,
                                onCheckedChange = { onToggleEntity("switch", if (it) "turn_on" else "turn_off", sw.id) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = NetObsidian.Emerald,
                                    uncheckedTrackColor = NetObsidian.InkFaint,
                                ),
                            )
                        }
                    }
                }
            }

            hub == HubId.CLIENTS -> {
                if (snap.bandBreakdown.isEmpty()) {
                    Text("No client devices detected yet.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        snap.bandBreakdown.forEach { (band, cnt) ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(NetObsidian.Tile)
                                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(10.dp))
                                    .clickable { onInspectBand(band) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(band.color))
                                    Text(band.shortLabel, style = WcType.label.copy(fontSize = 9.5.sp), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.height(3.dp))
                                Text("$cnt", style = WcType.headlineSm.copy(fontWeight = FontWeight.Light), color = NetObsidian.Ink, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }

            hub == HubId.INTERNET -> {
                val tp = snap.throughput
                if (tp.hasThroughput) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tp.downloadMbps?.let { InspectorStat(formatThroughputCompact(it), "Download ↓") }
                        tp.uploadMbps?.let { InspectorStat(formatThroughputCompact(it), "Upload ↑") }
                        snap.wanMetrics.firstOrNull { it.unit.equals("ms", true) }?.let {
                            InspectorStat("${it.value} ${it.unit}", it.label)
                        }
                    }
                } else if (snap.wanMetrics.isNotEmpty()) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        snap.wanMetrics.take(4).forEach { m ->
                            InspectorStat("${m.value}${if (m.unit.isNotBlank()) " ${m.unit}" else ""}", m.label)
                        }
                    }
                } else {
                    Text(
                        if (snap.internetOk != false) "WAN link online. Enable UniFi bandwidth or WAN sensors in Home Assistant for live Mbps."
                        else "WAN link offline.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = NetObsidian.InkMuted,
                    )
                }
            }
            else -> {
                Text("No hardware node details available.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted)
            }
        }
    }
}

@Composable
private fun InspectorStat(value: String, label: String) {
    Column {
        Text(value, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.Light), color = NetObsidian.Ink, maxLines = 1, softWrap = false)
        Text(label, style = WcType.label.copy(fontSize = 9.5.sp), color = NetObsidian.InkMuted, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ObsidianActionBtn(label: String, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = accent, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = NetObsidian.InkMuted)
    }
}

/* ========================================================================== */
/* RIGHT OBSIDIAN TELEMETRY BENTO PANEL (REFERENCE RIGHT SIDEBAR)             */
/* ========================================================================== */

@Composable
private fun TelemetryBentoPanel(
    snap: NetworkSnapshot,
    throughputHistory: List<ThroughputSample>,
    onJumpToBand: (RadioBand) -> Unit,
    onShowQr: (WifiSsid) -> Unit,
    onToggleSsid: (Entity) -> Unit,
    onOpenInfrastructure: () -> Unit,
) {
    val totalClients = maxOf(snap.onlineClients, snap.totalWifiClients)
    val tp = snap.throughput
    val downMetric = remember(snap) { snap.wanMetrics.firstOrNull { "down" in it.label.lowercase() || "rx" in it.label.lowercase() } }
    val upMetric = remember(snap) { snap.wanMetrics.firstOrNull { "up" in it.label.lowercase() || "tx" in it.label.lowercase() } }
    val latencyMetric = remember(snap) { snap.wanMetrics.firstOrNull { "latency" in it.label.lowercase() || "ping" in it.label.lowercase() || it.unit.equals("ms", true) } }
    val avgCpu = remember(snap) {
        val cs = snap.nodes.mapNotNull { it.cpuPct }
        if (cs.isEmpty()) null else cs.average()
    }

    // 0. Live Throughput & Bandwidth Telemetry Card
    LiveThroughputBentoCard(
        snap = snap,
        throughputHistory = throughputHistory,
        latencyMetric = latencyMetric,
    )

    // 1. Primary Metrics Bento Card
    Column(
        Modifier
            .rise()
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Top segmented spectrum health bar (direct match to reference top progress capsules)
        val bp = NetObsidian.current
        val topSegments = remember(snap, bp) {
            val wired = snap.clients.count { it.online && it.radioBand == RadioBand.WIRED }
            val wifi = snap.clients.count { it.online && it.radioBand != RadioBand.WIRED }
            if (wired + wifi > 0) {
                listOf(
                    bp.emerald to wifi.coerceAtLeast(1).toFloat(),
                    bp.indigo to wired.coerceAtLeast(1).toFloat(),
                    bp.amber to snap.nodes.size.coerceAtLeast(1).toFloat(),
                )
            } else {
                listOf(
                    bp.emerald to snap.onlineNodes.coerceAtLeast(1).toFloat(),
                    bp.cyan to snap.ssids.size.coerceAtLeast(1).toFloat(),
                )
            }
        }
        SegmentedGlowBar(topSegments)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BentoMetricTile(
                dotColor = NetObsidian.Emerald,
                label = "Active Clients",
                value = "$totalClients",
                delta = if (snap.totalWifiClients > 0) "${snap.totalWifiClients} Wi-Fi" else "Online",
                deltaColor = NetObsidian.Emerald,
                modifier = Modifier.weight(1f),
            )
            BentoMetricTile(
                dotColor = if (snap.internetOk != false) NetObsidian.Cyan else NetObsidian.Danger,
                label = "WAN Link",
                value = tp.downloadMbps?.let { formatThroughputCompact(it) }
                    ?: downMetric?.let { "${it.value} ${it.unit}".trim() }
                    ?: if (snap.internetOk != false) "Online" else "Down",
                delta = latencyMetric?.let { "${it.value} ${it.unit}".trim() }
                    ?: tp.uploadMbps?.let { "↑ ${formatThroughputCompact(it)}" },
                deltaColor = NetObsidian.Cyan,
                modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BentoMetricTile(
                dotColor = NetObsidian.Indigo,
                label = "Infrastructure",
                value = "${snap.onlineNodes}/${snap.nodes.size}",
                delta = avgCpu?.let { "Avg ${it.roundToInt()}% CPU" },
                deltaColor = NetObsidian.InkSub,
                onClick = onOpenInfrastructure,
                modifier = Modifier.weight(1f),
            )
            BentoMetricTile(
                dotColor = NetObsidian.Amber,
                label = if (snap.totalPoeWatts != null) "PoE Power" else "Upload",
                value = snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" }
                    ?: upMetric?.let { "${it.value} ${it.unit}".trim() }
                    ?: "${snap.ssids.size} SSIDs",
                delta = snap.poePorts.takeIf { it.isNotEmpty() }?.let { "${it.count { p -> p.poeSwitch?.on != false }}/${it.size} ports" },
                deltaColor = NetObsidian.Amber,
                onClick = onOpenInfrastructure,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // 2. Radio Band Breakdown (exact reference "Severity Breakdown" layout)
    if (snap.bandBreakdown.isNotEmpty()) {
        val totalBand = snap.bandBreakdown.sumOf { it.second }.coerceAtLeast(1)
        Column(
            Modifier
                .rise()
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(NetObsidian.Card)
                .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Spectrum Breakdown", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, modifier = Modifier.weight(1f))
                Text("$totalBand tracked", style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted)
            }
            SegmentedGlowBar(snap.bandBreakdown.map { (b, c) -> b.color to c.toFloat() })
            snap.bandBreakdown.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (band, cnt) ->
                        val pct = ((cnt * 100.0) / totalBand).roundToInt()
                        BentoMetricTile(
                            dotColor = band.color,
                            label = band.label,
                            value = "$cnt Devices",
                            delta = "$pct%",
                            deltaColor = band.color,
                            onClick = { onJumpToBand(band) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    // 3. Top Vendors / Wi-Fi Networks Bento Card (exact reference "Category Breakdown" layout)
    if (snap.topVendors.isNotEmpty() || snap.ssids.isNotEmpty()) {
        val vendorColors = listOf(NetObsidian.Magenta, NetObsidian.Cyan, NetObsidian.Indigo, NetObsidian.Emerald, NetObsidian.Amber, NetObsidian.Rose)
        Column(
            Modifier
                .rise()
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(NetObsidian.Card)
                .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (snap.topVendors.isNotEmpty()) {
                Text("Device Manufacturers", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
                SegmentedGlowBar(snap.topVendors.take(5).mapIndexed { i, (_, cnt) -> vendorColors[i % vendorColors.size] to cnt.toFloat() })
                snap.topVendors.take(4).chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEachIndexed { idx, (vendor, cnt) ->
                            val col = vendorColors[(snap.topVendors.indexOfFirst { it.first == vendor }.coerceAtLeast(idx)) % vendorColors.size]
                            BentoMetricTile(
                                dotColor = col,
                                label = vendor,
                                value = "$cnt Online",
                                delta = null,
                                deltaColor = col,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            if (snap.ssids.isNotEmpty()) {
                if (snap.topVendors.isNotEmpty()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(NetObsidian.Border))
                }
                Text("Wi-Fi SSIDs", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
                snap.ssids.forEach { s ->
                    val enabled = s.enabledSwitch?.on != false
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(NetObsidian.Tile)
                            .border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (enabled) NetObsidian.Emerald else NetObsidian.InkFaint))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${s.clients ?: 0} clients · ${if (enabled) "Broadcasting" else "Off"}",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = NetObsidian.InkMuted,
                            )
                        }
                        if (s.qrImageEntity != null) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NetObsidian.Cyan.copy(alpha = 0.12f))
                                    .clickable { onShowQr(s) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("qrcode", NetObsidian.Cyan, Modifier.size(16.dp)) }
                            Spacer(Modifier.width(8.dp))
                        }
                        s.enabledSwitch?.let { sw ->
                            Switch(
                                checked = sw.on,
                                onCheckedChange = { onToggleSsid(sw) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = NetObsidian.Emerald,
                                    uncheckedTrackColor = NetObsidian.InkFaint,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveThroughputBentoCard(
    snap: NetworkSnapshot,
    throughputHistory: List<ThroughputSample>,
    latencyMetric: WanMetric?,
) {
    val tp = snap.throughput
    val p = NetObsidian.current
    val badgeColor = when {
        tp.isLiveRate && tp.hasThroughput -> p.cyan
        tp.hasThroughput -> p.indigo
        latencyMetric != null -> p.emerald
        else -> p.inkMuted
    }
    val badgeLabel = when {
        tp.isLiveRate && tp.hasThroughput -> (tp.sourceLabel ?: "LIVE").uppercase()
        tp.hasThroughput -> (tp.sourceLabel ?: "SPEEDTEST").uppercase()
        latencyMetric != null -> "LATENCY"
        else -> "STANDBY"
    }

    Column(
        Modifier
            .rise()
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Throughput & Bandwidth",
                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                color = NetObsidian.Ink,
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .border(1.dp, badgeColor.copy(alpha = 0.34f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(badgeLabel, style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.5.sp), color = badgeColor)
            }
        }

        if (tp.hasThroughput) {
            val downPair = tp.downloadMbps?.let { formatThroughput(it) }
            val upPair = tp.uploadMbps?.let { formatThroughput(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThroughputDirectionTile(
                    arrow = "↓",
                    label = if (tp.isLiveRate) "Download" else "Down Capacity",
                    value = downPair?.first ?: "—",
                    unit = downPair?.second.orEmpty(),
                    accent = NetObsidian.Cyan,
                    modifier = Modifier.weight(1f),
                )
                ThroughputDirectionTile(
                    arrow = "↑",
                    label = if (tp.isLiveRate) "Upload" else "Up Capacity",
                    value = upPair?.first ?: "—",
                    unit = upPair?.second.orEmpty(),
                    accent = NetObsidian.Magenta,
                    modifier = Modifier.weight(1f),
                )
            }

            // Real-time dual-trace scrolling throughput chart (backed by HA 30m history + live ticks)
            if (throughputHistory.size >= 2) {
                ThroughputSparklineCanvas(
                    samples = throughputHistory,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(68.dp),
                )
            }
        } else if (tp.totalRxGb != null || tp.totalTxGb != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BentoMetricTile(
                    dotColor = NetObsidian.Cyan,
                    label = "Total Received",
                    value = tp.totalRxGb?.let { formatTransferVolumeGb(it) } ?: "—",
                    delta = "RX",
                    deltaColor = NetObsidian.Cyan,
                    modifier = Modifier.weight(1f),
                )
                BentoMetricTile(
                    dotColor = NetObsidian.Magenta,
                    label = "Total Sent",
                    value = tp.totalTxGb?.let { formatTransferVolumeGb(it) } ?: "—",
                    delta = "TX",
                    deltaColor = NetObsidian.Magenta,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(NetObsidian.Tile)
                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MdiIcon("speedometer", NetObsidian.InkMuted, Modifier.size(18.dp))
                Text(
                    "Enable UniFi bandwidth sensors or UniFi WAN / Speedtest in Home Assistant to stream live Mbps.",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = NetObsidian.InkMuted,
                )
            }
        }

        // Secondary strip: Speedtest capacity (when live rate is also active), WAN latency, and cumulative volume
        val metaChips = buildList<Triple<String, String, Color>> {
            if (tp.isLiveRate && (tp.speedtestDownMbps != null || tp.speedtestUpMbps != null)) {
                val dn = tp.speedtestDownMbps?.let { formatThroughputCompact(it) } ?: "—"
                val up = tp.speedtestUpMbps?.let { formatThroughputCompact(it) } ?: "—"
                add(Triple("Speedtest", "$dn / $up", p.indigo))
            }
            snap.wanMetrics
                .filter { it.unit.equals("ms", true) || "latency" in it.label.lowercase() || "ping" in it.label.lowercase() }
                .take(3)
                .forEach { m ->
                    add(Triple(m.label, "${m.value} ${m.unit}".trim(), if (m.healthy) p.emerald else p.amber))
                }
            if (tp.hasThroughput && (tp.totalRxGb != null || tp.totalTxGb != null)) {
                val vol = listOfNotNull(
                    tp.totalRxGb?.let { "↓ ${formatTransferVolumeGb(it)}" },
                    tp.totalTxGb?.let { "↑ ${formatTransferVolumeGb(it)}" },
                ).joinToString(" · ")
                if (vol.isNotBlank()) add(Triple("Transfer", vol, p.inkSub))
            }
        }
        if (metaChips.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                metaChips.forEach { (k, v, col) ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(NetObsidian.Tile)
                            .border(1.dp, NetObsidian.Border, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(col))
                        Text(k, style = WcType.label.copy(fontSize = 9.5.sp), color = NetObsidian.InkMuted)
                        Text(v, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Ink)
                    }
                }
            }
        }

        // Top Bandwidth Consumers (when per-client RX/TX sensors exist)
        val talkers = snap.topTalkers
        if (talkers.isNotEmpty()) {
            val useLive = talkers.any { it.combinedLiveMbps > 0.005 }
            val maxMetric = if (useLive) {
                talkers.maxOf { it.combinedLiveMbps }.coerceAtLeast(0.1)
            } else {
                talkers.maxOf { it.combinedTotalMb }.coerceAtLeast(1.0)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(NetObsidian.Border))
            Text(
                if (useLive) "Top Bandwidth Now" else "Top Data Volume",
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.6.sp),
                color = NetObsidian.InkMuted,
            )
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                talkers.take(4).forEach { client ->
                    val metricVal = if (useLive) client.combinedLiveMbps else client.combinedTotalMb
                    val frac = (metricVal / maxMetric).toFloat().coerceIn(0.06f, 1f)
                    val valueStr = if (useLive) {
                        "↓ ${formatThroughputCompact(client.rxMbps ?: 0.0)} · ↑ ${formatThroughputCompact(client.txMbps ?: 0.0)}"
                    } else {
                        "↓ ${formatTransferVolumeGb((client.totalRxMb ?: 0.0) / 1024.0)} · ↑ ${formatTransferVolumeGb((client.totalTxMb ?: 0.0) / 1024.0)}"
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                client.name,
                                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                color = NetObsidian.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                valueStr,
                                style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace),
                                color = NetObsidian.InkSub,
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(50))
                                .background(NetObsidian.Tile),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(frac)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(50))
                                    .background(Brush.horizontalGradient(listOf(NetObsidian.Cyan, NetObsidian.Magenta))),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThroughputDirectionTile(
    arrow: String,
    label: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(NetObsidian.Tile)
            .border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(arrow, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = accent)
            Text(label, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                value,
                style = WcType.headlineSm.copy(fontSize = 21.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp),
                color = NetObsidian.Ink,
                maxLines = 1,
            )
            if (unit.isNotBlank()) {
                Text(
                    unit,
                    style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                    color = accent,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ThroughputSparklineCanvas(
    samples: List<ThroughputSample>,
    modifier: Modifier = Modifier,
) {
    val p = NetObsidian.current
    val peakMbps = remember(samples) {
        samples.maxOfOrNull { maxOf(it.downloadMbps, it.uploadMbps) }?.coerceAtLeast(0.5) ?: 1.0
    }
    Box(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .background(NetObsidian.Tile)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(13.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val n = samples.size
            if (n < 2) return@Canvas

            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()), 0f)
            drawLine(p.border, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 0.8.dp.toPx(), pathEffect = dash)

            val dnPath = Path()
            val dnFill = Path()
            val upPath = Path()
            var lastDn = Offset.Zero
            var lastUp = Offset.Zero

            samples.forEachIndexed { idx, s ->
                val x = w * (idx.toFloat() / (n - 1).coerceAtLeast(1))
                val yDn = h * 0.92f - (s.downloadMbps / peakMbps).toFloat().coerceIn(0f, 1f) * (h * 0.80f)
                val yUp = h * 0.92f - (s.uploadMbps / peakMbps).toFloat().coerceIn(0f, 1f) * (h * 0.80f)
                if (idx == 0) {
                    dnPath.moveTo(x, yDn)
                    dnFill.moveTo(x, h)
                    dnFill.lineTo(x, yDn)
                    upPath.moveTo(x, yUp)
                } else {
                    dnPath.lineTo(x, yDn)
                    dnFill.lineTo(x, yDn)
                    upPath.lineTo(x, yUp)
                }
                lastDn = Offset(x, yDn)
                lastUp = Offset(x, yUp)
            }
            dnFill.lineTo(w, h)
            dnFill.close()

            drawPath(
                dnFill,
                brush = Brush.verticalGradient(listOf(p.cyan.copy(alpha = if (p.dark) 0.24f else 0.16f), Color.Transparent)),
            )
            drawPath(
                upPath,
                color = p.magenta.copy(alpha = 0.82f),
                style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                dnPath,
                color = p.cyan.copy(alpha = 0.24f),
                style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                dnPath,
                color = p.cyan,
                style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawCircle(p.magenta.copy(alpha = 0.28f), radius = 4.dp.toPx(), center = lastUp)
            drawCircle(p.magenta, radius = 1.8.dp.toPx(), center = lastUp)
            drawCircle(p.cyan.copy(alpha = 0.30f), radius = 5.dp.toPx(), center = lastDn)
            drawCircle(if (p.dark) Color.White else p.cyan, radius = 2.2.dp.toPx(), center = lastDn)
        }
        Text(
            "Peak ${formatThroughputCompact(peakMbps)}",
            style = WcType.label.copy(fontSize = 9.sp, fontFamily = FontFamily.Monospace),
            color = NetObsidian.InkMuted,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
private fun SegmentedGlowBar(segments: List<Pair<Color, Float>>) {
    val total = segments.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
    Row(
        Modifier
            .fillMaxWidth()
            .height(7.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        segments.forEach { (color, weight) ->
            val w = (weight / total).coerceAtLeast(0.06f)
            Box(
                Modifier
                    .weight(w)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.92f)),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun BentoMetricTile(
    dotColor: Color,
    label: String,
    value: String,
    delta: String?,
    deltaColor: Color,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .background(NetObsidian.Tile)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(13.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(dotColor))
            Text(
                label,
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = NetObsidian.InkSub,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                value,
                style = WcType.headlineSm.copy(fontSize = 16.5.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp),
                color = NetObsidian.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (!delta.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(
                    delta,
                    style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace),
                    color = deltaColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/* ========================================================================== */
/* INFRASTRUCTURE DECK (PRECISION HARDWARE, WI-FI, POE)                       */
/* ========================================================================== */

@Composable
private fun InfrastructureDeck(
    snap: NetworkSnapshot,
    wide: Boolean,
    onShowQr: (WifiSsid) -> Unit,
    onToggleEntity: (String, String, String) -> Unit,
    onInspectClients: (String?) -> Unit,
    onRequestRestart: (NetworkNode) -> Unit,
    onRequestPoeToggle: (PoePortControl, Boolean) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (snap.nodes.isEmpty() && snap.poePorts.isEmpty()) {
            Column(
                Modifier
                    .rise()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(NetObsidian.Card)
                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MdiIcon("router-network", NetObsidian.InkMuted, Modifier.size(32.dp))
                Spacer(Modifier.height(8.dp))
                Text("No network hardware detected", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Connect a router or UniFi integration in Home Assistant to monitor gateways, switches, access points, and PoE ports.",
                    style = WcType.bodySm,
                    color = NetObsidian.InkMuted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        val rows = if (wide) snap.nodes.chunked(2) else snap.nodes.map { listOf(it) }
        rows.forEach { rowNodes ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                rowNodes.forEach { node ->
                    ObsidianHardwareCard(
                        node = node,
                        onInspectClients = if (node.kind == NetworkNodeKind.ACCESS_POINT && !node.mac.isNullOrBlank()) {
                            { onInspectClients(node.mac) }
                        } else null,
                        onRestart = if (node.restartButton != null) {
                            { onRequestRestart(node) }
                        } else null,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (wide && rowNodes.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        // PoE Ports Panel
        if (snap.poePorts.isNotEmpty()) {
            Column(
                Modifier
                    .rise()
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(NetObsidian.Card)
                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("PoE Power Delivery", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink, modifier = Modifier.weight(1f))
                    snap.totalPoeWatts?.let { w ->
                        Text(
                            "${String.format(Locale.US, "%.1f", w)} W total",
                            style = WcType.bodySm.copy(fontFamily = FontFamily.Monospace),
                            color = NetObsidian.Amber,
                        )
                    }
                }
                val poeRows = if (wide) snap.poePorts.chunked(2) else snap.poePorts.map { listOf(it) }
                poeRows.forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { poe ->
                            val isOn = poe.poeSwitch?.on != false
                            Row(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(NetObsidian.Tile)
                                    .border(1.dp, NetObsidian.Border, RoundedCornerShape(13.dp))
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(if (isOn) NetObsidian.Amber else NetObsidian.InkFaint))
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(poe.label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        poe.powerWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: if (isOn) "Active" else "Off",
                                        style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                                        color = NetObsidian.InkMuted,
                                    )
                                }
                                poe.poeSwitch?.let {
                                    Switch(
                                        checked = isOn,
                                        onCheckedChange = { next -> onRequestPoeToggle(poe, next) },
                                        colors = SwitchDefaults.colors(
                                            checkedThumbColor = Color.White,
                                            checkedTrackColor = NetObsidian.Amber,
                                            uncheckedTrackColor = NetObsidian.InkFaint,
                                        ),
                                    )
                                }
                            }
                        }
                        if (wide && pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp + LocalBottomDockClearance.current))
    }
}

@Composable
private fun ObsidianHardwareCard(
    node: NetworkNode,
    onInspectClients: (() -> Unit)?,
    onRestart: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val accent = when (node.kind) {
        NetworkNodeKind.GATEWAY -> NetObsidian.Emerald
        NetworkNodeKind.SWITCH -> NetObsidian.Indigo
        NetworkNodeKind.ACCESS_POINT -> NetObsidian.Cyan
    }
    val statusColor = if (node.online) accent else NetObsidian.Danger
    val uptime = remember(node.uptimeIso) { node.uptimeIso?.let { formatUptimeAgo(it) } }
    val clients = node.clientCount ?: node.trackedClientCount

    Column(
        modifier
            .rise()
            .clip(RoundedCornerShape(20.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(statusColor.copy(alpha = 0.13f))
                    .border(1.dp, statusColor.copy(alpha = 0.32f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(node.kind.icon, statusColor, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(node.name, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(node.kind.label, node.ip, uptime?.let { "Up $it" }).joinToString(" · "),
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = NetObsidian.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(statusColor.copy(alpha = 0.13f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    if (node.online) "Online" else "Offline",
                    style = WcType.label.copy(fontSize = 10.sp),
                    color = statusColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        // Ultra-thin precision arc gauges (2.5dp stroke, calm tabular typography)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            node.cpuPct?.let { PrecisionArcGauge("CPU", it, accent) }
            node.memPct?.let { PrecisionArcGauge("RAM", it, NetObsidian.Indigo) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (clients > 0) {
                    Text("$clients clients", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
                }
                node.maxLinkSpeedMbps?.let { spd ->
                    Text("${formatLinkSpeed(spd)} link", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan)
                }
                if (node.rxMbps != null || node.txMbps != null) {
                    val dn = node.rxMbps?.let { "↓ ${formatThroughputCompact(it)}" }
                    val up = node.txMbps?.let { "↑ ${formatThroughputCompact(it)}" }
                    Text(
                        listOfNotNull(dn, up).joinToString(" · "),
                        style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace),
                        color = NetObsidian.InkSub,
                    )
                }
                node.temperatures.firstOrNull()?.let { (_, deg) ->
                    val tempDisp = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(deg, LocalUnitPrefs.current, decimals = 0)
                    Text("$tempDisp thermal", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub)
                }
                node.updateEntity?.str("installed_version")?.let { fw ->
                    Text("v$fw", style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted)
                }
            }
        }

        if (onInspectClients != null || onRestart != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onInspectClients != null) {
                    ObsidianActionBtn("Clients ($clients)", NetObsidian.Cyan, onInspectClients)
                }
                if (onRestart != null) {
                    ObsidianActionBtn("Restart", NetObsidian.Rose, onRestart)
                }
            }
        }
    }
}

@Composable
private fun PrecisionArcGauge(label: String, pct: Double, accent: Color) {
    val clamped = pct.coerceIn(0.0, 100.0).toFloat()
    val animPct by animateFloatAsState(clamped, tween(650), label = "arc_$label")
    val gp = NetObsidian.current
    val ringColor = when {
        clamped >= 85f -> gp.danger
        clamped >= 68f -> gp.amber
        else -> accent
    }
    Box(Modifier.size(54.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.8.dp.toPx()
            val inset = stroke / 2f + 2.dp.toPx()
            val sz = Size(size.width - inset * 2, size.height - inset * 2)
            drawArc(
                color = gp.arcTrack,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = sz,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = ringColor,
                startAngle = 135f,
                sweepAngle = 270f * (animPct / 100f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = sz,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${clamped.roundToInt()}%", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
            Text(label, style = WcType.label.copy(fontSize = 8.sp), color = NetObsidian.InkMuted)
        }
    }
}

/* ========================================================================== */
/* CLIENTS DIRECTORY DECK (HIGH-DENSITY TABULAR TELEMETRY)                    */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClientsDirectoryDeck(
    snap: NetworkSnapshot,
    wide: Boolean,
    apFilter: String?,
    bandFilter: RadioBand?,
    onApFilter: (String?) -> Unit,
    onBandFilter: (RadioBand?) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var onlineOnly by remember { mutableStateOf(true) }
    var sortByBandwidth by remember { mutableStateOf(false) }

    val apNameByMac = remember(snap.nodes) {
        snap.nodes.mapNotNull { n -> n.mac?.lowercase()?.let { it to n.name } }.toMap()
    }
    val filtered = remember(snap.clients, query, onlineOnly, sortByBandwidth, apFilter, bandFilter) {
        val q = query.trim().lowercase()
        val base = snap.clients.filter { c ->
            if (onlineOnly && !c.online) return@filter false
            if (bandFilter != null && c.radioBand != bandFilter) return@filter false
            if (!apFilter.isNullOrBlank() && !c.apMac.equals(apFilter, ignoreCase = true)) return@filter false
            if (q.isNotBlank()) {
                val hay = "${c.name} ${c.ip.orEmpty()} ${c.vendor.orEmpty()} ${c.essid.orEmpty()}".lowercase()
                if (q !in hay) return@filter false
            }
            true
        }
        if (sortByBandwidth) {
            base.sortedWith(
                compareByDescending<NetworkClient> { it.combinedLiveMbps }
                    .thenByDescending { it.combinedTotalMb }
                    .thenBy { it.name.lowercase() },
            )
        } else {
            base
        }
    }

    Column(
        Modifier
            .rise()
            .fillMaxSize()
            .clip(RoundedCornerShape(20.dp))
            .background(NetObsidian.Card)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (wide) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search hostname, IP, vendor…", style = WcType.bodySm, color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    textStyle = WcType.bodySm.copy(color = NetObsidian.Ink),
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NetObsidian.Cyan,
                        unfocusedBorderColor = NetObsidian.Border,
                        focusedContainerColor = NetObsidian.Tile,
                        unfocusedContainerColor = NetObsidian.Tile,
                        cursorColor = NetObsidian.Cyan,
                    ),
                    modifier = Modifier.weight(1f),
                )
                ObsidianFilterChip(
                    label = if (onlineOnly) "Online (${snap.onlineClients})" else "All (${snap.clients.size})",
                    active = onlineOnly,
                    accent = NetObsidian.Emerald,
                ) { onlineOnly = !onlineOnly }
                if (snap.hasClientBandwidth) {
                    ObsidianFilterChip(
                        label = "Top Bandwidth",
                        active = sortByBandwidth,
                        accent = NetObsidian.Cyan,
                    ) { sortByBandwidth = !sortByBandwidth }
                }
            }
        } else {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search hostname, IP, vendor…", style = WcType.bodySm, color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                textStyle = WcType.bodySm.copy(color = NetObsidian.Ink),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = NetObsidian.Cyan,
                    unfocusedBorderColor = NetObsidian.Border,
                    focusedContainerColor = NetObsidian.Tile,
                    unfocusedContainerColor = NetObsidian.Tile,
                    cursorColor = NetObsidian.Cyan,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Band, online/bandwidth & AP filter chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!wide) {
                ObsidianFilterChip(
                    label = if (onlineOnly) "Online (${snap.onlineClients})" else "All (${snap.clients.size})",
                    active = onlineOnly,
                    accent = NetObsidian.Emerald,
                ) { onlineOnly = !onlineOnly }
                if (snap.hasClientBandwidth) {
                    ObsidianFilterChip(
                        label = "Top Bandwidth",
                        active = sortByBandwidth,
                        accent = NetObsidian.Cyan,
                    ) { sortByBandwidth = !sortByBandwidth }
                }
            }
            ObsidianFilterChip("All Bands", bandFilter == null && apFilter == null, NetObsidian.Cyan) {
                onBandFilter(null); onApFilter(null)
            }
            snap.bandBreakdown.forEach { (band, cnt) ->
                ObsidianFilterChip("${band.shortLabel} · $cnt", bandFilter == band, band.color) {
                    onBandFilter(if (bandFilter == band) null else band)
                }
            }
            if (!apFilter.isNullOrBlank()) {
                val apTitle = apNameByMac[apFilter.lowercase()] ?: apFilter
                ObsidianFilterChip("AP: $apTitle ×", true, NetObsidian.Cyan) { onApFilter(null) }
            }
        }

        if (filtered.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdiIcon("devices", NetObsidian.InkMuted, Modifier.size(30.dp))
                    Text(
                        if (snap.clients.isEmpty()) "No network clients reported" else "No clients match your filter",
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = NetObsidian.Ink,
                    )
                    if (query.isNotBlank() || bandFilter != null || !apFilter.isNullOrBlank() || onlineOnly) {
                        ObsidianActionBtn("Clear filters", NetObsidian.Cyan) {
                            query = ""
                            onlineOnly = false
                            sortByBandwidth = false
                            onBandFilter(null)
                            onApFilter(null)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp + LocalBottomDockClearance.current),
            ) {
                val rows = if (wide) filtered.chunked(2) else filtered.map { listOf(it) }
                items(rows, key = { it.joinToString("_") { c -> c.entityId } }) { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { c ->
                            ObsidianClientRow(c, apNameByMac[c.apMac?.lowercase()], wide = wide, modifier = Modifier.weight(1f))
                        }
                        if (wide && pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ObsidianFilterChip(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) accent.copy(alpha = 0.16f) else NetObsidian.Tile)
            .border(1.dp, if (active) accent.copy(alpha = 0.45f) else NetObsidian.Border, RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
            color = if (active) accent else NetObsidian.InkSub,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ObsidianClientRow(c: NetworkClient, apName: String?, wide: Boolean = true, modifier: Modifier = Modifier) {
    val bandColor = c.radioBand.color
    val wifiGen = friendlyWifiGen(c.radioProto)
    val bwText = when {
        c.rxMbps != null || c.txMbps != null ->
            "↓ ${formatThroughputCompact(c.rxMbps ?: 0.0)} · ↑ ${formatThroughputCompact(c.txMbps ?: 0.0)}"
        c.totalRxMb != null || c.totalTxMb != null ->
            "↓ ${formatTransferVolumeGb((c.totalRxMb ?: 0.0) / 1024.0)} · ↑ ${formatTransferVolumeGb((c.totalTxMb ?: 0.0) / 1024.0)}"
        else -> null
    }
    val rightLine = listOfNotNull(
        c.ip,
        c.linkSpeedMbps?.let { formatLinkSpeed(it) },
    ).joinToString(" · ")
    val tag = if (c.isGuest) "Guest" else c.essid ?: if (c.radioBand == RadioBand.WIRED) "Ethernet" else null
    val meta = listOfNotNull(
        c.radioBand.shortLabel,
        wifiGen,
        apName,
        c.vendor?.take(16),
    ).joinToString(" · ")

    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NetObsidian.Tile)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (c.online) bandColor else NetObsidian.InkFaint),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    c.name,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = if (c.online) NetObsidian.Ink else NetObsidian.InkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(meta, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (wide) {
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (bwText != null) {
                        Text(bwText, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan, maxLines = 1, softWrap = false)
                    }
                    if (rightLine.isNotBlank()) {
                        Text(rightLine, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub, maxLines = 1, softWrap = false)
                    }
                    if (!tag.isNullOrBlank()) {
                        Text(
                            tag,
                            style = WcType.bodySm.copy(fontSize = 10.5.sp),
                            color = if (c.isGuest) NetObsidian.Amber else bandColor.copy(alpha = 0.85f),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            } else if (!tag.isNullOrBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    tag,
                    style = WcType.bodySm.copy(fontSize = 10.5.sp),
                    color = if (c.isGuest) NetObsidian.Amber else bandColor.copy(alpha = 0.85f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (!wide && (bwText != null || rightLine.isNotBlank())) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                if (rightLine.isNotBlank()) {
                    Text(rightLine, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (bwText != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(bwText, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/* ========================================================================== */
/* WI-FI QR CODE DIALOG                                                       */
/* ========================================================================== */

@Composable
private fun WifiQrDialog(
    ssid: WifiSsid,
    imageLoader: (suspend (String) -> ByteArray)?,
    onDismiss: () -> Unit,
) {
    val pic = ssid.qrImageEntity?.str("entity_picture")
    val bmp = rememberArtwork(pic, imageLoader)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .clip(RoundedCornerShape(22.dp))
                .background(NetObsidian.Card)
                .border(1.dp, NetObsidian.BorderStrong, RoundedCornerShape(22.dp))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Join ${ssid.name}", style = WcType.headlineSm, color = NetObsidian.Ink)
            Text("Point any camera at this QR code to connect.", style = WcType.bodySm, color = NetObsidian.InkSub)
            Box(
                Modifier
                    .size(220.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(bmp, contentDescription = "Wi-Fi QR code", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    Text("Loading QR…", style = WcType.bodySm, color = Color(0xFF52565E))
                }
            }
            TextButton(onClick = onDismiss) { Text("Done", color = NetObsidian.Cyan) }
        }
    }
}
