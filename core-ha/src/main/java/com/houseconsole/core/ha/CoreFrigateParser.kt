package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class CoreNvrEventKind(val label: String, val icon: String) {
    ALL("All", "video-outline"),
    PERSON("Person", "walk"),
    VEHICLE("Vehicle", "car-electric"),
    PACKAGE("Package", "package-variant-closed"),
    PET("Pet", "paw"),
    MOTION("Motion", "waveform"),
}

data class CoreNvrEventClip(
    val id: String,
    val cameraEntityId: String,
    val frigateCamera: String,
    val label: String,
    val kind: CoreNvrEventKind,
    val startMs: Long,
    val endMs: Long,
    val clipUrl: String,
    val snapshotUrl: String,
    val score: Double = 0.0,
    val zone: String = "",
    val source: String = "frigate",
)

data class CoreNvrTimelineBucket(
    val startFrac: Float,
    val endFrac: Float,
    val count: Int,
    val dominantKind: CoreNvrEventKind?,
)

object CoreNvrTimelineMath {
    const val WINDOW_MS: Long = 24L * 3_600_000L

    fun fractionToEpochMs(frac: Float, nowMs: Long): Long {
        val clamped = frac.coerceIn(0f, 1f)
        val startMs = nowMs - WINDOW_MS
        return startMs + (clamped * WINDOW_MS).toLong()
    }

    fun epochMsToFraction(epochMs: Long, nowMs: Long): Float {
        if (epochMs <= 0L) return 1f
        val startMs = nowMs - WINDOW_MS
        return ((epochMs - startMs).toFloat() / WINDOW_MS.toFloat()).coerceIn(0f, 1f)
    }

    fun bucketDensity(
        clips: List<CoreNvrEventClip>,
        nowMs: Long,
        buckets: Int = 48,
    ): List<CoreNvrTimelineBucket> {
        val n = buckets.coerceIn(4, 96)
        val counts = IntArray(n)
        val dominants = arrayOfNulls<CoreNvrEventKind>(n)
        val startMs = nowMs - WINDOW_MS
        for (clip in clips) {
            if (clip.startMs <= 0L || clip.startMs > nowMs || clip.endMs < startMs) continue
            val frac = epochMsToFraction(clip.startMs, nowMs)
            val idx = (frac * n).toInt().coerceIn(0, n - 1)
            counts[idx]++
            val cur = dominants[idx]
            if (cur == null || priorityOf(clip.kind) > priorityOf(cur)) {
                dominants[idx] = clip.kind
            }
        }
        return (0 until n).map { i ->
            CoreNvrTimelineBucket(
                startFrac = i.toFloat() / n.toFloat(),
                endFrac = (i + 1).toFloat() / n.toFloat(),
                count = counts[i],
                dominantKind = dominants[i],
            )
        }
    }

    fun clipNearEpoch(
        clips: List<CoreNvrEventClip>,
        targetMs: Long,
        toleranceMs: Long = 45L * 60_000L,
    ): CoreNvrEventClip? {
        val timed = clips.filter { it.startMs > 0L }
        if (timed.isEmpty()) return null
        timed.firstOrNull { targetMs in (it.startMs - 5_000L)..(it.endMs + 15_000L) }?.let { return it }
        return timed.minByOrNull { kotlin.math.abs(it.startMs - targetMs) }
            ?.takeIf { kotlin.math.abs(it.startMs - targetMs) <= toleranceMs }
    }

    fun classifyLabel(raw: String): CoreNvrEventKind {
        val k = raw.trim().lowercase()
        return when {
            k.contains("person") || k.contains("human") || k.contains("face") -> CoreNvrEventKind.PERSON
            k.contains("package") || k.contains("parcel") || k.contains("box") || k.contains("delivery") -> CoreNvrEventKind.PACKAGE
            k.contains("car") || k.contains("vehicle") || k.contains("truck") || k.contains("bus") || k.contains("bike") || k.contains("motorcycle") -> CoreNvrEventKind.VEHICLE
            k.contains("dog") || k.contains("cat") || k.contains("pet") || k.contains("animal") || k.contains("bird") -> CoreNvrEventKind.PET
            else -> CoreNvrEventKind.MOTION
        }
    }

    fun formatClockTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0L) return "Recorded · recent"
        return runCatching {
            DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochMilli(epochMs))
        }.getOrDefault("Recorded · recent")
    }

    private fun priorityOf(kind: CoreNvrEventKind): Int = when (kind) {
        CoreNvrEventKind.PERSON -> 5
        CoreNvrEventKind.PACKAGE -> 4
        CoreNvrEventKind.VEHICLE -> 3
        CoreNvrEventKind.PET -> 2
        else -> 1
    }
}

