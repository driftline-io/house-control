package com.houseconsole.app.core

import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.HaUrlPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

enum class NvrEventKind(val label: String, val icon: String) {
    ALL("All", "video-outline"),
    PERSON("Person", "walk"),
    VEHICLE("Vehicle", "car-electric"),
    PACKAGE("Package", "package-variant-closed"),
    PET("Pet", "paw"),
    MOTION("Motion", "waveform"),
}

data class NvrEventClip(
    val id: String,
    val cameraEntityId: String,
    val frigateCamera: String,
    val label: String,
    val kind: NvrEventKind,
    val startMs: Long,
    val endMs: Long,
    val clipUrl: String,
    val snapshotUrl: String,
    val score: Double = 0.0,
    val zone: String = "",
    val source: String = "frigate",
)

data class NvrTimelineBucket(
    val startFrac: Float,
    val endFrac: Float,
    val count: Int,
    val dominantKind: NvrEventKind?,
)

object NvrTimelineMath {
    const val WINDOW_MS: Long = 24L * 3_600_000L

    fun fractionToEpochMs(frac: Float, nowMs: Long): Long {
        val clamped = frac.coerceIn(0f, 1f)
        val startMs = nowMs - WINDOW_MS
        return startMs + (clamped * WINDOW_MS).toLong()
    }

    fun epochMsToFraction(epochMs: Long, nowMs: Long): Float {
        val startMs = nowMs - WINDOW_MS
        return ((epochMs - startMs).toFloat() / WINDOW_MS.toFloat()).coerceIn(0f, 1f)
    }

    fun bucketDensity(
        clips: List<NvrEventClip>,
        nowMs: Long,
        buckets: Int = 48,
    ): List<NvrTimelineBucket> {
        val n = buckets.coerceIn(4, 96)
        val counts = IntArray(n)
        val dominants = arrayOfNulls<NvrEventKind>(n)
        val startMs = nowMs - WINDOW_MS
        for (clip in clips) {
            if (clip.startMs > nowMs || clip.endMs < startMs) continue
            val frac = epochMsToFraction(clip.startMs, nowMs)
            val idx = (frac * n).toInt().coerceIn(0, n - 1)
            counts[idx]++
            val cur = dominants[idx]
            if (cur == null || priorityOf(clip.kind) > priorityOf(cur)) {
                dominants[idx] = clip.kind
            }
        }
        return (0 until n).map { i ->
            NvrTimelineBucket(
                startFrac = i.toFloat() / n.toFloat(),
                endFrac = (i + 1).toFloat() / n.toFloat(),
                count = counts[i],
                dominantKind = dominants[i],
            )
        }
    }

    fun clipNearEpoch(
        clips: List<NvrEventClip>,
        targetMs: Long,
        toleranceMs: Long = 45L * 60_000L,
    ): NvrEventClip? {
        if (clips.isEmpty()) return null
        clips.firstOrNull { targetMs in (it.startMs - 5_000L)..(it.endMs + 15_000L) }?.let { return it }
        return clips.minByOrNull { kotlin.math.abs(it.startMs - targetMs) }
            ?.takeIf { kotlin.math.abs(it.startMs - targetMs) <= toleranceMs }
    }

    fun classifyLabel(raw: String): NvrEventKind {
        val k = raw.trim().lowercase()
        return when {
            k.contains("person") || k.contains("human") || k.contains("face") -> NvrEventKind.PERSON
            k.contains("package") || k.contains("parcel") || k.contains("box") || k.contains("delivery") -> NvrEventKind.PACKAGE
            k.contains("car") || k.contains("vehicle") || k.contains("truck") || k.contains("bus") || k.contains("bike") || k.contains("motorcycle") -> NvrEventKind.VEHICLE
            k.contains("dog") || k.contains("cat") || k.contains("pet") || k.contains("animal") || k.contains("bird") -> NvrEventKind.PET
            else -> NvrEventKind.MOTION
        }
    }

    fun formatClockTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        runCatching {
            DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochMilli(epochMs))
        }.getOrDefault("--:--")

    private fun priorityOf(kind: NvrEventKind): Int = when (kind) {
        NvrEventKind.PERSON -> 5
        NvrEventKind.PACKAGE -> 4
        NvrEventKind.VEHICLE -> 3
        NvrEventKind.PET -> 2
        else -> 1
    }
}

