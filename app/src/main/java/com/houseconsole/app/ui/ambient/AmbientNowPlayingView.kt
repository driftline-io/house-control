package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import androidx.core.graphics.scale
import androidx.core.graphics.get

/* -------------------------------------------------------------------------- */
/* FULL-SCREEN NOW PLAYING AMBIENT VIEW (ARTWORK + CONTROLS + LYRICS)         */
/* -------------------------------------------------------------------------- */

private val NOW_PLAYING_DEFAULT_ACCENT = Color(0xFFF0C694)

private fun extractArtworkAccentColor(bytes: ByteArray): Color {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching NOW_PLAYING_DEFAULT_ACCENT
        val small = bmp.scale(16, 16, true)
        var bestScore = -1f
        var bestColor = NOW_PLAYING_DEFAULT_ACCENT
        val hsv = FloatArray(3)
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val px = small[x, y]
                android.graphics.Color.colorToHSV(px, hsv)
                val sat = hsv[1]
                val valB = hsv[2]
                // Prefer vivid, mid-bright tones so the glow stays lush on obsidian
                if (valB < 0.22f || valB > 0.96f) continue
                val score = sat * 1.4f + (1f - kotlin.math.abs(valB - 0.68f)) * 0.6f
                if (score > bestScore && sat > 0.16f) {
                    bestScore = score
                    hsv[1] = sat.coerceIn(0.45f, 0.88f)
                    hsv[2] = valB.coerceIn(0.58f, 0.92f)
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
    }.getOrDefault(NOW_PLAYING_DEFAULT_ACCENT)
}

private fun formatElapsedMmSs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return "%d:%02d".format(mins, secs)
}

