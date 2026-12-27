package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LiveThroughputBentoCard(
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
            Text("Throughput & Bandwidth", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = NetObsidian.Ink, modifier = Modifier.weight(1f))
            Box(Modifier.clip(RoundedCornerShape(50)).background(badgeColor.copy(alpha = 0.14f)).border(1.dp, badgeColor.copy(alpha = 0.34f), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(badgeLabel, style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.5.sp), color = badgeColor)
            }
        }

        if (tp.hasThroughput) {
            val downPair = tp.downloadMbps?.let { formatThroughput(it) }
            val upPair = tp.uploadMbps?.let { formatThroughput(it) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThroughputDirectionTile("↓", if (tp.isLiveRate) "Download" else "Down Capacity", downPair?.first ?: "—", downPair?.second.orEmpty(), NetObsidian.Cyan, Modifier.weight(1f))
                ThroughputDirectionTile("↑", if (tp.isLiveRate) "Upload" else "Up Capacity", upPair?.first ?: "—", upPair?.second.orEmpty(), NetObsidian.Magenta, Modifier.weight(1f))
            }
            if (throughputHistory.size >= 2) {
                ThroughputSparklineCanvas(samples = throughputHistory, modifier = Modifier.fillMaxWidth().height(68.dp))
            }
        } else if (tp.totalRxGb != null || tp.totalTxGb != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BentoMetricTile(NetObsidian.Cyan, "Total Received", tp.totalRxGb?.let { formatTransferVolumeGb(it) } ?: "—", "RX", NetObsidian.Cyan, modifier = Modifier.weight(1f))
                BentoMetricTile(NetObsidian.Magenta, "Total Sent", tp.totalTxGb?.let { formatTransferVolumeGb(it) } ?: "—", "TX", NetObsidian.Magenta, modifier = Modifier.weight(1f))
            }
        } else {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MdiIcon("speedometer", NetObsidian.InkMuted, Modifier.size(18.dp))
                Text("Enable UniFi bandwidth sensors or UniFi WAN / Speedtest in Home Assistant to stream live Mbps.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = NetObsidian.InkMuted)
            }
        }

        val metaChips = buildList<Triple<String, String, Color>> {
            if (tp.isLiveRate && (tp.speedtestDownMbps != null || tp.speedtestUpMbps != null)) {
                val dn = tp.speedtestDownMbps?.let { formatThroughputCompact(it) } ?: "—"
                val up = tp.speedtestUpMbps?.let { formatThroughputCompact(it) } ?: "—"
                add(Triple("Speedtest", "$dn / $up", p.indigo))
            }
            snap.wanMetrics.filter { it.unit.equals("ms", true) || "latency" in it.label.lowercase() || "ping" in it.label.lowercase() }.take(3).forEach { m ->
                add(Triple(m.label, "${m.value} ${m.unit}".trim(), if (m.healthy) p.emerald else p.amber))
            }
            if (tp.hasThroughput && (tp.totalRxGb != null || tp.totalTxGb != null)) {
                val vol = listOfNotNull(tp.totalRxGb?.let { "↓ ${formatTransferVolumeGb(it)}" }, tp.totalTxGb?.let { "↑ ${formatTransferVolumeGb(it)}" }).joinToString(" · ")
                if (vol.isNotBlank()) add(Triple("Transfer", vol, p.inkSub))
            }
        }
        if (metaChips.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                metaChips.forEach { (k, v, col) ->
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(col))
                        Text(k, style = WcType.label.copy(fontSize = 9.5.sp), color = NetObsidian.InkMuted)
                        Text(v, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.Ink)
                    }
                }
            }
        }

        val talkers = snap.topTalkers
        if (talkers.isNotEmpty()) {
            val useLive = talkers.any { it.combinedLiveMbps > 0.005 }
            val maxMetric = if (useLive) talkers.maxOf { it.combinedLiveMbps }.coerceAtLeast(0.1) else talkers.maxOf { it.combinedTotalMb }.coerceAtLeast(1.0)
            Box(Modifier.fillMaxWidth().height(1.dp).background(NetObsidian.Border))
            Text(if (useLive) "Top Bandwidth Now" else "Top Data Volume", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.6.sp), color = NetObsidian.InkMuted)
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
                            Text(client.name, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = NetObsidian.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(valueStr, style = WcType.bodySm.copy(fontSize = 10.5.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkSub)
                        }
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(NetObsidian.Tile)) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(listOf(NetObsidian.Cyan, NetObsidian.Magenta))))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThroughputDirectionTile(
    arrow: String,
    label: String,
    value: String,
    unit: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(NetObsidian.Tile).border(1.dp, accent.copy(alpha = 0.24f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(arrow, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = accent)
            Text(label, style = WcType.bodySm.copy(fontSize = 11.sp), color = NetObsidian.InkSub, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(value, style = WcType.headlineSm.copy(fontSize = 21.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.4).sp), color = NetObsidian.Ink, maxLines = 1)
            if (unit.isNotBlank()) {
                Text(unit, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace), color = accent, modifier = Modifier.padding(bottom = 2.dp))
            }
        }
    }
}

@Composable
internal fun ThroughputSparklineCanvas(
    samples: List<ThroughputSample>,
    modifier: Modifier = Modifier,
) {
    val p = NetObsidian.current
    val peakMbps = remember(samples) { samples.maxOfOrNull { maxOf(it.downloadMbps, it.uploadMbps) }?.coerceAtLeast(0.5) ?: 1.0 }
    Box(
        modifier.clip(RoundedCornerShape(13.dp)).background(NetObsidian.Tile).border(1.dp, NetObsidian.Border, RoundedCornerShape(13.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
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
                    dnPath.moveTo(x, yDn); dnFill.moveTo(x, h); dnFill.lineTo(x, yDn); upPath.moveTo(x, yUp)
                } else {
                    dnPath.lineTo(x, yDn); dnFill.lineTo(x, yDn); upPath.lineTo(x, yUp)
                }
                lastDn = Offset(x, yDn); lastUp = Offset(x, yUp)
            }
            dnFill.lineTo(w, h); dnFill.close()
            drawPath(dnFill, brush = Brush.verticalGradient(listOf(p.cyan.copy(alpha = if (p.dark) 0.24f else 0.16f), Color.Transparent)))
            drawPath(upPath, color = p.magenta.copy(alpha = 0.82f), style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(dnPath, color = p.cyan.copy(alpha = 0.24f), style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(dnPath, color = p.cyan, style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawCircle(p.magenta.copy(alpha = 0.28f), radius = 4.dp.toPx(), center = lastUp)
            drawCircle(p.magenta, radius = 1.8.dp.toPx(), center = lastUp)
            drawCircle(p.cyan.copy(alpha = 0.30f), radius = 5.dp.toPx(), center = lastDn)
            drawCircle(if (p.dark) Color.White else p.cyan, radius = 2.2.dp.toPx(), center = lastDn)
        }
        Text("Peak ${formatThroughputCompact(peakMbps)}", style = WcType.label.copy(fontSize = 9.sp, fontFamily = FontFamily.Monospace), color = NetObsidian.InkMuted, modifier = Modifier.align(Alignment.TopEnd))
    }
}
