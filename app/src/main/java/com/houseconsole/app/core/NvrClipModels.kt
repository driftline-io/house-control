package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Clean-room NVR / Frigate clip event model, day-bucket grouping, and timeline scrubber math.
 * Live WebRTC remains the default; clip URLs are validated strictly against HTTPS or LAN HTTP.
 */
@Serializable
data class NvrClipEvent(
    val id: String,
    val camera: String,
    val label: String,
    val startTimeSec: Double,
    val endTimeSec: Double,
    val thumbnailUrl: String = "",
    val clipUrl: String = "",
    val zone: String = "",
    val score: Double = 0.0,
) {
    val durationSec: Double get() = (endTimeSec - startTimeSec).coerceAtLeast(1.0)
}

data class NvrTimelineSegment(
    val eventId: String,
    val label: String,
    val startFrac: Float,
    val endFrac: Float,
)

data class NvrDayBucket(
    val date: LocalDate,
    val displayLabel: String,
    val events: List<NvrClipEvent>,
)

object NvrTimelineMath {
    private val DATE_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

    fun groupByDay(
        events: List<NvrClipEvent>,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): List<NvrDayBucket> {
        val grouped = events.groupBy { ev ->
            Instant.ofEpochMilli((ev.startTimeSec * 1000.0).toLong()).atZone(zone).toLocalDate()
        }
        return grouped.entries
            .sortedByDescending { it.key }
            .map { (date, list) ->
                val label = when (date) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> DATE_FMT.format(date)
                }
                NvrDayBucket(date, label, list.sortedByDescending { it.startTimeSec })
            }
    }

    /** Maps a day's clips onto normalized `[0f..1f]` timeline bar segments (00:00 → 24:00). */
    fun daySegments(
        day: LocalDate,
        events: List<NvrClipEvent>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<NvrTimelineSegment> {
        val dayStartSec = day.atStartOfDay(zone).toEpochSecond().toDouble()
        val dayLen = 86_400.0
        return events.mapNotNull { ev ->
            val s = ((ev.startTimeSec - dayStartSec) / dayLen).toFloat().coerceIn(0f, 1f)
            val e = ((ev.endTimeSec - dayStartSec) / dayLen).toFloat().coerceIn(s + 0.008f, 1f)
            if (e <= s) null else NvrTimelineSegment(ev.id, ev.label, s, e)
        }
    }

    /** Finds the clip nearest to a normalized scrub fraction `[0f..1f]` within [day]. */
    fun eventAtFraction(
        day: LocalDate,
        events: List<NvrClipEvent>,
        fraction: Float,
        zone: ZoneId = ZoneId.systemDefault(),
    ): NvrClipEvent? {
        if (events.isEmpty()) return null
        val targetSec = day.atStartOfDay(zone).toEpochSecond().toDouble() + fraction.coerceIn(0f, 1f) * 86_400.0
        return events.firstOrNull { targetSec in it.startTimeSec..it.endTimeSec }
            ?: events.minByOrNull { kotlin.math.abs(it.startTimeSec - targetSec) }
    }

    fun formatDuration(durationSec: Double): String {
        val s = durationSec.toInt().coerceAtLeast(1)
        return if (s >= 60) "${s / 60}m ${"%02d".format(Locale.US, s % 60)}s" else "${s}s"
    }
}

object FrigateApiParser {
    private val json = Json { ignoreUnknownKeys = true }

    /** Parses Frigate `/api/events` JSON into safe, LAN/HTTPS-validated [NvrClipEvent] items. */
    fun parseEventsJson(rawJson: String, baseUrl: String): List<NvrClipEvent> {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty() || !AudioSyncPlanner.isAllowedAudioStreamUrl(base)) return emptyList()
        val arr = runCatching { json.parseToJsonElement(rawJson).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { el ->
            val obj = el.jsonObject
            val id = obj["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val cam = obj["camera"]?.jsonPrimitive?.content.orEmpty()
            val label = obj["label"]?.jsonPrimitive?.content.orEmpty().ifBlank { "motion" }
            val start = obj["start_time"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            val end = obj["end_time"]?.jsonPrimitive?.doubleOrNull ?: (start + 15.0)
            val zone = obj["zones"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.content.orEmpty()
            val score = obj["top_score"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val safeId = java.net.URLEncoder.encode(id, "UTF-8")
            NvrClipEvent(
                id = id,
                camera = cam,
                label = label,
                startTimeSec = start,
                endTimeSec = maxOf(start + 1.0, end),
                thumbnailUrl = "$base/api/events/$safeId/thumbnail.jpg",
                clipUrl = "$base/api/events/$safeId/clip.mp4",
                zone = zone,
                score = score,
            )
        }
    }
}