@Composable
private fun AmbientEqualizerBars(
    playing: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val isStillEq = LocalMotionLevel.current == MotionLevel.STILL
    val reduced = LocalReducedMotion.current || isStillEq
    val bars: List<State<Float>>? = if (!playing || reduced) {
        null
    } else {
        val inf = rememberInfiniteTransition(label = "eq")
        listOf(
            inf.animateFloat(0.28f, 1.0f, infiniteRepeatable(tween(430, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq0"),
            inf.animateFloat(0.92f, 0.30f, infiniteRepeatable(tween(520, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq1"),
            inf.animateFloat(0.35f, 0.88f, infiniteRepeatable(tween(390, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq2"),
            inf.animateFloat(0.75f, 0.26f, infiniteRepeatable(tween(480, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq3"),
        )
    }
    androidx.compose.foundation.Canvas(modifier.width(17.dp).height(14.dp)) {
        val barW = 2.5.dp.toPx()
        val gap = 2.5.dp.toPx()
        val corner = androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f)
        val maxH = 12.dp.toPx()
        for (i in 0 until 4) {
            val lvl = bars?.get(i)?.value ?: 0.26f
            val h = (maxH * lvl).coerceAtLeast(barW)
            drawRoundRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(i * (barW + gap), size.height - h),
                size = androidx.compose.ui.geometry.Size(barW, h),
                cornerRadius = corner,
            )
        }
    }
}

@Composable
internal fun AmbientNowPlayingView(
    player: Entity,
    title: String,
    artist: String,
    now: ZonedDateTime,
    wide: Boolean,
    showLyrics: Boolean,
    proxyArt: (suspend (String) -> ByteArray)?,
    onMediaAction: ((String, String) -> Unit)?,
    onWake: () -> Unit,
    compactLandscape: Boolean = false,
    bottomReserveDp: Dp = 84.dp,
) {
    val artPath = player.str("entity_picture")
    val isPlaying = player.state == "playing"
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val reduced = LocalReducedMotion.current || isStill
    var artwork by remember(artPath) { mutableStateOf<ImageBitmap?>(null) }
    var blurredBackdrop by remember(artPath) { mutableStateOf<ImageBitmap?>(null) }
    var targetAccent by remember(artPath) { mutableStateOf(NOW_PLAYING_DEFAULT_ACCENT) }
    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(if (isStill) 0 else 900, easing = Motion.EaseOut),
        label = "np_accent",
    )
    var lyricsOn by remember(showLyrics) { mutableStateOf(showLyrics) }
    val lyricsResult = rememberLyricsLookup(player, title, artist, enabled = true)
    val hasLyrics = lyricsResult != null
    val showLyricsPanel = lyricsOn && hasLyrics

    LaunchedEffect(artPath) {
        if (artPath.isNullOrBlank() || proxyArt == null) {
            artwork = null
            blurredBackdrop = null
            targetAccent = NOW_PLAYING_DEFAULT_ACCENT
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.Default) {
            runCatching {
                val b = proxyArt(artPath)
                val bmp = BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
                val blurred = createBlurredBackdrop(b, targetSize = 96, radius = 5, passes = 3)
                val acc = extractArtworkAccentColor(b)
                Triple(bmp, blurred, acc)
            }.getOrNull()
        }
        artwork = decoded?.first
        blurredBackdrop = decoded?.second
        targetAccent = decoded?.third ?: NOW_PLAYING_DEFAULT_ACCENT
    }

    // Liquid orbital backdrop drift — only active while playing & reduced motion is off!
    val bgScaleState: State<Float>?
    val bgShiftXState: State<Float>?
    val bgShiftYState: State<Float>?
    if (isPlaying && !reduced) {
        val bgInf = rememberInfiniteTransition(label = "np_bg")
        bgScaleState = bgInf.animateFloat(1.14f, 1.28f, infiniteRepeatable(tween(19_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_scale")
        bgShiftXState = bgInf.animateFloat(-26f, 26f, infiniteRepeatable(tween(23_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_x")
        bgShiftYState = bgInf.animateFloat(-16f, 16f, infiniteRepeatable(tween(17_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_y")
    } else {
        bgScaleState = null; bgShiftXState = null; bgShiftYState = null
    }
    val bgAlphaState = animateFloatAsState(
        targetValue = if (isPlaying) 0.56f else 0.34f,
        animationSpec = tween(if (isStill) 0 else 700, easing = Motion.EaseOut),
        label = "np_bg_alpha",
    )

    Box(Modifier.fillMaxSize().background(Color(0xFF07080B))) {
        Crossfade(
            targetState = blurredBackdrop,
            animationSpec = tween(if (isStill) 0 else 1100, easing = Motion.EaseOut),
            label = "np_bg_xfade",
        ) { bmp ->
            if (bmp != null) {
                // Pre-blurred once on decode — zero per-frame GPU blur thrash, identical on API 26–37!
                Image(
                    bmp,
                    null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val s = bgScaleState?.value ?: 1.16f
                            scaleX = s
                            scaleY = s
                            translationX = (bgShiftXState?.value ?: 0f).dp.toPx()
                            translationY = (bgShiftYState?.value ?: 0f).dp.toPx()
                            alpha = bgAlphaState.value
                        },
                )
            }
        }
        // Subtle breathing accent bloom behind center stage
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        0f to accentColor.copy(alpha = if (isPlaying) 0.22f else 0.10f),
                        0.68f to Color.Transparent,
                    ),
                ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0.24f), Color.Black.copy(alpha = 0.72f))),
            ),
        )

        // Corner clock
        Text(
            AMBIENT_TIME.format(now),
            style = WcType.headlineSm.copy(fontWeight = FontWeight.Light, fontSize = 22.sp, fontFeatureSettings = "tnum"),
            color = Color.White.copy(alpha = 0.78f),
            modifier = Modifier.align(Alignment.TopStart).padding(26.dp),
        )

        if (wide && showLyricsPanel) {
            Row(
                Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth()
                    .padding(start = 44.dp, end = 44.dp, top = 24.dp, bottom = (bottomReserveDp * 0.65f).coerceAtLeast(32.dp)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(42.dp),
            ) {
                NowPlayingCore(player, title, artist, artwork, accentColor, 240.dp, hasLyrics, lyricsOn, { lyricsOn = !lyricsOn }, onMediaAction, Modifier.weight(0.95f))
                LyricsPanel(
                    player,
                    title,
                    artist,
                    lightOnDark = true,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1.15f).fillMaxHeight(0.76f).heightIn(min = 320.dp, max = 520.dp),
                    preloaded = lyricsResult,
                )
            }
        } else {
            Column(
                Modifier.align(Alignment.Center).fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = if (compactLandscape) bottomReserveDp else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 8.dp else 18.dp),
            ) {
                NowPlayingCore(player, title, artist, artwork, accentColor, if (compactLandscape) 128.dp else if (wide) 244.dp else 184.dp, hasLyrics, lyricsOn, { lyricsOn = !lyricsOn }, onMediaAction, Modifier.fillMaxWidth())
                if (showLyricsPanel && !compactLandscape) {
                    LyricsPanel(player, title, artist, lightOnDark = true, accentColor = accentColor, modifier = Modifier.fillMaxWidth().height(210.dp), preloaded = lyricsResult)
                }
            }
        }
    }
}

@Composable
private fun NowPlayingCore(
    player: Entity,
    title: String,
    artist: String,
    artwork: ImageBitmap?,
    accentColor: Color,
    artSize: Dp,
    hasLyrics: Boolean,
    lyricsOn: Boolean,
    onToggleLyrics: () -> Unit,
    onMediaAction: ((String, String) -> Unit)?,
    modifier: Modifier,
) {
    val isPlaying = player.state == "playing"
    val durSec = player.double("media_duration")?.takeIf { it > 0.0 }
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val reduced = LocalReducedMotion.current || isStill
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(player.id, isPlaying, durSec, isStill) {
        if (durSec == null || !isPlaying || isStill) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(250)
        }
    }

    // Living cover art breathe + play/pause lift — gated strictly on isPlaying & !reduced
    val breatheScaleState: State<Float>?
    val floatYState: State<Float>?
    val haloScaleState: State<Float>?
    if (isPlaying && !reduced) {
        val artInf = rememberInfiniteTransition(label = "np_art")
        breatheScaleState = artInf.animateFloat(1.0f, 1.028f, infiniteRepeatable(tween(4_600, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "art_breathe")
        floatYState = artInf.animateFloat(-4f, 4f, infiniteRepeatable(tween(5_200, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "art_float")
        haloScaleState = artInf.animateFloat(0.96f, 1.14f, infiniteRepeatable(tween(4_200, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "halo_scale")
    } else {
        breatheScaleState = null; floatYState = null; haloScaleState = null
    }
    val playScaleState = animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.90f,
        animationSpec = tween(if (isStill) 0 else 520, easing = AMBIENT_EASE_OUT),
        label = "play_scale",
    )
    val haloAlphaState = animateFloatAsState(
        targetValue = if (isPlaying) 0.50f else 0.18f,
        animationSpec = tween(if (isStill) 0 else 600, easing = AMBIENT_EASE_OUT),
        label = "halo_alpha",
    )

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Cover art stage with pulsing dynamic accent halo
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(artSize * 1.24f)
                    .graphicsLayer {
                        val s = if (isPlaying) (haloScaleState?.value ?: 1.0f) else 0.88f
                        scaleX = s
                        scaleY = s
                        alpha = haloAlphaState.value
                    }
                    .background(
                        Brush.radialGradient(
                            0f to accentColor.copy(alpha = 0.65f),
                            0.55f to accentColor.copy(alpha = 0.18f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
            Box(
                Modifier
                    .size(artSize)
                    .graphicsLayer {
                        val s = playScaleState.value * (if (isPlaying) (breatheScaleState?.value ?: 1.0f) else 1f)
                        scaleX = s
                        scaleY = s
                        translationY = if (isPlaying) (floatYState?.value ?: 0f).dp.toPx() else 0f
                        shadowElevation = if (isPlaying) 36.dp.toPx() else 12.dp.toPx()
                        shape = RoundedCornerShape(26.dp)
                        clip = true
                    }
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = if (isPlaying) 0.22f else 0.12f), RoundedCornerShape(26.dp)),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = artwork to title,
                    transitionSpec = {
                        if (isStill) EnterTransition.None togetherWith ExitTransition.None
                        else (fadeIn(tween(520, easing = AMBIENT_EASE_OUT)) +
                            scaleIn(tween(560, easing = AMBIENT_EASE_OUT), initialScale = 0.92f) +
                            slideInHorizontally(tween(560, easing = AMBIENT_EASE_OUT)) { (it * 0.10f).roundToInt() }) togetherWith
                            (fadeOut(tween(340, easing = AMBIENT_EASE_OUT)) +
                                scaleOut(tween(360, easing = AMBIENT_EASE_OUT), targetScale = 1.06f) +
                                slideOutHorizontally(tween(360, easing = AMBIENT_EASE_OUT)) { -(it * 0.08f).roundToInt() })
                    },
                    label = "art_swap",
                ) { (bmp, artTitle) ->
                    if (bmp != null) {
                        Image(bmp, artTitle, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MdiIcon("music-note", accentColor, Modifier.size(64.dp))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(22.dp))
        AnimatedContent(
            targetState = title to artist,
            transitionSpec = {
                if (isStill) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(tween(420, easing = AMBIENT_EASE_OUT)) +
                    slideInVertically(tween(420, easing = AMBIENT_EASE_OUT)) { (it * 0.25f).roundToInt() }) togetherWith
                    (fadeOut(tween(240)) + slideOutVertically(tween(240)) { -(it * 0.2f).roundToInt() })
            },
            label = "track_meta",
        ) { (tTxt, aTxt) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tTxt, style = WcType.headlineMd.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                if (aTxt.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(aTxt, style = WcType.body, color = Color.White.copy(alpha = 0.74f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AmbientEqualizerBars(playing = isPlaying, color = accentColor)
            Text(player.name, style = WcType.label.copy(fontSize = 11.sp), color = accentColor.copy(alpha = 0.92f))
        }
        if (durSec != null) {
            val durMs = (durSec * 1000.0).toLong()
            val posMs = liveMediaPositionMs(player, nowMs).coerceIn(0L, durMs)
            val frac = (posMs.toFloat() / durMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            Spacer(Modifier.height(14.dp))
            Column(Modifier.widthIn(max = 280.dp).fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.16f)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(frac.coerceAtLeast(0.01f))
                            .height(3.dp)
                            .clip(RoundedCornerShape(50))
                            .background(accentColor),
                    )
                }
                Spacer(Modifier.height(5.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatElapsedMmSs(posMs), style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(alpha = 0.56f))
                    Text(formatElapsedMmSs(durMs), style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"), color = Color.White.copy(alpha = 0.56f))
                }
            }
        }
        if (onMediaAction != null) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { onMediaAction(player.id, "media_previous_track") }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                Box(Modifier.size(58.dp).clip(CircleShape).background(Color.White).clickable { onMediaAction(player.id, "media_play_pause") }, contentAlignment = Alignment.Center) {
                    Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/Pause", tint = Color.Black, modifier = Modifier.size(30.dp))
                }
                Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { onMediaAction(player.id, "media_next_track") }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(24.dp))
                }
                if (hasLyrics) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(if (lyricsOn) accentColor.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.12f))
                            .clickable(onClick = onToggleLyrics),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Lyrics, "Lyrics", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
