package com.houseconsole.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun OpticalBackboneHud(
    snap: NetworkSnapshot,
    throughputHistory: List<ThroughputSample>,
    gateway: NetworkNode?,
    latencyMetric: WanMetric?,
    downMetric: WanMetric?,
    modifier: Modifier = Modifier,
) {
    val waveShiftState = if (LocalReducedMotion.current) null else rememberInfiniteTransition(label = "optical_wave").animateFloat(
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
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(heroNumber, style = WcType.headlineLg.copy(fontSize = 30.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.8).sp), color = NetObsidian.Ink)
            Text(heroUnit, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal), color = NetObsidian.InkMuted, modifier = Modifier.padding(bottom = 5.dp))
            if (tp.downloadMbps != null && tp.isLiveRate) {
                Text("↓", style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = NetObsidian.Cyan, modifier = Modifier.padding(bottom = 5.dp))
            }
        }
        if (subLine.isNotBlank()) {
            Text(subLine, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        val waveP = NetObsidian.current
        val hasRealWave = throughputHistory.size >= 3 && throughputHistory.any { it.downloadMbps > 0.001 || it.uploadMbps > 0.001 }
        val dnPath = remember { Path() }
        val dnFill = remember { Path() }
        val upPath = remember { Path() }
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val w = size.width
            val h = size.height
            if (hasRealWave) {
                val maxVal = throughputHistory.maxOf { maxOf(it.downloadMbps, it.uploadMbps) }.coerceAtLeast(0.5)
                val n = throughputHistory.size
                dnPath.reset()
                dnFill.reset()
                upPath.reset()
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
                val waveShift = waveShiftState?.value ?: 0f
                val steps = 42
                dnPath.reset()
                dnFill.reset()
                val path = dnPath
                val fillPath = dnFill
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

                drawPath(fillPath, brush = Brush.verticalGradient(listOf(waveP.cyan.copy(alpha = if (waveP.dark) 0.18f else 0.14f), Color.Transparent)))
                drawPath(path, color = waveP.cyan.copy(alpha = 0.22f), style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, brush = Brush.horizontalGradient(listOf(waveP.indigo.copy(alpha = 0.45f), waveP.cyan, waveP.cyan.copy(alpha = 0.25f))), style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(waveP.cyan.copy(alpha = 0.30f), radius = 5.5.dp.toPx(), center = leadPt)
                drawCircle(if (waveP.dark) Color.White else waveP.cyan, radius = 2.2.dp.toPx(), center = leadPt)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Path", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = NetObsidian.InkSub)
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(NetObsidian.Tile).padding(horizontal = 5.dp, vertical = 1.dp)) {
                    Text("${hops.size} hops", style = WcType.label.copy(fontSize = 9.sp), color = NetObsidian.InkMuted)
                }
            }
            hops.forEachIndexed { idx, (name, metric, ok) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).clip(CircleShape).background(if (!ok) NetObsidian.Danger else if (idx == 0) NetObsidian.Cyan else NetObsidian.Emerald))
                    Spacer(Modifier.width(8.dp))
                    Text(name, style = WcType.bodySm.copy(fontSize = 11.sp), color = if (idx == 1) NetObsidian.Ink else NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(metric, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = if (!ok) NetObsidian.Danger else NetObsidian.InkMuted)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FrostedHubInspector(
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
            .border(width = 1.dp, brush = Brush.verticalGradient(listOf(hubAccent.copy(alpha = 0.65f), p.border)), shape = RoundedCornerShape(18.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(hubAccent))
            Spacer(Modifier.width(8.dp))
            Text(focusedNode?.name ?: hub.title, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = NetObsidian.Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.size(26.dp).clip(CircleShape).background(NetObsidian.Tile).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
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
                val redact = LocalRedactHardwareIds.current
                val meta = listOfNotNull(
                    com.houseconsole.core.ha.HardwareIdRedactor.maskIp(focusedNode.ip, redact).takeIf { it.isNotBlank() },
                    com.houseconsole.core.ha.HardwareIdRedactor.maskMac(focusedNode.mac?.uppercase(), redact).takeIf { it.isNotBlank() },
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
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(NetObsidian.Tile).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${s.clients ?: 0} connected · ${if (on) "Active" else "Paused"}", style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = NetObsidian.Emerald, uncheckedTrackColor = NetObsidian.InkFaint),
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
                                Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(10.dp)).clickable { onInspectBand(band) }.padding(horizontal = 8.dp, vertical = 8.dp),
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
                        snap.wanMetrics.firstOrNull { it.unit.equals("ms", true) }?.let { InspectorStat("${it.value} ${it.unit}", it.label) }
                    }
                } else if (snap.wanMetrics.isNotEmpty()) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        snap.wanMetrics.take(4).forEach { m -> InspectorStat("${m.value}${if (m.unit.isNotBlank()) " ${m.unit}" else ""}", m.label) }
                    }
                } else {
                    Text(
                        if (snap.internetOk != false) "WAN link online. Enable UniFi bandwidth or WAN sensors in Home Assistant for live Mbps." else "WAN link offline.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted,
                    )
                }
            }
            else -> Text("No hardware node details available.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted)
        }
    }
}

@Composable
internal fun InspectorStat(value: String, label: String) {
    Column {
        Text(value, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.Light), color = NetObsidian.Ink, maxLines = 1, softWrap = false)
        Text(label, style = WcType.label.copy(fontSize = 9.5.sp), color = NetObsidian.InkMuted, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun ObsidianActionBtn(label: String, accent: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp)).background(accent.copy(alpha = 0.14f)).border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(9.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = accent, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun NetLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = NetObsidian.InkMuted)
    }
}
