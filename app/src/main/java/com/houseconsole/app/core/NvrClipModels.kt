package com.houseconsole.app.core

import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreFrigateParser
import com.houseconsole.core.ha.CoreNvrEventClip
import com.houseconsole.core.ha.CoreNvrEventKind
import com.houseconsole.core.ha.CoreNvrTimelineMath
import com.houseconsole.core.ha.HaUrlPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.ZoneId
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

data class NvrClipsLoadResult(
    val clips: List<NvrEventClip>,
    val error: String? = null,
    val hadSuccessfulSource: Boolean = false,
)

private fun CoreNvrEventKind.toAppKind(): NvrEventKind =
    NvrEventKind.entries.firstOrNull { it.name == name } ?: NvrEventKind.MOTION

private fun NvrEventKind.toCoreKind(): CoreNvrEventKind =
    CoreNvrEventKind.entries.firstOrNull { it.name == name } ?: CoreNvrEventKind.MOTION

internal fun CoreNvrEventClip.toAppClip(): NvrEventClip = NvrEventClip(
    id = id,
    cameraEntityId = cameraEntityId,
    frigateCamera = frigateCamera,
    label = label,
    kind = kind.toAppKind(),
    startMs = startMs,
    endMs = endMs,
    clipUrl = clipUrl,
    snapshotUrl = snapshotUrl,
    score = score,
    zone = zone,
    source = source,
)

private fun NvrEventClip.toCoreClip(): CoreNvrEventClip = CoreNvrEventClip(
    id = id,
    cameraEntityId = cameraEntityId,
    frigateCamera = frigateCamera,
    label = label,
    kind = kind.toCoreKind(),
    startMs = startMs,
    endMs = endMs,
    clipUrl = clipUrl,
    snapshotUrl = snapshotUrl,
    score = score,
    zone = zone,
    source = source,
)

object NvrTimelineMath {
    const val WINDOW_MS: Long = CoreNvrTimelineMath.WINDOW_MS

    fun fractionToEpochMs(frac: Float, nowMs: Long): Long =
        CoreNvrTimelineMath.fractionToEpochMs(frac, nowMs)

    fun epochMsToFraction(epochMs: Long, nowMs: Long): Float =
        CoreNvrTimelineMath.epochMsToFraction(epochMs, nowMs)

    fun bucketDensity(
        clips: List<NvrEventClip>,
        nowMs: Long,
        buckets: Int = 48,
    ): List<NvrTimelineBucket> =
        CoreNvrTimelineMath.bucketDensity(clips.map { it.toCoreClip() }, nowMs, buckets).map { b ->
            NvrTimelineBucket(b.startFrac, b.endFrac, b.count, b.dominantKind?.toAppKind())
        }

    fun clipNearEpoch(
        clips: List<NvrEventClip>,
        targetMs: Long,
        toleranceMs: Long = 45L * 60_000L,
    ): NvrEventClip? =
        CoreNvrTimelineMath.clipNearEpoch(clips.map { it.toCoreClip() }, targetMs, toleranceMs)
            ?.let { matched -> clips.firstOrNull { it.id == matched.id } ?: matched.toAppClip() }

    fun classifyLabel(raw: String): NvrEventKind =
        CoreNvrTimelineMath.classifyLabel(raw).toAppKind()

    fun formatClockTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        CoreNvrTimelineMath.formatClockTime(epochMs, zone)
}

object FrigateApiParser {
    fun normalizeClipUrl(
        rawUrl: String,
        haBaseUrl: String,
        pinnedFrigateBaseUrl: String = "",
    ): String? = CoreFrigateParser.normalizeClipUrl(rawUrl, haBaseUrl, pinnedFrigateBaseUrl)

    fun parseEventsJson(
        rawJson: String,
        cameraEntityId: String,
        haBaseUrl: String,
        pinnedFrigateBaseUrl: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): List<NvrEventClip> =
        CoreFrigateParser.parseEventsJson(rawJson, cameraEntityId, haBaseUrl, pinnedFrigateBaseUrl, nowMs)
            .map { it.toAppClip() }

    internal fun matchesCameraSlug(frigateCamera: String, entitySlug: String): Boolean =
        CoreFrigateParser.matchesCameraSlug(frigateCamera, entitySlug)

    internal fun collectMediaSourceItems(
        node: kotlinx.serialization.json.JsonObject,
        cameraSlug: String,
        cameraName: String,
        depth: Int = 0,
        out: MutableList<Triple<String, String, String?>>,
    ) {
        CoreFrigateParser.collectMediaSourceItems(node, cameraSlug, cameraName, depth, out)
    }
}

object NvrClipRepository {
    private const val MAX_CAMERAS = 16
    private const val MAX_SNAPSHOTS = 40
    private const val CACHE_TTL_MS = 180_000L
    private const val EMPTY_CACHE_TTL_MS = 10_000L
    private const val MAX_SNAPSHOT_BYTES = 4 * 1024 * 1024

