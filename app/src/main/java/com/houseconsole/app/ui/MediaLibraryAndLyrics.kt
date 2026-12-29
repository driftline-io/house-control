package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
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

@Composable
fun LyricsPanel(
    entity: Entity?,
    title: String,
    artist: String,
    lightOnDark: Boolean = false,
    accentColor: Color = Color(0xFFEC6E8A),
    modifier: Modifier = Modifier,
    preloaded: LyricsResult? = null,
) {
    val t = LocalWc.current
    val fg = if (lightOnDark) Color.White else t.ink
    val fgMuted = if (lightOnDark) Color.White.copy(alpha = 0.56f) else t.inkMuted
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
            delay(100)
        }
    }

    if (result == null) return

    val edgeFadeModifier = remember {
        Modifier
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val fadeBrush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.18f to Color.Black,
                    0.82f to Color.Black,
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
        val halfViewportPx = with(density) { (maxHeight / 2f).roundToPx() }
        val centerPad = (maxHeight / 2f - 28.dp).coerceAtLeast(16.dp)

        if (result.synced.isNotEmpty()) {
            val lines = result.synced
            val activeIdx by remember(lines, entity) {
                derivedStateOf { LrcParser.activeIndex(lines, liveMediaPositionMs(entity, nowMs)) }
            }
            val listState = rememberLazyListState()

            LaunchedEffect(title, artist) {
                listState.scrollToItem(0)
            }
            LaunchedEffect(activeIdx, halfViewportPx, isStillLyrics) {
                if (activeIdx in lines.indices) {
                    val estCenterOffset = -(halfViewportPx - with(density) { 26.dp.roundToPx() }).coerceAtLeast(0)
                    runCatching {
                        if (isStillLyrics) listState.scrollToItem(index = activeIdx, scrollOffset = estCenterOffset)
                        else listState.animateScrollToItem(index = activeIdx, scrollOffset = estCenterOffset)
                    }
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = centerPad, bottom = centerPad, start = 12.dp, end = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(lines, key = { idx, line -> "${idx}_${line.timeMs}" }) { i, line ->
                    val dist = kotlin.math.abs(i - activeIdx)
                    val active = i == activeIdx
                    val targetScale = when (dist) {
                        0 -> 1.0f
                        1 -> 0.89f
                        2 -> 0.82f
                        else -> 0.78f
                    }
                    val targetAlpha = when {
                        active -> 1.0f
                        i == activeIdx + 1 -> 0.60f
                        i == activeIdx - 1 -> 0.36f
                        dist == 2 -> 0.28f
                        else -> 0.18f
                    }
                    val targetLiftDp = when {
                        active -> 0f
                        i < activeIdx -> -4f
                        else -> 4f
                    }
                    val isStillLyrics = LocalMotionLevel.current == MotionLevel.STILL
                    val scale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = tween(if (isStillLyrics) 0 else 480, easing = Motion.EaseOut),
                        label = "lyric_scale_$i",
                    )
                    val alpha by animateFloatAsState(
                        targetValue = targetAlpha,
                        animationSpec = tween(if (isStillLyrics) 0 else 440, easing = Motion.EaseOut),
                        label = "lyric_alpha_$i",
                    )
                    val liftDp by animateFloatAsState(
                        targetValue = targetLiftDp,
                        animationSpec = tween(if (isStillLyrics) 0 else 520, easing = Motion.EaseOut),
                        label = "lyric_lift_$i",
                    )
                    val lineColor by animateColorAsState(
                        targetValue = if (active) fg else fgMuted,
                        animationSpec = tween(if (isStillLyrics) 0 else 400, easing = Motion.EaseOut),
                        label = "lyric_color_$i",
                    )
                    val lineProgress = if (active) {
                        val nextMs = lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4_000L)
                        val span = (nextMs - line.timeMs).coerceAtLeast(800L).toFloat()
                        ((liveMediaPositionMs(entity, nowMs) - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
                    } else 0f

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                this.alpha = alpha
                                translationY = liftDp.dp.toPx()
                            },
                    ) {
                        Text(
                            line.text,
                            style = WcType.headlineSm.copy(
                                fontSize = if (lightOnDark) 21.sp else 18.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                lineHeight = if (lightOnDark) 28.sp else 24.sp,
                            ),
                            color = lineColor,
                            textAlign = TextAlign.Center,
                        )
                        if (active && entity?.state == "playing") {
                            Spacer(Modifier.height(5.dp))
                            Box(
                                Modifier
                                    .width(72.dp)
                                    .height(2.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(fg.copy(alpha = 0.14f)),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(lineProgress.coerceAtLeast(0.06f))
                                        .height(2.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(accentColor.copy(alpha = 0.85f)),
                                )
                            }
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

