package com.houseconsole.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HouseUnits
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun InfrastructureDeck(
    snap: NetworkSnapshot,
    wide: Boolean,
    onShowQr: (WifiSsid) -> Unit,
    onToggleEntity: (String, String, String) -> Unit,
    onInspectClients: (String?) -> Unit,
    onRequestRestart: (NetworkNode) -> Unit,
    onRequestPoeToggle: (PoePortControl, Boolean) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (snap.nodes.isEmpty() && snap.poePorts.isEmpty()) {
            Column(
                Modifier.rise().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                MdiIcon("router-network", NetObsidian.InkMuted, Modifier.size(32.dp))
                Spacer(Modifier.height(8.dp))
                Text("No network hardware detected", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Connect a router or UniFi integration in Home Assistant to monitor gateways, switches, access points, and PoE ports.",
                    style = WcType.bodySm, color = NetObsidian.InkMuted, textAlign = TextAlign.Center,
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

        if (snap.poePorts.isNotEmpty()) {
            Column(
                Modifier.rise().fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("PoE Power Delivery", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink, modifier = Modifier.weight(1f))
                    snap.totalPoeWatts?.let { w ->
                        Text("${String.format(Locale.US, "%.1f", w)} W total", style = WcType.bodySm.copy(fontFamily = FontFamily.Monospace), color = NetObsidian.Amber)
                    }
                }
                val poeRows = if (wide) snap.poePorts.chunked(2) else snap.poePorts.map { listOf(it) }
                poeRows.forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { poe ->
                            val isOn = poe.poeSwitch?.on != false
                            Row(
                                Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(13.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(if (isOn) NetObsidian.Amber else NetObsidian.InkFaint))
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(poe.label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(poe.powerWatts?.let { "${String.format(Locale.US, "%.1f", it)} W" } ?: if (isOn) "Active" else "Off", style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted)
                                }
                                poe.poeSwitch?.let {
                                    Switch(
                                        checked = isOn,
                                        onCheckedChange = { next -> onRequestPoeToggle(poe, next) },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NetObsidian.Amber, uncheckedTrackColor = NetObsidian.InkFaint),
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
internal fun ObsidianHardwareCard(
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
        modifier.rise().clip(RoundedCornerShape(20.dp)).background(NetObsidian.Card).border(1.dp, NetObsidian.Border, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(statusColor.copy(alpha = 0.13f)).border(1.dp, statusColor.copy(alpha = 0.32f), RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                MdiIcon(node.kind.icon, statusColor, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(node.name, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val maskedIp = com.houseconsole.core.ha.HardwareIdRedactor.maskIp(node.ip, LocalRedactHardwareIds.current).takeIf { it.isNotBlank() }
                Text(listOfNotNull(node.kind.label, maskedIp, uptime?.let { "Up $it" }).joinToString(" · "), style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(50)).background(statusColor.copy(alpha = 0.13f)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                Text(if (node.online) "Online" else "Offline", style = WcType.label.copy(fontSize = 10.sp), color = statusColor, maxLines = 1, softWrap = false)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            node.cpuPct?.let { PrecisionArcGauge("CPU", it, accent) }
            node.memPct?.let { PrecisionArcGauge("RAM", it, NetObsidian.Indigo) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (clients > 0) Text("$clients clients", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
                node.maxLinkSpeedMbps?.let { spd -> Text("${formatLinkSpeed(spd)} link", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Cyan) }
                if (node.rxMbps != null || node.txMbps != null) {
                    val dn = node.rxMbps?.let { "↓ ${formatThroughputCompact(it)}" }
                    val up = node.txMbps?.let { "↑ ${formatThroughputCompact(it)}" }
                    Text(listOfNotNull(dn, up).joinToString(" · "), style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub)
                }
                node.temperatures.firstOrNull()?.let { (_, deg) ->
                    val tempDisp = HouseUnits.formatCanonicalTempC(deg, LocalUnitPrefs.current, decimals = 0)
                    Text("$tempDisp thermal", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub)
                }
                node.updateEntity?.str("installed_version")?.let { fw ->
                    Text("v$fw", style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted)
                }
            }
        }

        if (onInspectClients != null || onRestart != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onInspectClients != null) ObsidianActionBtn("Clients ($clients)", NetObsidian.Cyan, onInspectClients)
                if (onRestart != null) ObsidianActionBtn("Restart", NetObsidian.Rose, onRestart)
            }
        }
    }
}

@Composable
internal fun PrecisionArcGauge(label: String, pct: Double, accent: Color) {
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
            drawArc(color = gp.arcTrack, startAngle = 135f, sweepAngle = 270f, useCenter = false, topLeft = Offset(inset, inset), size = sz, style = Stroke(stroke, cap = StrokeCap.Round))
            drawArc(color = ringColor, startAngle = 135f, sweepAngle = 270f * (animPct / 100f), useCenter = false, topLeft = Offset(inset, inset), size = sz, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${clamped.roundToInt()}%", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = NetObsidian.Ink)
            Text(label, style = WcType.label.copy(fontSize = 8.sp), color = NetObsidian.InkMuted)
        }
    }
}
