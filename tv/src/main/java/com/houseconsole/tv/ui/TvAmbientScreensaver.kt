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

internal val TV_TIME_FMT get() = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
internal val TV_DATE_FMT get() = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())

/**
 * Full-screen 10-foot Cinematic Living-Room Ambient Screensaver (also powers Google TV's
 * system `HouseTvDreamService`). Use D-pad Left/Right to glide between Clock, Energy Flow,
 * Astronomical Night Sky, Weather Mood, and Now Playing; press Back or OK to exit.
 */
@Composable
fun TvAmbientScreensaver(
    live: TvLiveState,
    prefs: TvAmbientPrefs,
    proxyImage: suspend (String) -> ByteArray?,
    onExit: () -> Unit,
    initialMode: String? = null,
) {
    var now by remember(live.homeZone) { mutableStateOf(ZonedDateTime.now(live.homeZone)) }
    LaunchedEffect(live.homeZone) {
        while (true) {
            now = ZonedDateTime.now(live.homeZone)
            delay(10_000L)
        }
    }

    val evs = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveEvs(live.visibleEntities, live.sharedConfig.entities)
    }
    val energy = remember(live.visibleEntities, live.sharedConfig, evs, now.hour) {
        TvDomainResolver.resolveEnergy(live.visibleEntities, live.sharedConfig.entities, evs, now.hour)
    }
    val weather = remember(live.visibleEntities, live.sharedConfig, live.forecasts) {
        TvDomainResolver.resolveWeather(live.visibleEntities, live.sharedConfig.entities, live.forecasts)
    }
    val media = remember(live.visibleEntities) { TvDomainResolver.resolveNowPlaying(live.visibleEntities) }
    val security = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveSecurity(live.visibleEntities, live.sharedConfig.entities)
    }
    val lightsOn = remember(live.visibleEntities) { live.visibleEntities.values.count { it.domain == "light" && it.isOn } }

    val availableModes = remember(energy.hasData, media, prefs.autoNowPlaying, live.visibleEntities, live.isRestricted) {
        val hasCameras = !live.isRestricted && live.visibleEntities.values.any { it.domain == "camera" && it.available }
        buildList {
            add("clock" to "Clock")
            if (energy.hasData) add("energy" to "Energy")
            add("night_sky" to "Sky")
            add("weather" to "Weather")
            if (hasCameras) add("photo_frame" to "Cameras")
            if (prefs.autoNowPlaying && media != null && media.isPlaying) add("now_playing" to "Now Playing")
        }
    }

    var activeMode by remember(initialMode, prefs.defaultMode) {
        val candidate = initialMode ?: prefs.defaultMode
        mutableStateOf(candidate.takeIf { m -> availableModes.any { it.first == m } } ?: "clock")
    }
    var userPickedMode by remember(initialMode) { mutableStateOf(initialMode != null) }
    LaunchedEffect(availableModes, prefs.defaultMode, userPickedMode) {
        if (availableModes.none { it.first == activeMode }) activeMode = "clock"
        else if (!userPickedMode && availableModes.any { it.first == prefs.defaultMode }) activeMode = prefs.defaultMode
    }
    var lastSlideDir by remember { mutableStateOf(1) }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF04060A))
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                if (native.action == KeyEvent.ACTION_DOWN) {
                    val idx = availableModes.indexOfFirst { it.first == activeMode }.coerceAtLeast(0)
                    when (native.keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            userPickedMode = true
                            lastSlideDir = 1
                            activeMode = availableModes[(idx + 1) % availableModes.size].first
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            userPickedMode = true
                            lastSlideDir = -1
                            activeMode = availableModes[(idx - 1 + availableModes.size) % availableModes.size].first
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                            onExit()
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            }
            .focusable(),
    ) {
        // OLED burn-in pixel shift drift (frozen under MotionLevel.STILL; gentle shift otherwise)
        val motionLevel = rememberTvMotionLevel()
        val isStill = motionLevel == TvMotionLevel.STILL
        val driftStep = ((now.toEpochSecond() / 120L) % 5L).toInt()
        val driftX = if (isStill) 0f else when (driftStep) { 1 -> 10f; 2 -> -8f; 3 -> 6f; 4 -> -10f; else -> 0f }
        val driftY = if (isStill) 0f else when (driftStep) { 1 -> -6f; 2 -> 6f; 3 -> 4f; 4 -> -4f; else -> 0f }
        val animDriftX by animateFloatAsState(driftX, if (isStill) tween(0) else tween(1_200, easing = TV_NP_EASE), label = "tv_burn_x")
        val animDriftY by animateFloatAsState(driftY, if (isStill) tween(0) else tween(1_200, easing = TV_NP_EASE), label = "tv_burn_y")
        AnimatedContent(
            targetState = activeMode,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = animDriftX.dp.toPx()
                translationY = animDriftY.dp.toPx()
            },
            transitionSpec = {
                if (isStill) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(tween(480, easing = TV_NP_EASE)) +
                    slideInHorizontally(tween(520, easing = TV_NP_EASE)) { lastSlideDir * (it * 0.08f).roundToInt() }) togetherWith
                    (fadeOut(tween(340, easing = TV_NP_EASE)) +
                        slideOutHorizontally(tween(360, easing = TV_NP_EASE)) { -lastSlideDir * (it * 0.06f).roundToInt() })
            },
            label = "tv_ambient_mode",
        ) { mode ->
            when (mode) {
                "energy" -> TvAmbientEnergyContent(now, energy, evs.firstOrNull { it.atHome && it.isCharging }, weather)
                "night_sky" -> TvAmbientNightSkyContent(now, live, weather)
                "weather" -> TvAmbientWeatherContent(now, weather, live)
                "photo_frame" -> TvAmbientPhotoFrameContent(now, live, weather, proxyImage)
                "now_playing" -> {
                    if (media != null) TvAmbientNowPlayingContent(now, media, proxyImage)
                    else TvAmbientClockContent(now, live.homeName, weather, energy, security.allLocked, lightsOn, media, live)
                }
                else -> TvAmbientClockContent(now, live.homeName, weather, energy, security.allLocked, lightsOn, media, live)
            }
        }

        // Bottom 10-foot ambient mode switcher indicator (D-pad Left / Right, shifted with OLED burn-in drift)
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 26.dp)
                .graphicsLayer {
                    translationX = animDriftX.dp.toPx()
                    translationY = animDriftY.dp.toPx()
                }
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.48f))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            availableModes.forEach { (id, label) ->
                val sel = id == activeMode
                val accent = when (id) {
                    "energy" -> TvColors.Emerald
                    "night_sky" -> TvColors.Violet
                    "weather" -> TvColors.Sky
                    "photo_frame" -> TvColors.Teal
                    "now_playing" -> TvColors.Pink
                    else -> TvColors.Blue
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) accent.copy(alpha = 0.28f) else Color.Transparent)
                        .border(1.dp, if (sel) accent.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(50))
                        .padding(horizontal = 14.dp, vertical = 5.dp),
                ) {
                    Text(label, style = TvType.bodySm, color = if (sel) Color.White else Color.White.copy(alpha = 0.55f))
                }
            }
        }
    }
}

