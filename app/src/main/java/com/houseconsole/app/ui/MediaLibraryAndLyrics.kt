package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

internal val sharedMediaThumbHttp: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !com.houseconsole.app.core.Endpoints.isLocalAddress(req.url.toString())) {
                throw java.io.IOException("Blocked cleartext media thumbnail request to non-local host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()
}

/* -------------------------------------------------------------------------- */
/* SYNCED LRC LYRICS PARSER & FETCHER (LRCLIB.NET)                            */
/* -------------------------------------------------------------------------- */

data class LrcLine(val timeMs: Long, val text: String)

data class LyricsResult(
    val synced: List<LrcLine>,
    val plain: String?,
)

object LrcParser {
    private val tagRegex = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")

    /** Parses standard `.lrc` synced lyrics into chronologically ordered lines. */
    fun parse(raw: String?): List<LrcLine> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = mutableListOf<LrcLine>()
        for (line in raw.lineSequence()) {
            val matches = tagRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = tagRegex.replace(line, "").trim()
            if (text.isEmpty()) continue
            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: continue
                val secs = m.groupValues[2].toLongOrNull() ?: continue
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                out += LrcLine(mins * 60_000L + secs * 1000L + ms, text)
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** Returns the index of the active lyric line at [positionMs], or -1 before the first line. */
    fun activeIndex(lines: List<LrcLine>, positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var idx = -1
        for (i in lines.indices) {
            if (lines[i].timeMs <= positionMs) idx = i else break
        }
        return idx
    }
}

object LyricsRepository {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, LyricsResult>()
    private val missing = ConcurrentHashMap.newKeySet<String>()

    suspend fun fetch(title: String, artist: String, durationSec: Int? = null): LyricsResult? {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) return null
        val key = "${cleanArtist.lowercase()}|${cleanTitle.lowercase()}"
        cache[key]?.let { return it }
        if (key in missing) return null

        return withContext(Dispatchers.IO) {
            runCatching {
                val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                    .addQueryParameter("track_name", cleanTitle)
                if (cleanArtist.isNotEmpty()) urlBuilder.addQueryParameter("artist_name", cleanArtist)
                if (durationSec != null && durationSec > 0) urlBuilder.addQueryParameter("duration", durationSec.toString())
                val req = Request.Builder()
                    .url(urlBuilder.build())
                    .header("User-Agent", "HouseConsole/0.2")
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        missing.add(key)
                        return@withContext null
                    }
                    val body = resp.body?.string().orEmpty()
                    val obj = json.parseToJsonElement(body).jsonObject
                    val syncedRaw = (obj["syncedLyrics"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val plainRaw = (obj["plainLyrics"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val parsed = LrcParser.parse(syncedRaw)
                    if (parsed.isEmpty() && plainRaw.isNullOrBlank()) {
                        missing.add(key)
                        null
                    } else {
                        LyricsResult(parsed, plainRaw?.trim()?.takeIf { it.isNotEmpty() }).also {
                            if (cache.size > 80) cache.clear()
                            cache[key] = it
                        }
                    }
                }
            }.getOrNull()
        }
    }
}

/** Computes live playback position in milliseconds from HA's `media_position` + `media_position_updated_at`. */
fun liveMediaPositionMs(entity: Entity?, nowMs: Long = System.currentTimeMillis()): Long {
    if (entity == null) return 0L
    val baseSec = entity.double("media_position") ?: return 0L
    if (entity.state != "playing") return (baseSec * 1000.0).toLong().coerceAtLeast(0L)
    val updatedIso = entity.str("media_position_updated_at")
    val updatedMs = updatedIso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    val elapsedMs = if (updatedMs != null && nowMs > updatedMs) (nowMs - updatedMs).coerceAtMost(3_600_000L) else 0L
    val durMs = entity.double("media_duration")?.times(1000.0)?.toLong()
    val pos = (baseSec * 1000.0).toLong() + elapsedMs
    return if (durMs != null && durMs > 0) pos.coerceIn(0L, durMs) else pos.coerceAtLeast(0L)
}

@Composable
fun rememberLyricsLookup(
    entity: Entity?,
    title: String,
    artist: String,
    enabled: Boolean = true,
): LyricsResult? {
    var result by remember(title, artist, enabled) { mutableStateOf<LyricsResult?>(null) }
    LaunchedEffect(title, artist, enabled) {
        if (!enabled || title.isBlank()) {
            result = null
            return@LaunchedEffect
        }
        result = LyricsRepository.fetch(title, artist, entity?.double("media_duration")?.toInt())
    }
    return result
}

internal data class KaraokeLineSpan(val left: Float, val right: Float, val top: Float, val bottom: Float)

internal data class KaraokeLineClip(
    val lineIndex: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isFullLine: Boolean,
)

/** Scroll offset placing an item's midpoint at the LazyColumn viewport center when padded by halfViewport. */
internal fun computeLyricCenterScrollOffset(itemHeightPx: Int?, fallbackItemHeightPx: Int): Int =
    ((itemHeightPx ?: fallbackItemHeightPx).coerceAtLeast(0)) / 2

/** Signed pixel delta to scroll a visible item so its vertical midpoint matches the viewport midpoint. */
internal fun computeVisibleItemCenterDeltaPx(
    itemOffset: Int,
    itemSize: Int,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
): Int {
    val viewportCenter = (viewportStartOffset + viewportEndOffset) / 2
    val itemCenter = itemOffset + itemSize / 2
    return itemCenter - viewportCenter
}

/** Computes per-line clip rectangles sweeping continuously across wrapped lines proportional to glyph width. */
internal fun computeKaraokeLineSweeps(
    spans: List<KaraokeLineSpan>,
    progress: Float,
    containerWidth: Float,
    containerHeight: Float,
): List<KaraokeLineClip> {
    val p = progress.coerceIn(0f, 1f)
    if (spans.isEmpty() || p <= 0f) return emptyList()
    val widths = spans.map { (it.right - it.left).coerceAtLeast(0f) }
    val totalWidth = widths.sum()
    if (totalWidth <= 0f) {
        return if (p >= 1f) listOf(KaraokeLineClip(0, 0f, 0f, containerWidth, containerHeight, true)) else emptyList()
    }
    val targetPx = totalWidth * p
    var acc = 0f
    val out = mutableListOf<KaraokeLineClip>()
    for ((idx, span) in spans.withIndex()) {
        val w = widths[idx]
        val clipTop = if (idx == 0) 0f else span.top
        val clipBottom = if (idx == spans.lastIndex) containerHeight else span.bottom
        if (p >= 0.999f || targetPx >= acc + w - 0.5f) {
            out += KaraokeLineClip(idx, 0f, clipTop, containerWidth, clipBottom, isFullLine = true)
        } else if (targetPx > acc) {
            val right = (span.left + (targetPx - acc)).coerceIn(0f, containerWidth)
            out += KaraokeLineClip(idx, 0f, clipTop, right, clipBottom, isFullLine = false)
        }
        acc += w
    }
    return out
}

@Composable
private fun KaraokeLyricText(
    text: String,
    style: TextStyle,
    unsungColor: Color,
    sungColor: Color,
    glowColor: Color,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    var textLayout by remember(text, style) { mutableStateOf<TextLayoutResult?>(null) }
    Box(modifier.fillMaxWidth()) {
        Text(
            text = text,
            modifier = Modifier.fillMaxWidth(),
            style = style,
            color = unsungColor,
            textAlign = TextAlign.Center,
            softWrap = true,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Visible,
            onTextLayout = { textLayout = it },
        )
        Text(
            text = text,
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    val layout = textLayout
                    if (layout == null) {
                        if (progress >= 0.999f) {
                            drawContent()
                        } else if (progress > 0f) {
                            clipRect(right = size.width * progress.coerceIn(0f, 1f)) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    } else {
                        val spans = (0 until layout.lineCount).map { lineIdx ->
                            KaraokeLineSpan(
                                left = layout.getLineLeft(lineIdx),
                                right = layout.getLineRight(lineIdx),
                                top = layout.getLineTop(lineIdx),
                                bottom = layout.getLineBottom(lineIdx),
                            )
                        }
                        val clips = computeKaraokeLineSweeps(spans, progress, size.width, size.height)
                        for (c in clips) {
                            clipRect(left = c.left, top = c.top, right = c.right, bottom = c.bottom) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                },
            style = style.copy(shadow = Shadow(color = glowColor, blurRadius = 14f)),
            color = sungColor,
            textAlign = TextAlign.Center,
            softWrap = true,
            maxLines = Int.MAX_VALUE,
            overflow = TextOverflow.Visible,
        )
    }
}

@Composable
fun LyricsPanel(
    entity: Entity?,
    title: String,
    artist: String,
    modifier: Modifier = Modifier,
    lightOnDark: Boolean = false,
    accentColor: Color = Color(0xFFEC6E8A),
    preloaded: LyricsResult? = null,
) {
    val t = LocalWc.current
    val fgMuted = if (lightOnDark) Color.White.copy(alpha = 0.72f) else t.inkMuted
    val lyricStyle = WcType.headlineSm.copy(
        fontSize = if (lightOnDark) 21.sp else 18.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = if (lightOnDark) 28.sp else 24.sp,
    )
    var fetched by remember(title, artist) { mutableStateOf<LyricsResult?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(title, artist, preloaded) {
        if (preloaded != null) {
            fetched = preloaded
            return@LaunchedEffect
        }
        fetched = LyricsRepository.fetch(title, artist, entity?.double("media_duration")?.toInt())
    }
    val result = preloaded ?: fetched
    val isStillLyrics = LocalMotionLevel.current == MotionLevel.STILL
    LaunchedEffect(entity?.id, entity?.state, result?.synced?.size, isStillLyrics) {
        if (result?.synced.isNullOrEmpty() || entity?.state != "playing" || isStillLyrics) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(50)
        }
    }

    if (result == null) return

    val edgeFadeModifier = remember {
        Modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val fadeBrush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.20f to Color.Black,
                    0.80f to Color.Black,
                    1f to Color.Transparent,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(brush = fadeBrush, blendMode = BlendMode.DstIn)
                }
            }
    }

    BoxWithConstraints(modifier.then(edgeFadeModifier), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val halfViewportDp = maxHeight / 2f
        val halfViewportPx = with(density) { halfViewportDp.roundToPx() }
        val fallbackItemHeightPx = with(density) { (if (lightOnDark) 34.dp else 28.dp).roundToPx() }

        if (result.synced.isNotEmpty()) {
            val lines = result.synced
            val activeIdx by remember(lines, entity) {
                derivedStateOf { LrcParser.activeIndex(lines, liveMediaPositionMs(entity, nowMs)) }
            }
            val listState = rememberLazyListState()
            val itemHeightsPx = remember(lines) { mutableStateMapOf<Int, Int>() }
            val activeMeasuredHeightPx = itemHeightsPx[activeIdx]

            LaunchedEffect(title, artist) {
                listState.scrollToItem(0, 0)
            }
            LaunchedEffect(activeIdx, halfViewportPx, activeMeasuredHeightPx, isStillLyrics) {
                if (activeIdx < 0) {
                    runCatching { listState.scrollToItem(0, 0) }
                    return@LaunchedEffect
                }
                if (activeIdx in lines.indices) {
                    runCatching {
                        val visibleInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
                        if (visibleInfo != null) {
                            val delta = computeVisibleItemCenterDeltaPx(
                                visibleInfo.offset,
                                visibleInfo.size,
                                listState.layoutInfo.viewportStartOffset,
                                listState.layoutInfo.viewportEndOffset,
                            )
                            if (kotlin.math.abs(delta) > 2) {
                                if (isStillLyrics) listState.scrollBy(delta.toFloat())
                                else listState.animateScrollBy(delta.toFloat(), tween(durationMillis = 560, easing = Motion.EaseOut))
                            }
                        } else {
                            val offset = computeLyricCenterScrollOffset(activeMeasuredHeightPx, fallbackItemHeightPx)
                            if (isStillLyrics) listState.scrollToItem(index = activeIdx, scrollOffset = offset)
                            else listState.animateScrollToItem(index = activeIdx, scrollOffset = offset)
                        }
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = halfViewportDp, bottom = halfViewportDp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                itemsIndexed(lines, key = { idx, line -> "${idx}_${line.timeMs}" }) { i, line ->
                    val dist = kotlin.math.abs(i - activeIdx)
                    val active = i == activeIdx
                    val targetScale = when (dist) {
                        0 -> 1.0f
                        1 -> 0.88f
                        2 -> 0.80f
                        else -> 0.76f
                    }
                    val targetAlpha = when {
                        active -> 1.0f
                        i == activeIdx + 1 -> 0.62f
                        i == activeIdx - 1 -> 0.36f
                        dist == 2 -> 0.26f
                        else -> 0.14f
                    }
                    val itemStill = LocalMotionLevel.current == MotionLevel.STILL
                    val scale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = tween(if (itemStill) 0 else 480, easing = Motion.EaseOut),
                        label = "lyric_scale_$i",
                    )
                    val alpha by animateFloatAsState(
                        targetValue = targetAlpha,
                        animationSpec = tween(if (itemStill) 0 else 440, easing = Motion.EaseOut),
                        label = "lyric_alpha_$i",
                    )
                    val lineProgress = if (active) {
                        val nextMs = lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4_000L)
                        val span = (nextMs - line.timeMs).coerceAtLeast(800L).toFloat()
                        ((liveMediaPositionMs(entity, nowMs) - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
                    } else 0f

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { if (it.height > 0) itemHeightsPx[i] = it.height }
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                this.alpha = alpha
                            },
                    ) {
                        if (active) {
                            KaraokeLyricText(
                                text = line.text,
                                style = lyricStyle,
                                unsungColor = if (lightOnDark) Color.White.copy(alpha = 0.30f) else t.ink.copy(alpha = 0.28f),
                                sungColor = if (lightOnDark) lerp(Color.White, accentColor, 0.14f) else lerp(t.ink, accentColor, 0.20f),
                                glowColor = accentColor.copy(alpha = if (lightOnDark) 0.55f else 0.28f),
                                progress = if (itemStill) 1f else lineProgress,
                            )
                        } else {
                            Text(
                                line.text,
                                modifier = Modifier.fillMaxWidth(),
                                style = lyricStyle,
                                color = fgMuted,
                                textAlign = TextAlign.Center,
                                softWrap = true,
                                maxLines = Int.MAX_VALUE,
                                overflow = TextOverflow.Visible,
                            )
                        }
                    }
                }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 28.dp, horizontal = 12.dp),
            ) {
                Text(
                    result.plain.orEmpty(),
                    style = WcType.bodySm.copy(fontSize = 14.sp, lineHeight = 22.sp),
                    color = fgMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* IN-APP MUSIC LIBRARY BROWSER (HA media_player/browse_media)                */
/* -------------------------------------------------------------------------- */

