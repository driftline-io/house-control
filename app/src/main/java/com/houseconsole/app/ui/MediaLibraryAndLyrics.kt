package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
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

private val sharedMediaThumbHttp: OkHttpClient by lazy {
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

private val LYRIC_EASE = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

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
    LaunchedEffect(entity?.id, entity?.state, result?.synced?.size) {
        if (result?.synced.isNullOrEmpty() || entity?.state != "playing") return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(100)
        }
    }

    if (result == null) return

    val edgeFadeModifier = Modifier
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.18f to Color.Black,
                    0.82f to Color.Black,
                    1f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }

    BoxWithConstraints(modifier.then(edgeFadeModifier), contentAlignment = Alignment.Center) {
        val density = LocalDensity.current
        val halfViewportPx = with(density) { (maxHeight / 2f).roundToPx() }
        val centerPad = (maxHeight / 2f - 28.dp).coerceAtLeast(16.dp)

        if (result.synced.isNotEmpty()) {
            val lines = result.synced
            val posMs = liveMediaPositionMs(entity, nowMs)
            val activeIdx = LrcParser.activeIndex(lines, posMs)
            val listState = rememberLazyListState()

            LaunchedEffect(title, artist) {
                listState.scrollToItem(0)
            }
            LaunchedEffect(activeIdx, halfViewportPx) {
                if (activeIdx in lines.indices) {
                    val estCenterOffset = -(halfViewportPx - with(density) { 26.dp.roundToPx() }).coerceAtLeast(0)
                    runCatching {
                        listState.animateScrollToItem(index = activeIdx, scrollOffset = estCenterOffset)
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
                    val scale by animateFloatAsState(
                        targetValue = targetScale,
                        animationSpec = tween(480, easing = LYRIC_EASE),
                        label = "lyric_scale_$i",
                    )
                    val alpha by animateFloatAsState(
                        targetValue = targetAlpha,
                        animationSpec = tween(440, easing = LYRIC_EASE),
                        label = "lyric_alpha_$i",
                    )
                    val liftDp by animateFloatAsState(
                        targetValue = targetLiftDp,
                        animationSpec = tween(520, easing = LYRIC_EASE),
                        label = "lyric_lift_$i",
                    )
                    val lineColor by animateColorAsState(
                        targetValue = if (active) fg else fgMuted,
                        animationSpec = tween(400, easing = LYRIC_EASE),
                        label = "lyric_color_$i",
                    )
                    val lineProgress = if (active) {
                        val nextMs = lines.getOrNull(i + 1)?.timeMs ?: (line.timeMs + 4_000L)
                        val span = (nextMs - line.timeMs).coerceAtLeast(800L).toFloat()
                        ((posMs - line.timeMs).toFloat() / span).coerceIn(0f, 1f)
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

@Composable
fun MediaLibraryDialog(
    entities: Map<String, Entity>,
    initialPlayerId: String?,
    ha: HaSocket,
    proxyArt: suspend (String) -> ByteArray,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val players = remember(entities) {
        entities.values.filter { it.domain == "media_player" && it.available }
            .sortedWith(compareByDescending<Entity> { it.state == "playing" }.thenBy { it.name.lowercase() })
    }
    var selectedPlayerId by remember(initialPlayerId, players) {
        mutableStateOf(
            initialPlayerId?.takeIf { id -> players.any { it.id == id } }
                ?: players.firstOrNull()?.id.orEmpty(),
        )
    }

    data class Crumb(val title: String, val type: String?, val id: String?)
    val stack = remember { mutableStateListOf(Crumb("Library", null, null)) }
    var currentNode by remember { mutableStateOf<HaSocket.MediaBrowseItem?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusToast by remember { mutableStateOf<String?>(null) }

    val top = stack.lastOrNull()
    LaunchedEffect(selectedPlayerId, top?.type, top?.id) {
        if (selectedPlayerId.isBlank()) return@LaunchedEffect
        loading = true
        errorMsg = null
        val res = runCatching { ha.browseMedia(selectedPlayerId, top?.type, top?.id) }
        currentNode = res.getOrNull()
        if (res.isFailure) errorMsg = res.exceptionOrNull()?.message ?: "This speaker does not expose a browsable library"
        loading = false
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (stack.size > 1) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { stack.removeAt(stack.lastIndex) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = t.ink, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Filled.LibraryMusic, null, tint = Color(0xFFCE4D69), modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(currentNode?.title?.ifBlank { top?.title ?: "Music Library" } ?: (top?.title ?: "Music Library"), style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stack.size > 1) {
                            Text(stack.joinToString(" › ") { it.title }, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }

                // Target speaker selector
                if (players.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        players.forEach { p ->
                            val sel = p.id == selectedPlayerId
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (sel) Color(0xFFCE4D69) else t.sunken)
                                    .border(1.dp, if (sel) Color(0xFFCE4D69) else t.border, RoundedCornerShape(50))
                                    .clickable {
                                        selectedPlayerId = p.id
                                        stack.clear()
                                        stack.add(Crumb("Library", null, null))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(p.name, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                            }
                        }
                    }
                }

                statusToast?.let { msg ->
                    Text(msg, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = Color(0xFF119B67))
                }

                // Body
                Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 240.dp, max = 500.dp)) {
                    when {
                        players.isEmpty() -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "No available speakers or media players found.",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                                textAlign = TextAlign.Center,
                            )
                        }
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                        errorMsg != null -> Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(errorMsg!!, style = WcType.bodySm, color = t.inkMuted, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text("Try selecting a supported smart speaker or streaming player above.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim, textAlign = TextAlign.Center)
                        }
                        currentNode == null || currentNode!!.children.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No items in this folder.", style = WcType.bodySm, color = t.inkMuted)
                        }
                        else -> {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                currentNode!!.children.forEach { item ->
                                    BrowseItemRow(
                                        item = item,
                                        proxyArt = proxyArt,
                                        onOpen = {
                                            if (item.canExpand) {
                                                stack.add(Crumb(item.title, item.mediaContentType, item.mediaContentId))
                                            } else if (item.canPlay && selectedPlayerId.isNotBlank()) {
                                                scope.launch {
                                                    runCatching { ha.playMedia(selectedPlayerId, item.mediaContentType, item.mediaContentId) }
                                                        .onSuccess { statusToast = "Playing \"${item.title}\" on ${entities[selectedPlayerId]?.name ?: "speaker"}" }
                                                        .onFailure { statusToast = "Playback failed: ${it.message}" }
                                                }
                                            }
                                        },
                                        onPlay = if (item.canPlay && selectedPlayerId.isNotBlank()) {
                                            {
                                                scope.launch {
                                                    runCatching { ha.playMedia(selectedPlayerId, item.mediaContentType, item.mediaContentId) }
                                                        .onSuccess { statusToast = "Playing \"${item.title}\" on ${entities[selectedPlayerId]?.name ?: "speaker"}" }
                                                        .onFailure { statusToast = "Playback failed: ${it.message}" }
                                                }
                                            }
                                        } else null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseItemRow(
    item: HaSocket.MediaBrowseItem,
    proxyArt: suspend (String) -> ByteArray,
    onOpen: () -> Unit,
    onPlay: (() -> Unit)?,
) {
    val t = LocalWc.current
    var thumb by remember(item.thumbnail) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.thumbnail) {
        val url = item.thumbnail ?: return@LaunchedEffect
        thumb = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (url.startsWith("http://") || url.startsWith("https://")) {
                    sharedMediaThumbHttp.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
                } else {
                    proxyArt(url)
                }
                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(t.surface),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(thumb!!, item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(
                    if (item.canExpand) Icons.Filled.Folder else Icons.Filled.MusicNote,
                    null,
                    tint = if (item.canExpand) t.accent else Color(0xFFCE4D69),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val cls = item.mediaClass.replace('_', ' ').replaceFirstChar { it.uppercase() }
            if (cls.isNotBlank()) {
                Text(cls, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1)
            }
        }
        if (onPlay != null) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFCE4D69).copy(alpha = 0.16f)).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, "Play", tint = Color(0xFFCE4D69), modifier = Modifier.size(20.dp))
            }
        }
    }
}