    private data class CachedClips(val loadedAtMs: Long, val ttlMs: Long, val clips: List<NvrEventClip>)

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
        forceRefresh: Boolean = false,
    ): List<NvrEventClip> =
        loadClipsForCameraResult(ha, cameraEntityId, cameraName, pinnedFrigateUrl, nowMs, forceRefresh).clips

    suspend fun loadClipsForCameraResult(
        ha: HaSocket,
        cameraEntityId: String,
        cameraName: String,
        pinnedFrigateUrl: String = "",
        nowMs: Long = System.currentTimeMillis(),
        forceRefresh: Boolean = false,
    ): NvrClipsLoadResult {
        ha.enforceCameraAllowed(cameraEntityId)
        val cacheKey = "${cameraEntityId}|${pinnedFrigateUrl.trim()}"
        if (!forceRefresh) {
            synchronized(lock) {
                clipsCache[cacheKey]?.let { cached ->
                    if (nowMs - cached.loadedAtMs < cached.ttlMs) {
                        return NvrClipsLoadResult(cached.clips, error = null, hadSuccessfulSource = true)
                    }
                }
            }
        }
        val client = ha.buildMediaDataSourceClient()
        val haBaseUrl = runCatching { Endpoints.ha(client) }.getOrDefault("")
        val camSlug = cameraEntityId.substringAfter('.').lowercase()
        val encodedSlug = withContext(Dispatchers.IO) { URLEncoder.encode(camSlug, "UTF-8") }
        val afterSec = ((nowMs - NvrTimelineMath.WINDOW_MS) / 1000L).coerceAtLeast(0L)
        val merged = linkedMapOf<String, NvrEventClip>()
        var hadSuccess = false
        var firstError: String? = null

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
                                hadSuccess = true
                                val raw = res.body.string()
                                FrigateApiParser.parseEventsJson(raw, cameraEntityId, haBaseUrl, cleanPinned, nowMs)
                                    .forEach { merged[it.id] = it }
                            } else if (firstError == null) {
                                firstError = "Frigate HTTP ${res.code}"
                            }
                        }
                    }.onFailure { err -> if (firstError == null) firstError = err.message }
                }
            }
            // 2. Home Assistant Frigate proxy endpoint (authenticated & redirect-disabled)
            runCatching {
                val rawEl: JsonElement = ha.rest("frigate/notifications/events?cameras=$encodedSlug&limit=40&after=$afterSec")
                hadSuccess = true
                FrigateApiParser.parseEventsJson(rawEl.toString(), cameraEntityId, haBaseUrl, "", nowMs)
                    .forEach { merged.putIfAbsent(it.id, it) }
            }.onFailure { err -> if (firstError == null) firstError = err.message }
        }

        // 3. Home Assistant Media Source fallback (`media-source://frigate`, then `media-source://camera/<slug>`)
        val sourceRoots = listOf("media-source://frigate", "media-source://camera/$camSlug")
        for (rootId in sourceRoots) {
            if (rootId != "media-source://frigate" && merged.isNotEmpty()) break
            runCatching {
                val browse = ha.browseMediaSource(rootId)
                if (browse != null) {
                    hadSuccess = true
                    val items = mutableListOf<Triple<String, String, String?>>()
                    FrigateApiParser.collectMediaSourceItems(browse, camSlug, cameraName, 0, items)
                    for ((mediaId, title, thumb) in items.take(20)) {
                        val resolvedUrl = ha.resolveMediaUrl(mediaId)?.let { FrigateApiParser.normalizeClipUrl(it, haBaseUrl, pinnedFrigateUrl) } ?: continue
                        val safeThumb = thumb?.let { FrigateApiParser.normalizeClipUrl(it, haBaseUrl, pinnedFrigateUrl) }.orEmpty()
                        val realStartMs = CoreFrigateParser.extractMediaSourceEpochMs(mediaId, title)
                        val realEndMs = if (realStartMs > 0L) realStartMs + 15_000L else 0L
                        val clipId = CoreFrigateParser.stableMediaSourceClipId(mediaId)
                        merged.putIfAbsent(
                            clipId,
                            NvrEventClip(
                                id = clipId,
                                cameraEntityId = cameraEntityId,
                                frigateCamera = camSlug,
                                label = title.ifBlank { "Recorded Clip" },
                                kind = NvrTimelineMath.classifyLabel(title),
                                startMs = realStartMs,
                                endMs = realEndMs,
                                clipUrl = resolvedUrl,
                                snapshotUrl = safeThumb,
                                source = "media_source",
                            ),
                        )
                    }
                }
            }.onFailure { err -> if (firstError == null) firstError = err.message }
        }

        val sorted = merged.values.sortedWith(
            compareByDescending<NvrEventClip> { if (it.startMs > 0L) it.startMs else Long.MIN_VALUE },
        )
        if (hadSuccess) {
            val ttl = if (sorted.isNotEmpty()) CACHE_TTL_MS else EMPTY_CACHE_TTL_MS
            synchronized(lock) {
                if (clipsCache.size >= MAX_CAMERAS) {
                    clipsCache.keys.firstOrNull()?.let { clipsCache.remove(it) }
                }
                clipsCache[cacheKey] = CachedClips(nowMs, ttl, sorted)
            }
        }
        return NvrClipsLoadResult(
            clips = sorted,
            error = if (!hadSuccess) firstError ?: "Could not load recorded clips" else null,
            hadSuccessfulSource = hadSuccess,
        )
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
