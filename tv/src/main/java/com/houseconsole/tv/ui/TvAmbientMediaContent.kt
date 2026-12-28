package com.houseconsole.tv.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.core.TvAmbientPrefs
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEnergySummary
import com.houseconsole.tv.core.TvEvSummary
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvMediaSummary
import com.houseconsole.tv.core.TvWeatherSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun TvAmbientPhotoFrameContent(
    now: ZonedDateTime,
    live: TvLiveState,
    weather: TvWeatherSummary?,
    proxyImage: suspend (String) -> ByteArray?,
) {
    val cameras = remember(live.visibleEntities, live.visibleAreas, live.areaOf, live.isRestricted) {
        if (live.isRestricted) emptyList()
        else TvDomainResolver.resolveCameras(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    val isStill = rememberTvMotionLevel() == TvMotionLevel.STILL
    var camIdx by remember { mutableStateOf(0) }
    var currentFramePair by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    LaunchedEffect(cameras.size, isStill) {
        if (!isStill && cameras.isNotEmpty()) while (true) { delay(12_000L); camIdx = (camIdx + 1) % cameras.size }
    }
    val activeCam = cameras.getOrNull(camIdx % cameras.size.coerceAtLeast(1))
    LaunchedEffect(activeCam?.entity?.id, live.isRestricted) {
        if (live.isRestricted) { currentFramePair = null; return@LaunchedEffect }
        val cam = activeCam ?: return@LaunchedEffect
        if (currentFramePair?.first != cam.entity.id) currentFramePair = null
        while (true) {
            withContext(Dispatchers.IO) { proxyImage(cam.proxyPath)?.let { decodeTvSampledBitmap(it, 1280, 720) } }
                ?.let { currentFramePair = cam.entity.id to it }
            delay(6_000L)
        }
    }

    val activeFrame = currentFramePair?.takeIf { it.first == activeCam?.entity?.id }?.second
    Box(Modifier.fillMaxSize().background(Color(0xFF060A13))) {
        Crossfade(targetState = activeFrame, animationSpec = tween(if (isStill) 0 else 900), label = "tv_photo_frame") { bmp ->
            if (bmp != null) {
                Image(bmp, activeCam?.entity?.name ?: "Home View", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                listOf(TvColors.Teal.copy(alpha = 0.25f), Color(0xFF050811)),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Videocam, null, tint = TvColors.Teal.copy(alpha = 0.55f), modifier = Modifier.size(80.dp))
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.35f), Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                    ),
                ),
        )
        Column(Modifier.align(Alignment.TopStart).padding(46.dp)) {
            Text(TV_TIME_FMT.format(now), style = TvType.display.copy(fontSize = 68.sp), color = Color.White)
            Text(TV_DATE_FMT.format(now), style = TvType.h3, color = Color.White.copy(alpha = 0.85f))
            weather?.let { w ->
                Spacer(Modifier.height(10.dp))
                val tText = w.tempC?.let { "${it.roundToInt()}°" } ?: ""
                AmbientChip(Icons.Filled.WbSunny, TvColors.Sky, listOf(tText, w.conditionLabel).filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
        activeCam?.let { cam ->
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(46.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.52f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(TvColors.Teal))
                Text(
                    listOfNotNull(cam.entity.name, cam.areaName).joinToString(" · "),
                    style = TvType.bodySm,
                    color = Color.White,
                )
            }
        }
    }
}

internal val tvLyricsCache = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Long, String>>>()

private suspend fun fetchTvSyncedLyrics(title: String, artist: String): List<Pair<Long, String>> {
    val cleanTitle = title.trim()
    val cleanArtist = artist.trim()
    if (cleanTitle.isEmpty()) return emptyList()
    val key = "${cleanArtist.lowercase()}|${cleanTitle.lowercase()}"
    tvLyricsCache[key]?.let { return it }
    return withContext(Dispatchers.IO) {
        runCatching {
            val qTrack = java.net.URLEncoder.encode(cleanTitle, "UTF-8")
            val qArtist = java.net.URLEncoder.encode(cleanArtist, "UTF-8")
            val urlStr = if (cleanArtist.isNotEmpty()) {
                "https://lrclib.net/api/get?track_name=$qTrack&artist_name=$qArtist"
            } else {
                "https://lrclib.net/api/get?track_name=$qTrack"
            }
            val conn = (java.net.URL(urlStr).openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                setRequestProperty("User-Agent", "HouseConsoleTV/0.11")
            }
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val obj = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
            val synced = (obj?.get("syncedLyrics") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            val plain = (obj?.get("plainLyrics") as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
            val parsed = if (!synced.isNullOrBlank()) {
                val re = Regex("\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?]")
                synced.lineSequence().flatMap { line ->
                    val tags = re.findAll(line).toList()
                    val txt = re.replace(line, "").trim()
                    if (tags.isEmpty() || txt.isEmpty()) emptySequence()
                    else tags.asSequence().mapNotNull { m ->
                        val min = m.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                        val sec = m.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                        val msRaw = m.groupValues[3]
                        val ms = when (msRaw.length) {
                            0 -> 0L
                            1 -> (msRaw.toLongOrNull() ?: 0L) * 100L
                            2 -> (msRaw.toLongOrNull() ?: 0L) * 10L
                            else -> msRaw.take(3).toLongOrNull() ?: 0L
                        }
                        (min * 60_000L + sec * 1000L + ms) to txt
                    }
                }.sortedBy { it.first }.toList()
            } else if (!plain.isNullOrBlank()) {
                plain.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(3).mapIndexed { i, s -> (i * 4_000L) to s }.toList()
            } else emptyList()
            tvLyricsCache[key] = parsed
            parsed
        }.getOrDefault(emptyList())
    }
}

internal val TV_NP_EASE = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

internal fun extractTvArtworkAccent(bytes: ByteArray): Color = runCatching {
    val defaultWarmGlow = Color(0xFFF0C694)
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching defaultWarmGlow
    val small = android.graphics.Bitmap.createScaledBitmap(bmp, 16, 16, true)
    var bestScore = -1f
    var bestColor = defaultWarmGlow
    val hsv = FloatArray(3)
    for (y in 0 until 16) {
        for (x in 0 until 16) {
            android.graphics.Color.colorToHSV(small.getPixel(x, y), hsv)
            if (hsv[2] < 0.22f || hsv[2] > 0.96f) continue
            val score = hsv[1] * 1.4f + (1f - kotlin.math.abs(hsv[2] - 0.68f)) * 0.6f
            if (score > bestScore && hsv[1] > 0.16f) {
                bestScore = score
                hsv[1] = hsv[1].coerceIn(0.45f, 0.88f)
                hsv[2] = hsv[2].coerceIn(0.58f, 0.92f)
                val argb = android.graphics.Color.HSVToColor(hsv)
                val (gr, gg, gb) = com.houseconsole.core.ha.CoreWledAndAudioDsp.lowLumaConfidenceGlow(
                    (argb ushr 16) and 0xFF, (argb ushr 8) and 0xFF, argb and 0xFF,
                )
                bestColor = Color(gr, gg, gb)
            }
        }
    }
    if (small !== bmp) small.recycle()
    bmp.recycle()
    bestColor
}.getOrDefault(Color(0xFFF0C694))

internal fun createTvBlurredBackdrop(bytes: ByteArray, targetSize: Int = 96, radius: Int = 5, passes: Int = 3): ImageBitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
    val aspect = decoded.width.toFloat() / decoded.height.coerceAtLeast(1).toFloat()
    val w = if (aspect >= 1f) targetSize else (targetSize * aspect).toInt().coerceAtLeast(16)
    val h = if (aspect >= 1f) (targetSize / aspect).toInt().coerceAtLeast(16) else targetSize
    val scaled = android.graphics.Bitmap.createScaledBitmap(decoded, w, h, true)
    if (scaled !== decoded) decoded.recycle()
    val pixels = IntArray(w * h)
    val tmp = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    val r = radius.coerceIn(1, 12)
    val div = r * 2 + 1
    repeat(passes.coerceIn(1, 4)) {
        for (y in 0 until h) {
            var rSum = 0; var gSum = 0; var bSum = 0
            val row = y * w
            for (k in -r..r) {
                val c = pixels[row + k.coerceIn(0, w - 1)]
                rSum += (c ushr 16) and 0xFF; gSum += (c ushr 8) and 0xFF; bSum += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = pixels[row + (x - r).coerceIn(0, w - 1)]
                val inC = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
        for (x in 0 until w) {
            var rSum = 0; var gSum = 0; var bSum = 0
            for (k in -r..r) {
                val c = tmp[k.coerceIn(0, h - 1) * w + x]
                rSum += (c ushr 16) and 0xFF; gSum += (c ushr 8) and 0xFF; bSum += c and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val inC = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }
    scaled.setPixels(pixels, 0, w, 0, 0, w, h)
    scaled.asImageBitmap()
}.getOrNull()

@Composable
internal fun TvAmbientNowPlayingContent(
    now: ZonedDateTime,
    media: TvMediaSummary,
    proxyImage: suspend (String) -> ByteArray?,
) {
    val motionLevel = rememberTvMotionLevel()
    val npReduced = motionLevel != TvMotionLevel.FULL
    val isStill = motionLevel == TvMotionLevel.STILL
    var art by remember(media.artworkPath) { mutableStateOf<ImageBitmap?>(null) }
    var blurredArt by remember(media.artworkPath) { mutableStateOf<ImageBitmap?>(null) }
    var targetAccent by remember(media.artworkPath) { mutableStateOf(Color(0xFFF0C694)) }
    val accentColor by animateColorAsState(targetAccent, tween(if (isStill) 0 else 900, easing = TV_NP_EASE), label = "tv_np_accent")
    var lyrics by remember(media.title, media.artist) { mutableStateOf<List<Pair<Long, String>>>(emptyList()) }
    var posMs by remember(media.title, media.artist) { mutableStateOf(0L) }

    LaunchedEffect(media.artworkPath) {
        val p = media.artworkPath ?: return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            proxyImage(p)?.let { b ->
                Triple(
                    decodeTvSampledBitmap(b, maxW = 640, maxH = 640),
                    createTvBlurredBackdrop(b, targetSize = 96, radius = 5, passes = 3),
                    extractTvArtworkAccent(b),
                )
            }
        }
        art = loaded?.first
        blurredArt = loaded?.second
        targetAccent = loaded?.third ?: Color(0xFFF0C694)
    }
    LaunchedEffect(media.title, media.artist) {
        lyrics = fetchTvSyncedLyrics(media.title, media.artist)
    }
    LaunchedEffect(media.entity.state, media.entity.dbl("media_position"), media.entity.str("media_position_updated_at"), media.title, isStill) {
        val baseSec = media.entity.dbl("media_position") ?: 0.0
        val updatedMs = media.entity.str("media_position_updated_at")?.let {
            runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
        }
        if (isStill || !media.isPlaying) {
            val elapsed = if (media.isPlaying && updatedMs != null) (System.currentTimeMillis() - updatedMs).coerceIn(0L, 3_600_000L) else 0L
            posMs = (baseSec * 1000.0).toLong() + elapsed
            return@LaunchedEffect
        }
        while (true) {
            val elapsed = if (updatedMs != null) (System.currentTimeMillis() - updatedMs).coerceIn(0L, 3_600_000L) else 0L
            posMs = (baseSec * 1000.0).toLong() + elapsed
            delay(150L)
        }
    }

    val bgScale: Float
    val bgX: Float
    val breatheScale: Float
    val floatY: Float
    val haloScale: Float
    val eq0: Float
    val eq1: Float
    val eq2: Float
    if (media.isPlaying && !npReduced) {
        val inf = rememberInfiniteTransition(label = "tv_np_motion")
        bgScale = inf.animateFloat(1.14f, 1.26f, infiniteRepeatable(tween(20_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_bg_scale").value
        bgX = inf.animateFloat(-30f, 30f, infiniteRepeatable(tween(24_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_bg_x").value
        breatheScale = inf.animateFloat(1.0f, 1.03f, infiniteRepeatable(tween(4_800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_art_breathe").value
        floatY = inf.animateFloat(-5f, 5f, infiniteRepeatable(tween(5_400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_art_float").value
        haloScale = inf.animateFloat(0.96f, 1.14f, infiniteRepeatable(tween(4_200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_halo_scale").value
        eq0 = inf.animateFloat(0.28f, 1.0f, infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_eq0").value
        eq1 = inf.animateFloat(0.92f, 0.30f, infiniteRepeatable(tween(510, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_eq1").value
        eq2 = inf.animateFloat(0.35f, 0.88f, infiniteRepeatable(tween(380, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tv_eq2").value
    } else {
        bgScale = 1.14f
        bgX = 0f
        breatheScale = 1.0f
        floatY = 0f
        haloScale = 0.88f
        eq0 = 0.22f
        eq1 = 0.22f
        eq2 = 0.22f
    }
    val playScale by animateFloatAsState(if (media.isPlaying) 1.0f else 0.92f, if (isStill) tween(0) else tween(520, easing = TV_NP_EASE), label = "tv_play_scale")

    Box(Modifier.fillMaxSize().background(Color(0xFF07080B))) {
        Crossfade(targetState = blurredArt, animationSpec = tween(if (isStill) 0 else 1100, easing = TV_NP_EASE), label = "tv_bg_xfade") { bmp ->
            bmp?.let {
                Image(
                    it, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = bgScale; scaleY = bgScale
                        translationX = bgX.dp.toPx()
                        alpha = if (media.isPlaying) 0.42f else 0.24f
                    },
                )
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(0f to accentColor.copy(alpha = if (media.isPlaying) 0.20f else 0.08f), 0.7f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.78f)))))

        Text(
            TV_TIME_FMT.format(now),
            style = TvType.h1.copy(fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
            color = Color.White.copy(alpha = 0.78f),
            modifier = Modifier.align(Alignment.TopStart).padding(42.dp),
        )

        Row(
            Modifier.align(Alignment.Center).padding(horizontal = 80.dp, vertical = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(340.dp).graphicsLayer {
                        val s = if (media.isPlaying) haloScale else 0.88f
                        scaleX = s; scaleY = s
                        alpha = if (media.isPlaying) 0.48f else 0.16f
                    }.background(Brush.radialGradient(0f to accentColor.copy(alpha = 0.65f), 0.58f to accentColor.copy(alpha = 0.16f), 1f to Color.Transparent)),
                )
                Box(
                    Modifier
                        .size(276.dp)
                        .graphicsLayer {
                            val s = playScale * (if (media.isPlaying) breatheScale else 1f)
                            scaleX = s; scaleY = s
                            translationY = if (media.isPlaying) floatY.dp.toPx() else 0f
                            shadowElevation = if (media.isPlaying) 40.dp.toPx() else 12.dp.toPx()
                            shape = RoundedCornerShape(30.dp)
                            clip = true
                        }
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(1.dp, Color.White.copy(alpha = if (media.isPlaying) 0.24f else 0.12f), RoundedCornerShape(30.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(
                        targetState = art to media.title,
                        transitionSpec = {
                            if (isStill) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            else (fadeIn(tween(520, easing = TV_NP_EASE)) +
                                scaleIn(tween(560, easing = TV_NP_EASE), initialScale = 0.92f) +
                                slideInHorizontally(tween(560, easing = TV_NP_EASE)) { (it * 0.10f).roundToInt() }) togetherWith
                                (fadeOut(tween(340)) +
                                    scaleOut(tween(360), targetScale = 1.06f) +
                                    slideOutHorizontally(tween(360)) { -(it * 0.08f).roundToInt() })
                        },
                        label = "tv_art_swap",
                    ) { (bmp, artTitle) ->
                        if (bmp != null) Image(bmp, artTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.MusicNote, null, tint = accentColor, modifier = Modifier.size(84.dp))
                        }
                    }
                }
            }
            Column(Modifier.width(500.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("NOW PLAYING", style = TvType.eyebrow, color = accentColor)
                    Row(Modifier.height(14.dp), horizontalArrangement = Arrangement.spacedBy(2.5.dp), verticalAlignment = Alignment.Bottom) {
                        listOf(eq0, eq1, eq2).forEach { lvl ->
                            val bh by animateFloatAsState(if (media.isPlaying) lvl else 0.22f, tween(if (isStill) 0 else if (media.isPlaying) 160 else 360), label = "tv_eq_h")
                            Box(Modifier.width(3.dp).height((13f * bh).dp).clip(RoundedCornerShape(50)).background(accentColor))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                AnimatedContent(
                    targetState = media.title to media.artist,
                    transitionSpec = {
                        if (isStill) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        else (fadeIn(tween(420, easing = TV_NP_EASE)) + slideInVertically(tween(420, easing = TV_NP_EASE)) { (it * 0.22f).roundToInt() }) togetherWith
                            (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -(it * 0.18f).roundToInt() })
                    },
                    label = "tv_meta_swap",
                ) { (tTxt, aTxt) ->
                    Column {
                        Text(tTxt, style = TvType.display, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (aTxt.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(aTxt, style = TvType.h2.copy(fontWeight = FontWeight.Normal), color = Color.White.copy(alpha = 0.78f))
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(media.entity.name, style = TvType.body, color = accentColor.copy(alpha = 0.92f))
                val durSec = media.entity.dbl("media_duration")?.takeIf { it > 0.0 }
                if (durSec != null) {
                    val durMs = (durSec * 1000.0).toLong()
                    val frac = (posMs.toFloat() / durMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
                    Spacer(Modifier.height(14.dp))
                    Box(Modifier.fillMaxWidth(0.75f).height(3.5.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.16f))) {
                        Box(Modifier.fillMaxWidth(frac.coerceAtLeast(0.01f)).height(3.5.dp).clip(RoundedCornerShape(50)).background(accentColor))
                    }
                }
                if (lyrics.isNotEmpty()) {
                    val activeIdx = lyrics.indexOfLast { it.first <= posMs }.coerceAtLeast(0)
                    Spacer(Modifier.height(24.dp))
                    AnimatedContent(
                        targetState = activeIdx,
                        transitionSpec = {
                            if (isStill) {
                                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                            } else {
                                (fadeIn(tween(460, delayMillis = 60, easing = TV_NP_EASE)) +
                                    slideInVertically(tween(520, easing = TV_NP_EASE)) { (it * 0.42f).roundToInt() } +
                                    scaleIn(tween(480, easing = TV_NP_EASE), initialScale = 0.94f)) togetherWith
                                    (fadeOut(tween(300, easing = TV_NP_EASE)) +
                                        slideOutVertically(tween(380, easing = TV_NP_EASE)) { -(it * 0.36f).roundToInt() })
                            }
                        },
                        label = "tv_lyric_line",
                    ) { idx ->
                        val prevLine = lyrics.getOrNull(idx - 1)?.second
                        val curLine = lyrics.getOrNull(idx)?.second
                        val nextLine = lyrics.getOrNull(idx + 1)?.second
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (!prevLine.isNullOrBlank()) {
                                Text(prevLine, style = TvType.bodySm, color = Color.White.copy(alpha = 0.30f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (!curLine.isNullOrBlank()) {
                                Text(curLine, style = TvType.h3.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (!nextLine.isNullOrBlank()) {
                                Text(nextLine, style = TvType.body, color = Color.White.copy(alpha = 0.56f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AmbientChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    text: String,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.36f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Text(text, style = TvType.bodySm, color = Color.White)
    }
}
