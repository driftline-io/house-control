package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.NvrClipEvent
import com.houseconsole.app.core.NvrTimelineMath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLIP_TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

/**
 * Clean-room Camera Event Review Strip:
 * - Prominent Live / Clips mode toggle (always defaults to Live + muted audio)
 * - Horizontal day bar (Today, Yesterday, prior days)
 * - Tactile 24h event-density timeline scrubber
 * - Scrollable clip card strip showing label, zone, timestamp, and duration
 */
@Composable
fun CameraClipReviewStrip(
    events: List<NvrClipEvent>,
    isLiveMode: Boolean,
    selectedEventId: String?,
    onSelectLive: () -> Unit,
    onSelectClip: (NvrClipEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val zone = remember { ZoneId.systemDefault() }
    val buckets = remember(events, zone) { NvrTimelineMath.groupByDay(events, zone) }
    var selectedDayIndex by remember(buckets) { mutableStateOf(0) }
    val activeBucket = buckets.getOrNull(selectedDayIndex.coerceIn(0, (buckets.size - 1).coerceAtLeast(0)))
    var scrubFrac by remember(activeBucket) { mutableFloatStateOf(0.5f) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.surface)
            .border(1.dp, t.border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isLiveMode) t.alert else t.sunken)
                        .border(1.dp, if (isLiveMode) t.alert else t.border, RoundedCornerShape(50))
                        .clickable(onClick = onSelectLive)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("broadcast", if (isLiveMode) Color.White else t.inkMuted, Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "Live",
                        style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isLiveMode) Color.White else t.ink,
                    )
                }
                Text(
                    "${events.size} clip${if (events.size == 1) "" else "s"}",
                    style = WcType.label.copy(fontFeatureSettings = "tnum"),
                    color = t.inkMuted,
                )
            }
            Text("Muted by default", style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
        }

        if (activeBucket == null) {
            Text(
                "No recorded clips yet. Connect an NVR (e.g. Frigate) to browse event history here.",
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkMuted,
            )
            return@Column
        }

        // Day bar
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            buckets.forEachIndexed { idx, bucket ->
                val active = idx == selectedDayIndex
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) t.accent else t.sunken)
                        .clickable { selectedDayIndex = idx }
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                ) {
                    Text(
                        "${bucket.displayLabel} (${bucket.events.size})",
                        style = WcType.label.copy(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                        color = if (active) Color.White else t.ink,
                    )
                }
            }
        }

        // 24h density bar + scrubber
        val segs = remember(activeBucket, zone) {
            NvrTimelineMath.daySegments(activeBucket.date, activeBucket.events, zone)
        }
        val accent = t.accent
        val track = t.sunken
        Column {
            Canvas(Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(6.dp))) {
                drawRoundRect(track, size = size, cornerRadius = CornerRadius(6.dp.toPx()))
                segs.forEach { seg ->
                    val x0 = seg.startFrac * size.width
                    val w = ((seg.endFrac - seg.startFrac) * size.width).coerceAtLeast(3.dp.toPx())
                    val col = if (seg.eventId == selectedEventId) Color(0xFFF59E0B) else accent
                    drawRoundRect(
                        color = col,
                        topLeft = Offset(x0, 2.dp.toPx()),
                        size = Size(w, size.height - 4.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                    )
                }
            }
            Slider(
                value = scrubFrac,
                onValueChange = { f ->
                    scrubFrac = f
                    NvrTimelineMath.eventAtFraction(activeBucket.date, activeBucket.events, f, zone)?.let(onSelectClip)
                },
            )
        }

        // Horizontal clip cards
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            activeBucket.events.forEach { clip ->
                val active = !isLiveMode && clip.id == selectedEventId
                val hhmm = CLIP_TIME_FMT.format(Instant.ofEpochMilli((clip.startTimeSec * 1000.0).toLong()).atZone(zone))
                Column(
                    Modifier
                        .width(126.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) t.accent.copy(alpha = 0.14f) else t.sunken)
                        .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(12.dp))
                        .clickable { onSelectClip(clip) }
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        clip.label.replaceFirstChar { it.uppercase() },
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "$hhmm · ${NvrTimelineMath.formatDuration(clip.durationSec)}",
                        style = WcType.label.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                        color = t.inkMuted,
                    )
                    if (clip.zone.isNotBlank()) {
                        Text(clip.zone, style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim, maxLines = 1)
                    }
                }
            }
        }
    }
}
