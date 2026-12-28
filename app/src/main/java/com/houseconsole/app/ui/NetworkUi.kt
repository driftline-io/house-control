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
import com.houseconsole.core.ha.HouseControlProtocol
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
    onToggleRedactIds: ((Boolean) -> Unit)? = null,
    wanProbeOk: Boolean? = null,
    haBrainState: HouseControlProtocol.StateSnapshot? = null,
    onAckSentinel: ((String, Boolean, Boolean) -> Unit)? = null,
) {
    val rawSnap = remember(entities) { NetworkDiscovery.discover(entities) }
    val snap = remember(rawSnap, wanProbeOk) {
        if (rawSnap.internetOk != null || wanProbeOk == null) rawSnap else rawSnap.copy(internetOk = wanProbeOk)
    }
    val hasSentinelCard = (haBrainState?.sentinelIncidents?.isNotEmpty() == true) || (haBrainState?.sentinelConfigured == true)
    val redactIds = LocalRedactHardwareIds.current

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
                    .widthIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (hasSentinelCard && onAckSentinel != null) {
                    SentinelIncidentDeck(haBrainState, onAckSentinel)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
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
            redactIds = redactIds,
            onToggleRedactIds = onToggleRedactIds,
            onSelectMode = { mode ->
                viewMode = mode
                if (mode != NetViewMode.Clients) {
                    clientApFilter = null
                    clientBandFilter = null
                }
            },
        )

        if (hasSentinelCard && onAckSentinel != null) {
            SentinelIncidentDeck(haBrainState, onAckSentinel)
        }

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