@Composable
private fun TvAmbientClockContent(
    now: ZonedDateTime,
    homeName: String,
    weather: TvWeatherSummary?,
    energy: TvEnergySummary,
    allLocked: Boolean,
    lightsOn: Int,
    media: TvMediaSummary?,
    live: TvLiveState,
) {
    val reduced = rememberTvReducedMotion()
    val inf = if (!reduced) rememberInfiniteTransition(label = "tv_clock_glow") else null
    val phase = if (inf != null) inf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(42_000, easing = LinearEasing), RepeatMode.Restart), label = "orb").value else 0f

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF060B16), Color(0xFF0A1426), Color(0xFF070C18))))
            val c1 = Offset(size.width * (0.28f + 0.08f * cos(phase)), size.height * (0.68f + 0.08f * sin(phase)))
            val c2 = Offset(size.width * (0.76f - 0.06f * sin(phase)), size.height * (0.72f + 0.06f * cos(phase)))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF1B46B8).copy(alpha = 0.22f), Color.Transparent), c1, size.minDimension * 0.65f), size.minDimension * 0.65f, c1)
            drawCircle(Brush.radialGradient(listOf(Color(0xFF4DB6F2).copy(alpha = 0.16f), Color.Transparent), c2, size.minDimension * 0.55f), size.minDimension * 0.55f, c2)
        }

        Column(
            Modifier.align(Alignment.Center).padding(bottom = 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(homeName.uppercase(), style = TvType.eyebrow, color = TvColors.InkMuted)
            Spacer(Modifier.height(10.dp))
            Text(TV_TIME_FMT.format(now), style = TvType.heroClock.copy(fontSize = 112.sp), color = TvColors.Ink)
            Text(TV_DATE_FMT.format(now), style = TvType.h2.copy(fontWeight = FontWeight.Light), color = TvColors.InkMuted)
            Spacer(Modifier.height(22.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                weather?.tempC?.let { t ->
                    AmbientChip(Icons.Filled.WbSunny, TvColors.Amber, "${t.roundToInt()}° · ${weather.conditionLabel}")
                }
                energy.batterySoc?.let { soc ->
                    AmbientChip(Icons.Filled.BatteryChargingFull, TvColors.Emerald, "${soc.roundToInt()}%")
                }
                AmbientChip(Icons.Filled.Lock, if (allLocked) TvColors.Emerald else TvColors.Amber, if (allLocked) "Locked" else "Unlocked")
                if (lightsOn > 0) {
                    AmbientChip(Icons.Filled.Lightbulb, TvColors.Gold, "$lightsOn lights on")
                }
                if (media != null && media.isPlaying) {
                    AmbientChip(Icons.Filled.MusicNote, TvColors.Pink, media.title)
                }
            }

            if (live.calendarEvents.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    live.calendarEvents.take(2).forEach { ev ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(50))
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) {
                            Text("${ev.startTimeLabel}  ·  ${ev.summary}", style = TvType.bodySm, color = TvColors.Ink.copy(alpha = 0.85f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvAmbientEnergyContent(
    now: ZonedDateTime,
    energy: TvEnergySummary,
    chargingEv: TvEvSummary?,
    weather: TvWeatherSummary?,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF04080F), Color(0xFF09141C), Color(0xFF050A12))))
            .padding(horizontal = 64.dp, vertical = 34.dp),
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            energy.tariffLabel?.let { lbl ->
                val rateTxt = if (energy.isFreePower) "FREE POWER" else "$lbl · ${energy.currencySymbol}${"%.2f".format(energy.tariffRate ?: 0.0)}"
                Text(
                    "●  ${rateTxt.uppercase()}",
                    style = TvType.eyebrow,
                    color = if (energy.isFreePower) TvColors.Emerald else TvColors.InkMuted,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(TV_TIME_FMT.format(now), style = TvType.heroClock.copy(fontSize = 62.sp), color = TvColors.Ink)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(TV_DATE_FMT.format(now), style = TvType.h3.copy(fontWeight = FontWeight.Light), color = TvColors.InkMuted)
                weather?.tempC?.let { t ->
                    Text("·  ${t.roundToInt()}° ${weather.conditionLabel}", style = TvType.body, color = TvColors.InkMuted)
                }
            }

            Spacer(Modifier.height(8.dp))
            TvEnergyFlowDiagram(
                energy = energy,
                chargingEv = chargingEv,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Spacer(Modifier.height(6.dp))
            Text(energy.headline, style = TvType.h2, color = TvColors.Ink)
            if (energy.subline.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(energy.subline, style = TvType.bodySm, color = TvColors.InkMuted)
            }
            Spacer(Modifier.height(38.dp))
        }
    }
}

    // Reduced-motion helper lives in TvCameraComponents.kt

/**
 * Animated 10-foot Solar / Battery / Grid / Home / EV conduit diagram with 12/3/6/9 o'clock anchor
 * connections and live kW-scaled flowing energy pulses. Shared by the Energy tab and Ambient screen!
 */
@Composable
private fun TvAmbientWeatherContent(
    now: ZonedDateTime,
    weather: TvWeatherSummary?,
    live: TvLiveState,
) {
    val cond = weather?.condition?.lowercase().orEmpty()
    val isRain = cond in setOf("rainy", "pouring", "lightning-rainy")
    val isCloudy = cond in setOf("cloudy", "partlycloudy", "fog")
    val skyColors = when {
        isRain -> listOf(Color(0xFF0E1726), Color(0xFF1E2D45), Color(0xFF0B111C))
        isCloudy -> listOf(Color(0xFF23354C), Color(0xFF3E5570), Color(0xFF182436))
        else -> listOf(Color(0xFF0B3A75), Color(0xFF1D6BB3), Color(0xFF3492CC))
    }

    val wxReduced = rememberTvReducedMotion()
    val inf = if (!wxReduced) rememberInfiniteTransition(label = "tv_wx_mood") else null
    val drift = if (inf != null) inf.animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart), label = "wx_d").value else 0f

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.verticalGradient(skyColors))
            if (!isRain) {
                val sunCenter = Offset(size.width * 0.78f, size.height * 0.24f)
                drawCircle(
                    Brush.radialGradient(listOf(Color(0xFFFFF3C4).copy(alpha = 0.5f), Color.Transparent), sunCenter, size.minDimension * 0.45f),
                    size.minDimension * 0.45f,
                    sunCenter,
                )
            }
            if (isCloudy || isRain) {
                for (i in 0 until 5) {
                    val cx = (((i * 0.24f) + drift * 0.18f) % 1.3f - 0.15f) * size.width
                    val cy = (0.18f + (i % 3) * 0.14f) * size.height
                    val cr = size.minDimension * 0.22f
                    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), Offset(cx, cy), cr), cr, Offset(cx, cy))
                }
            }
        }

        Column(
            Modifier.align(Alignment.Center).padding(bottom = 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(weather?.conditionLabel?.uppercase() ?: "WEATHER", style = TvType.eyebrow, color = Color.White.copy(alpha = 0.8f))
            Spacer(Modifier.height(8.dp))
            Text(TV_TIME_FMT.format(now), style = TvType.heroClock.copy(fontSize = 112.sp), color = Color.White)
            Text(TV_DATE_FMT.format(now), style = TvType.h2.copy(fontWeight = FontWeight.Light), color = Color.White.copy(alpha = 0.85f))
            Spacer(Modifier.height(18.dp))
            weather?.tempC?.let { t ->
                AmbientChip(Icons.Filled.WbSunny, TvColors.Gold, "${t.roundToInt()}° · ${weather.conditionLabel}")
            }
            if (live.calendarEvents.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                live.calendarEvents.take(2).forEach { ev ->
                    Text("${ev.summary} · ${ev.startTimeLabel}", style = TvType.body, color = Color.White.copy(alpha = 0.85f))
                }
            }
        }
    }
}

