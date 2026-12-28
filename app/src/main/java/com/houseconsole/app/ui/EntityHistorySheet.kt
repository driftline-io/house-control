package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val HIST_TIME = DateTimeFormatter.ofPattern("h a", java.util.Locale.ENGLISH)
private val HIST_HHMM_FMT = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ENGLISH)

/**
 * 4.2 Per-Entity 24-hour history sparkline dialog: plots numeric history as a smooth
 * area sparkline with Min / Avg / Max / Now stats, or discrete state transitions for non-numeric entities.
 */
@Composable
fun EntityHistoryDialog(
    entity: Entity,
    loadHistory: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var loading by remember(entity.id) { mutableStateOf(true) }
    var error by remember(entity.id) { mutableStateOf<String?>(null) }
    var points by remember(entity.id) { mutableStateOf<List<Pair<Long, Double>>>(emptyList()) }
    var states by remember(entity.id) { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }

    val nowMs = remember(entity.id) { System.currentTimeMillis() }
    val startMs = nowMs - 24 * 3_600_000L

    LaunchedEffect(entity.id) {
        loading = true
        error = null
        runCatching { loadHistory(listOf(entity.id), startMs, nowMs)[entity.id].orEmpty() }
            .onSuccess { rows ->
                val rawStates = rows.mapNotNull { row ->
                    val s = (row["s"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                    val lu = (row["lu"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                    (lu * 1000.0).toLong() to s
                }.sortedBy { it.first }
                states = rawStates
                points = rawStates.mapNotNull { (ts, s) -> s.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { ts to it } }
            }
            .onFailure { error = it.message ?: "Failed to load history" }
        loading = false
    }

    val unit = entity.str("unit_of_measurement").orEmpty()
    fun fmtVal(v: Double): String {
        val s = if (v % 1.0 == 0.0) "${v.toInt()}" else "%.1f".format(v)
        return if (unit.isNotBlank()) "$s $unit" else s
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(t.accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.ShowChart, null, tint = t.accent, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entity.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${entity.id} · Last 24h", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                Spacer(Modifier.height(16.dp))

                when {
                    loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp, color = t.accent)
                    }
                    error != null -> Text(error!!, style = WcType.bodySm, color = t.alert)
                    points.size >= 2 -> {
                        val minV = points.minOf { it.second }
                        val maxV = points.maxOf { it.second }
                        val avgV = points.map { it.second }.average().takeIf { it.isFinite() } ?: minV
                        val curV = entity.state.toDoubleOrNull()?.takeIf { it.isFinite() } ?: points.last().second

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Now" to fmtVal(curV), "Min" to fmtVal(minV), "Avg" to fmtVal(avgV), "Max" to fmtVal(maxV)).forEach { (k, v) ->
                                Column(
                                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Text(k.uppercase(), style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkDim, maxLines = 1, softWrap = false)
                                    Spacer(Modifier.height(2.dp))
                                    Text(v, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val accent = t.accent
                        val border = t.border
                        Canvas(
                            Modifier
                                .fillMaxWidth()
                                .height(150.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken.copy(alpha = 0.55f))
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                        ) {
                            val spanX = (nowMs - startMs).coerceAtLeast(1L).toFloat()
                            val spanY = (maxV - minV).coerceAtLeast(0.001).toFloat()
                            val linePath = Path()
                            val fillPath = Path()
                            points.forEachIndexed { i, (ts, v) ->
                                val x = (((ts - startMs).coerceIn(0L, nowMs - startMs)) / spanX) * size.width
                                val y = size.height - (((v - minV).toFloat() / spanY) * size.height)
                                if (i == 0) {
                                    linePath.moveTo(x, y)
                                    fillPath.moveTo(x, size.height)
                                    fillPath.lineTo(x, y)
                                } else {
                                    linePath.lineTo(x, y)
                                    fillPath.lineTo(x, y)
                                }
                            }
                            val lastX = (((points.last().first - startMs).coerceIn(0L, nowMs - startMs)) / spanX) * size.width
                            fillPath.lineTo(lastX, size.height)
                            fillPath.close()

                            drawLine(border.copy(alpha = 0.5f), Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 1f)
                            drawPath(
                                fillPath,
                                brush = Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), Color.Transparent)),
                            )
                            drawPath(
                                linePath,
                                color = accent,
                                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val zone = LocalHomeZone.current
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(HIST_TIME.format(Instant.ofEpochMilli(startMs).atZone(zone)), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                            Text(HIST_TIME.format(Instant.ofEpochMilli(startMs + 12 * 3_600_000L).atZone(zone)), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                            Text("Now", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                        }
                    }
                    states.isNotEmpty() -> {
                        Text("Recent state changes (${states.size})", style = WcType.label, color = t.inkMuted)
                        Spacer(Modifier.height(8.dp))
                        val zone = LocalHomeZone.current
                        val tf = HIST_HHMM_FMT
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            states.takeLast(8).reversed().forEach { (ts, s) ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        s.ifBlank { "—" },
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                        color = t.ink,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        tf.format(Instant.ofEpochMilli(ts).atZone(zone)),
                                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                        color = t.inkDim,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Text("No history recorded in the last 24 hours.", style = WcType.bodySm, color = t.inkMuted)
                    }
                }
            }
        }
    }
}