object FrigateApiParser {
    private val JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Validates and normalizes clip/snapshot URLs:
     * rejects credentials (`user:pass@`), non-HTTP(S) schemes (`file://`, `javascript:`, `content://`),
     * and any origin outside [haBaseUrl] or an explicit LAN/HTTPS [pinnedFrigateBaseUrl].
     */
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
    ): List<NvrEventClip> {
        val arr = runCatching { JSON.parseToJsonElement(rawJson) as? JsonArray }.getOrNull() ?: return emptyList()
        val camSlug = cameraEntityId.substringAfter('.').lowercase()
        val baseHa = HaUrlPolicy.normalizeUrl(haBaseUrl, defaultHttps = false)
        val pinned = HaUrlPolicy.normalizeUrl(pinnedFrigateBaseUrl, defaultHttps = false)
        val cutoffMs = nowMs - NvrTimelineMath.WINDOW_MS
        val out = mutableListOf<NvrEventClip>()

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

            out += NvrEventClip(
                id = id,
                cameraEntityId = cameraEntityId,
                frigateCamera = eventCam.ifBlank { camSlug },
                label = rawLabel.replaceFirstChar { it.uppercase() },
                kind = NvrTimelineMath.classifyLabel(rawLabel),
                startMs = startMs,
                endMs = endMs,
                clipUrl = clipUrl,
                snapshotUrl = snapUrl,
                score = score,
                zone = zone,
                source = "frigate",
            )
        }
        return out.sortedByDescending { it.startMs }
    }

    internal fun matchesCameraSlug(frigateCamera: String, entitySlug: String): Boolean {
        val f = frigateCamera.trim().lowercase()
        val s = entitySlug.trim().lowercase()
        return f == s || s.contains(f) || f.contains(s)
    }

    internal fun collectMediaSourceItems(node: JsonObject, cameraSlug: String, cameraName: String, depth: Int = 0, out: MutableList<Triple<String, String, String?>>) {
        if (depth > 3 || out.size >= 40) return
        val title = (node["title"] as? JsonPrimitive)?.content.orEmpty()
        val mediaId = (node["media_content_id"] as? JsonPrimitive)?.content.orEmpty()
        val mediaType = (node["media_content_type"] as? JsonPrimitive)?.content.orEmpty().lowercase()
        val canPlay = (node["can_play"] as? JsonPrimitive)?.content == "true"
        val thumb = (node["thumbnail"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        if (canPlay && mediaId.isNotBlank() && (mediaType.contains("video") || mediaId.endsWith(".mp4", true) || mediaId.contains("frigate", true))) {
            val hay = "$title $mediaId".lowercase()
            if (cameraSlug.isBlank() || hay.contains(cameraSlug) || (cameraName.length >= 3 && hay.contains(cameraName.lowercase()))) {
                out += Triple(mediaId, title, thumb)
            }
        }
        val children = (node["children"] as? JsonArray).orEmpty()
        for (childEl in children.take(40)) {
            val child = childEl as? JsonObject ?: continue
            collectMediaSourceItems(child, cameraSlug, cameraName, depth + 1, out)
        }
    }
}

object NvrClipRepository {
    private const val MAX_CAMERAS = 16
    private const val MAX_SNAPSHOTS = 40
    private const val CACHE_TTL_MS = 180_000L
    private const val MAX_SNAPSHOT_BYTES = 4 * 1024 * 1024

    private data class CachedClips(val loadedAtMs: Long, val clips: List<NvrEventClip>)

    private val lock = Any()
    private val clipsCache = LinkedHashMap<String, CachedClips>(16, 0.75f, true)
    private val snapCache = LinkedHashMap<String, ByteArray>(40, 0.75f, true)

    private val noAuthNoRedirectHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun clearCaches() {
        synchronized(lock) {
            clipsCache.clear()
            snapCache.clear()
        }
    }

    internal fun snapshotCacheSize(): Int = synchronized(lock) { snapCache.size }

    suspend fun loadClipsForCamera(
        ha: HaSocket,
        cameraEntityId: String,
        cameraName: String,
        pinnedFrigateUrl: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): List<NvrEventClip> {
        ha.enforceCameraAllowed(cameraEntityId)
        synchronized(lock) {
            clipsCache[cameraEntityId]?.let { cached ->
                if (nowMs - cached.loadedAtMs < CACHE_TTL_MS) return cached.clips
            }
        }
        val client = ha.buildMediaDataSourceClient()
        val haBaseUrl = runCatching { Endpoints.ha(client) }.getOrDefault("")
        val camSlug = cameraEntityId.substringAfter('.').lowercase()
        val encodedSlug = withContext(Dispatchers.IO) { URLEncoder.encode(camSlug, "UTF-8") }
        val afterSec = ((nowMs - NvrTimelineMath.WINDOW_MS) / 1000L).coerceAtLeast(0L)
        val merged = linkedMapOf<String, NvrEventClip>()

        if (!ha.isRestrictedOrChildSession()) {
            // 1. Optional LAN/HTTPS Frigate direct API (without HA Bearer token)
            val cleanPinned = HaUrlPolicy.normalizeUrl(pinnedFrigateUrl, defaultHttps = false)
            if (cleanPinned.isNotBlank() && (cleanPinned.startsWith("https://", true) || HaUrlPolicy.isLocalAddress(cleanPinned))) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val req = Request.Builder()
                            .url("${cleanPinned.trimEnd('/')}/api/events?camera=$encodedSlug&limit=40&after=$afterSec")
                            .build()
                        noAuthNoRedirectHttp.newCall(req).execute().use { res ->
                            if (res.isSuccessful) {
                                val raw = res.body.string()
                                FrigateApiParser.parseEventsJson(raw, cameraEntityId, haBaseUrl, cleanPinned, nowMs)
                                    .forEach { merged[it.id] = it }
                            }
                        }
                    }
                }
            }
            // 2. Home Assistant Frigate proxy endpoint (authenticated & redirect-disabled)
            runCatching {
                val rawEl: JsonElement = ha.rest("frigate/notifications/events?cameras=$encodedSlug&limit=40&after=$afterSec")
                FrigateApiParser.parseEventsJson(rawEl.toString(), cameraEntityId, haBaseUrl, "", nowMs)
                    .forEach { merged.putIfAbsent(it.id, it) }
            }
        }

        // 3. Home Assistant `media_source/browse_media` (Frigate/NVR media integration)
        runCatching {
            val res = ha.call("media_source/browse_media", buildJsonObject { put("media_content_id", "media-source://frigate") }) as? JsonObject
            if (res != null) {
                val items = mutableListOf<Triple<String, String, String?>>()
                FrigateApiParser.collectMediaSourceItems(res, camSlug, cameraName, 0, items)
                for ((idx, item) in items.take(20).withIndex()) {
                    val (mediaId, title, thumb) = item
                    val resolvedUrl = ha.resolveMediaUrl(mediaId)?.let { FrigateApiParser.normalizeClipUrl(it, haBaseUrl, pinnedFrigateUrl) } ?: continue
                    val safeThumb = thumb?.let { FrigateApiParser.normalizeClipUrl(it, haBaseUrl, pinnedFrigateUrl) }.orEmpty()
                    val startApprox = nowMs - (idx + 1) * 180_000L
                    merged.putIfAbsent(
                        "ms_$mediaId",
                        NvrEventClip(
                            id = "ms_${mediaId.hashCode()}",
                            cameraEntityId = cameraEntityId,
                            frigateCamera = camSlug,
                            label = title.ifBlank { "Recorded Clip" },
                            kind = NvrTimelineMath.classifyLabel(title),
                            startMs = startApprox,
                            endMs = startApprox + 15_000L,
                            clipUrl = resolvedUrl,
                            snapshotUrl = safeThumb,
                            source = "media_source",
                        ),
                    )
                }
            }
        }

        val sorted = merged.values.sortedByDescending { it.startMs }
        synchronized(lock) {
            if (clipsCache.size >= MAX_CAMERAS) {
                clipsCache.keys.firstOrNull()?.let { clipsCache.remove(it) }
            }
            clipsCache[cameraEntityId] = CachedClips(nowMs, sorted)
        }
        return sorted
    }

    suspend fun loadSnapshotBytes(
        ha: HaSocket,
        clip: NvrEventClip,
        pinnedFrigateUrl: String = "",
    ): ByteArray? {
        ha.enforceCameraAllowed(clip.cameraEntityId)
        val snapUrl = clip.snapshotUrl.trim()
        if (snapUrl.isEmpty()) return null
        synchronized(lock) { snapCache[snapUrl]?.let { return it } }
        val haBase = runCatching { Endpoints.ha(ha.buildMediaDataSourceClient()) }.getOrDefault("")
        val safeUrl = FrigateApiParser.normalizeClipUrl(snapUrl, haBase, pinnedFrigateUrl) ?: return null
        val bytes = when {
            haBase.isNotBlank() && HaUrlPolicy.isSameOrigin(safeUrl, haBase) -> runCatching { ha.proxyImage(safeUrl) }.getOrNull()
            else -> withContext(Dispatchers.IO) {
                runCatching {
                    noAuthNoRedirectHttp.newCall(Request.Builder().url(safeUrl).build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val len = resp.body.contentLength()
                        if (len > MAX_SNAPSHOT_BYTES) return@use null
                        val raw = resp.body.bytes()
                        raw.takeIf { it.size <= MAX_SNAPSHOT_BYTES }
                    }
                }.getOrNull()
            }
        } ?: return null
        if (bytes.size <= MAX_SNAPSHOT_BYTES) {
            synchronized(lock) {
                if (snapCache.size >= MAX_SNAPSHOTS) snapCache.keys.firstOrNull()?.let { snapCache.remove(it) }
                snapCache[snapUrl] = bytes
            }
        }
        return bytes
    }
}
