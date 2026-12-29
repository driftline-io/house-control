package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun TelemetryBentoPanel(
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

    LiveThroughputBentoCard(snap = snap, throughputHistory = throughputHistory, latencyMetric = latencyMetric)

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
        val bp = NetObsidian.current
        val topSegments = remember(snap, bp) {
            val wired = snap.clients.count { it.online && it.radioBand == RadioBand.WIRED }
            val wifi = snap.clients.count { it.online && it.radioBand != RadioBand.WIRED }
            if (wired + wifi > 0) {
                listOf(bp.emerald to wifi.coerceAtLeast(1).toFloat(), bp.indigo to wired.coerceAtLeast(1).toFloat(), bp.amber to snap.nodes.size.coerceAtLeast(1).toFloat())
            } else {
                listOf(bp.emerald to snap.onlineNodes.coerceAtLeast(1).toFloat(), bp.cyan to snap.ssids.size.coerceAtLeast(1).toFloat())
            }
        }
        SegmentedGlowBar(topSegments)

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BentoMetricTile(
                dotColor = NetObsidian.Emerald, label = "Active Clients", value = "$totalClients",
                delta = if (snap.totalWifiClients > 0) "${snap.totalWifiClients} Wi-Fi" else "Online",
                deltaColor = NetObsidian.Emerald, modifier = Modifier.weight(1f),
            )
            BentoMetricTile(
                dotColor = if (snap.internetOk != false) NetObsidian.Cyan else NetObsidian.Danger,
                label = "WAN Link",
                value = tp.downloadMbps?.let { formatThroughputCompact(it) } ?: downMetric?.let { "${it.value} ${it.unit}".trim() } ?: if (snap.internetOk != false) "Online" else "Down",
                delta = latencyMetric?.let { "${it.value} ${it.unit}".trim() } ?: tp.uploadMbps?.let { "↑ ${formatThroughputCompact(it)}" },
                deltaColor = NetObsidian.Cyan, modifier = Modifier.weight(1f),
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BentoMetricTile(
                dotColor = NetObsidian.Indigo, label = "Infrastructure", value = "${snap.onlineNodes}/${snap.nodes.size}",
                delta = avgCpu?.let { "Avg ${it.roundToInt()}% CPU" }, deltaColor = NetObsidian.InkSub,
                onClick = onOpenInfrastructure, modifier = Modifier.weight(1f),
            )
            BentoMetricTile(
                dotColor = NetObsidian.Amber,
                label = if (snap.totalPoeWatts != null) "PoE Power" else "Upload",
                value = snap.totalPoeWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: upMetric?.let { "${it.value} ${it.unit}".trim() } ?: "${snap.ssids.size} SSIDs",
                delta = snap.poePorts.takeIf { it.isNotEmpty() }?.let { "${it.count { p -> p.poeSwitch?.on != false }}/${it.size} ports" },
                deltaColor = NetObsidian.Amber, onClick = onOpenInfrastructure, modifier = Modifier.weight(1f),
            )
        }
    }

    if (snap.bandBreakdown.isNotEmpty()) {
        val totalBand = snap.bandBreakdown.sumOf { it.second }.coerceAtLeast(1)
        Column(
            Modifier.rise().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(14.dp),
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
                        BentoMetricTile(band.color, band.label, "$cnt Devices", "$pct%", band.color, modifier = Modifier.weight(1f), onClick = { onJumpToBand(band) })
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    if (snap.topVendors.isNotEmpty() || snap.ssids.isNotEmpty()) {
        val vendorColors = listOf(NetObsidian.Magenta, NetObsidian.Cyan, NetObsidian.Indigo, NetObsidian.Emerald, NetObsidian.Amber, NetObsidian.Rose)
        Column(
            Modifier.rise().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (snap.topVendors.isNotEmpty()) {
                Text("Device Manufacturers", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
                SegmentedGlowBar(snap.topVendors.take(5).mapIndexed { i, (_, cnt) -> vendorColors[i % vendorColors.size] to cnt.toFloat() })
                snap.topVendors.take(4).chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEachIndexed { idx, (vendor, cnt) ->
                            val col = vendorColors[(snap.topVendors.indexOfFirst { it.first == vendor }.coerceAtLeast(idx)) % vendorColors.size]
                            BentoMetricTile(col, vendor, "$cnt Online", null, col, modifier = Modifier.weight(1f))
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
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(if (enabled) NetObsidian.Emerald else NetObsidian.InkFaint))
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${s.clients ?: 0} clients · ${if (enabled) "Broadcasting" else "Off"}", style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted)
                        }
                        if (s.qrImageEntity != null) {
                            Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(NetObsidian.Cyan.copy(alpha = 0.12f)).clickable { onShowQr(s) }, contentAlignment = Alignment.Center) {
                                MdiIcon("qrcode", NetObsidian.Cyan, Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        s.enabledSwitch?.let { sw ->
                            Switch(
                                checked = sw.on,
                                onCheckedChange = { onToggleSsid(sw) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NetObsidian.Emerald, uncheckedTrackColor = NetObsidian.InkFaint),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SegmentedGlowBar(segments: List<Pair<Color, Float>>) {
    val total = segments.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
    Row(Modifier.fillMaxWidth().height(7.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        segments.forEach { (color, weight) ->
            val w = (weight / total).coerceAtLeast(0.06f)
            Box(
                Modifier.weight(w).fillMaxHeight().clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.92f)))),
            )
        }
    }
}

@Composable
internal fun BentoMetricTile(
    dotColor: Color,
    label: String,
    value: String,
    delta: String?,
    deltaColor: Color,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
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
            Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(value, style = WcType.headlineSm.copy(fontSize = 16.5.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.2).sp), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (!delta.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                Text(delta, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = deltaColor, maxLines = 1, softWrap = false)
            }
        }
    }
}
