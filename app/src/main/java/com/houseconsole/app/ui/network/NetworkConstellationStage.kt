package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun OpticalConstellationStage(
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
                    ConstellationLeaf(id = "poe_total", label = "PoE", sub = "${String.format(Locale.US, "%.0f", w)}W", accent = p.amber)
                },
            )
        } else {
            snap.poePorts.take(3).map { poe ->
                ConstellationLeaf(id = "poe_${poe.id}", label = poe.label.take(10), sub = poe.powerWatts?.let { "${it.roundToInt()}W" }, accent = p.indigo)
            }
        }

        val wifiLeaves = snap.ssids.take(4).map { s ->
            val on = s.enabledSwitch?.on != false
            ConstellationLeaf(id = "ssid_${s.slug}", label = s.name.take(11), sub = s.clients?.toString(), accent = if (on) p.magenta else p.inkMuted, online = on, ssid = s)
        }

        val bandLeaves = snap.bandBreakdown.take(4).map { (band, cnt) ->
            ConstellationLeaf(id = "band_${band.name}", label = band.shortLabel, sub = "$cnt", accent = band.color, band = band)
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
            ConstellationBranch(HubId.SWITCHES, snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: "${switches.size}", "SWITCHES", switches.isNotEmpty() || snap.poePorts.isNotEmpty(), switchLeaves),
            ConstellationBranch(HubId.ACCESS_POINTS, "${aps.size}", "ACCESS POINTS", aps.isNotEmpty(), apLeaves),
            ConstellationBranch(HubId.INTERNET, wanHeroText, "INTERNET", true, wanLeaves),
            ConstellationBranch(HubId.CLIENTS, "$totalClients", "CLIENTS", totalClients > 0, bandLeaves),
            ConstellationBranch(HubId.WIFI, "${snap.ssids.count { it.enabledSwitch?.on != false }}", "WI-FI", snap.ssids.isNotEmpty(), wifiLeaves),
        )
    }

    val inf = if (LocalReducedMotion.current) null else rememberInfiniteTransition(label = "optical_constellation")
    val coreSweepState = inf?.animateFloat(0f, 360f, infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart), label = "core_sweep")
    val photonPhaseState = inf?.animateFloat(0f, 1f, infiniteRepeatable(tween(4200, easing = LinearEasing), RepeatMode.Restart), label = "photon_phase")
    val breathState = inf?.animateFloat(0f, 1f, infiniteRepeatable(tween(3200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "core_breath")

    Box(
        modifier
            .rise()
            .clip(RoundedCornerShape(22.dp))
            .background(NetObsidian.Stage)
            .border(1.dp, NetObsidian.Border, RoundedCornerShape(22.dp)),
    ) {
        OpticalConstellationCanvas(
            branches = branches,
            gatewaySlug = gateway?.slug,
            healthPct = healthPct,
            wide = wide,
            selectedHub = selectedHub,
            selectedNodeSlug = selectedNodeSlug,
            coreSweepState = coreSweepState,
            photonPhaseState = photonPhaseState,
            breathState = breathState,
            p = p,
            onSelectHub = onSelectHub,
            modifier = Modifier.fillMaxSize(),
        )

        Column(Modifier.align(Alignment.TopStart).padding(16.dp)) {
            Text("Home Optical", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp), color = NetObsidian.Ink.copy(alpha = 0.9f))
            Text("Topology", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.2).sp), color = NetObsidian.InkSub)
        }

        if (wide && selectedHub == null) {
            OpticalBackboneHud(
                snap = snap,
                throughputHistory = throughputHistory,
                gateway = gateway,
                latencyMetric = latencyMetric,
                downMetric = downMetric,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp).width(240.dp),
            )
        }

        Row(
            Modifier.align(Alignment.BottomEnd).padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NetLegendDot(NetObsidian.Emerald, "Healthy")
            NetLegendDot(NetObsidian.Cyan, "Active Link")
            if (snap.nodes.any { !it.online }) {
                NetLegendDot(NetObsidian.Danger, "Offline")
            }
        }

        AnimatedVisibility(
            visible = selectedHub != null,
            enter = fadeIn(tween(180)) + expandVertically(expandFrom = Alignment.Bottom),
            exit = fadeOut(tween(140)) + shrinkVertically(shrinkTowards = Alignment.Bottom),
            modifier = Modifier.align(if (wide) Alignment.BottomStart else Alignment.BottomCenter).padding(14.dp).widthIn(max = if (wide) 340.dp else 440.dp),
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