object CoreFrigateParser {
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }
    private val STREAM_SUFFIXES = listOf("_camera", "_cam", "_hd", "_sd", "_main", "_sub", "_fluent", "_clear")
    private val EPOCH_SEC_RE = Regex("""\b(1\d{9})(?:\.\d+)?\b""")
    private val ISO_DT_RE = Regex("""(\d{4}-\d{2}-\d{2})[_T ](\d{2})[:-](\d{2})(?:[:-](\d{2}))?""")

    fun normalizeClipUrl(
        rawUrl: String,
        haBaseUrl: String,
        pinnedFrigateBaseUrl: String = "",
    ): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("file:") || lower.startsWith("content:") || lower.startsWith("javascript:") || lower.startsWith("data:")) {
            return null
        }
        val baseHa = HaUrlPolicy.normalizeUrl(haBaseUrl, defaultHttps = false)
        val resolved = when {
            trimmed.startsWith("/") -> {
                if (baseHa.isBlank()) return null
                "${baseHa.trimEnd('/')}$trimmed"
            }
            lower.startsWith("http://") || lower.startsWith("https://") -> trimmed
            else -> return null
        }
        val uri = runCatching { URI(resolved) }.getOrNull() ?: return null
        if (!uri.rawUserInfo.isNullOrEmpty() || uri.host.isNullOrBlank()) return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (baseHa.isNotBlank() && HaUrlPolicy.isSameOrigin(resolved, baseHa)) {
            return resolved
        }
        val pinned = HaUrlPolicy.normalizeUrl(pinnedFrigateBaseUrl, defaultHttps = false)
        if (pinned.isNotBlank() && HaUrlPolicy.isSameOrigin(resolved, pinned)) {
            if (scheme == "https" || HaUrlPolicy.isLocalAddress(resolved)) return resolved
        }
        return null
    }

    fun parseEventsJson(
        rawJson: String,
        cameraEntityId: String,
        haBaseUrl: String,
        pinnedFrigateBaseUrl: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): List<CoreNvrEventClip> {
        val arr = runCatching { JSON.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val camSlug = cameraEntityId.substringAfter('.').lowercase()
        val baseHa = HaUrlPolicy.normalizeUrl(haBaseUrl, defaultHttps = false)
        val pinned = HaUrlPolicy.normalizeUrl(pinnedFrigateBaseUrl, defaultHttps = false)
        val cutoffMs = nowMs - CoreNvrTimelineMath.WINDOW_MS
        val out = mutableListOf<CoreNvrEventClip>()

        for (el in arr.take(120)) {
            val o = el as? JsonObject ?: continue
            val id = (o["id"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (id.isEmpty() || !id.all { it.isLetterOrDigit() || it in setOf('-', '_', '.') }) continue
            val eventCam = (o["camera"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (eventCam.isNotEmpty() && !matchesCameraSlug(eventCam, camSlug)) continue
            val hasClip = (o["has_clip"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: true
            if (!hasClip) continue
            val startSec = (o["start_time"] as? JsonPrimitive)?.doubleOrNull ?: continue
            val endSec = (o["end_time"] as? JsonPrimitive)?.doubleOrNull ?: (startSec + 12.0)
            val startMs = (startSec * 1000.0).toLong()
            val endMs = (endSec * 1000.0).toLong().coerceAtLeast(startMs + 2_000L)
            if (endMs < cutoffMs) continue

            val rawLabel = (o["label"] as? JsonPrimitive)?.content?.trim().orEmpty().ifBlank { "motion" }
            val explicitClip = (o["clip_url"] as? JsonPrimitive)?.content.orEmpty()
            val explicitSnap = (o["thumbnail"] as? JsonPrimitive)?.content.orEmpty()
            val defaultClip = if (pinned.isNotBlank() && (pinned.startsWith("https://") || HaUrlPolicy.isLocalAddress(pinned))) {
                "${pinned.trimEnd('/')}/api/events/$id/clip.mp4"
            } else {
                "/api/frigate/notifications/$id/clip.mp4"
            }
            val defaultSnap = if (pinned.isNotBlank() && (pinned.startsWith("https://") || HaUrlPolicy.isLocalAddress(pinned))) {
                "${pinned.trimEnd('/')}/api/events/$id/thumbnail.jpg"
            } else {
                "/api/frigate/notifications/$id/thumbnail.jpg"
            }
            val clipUrl = normalizeClipUrl(explicitClip.ifBlank { defaultClip }, baseHa, pinned) ?: continue
            val snapUrl = normalizeClipUrl(explicitSnap.ifBlank { defaultSnap }, baseHa, pinned).orEmpty()
            val score = (o["top_score"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val zone = (o["zones"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonPrimitive)?.content }
                .orEmpty()

            out += CoreNvrEventClip(
                id = id,
                cameraEntityId = cameraEntityId,
                frigateCamera = eventCam.ifBlank { camSlug },
                label = rawLabel.replaceFirstChar { it.uppercase() },
                kind = CoreNvrTimelineMath.classifyLabel(rawLabel),
                startMs = startMs,
                endMs = endMs,
                clipUrl = clipUrl,
                snapshotUrl = snapUrl,
                score = score,
                zone = zone,
                source = "frigate",
            )
        }
        return out.sortedWith(compareByDescending<CoreNvrEventClip> { if (it.startMs > 0L) it.startMs else Long.MIN_VALUE })
    }

    /** Boundary-aware slug matcher (prevents `"door"` matching `"back_door"` or `"cam1"` matching `"cam10"`). */
    fun matchesCameraSlug(frigateCamera: String, entitySlug: String): Boolean {
        val f = normalizeSlug(frigateCamera)
        val s = normalizeSlug(entitySlug)
        if (f.isEmpty() || s.isEmpty()) return false
        if (f == s) return true
        return s.startsWith("${f}_") || s.startsWith("${f}-") ||
            f.startsWith("${s}_") || f.startsWith("${s}-")
    }

    private fun normalizeSlug(raw: String): String {
        var cur = raw.trim().lowercase()
        for (sfx in STREAM_SUFFIXES) {
            if (cur.endsWith(sfx) && cur.length > sfx.length) {
                cur = cur.removeSuffix(sfx)
                break
            }
        }
        return cur
    }

    fun extractMediaSourceEpochMs(
        mediaId: String,
        title: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val combined = "$title $mediaId"
        EPOCH_SEC_RE.find(combined)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { sec ->
            if (sec in 1_500_000_000L..2_500_000_000L) return sec * 1000L
        }
        ISO_DT_RE.find(combined)?.let { m ->
            val datePart = m.groupValues[1]
            val hh = m.groupValues[2]
            val mm = m.groupValues[3]
            val ss = m.groupValues[4].ifBlank { "00" }
            val ldt = runCatching { LocalDateTime.parse("${datePart}T$hh:$mm:$ss") }.getOrNull()
            if (ldt != null) return ldt.atZone(zone).toInstant().toEpochMilli()
        }
        return 0L
    }

    fun stableMediaSourceClipId(mediaId: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(mediaId.toByteArray(Charsets.UTF_8))
        return "ms_" + bytes.take(8).joinToString("") { "%02x".format(it) }
    }

    fun collectMediaSourceItems(
        node: JsonObject,
        cameraSlug: String,
        cameraName: String,
        depth: Int = 0,
        out: MutableList<Triple<String, String, String?>> = mutableListOf(),
    ) {
        if (depth > 3 || out.size >= 40) return
        val title = (node["title"] as? JsonPrimitive)?.content.orEmpty()
        val mediaId = (node["media_content_id"] as? JsonPrimitive)?.content.orEmpty()
        val mediaType = (node["media_content_type"] as? JsonPrimitive)?.content.orEmpty().lowercase()
        val canPlay = (node["can_play"] as? JsonPrimitive)?.content == "true"
        val thumb = (node["thumbnail"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        if (canPlay && mediaId.isNotBlank() && (mediaType.contains("video") || mediaId.endsWith(".mp4", true) || mediaId.contains("frigate", true))) {
            val hay = "$title $mediaId".lowercase()
            if (cameraSlug.isBlank() || containsTokenBoundary(hay, cameraSlug) || (cameraName.length >= 3 && hay.contains(cameraName.lowercase()))) {
                out += Triple(mediaId, title, thumb)
            }
        }
        val children = (node["children"] as? JsonArray).orEmpty()
        for (childEl in children.take(40)) {
            val child = childEl as? JsonObject ?: continue
            collectMediaSourceItems(child, cameraSlug, cameraName, depth + 1, out)
        }
    }

    private fun containsTokenBoundary(haystack: String, slug: String): Boolean {
        val clean = normalizeSlug(slug)
        if (clean.isEmpty()) return false
        return Regex("""(?:^|[^a-z0-9])${Regex.escape(clean)}(?:[^a-z0-9]|$)""").containsMatchIn(haystack)
    }
}
