package com.houseconsole.tv.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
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
import com.houseconsole.tv.core.TvNightSkyEngine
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

private val TV_TIME_FMT get() = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val TV_DATE_FMT get() = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())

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
        // OLED burn-in pixel shift drift (gentle ±10dp X / ±6dp Y every 2 minutes)
        val driftStep = ((now.toEpochSecond() / 120L) % 5L).toInt()
        val driftX = when (driftStep) { 1 -> 10f; 2 -> -8f; 3 -> 6f; 4 -> -10f; else -> 0f }
        val driftY = when (driftStep) { 1 -> -6f; 2 -> 6f; 3 -> 4f; 4 -> -4f; else -> 0f }
        val animDriftX by animateFloatAsState(driftX, tween(1_200, easing = TV_NP_EASE), label = "tv_burn_x")
        val animDriftY by animateFloatAsState(driftY, tween(1_200, easing = TV_NP_EASE), label = "tv_burn_y")
        AnimatedContent(
            targetState = activeMode,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                translationX = animDriftX.dp.toPx()
                translationY = animDriftY.dp.toPx()
            },
            transitionSpec = {
                (fadeIn(tween(480, easing = TV_NP_EASE)) +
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
fun TvEnergyFlowDiagram(
    energy: TvEnergySummary,
    chargingEv: TvEvSummary?,
    modifier: Modifier = Modifier,
) {
    val reduced = rememberTvReducedMotion()
    // Fixed-step phase accumulator so particles never teleport when kW speed varies!
    val phaseRef = remember { doubleArrayOf(0.0) }
    var solarPhase by remember { mutableStateOf(0f) }
    var homePhase by remember { mutableStateOf(0f) }
    var gridPhase by remember { mutableStateOf(0f) }
    var evPhase by remember { mutableStateOf(0f) }
    var batPhase by remember { mutableStateOf(0f) }
    val hasActiveFlow = energy.solarKw > 0.05 ||
        energy.homeLoadKw > 0.05 ||
        energy.gridExportKw > 0.05 ||
        energy.gridImportKw > 0.05 ||
        energy.evKw > 0.05 ||
        kotlin.math.abs(energy.batteryKw) > 0.05
    LaunchedEffect(energy, chargingEv, reduced, hasActiveFlow) {
        if (reduced || !hasActiveFlow) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { nowNs ->
                if (lastNs != 0L) {
                    val dt = ((nowNs - lastNs) / 1e9).coerceIn(0.0, 0.1)
                    fun step(kw: Double, cur: Double): Double {
                        val spd = if (kw <= 0.05) 0.0 else (0.30 + (kw / 8.0)).coerceIn(0.32, 0.95)
                        return (cur + dt * spd) % 1.0
                    }
                    // Store smoothly integrated phases using local refs so speed changes keep motion continuous
                    phaseRef[0] = (phaseRef[0] + dt * 0.45) % 1.0
                    solarPhase = step(energy.solarKw, solarPhase.toDouble()).toFloat()
                    homePhase = step(energy.homeLoadKw, homePhase.toDouble()).toFloat()
                    gridPhase = step(maxOf(energy.gridExportKw, energy.gridImportKw), gridPhase.toDouble()).toFloat()
                    evPhase = step(energy.evKw, evPhase.toDouble()).toFloat()
                    batPhase = step(kotlin.math.abs(energy.batteryKw), batPhase.toDouble()).toFloat()
                }
                lastNs = nowNs
            }
        }
    }
    val showEv = chargingEv != null || energy.evKw > 0.2

    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val nodeR = (minOf(w, h) * 0.175f).coerceIn(36.dp.toPx(), 54.dp.toPx())

            val solarC = Offset(w * 0.18f, h * 0.28f)
            val batC = Offset(w * 0.18f, h * 0.76f)
            val homeC = Offset(w * 0.50f, h * 0.52f)
            val gridC = Offset(w * 0.82f, h * 0.28f)
            val evC = Offset(w * 0.82f, h * 0.76f)

            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 8.dp.toPx()))
            fun cubicPoint(p0: Offset, c1: Offset, c2: Offset, p3: Offset, t: Float): Offset {
                val u = 1f - t
                val x = u * u * u * p0.x + 3 * u * u * t * c1.x + 3 * u * t * t * c2.x + t * t * t * p3.x
                val y = u * u * u * p0.y + 3 * u * u * t * c1.y + 3 * u * t * t * c2.y + t * t * t * p3.y
                return Offset(x, y)
            }

            fun drawConduit(p0: Offset, p3: Offset, kw: Double, startCol: Color, endCol: Color, vertical: Boolean = false) {
                val dx = (p3.x - p0.x) * 0.45f
                val dy = (p3.y - p0.y) * 0.45f
                val c1 = if (vertical) Offset(p0.x, p0.y + dy) else Offset(p0.x + dx, p0.y)
                val c2 = if (vertical) Offset(p3.x, p3.y - dy) else Offset(p3.x - dx, p3.y)
                val path = Path().apply {
                    moveTo(p0.x, p0.y)
                    cubicTo(c1.x, c1.y, c2.x, c2.y, p3.x, p3.y)
                }
                if (kw <= 0.05) {
                    drawPath(path, Color.White.copy(alpha = 0.09f), style = Stroke(width = 1.5.dp.toPx(), pathEffect = dash))
                    return
                }
                val brush = Brush.linearGradient(listOf(startCol, endCol), start = p0, end = p3)
                drawPath(path, brush, alpha = 0.22f, style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round))
                drawPath(path, brush, alpha = 0.9f, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))

                val dotCount = when {
                    kw >= 5.0 -> 5
                    kw >= 2.2 -> 3
                    else -> 2
                }
                val livePhase = when {
                    startCol == TvColors.Amber -> solarPhase
                    endCol == TvColors.Pink -> evPhase
                    startCol == TvColors.Violet || endCol == TvColors.Violet || startCol == TvColors.Sky || endCol == TvColors.Sky -> gridPhase
                    startCol == TvColors.Emerald || endCol == TvColors.Emerald -> batPhase
                    else -> homePhase
                }
                if (!reduced) for (i in 0 until dotCount) {
                    val t = ((livePhase + i.toFloat() / dotCount) % 1f)
                    val pt = cubicPoint(p0, c1, c2, p3, t)
                    drawCircle(endCol.copy(alpha = 0.35f), radius = 8.dp.toPx(), center = pt)
                    drawCircle(Color.White, radius = 3.5.dp.toPx(), center = pt)
                }
            }

            // 12 / 3 / 6 / 9 o'clock anchor connections
            val f = energy.flows
            drawConduit(Offset(solarC.x + nodeR, solarC.y), Offset(gridC.x - nodeR, gridC.y), f.solarToGrid, TvColors.Amber, TvColors.Violet)
            drawConduit(Offset(solarC.x + nodeR, solarC.y), Offset(homeC.x - nodeR, homeC.y), f.solarToHome, TvColors.Amber, TvColors.Blue)
            drawConduit(Offset(solarC.x, solarC.y + nodeR), Offset(batC.x, batC.y - nodeR), f.solarToBattery, TvColors.Amber, TvColors.Emerald, vertical = true)
            if (f.batteryToHome > 0.05) {
                drawConduit(Offset(batC.x + nodeR, batC.y), Offset(homeC.x - nodeR, homeC.y), f.batteryToHome, TvColors.Teal, TvColors.Blue)
            } else {
                drawConduit(Offset(batC.x + nodeR, batC.y), Offset(homeC.x - nodeR, homeC.y), 0.0, TvColors.Teal, TvColors.Blue)
            }
            if (f.gridToHome > 0.05) {
                drawConduit(Offset(gridC.x - nodeR, gridC.y), Offset(homeC.x + nodeR, homeC.y), f.gridToHome, TvColors.Sky, TvColors.Blue)
            } else {
                drawConduit(Offset(gridC.x - nodeR, gridC.y), Offset(homeC.x + nodeR, homeC.y), 0.0, TvColors.Sky, TvColors.Blue)
            }
            if (showEv) {
                drawConduit(Offset(homeC.x + nodeR, homeC.y), Offset(evC.x - nodeR, evC.y), f.homeToEv, TvColors.Blue, TvColors.Pink)
            }

            // Concentric radar ring around Home node
            drawCircle(Color.White.copy(alpha = 0.07f), radius = nodeR * 1.9f, center = homeC, style = Stroke(1.dp.toPx(), pathEffect = dash))

            fun drawNodeCircle(center: Offset, ringCol: Color, sweepFrac: Float = 1f) {
                drawCircle(Brush.radialGradient(listOf(ringCol.copy(alpha = 0.24f), Color.Transparent), center, nodeR * 1.45f), nodeR * 1.45f, center)
                drawCircle(Color(0xFF0A111D), radius = nodeR, center = center)
                drawCircle(ringCol.copy(alpha = 0.25f), radius = nodeR, center = center, style = Stroke(3.dp.toPx()))
                if (sweepFrac > 0.01f) {
                    drawArc(
                        color = ringCol,
                        startAngle = -90f,
                        sweepAngle = 360f * sweepFrac.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(center.x - nodeR, center.y - nodeR),
                        size = Size(nodeR * 2, nodeR * 2),
                        style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            drawNodeCircle(solarC, if (energy.solarKw > 0.05) TvColors.Amber else TvColors.InkDim)
            val batSweep = ((energy.batterySoc ?: 0.0) / 100.0).toFloat()
            drawNodeCircle(batC, if (energy.batteryKw >= 0) TvColors.Emerald else TvColors.Teal, batSweep)
            drawNodeCircle(homeC, TvColors.Blue)
            drawNodeCircle(gridC, when {
                energy.gridExportKw > 0.05 -> TvColors.Violet
                energy.gridImportKw > 0.05 -> TvColors.Sky
                else -> TvColors.InkDim
            })
            if (showEv) {
                drawNodeCircle(evC, TvColors.Pink, ((chargingEv?.socPct ?: 75) / 100f))
            }
        }

        // Overlay crisp node labels aligned with exact fractional centers
        NodeLabelOverlay(0.18f, 0.28f, Icons.Filled.WbSunny, TvColors.Amber, "%.2f kW".format(energy.solarKw), "SOLAR")
        val batSign = if (energy.batteryKw >= 0) "+" else ""
        NodeLabelOverlay(
            0.18f,
            0.76f,
            Icons.Filled.BatteryChargingFull,
            if (energy.batteryKw >= 0) TvColors.Emerald else TvColors.Teal,
            "${energy.batterySoc?.roundToInt() ?: "--"}%",
            "$batSign%.2f kW".format(energy.batteryKw),
        )
        NodeLabelOverlay(0.50f, 0.52f, Icons.Filled.Home, TvColors.Blue, "%.2f kW".format(energy.homeLoadKw), "HOME LOAD")
        val gridVal = when {
            energy.gridExportKw > 0.05 -> "%.2f kW".format(energy.gridExportKw)
            energy.gridImportKw > 0.05 -> "%.2f kW".format(energy.gridImportKw)
            else -> "0 W"
        }
        val gridSub = when {
            energy.gridExportKw > 0.05 -> "EXPORT"
            energy.gridImportKw > 0.05 -> "IMPORT"
            else -> "GRID IDLE"
        }
        NodeLabelOverlay(0.82f, 0.28f, Icons.Filled.ElectricalServices, if (energy.gridExportKw > 0.05) TvColors.Violet else TvColors.Sky, gridVal, gridSub)
        if (showEv) {
            NodeLabelOverlay(
                0.82f,
                0.76f,
                Icons.Filled.ElectricCar,
                TvColors.Pink,
                "%.1f kW".format(energy.evKw),
                "${chargingEv?.socPct ?: "--"}% · EV",
            )
        }
    }
}

@Composable
private fun NodeLabelOverlay(
    fracX: Float,
    fracY: Float,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    primary: String,
    secondary: String,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val x = maxWidth * fracX - 54.dp
        val y = maxHeight * fracY - 28.dp
        Column(
            Modifier.padding(start = x.coerceAtLeast(0.dp), top = y.coerceAtLeast(0.dp)).width(108.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.height(1.dp))
            Text(primary, style = TvType.h3.copy(fontSize = 13.sp), color = TvColors.Ink, maxLines = 1)
            Text(secondary, style = TvType.eyebrow.copy(fontSize = 8.5.sp), color = tint.copy(alpha = 0.9f), maxLines = 1)
        }
    }
}

@Composable
private fun TvAmbientNightSkyContent(
    now: ZonedDateTime,
    live: TvLiveState,
    weather: TvWeatherSummary?,
) {
    val homeZone = live.visibleEntities["zone.home"]
    val lat = homeZone?.dbl("latitude") ?: -37.81
    val lon = homeZone?.dbl("longitude") ?: 144.98
    val jd = TvNightSkyEngine.julianDate(now.toInstant().epochSecond.toDouble())
    val lst = TvNightSkyEngine.localSiderealDegrees(jd, lon)
    val moonPhase = remember(now.toLocalDate()) { TvNightSkyEngine.moonPhaseName(now) }
    val visibleStars = remember(jd.toLong(), lat, lon) {
        TvNightSkyEngine.BRIGHT_STARS.mapNotNull { s ->
            val hz = TvNightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lst, lat)
            if (hz.altDeg > 2.0) s to hz else null
        }
    }

    val skyReduced = rememberTvReducedMotion()
    val inf = if (!skyReduced) rememberInfiniteTransition(label = "tv_sky_twinkle") else null
    val twinkle = if (inf != null) inf.animateFloat(0f, 1f, infiniteRepeatable(tween(6500, easing = LinearEasing), RepeatMode.Restart), label = "tw").value else 0.5f

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), Color(0xFF071126), Color(0xFF0B1834)))),
    ) {
        Column(
            Modifier.fillMaxSize().padding(top = 38.dp, bottom = 74.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "LIVE SKY  ·  ${visibleStars.size} BRIGHT STARS OVERHEAD  ·  ${moonPhase.uppercase()}",
                style = TvType.eyebrow,
                color = TvColors.InkMuted,
            )
            Spacer(Modifier.height(4.dp))
            Text(TV_TIME_FMT.format(now), style = TvType.heroClock.copy(fontSize = 62.sp), color = TvColors.Ink)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(TV_DATE_FMT.format(now), style = TvType.h3.copy(fontWeight = FontWeight.Light), color = TvColors.InkMuted)
                weather?.tempC?.let { t ->
                    Text("·  ${t.roundToInt()}° ${weather.conditionLabel}", style = TvType.body, color = TvColors.InkMuted)
                }
            }

            Spacer(Modifier.height(10.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(230.dp)) {
                    val r = size.minDimension / 2f - 10.dp.toPx()
                    val c = Offset(size.width / 2f, size.height / 2f)
                    drawCircle(
                        Brush.radialGradient(listOf(Color(0xFF152950).copy(alpha = 0.55f), Color(0xFF060E1F)), c, r),
                        radius = r,
                        center = c,
                    )
                    drawCircle(Color.White.copy(alpha = 0.16f), radius = r, center = c, style = Stroke(1.5.dp.toPx()))
                    drawCircle(Color.White.copy(alpha = 0.08f), radius = r * 0.5f, center = c, style = Stroke(1.dp.toPx()))

                    // Background faint starfield
                    for (i in 0 until 65) {
                        val angle = ((i * 137.5) % 360.0) * PI / 180.0
                        val dist = (((i * 29 + 11) % 92) / 100f) * r
                        val p = Offset(c.x + (cos(angle) * dist).toFloat(), c.y + (sin(angle) * dist).toFloat())
                        val alpha = (0.25f + 0.5f * abs(sin((twinkle * 2f + i * 0.19f) * PI)).toFloat())
                        drawCircle(Color.White.copy(alpha = alpha * 0.65f), radius = 1.2.dp.toPx(), center = p)
                    }

                    // Real projected bright stars
                    visibleStars.forEachIndexed { i, (star, hz) ->
                        val frac = ((90.0 - hz.altDeg) / 90.0).toFloat().coerceIn(0.05f, 0.96f)
                        val azRad = Math.toRadians(hz.azDeg - 90.0)
                        val pt = Offset(c.x + (cos(azRad) * frac * r).toFloat(), c.y + (sin(azRad) * frac * r).toFloat())
                        val glowR = (if (star.mag < 0.5) 7.dp else 4.5.dp).toPx()
                        val alpha = 0.65f + 0.35f * abs(sin((twinkle * 2f + i * 0.31f) * PI)).toFloat()
                        drawCircle(TvColors.Sky.copy(alpha = alpha * 0.32f), radius = glowR, center = pt)
                        drawCircle(Color.White.copy(alpha = alpha), radius = if (star.mag < 0.5) 3.dp.toPx() else 2.dp.toPx(), center = pt)
                    }
                }
            }
        }
    }
}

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

@Composable
private fun TvAmbientPhotoFrameContent(
    now: ZonedDateTime,
    live: TvLiveState,
    weather: TvWeatherSummary?,
    proxyImage: suspend (String) -> ByteArray?,
) {
    val cameras = remember(live.visibleEntities, live.visibleAreas, live.areaOf, live.isRestricted) {
        if (live.isRestricted) emptyList()
        else TvDomainResolver.resolveCameras(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    var camIdx by remember { mutableStateOf(0) }
    var currentFramePair by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }
    LaunchedEffect(cameras.size) { if (cameras.isNotEmpty()) while (true) { delay(12_000L); camIdx = (camIdx + 1) % cameras.size } }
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
        Crossfade(targetState = activeFrame, animationSpec = tween(900), label = "tv_photo_frame") { bmp ->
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

private val tvLyricsCache = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Long, String>>>()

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

private val TV_NP_EASE = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

private fun extractTvArtworkAccent(bytes: ByteArray): Color = runCatching {
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching TvColors.Pink
    val small = android.graphics.Bitmap.createScaledBitmap(bmp, 16, 16, true)
    var bestScore = -1f
    var bestColor = TvColors.Pink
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
                bestColor = Color(android.graphics.Color.HSVToColor(hsv))
            }
        }
    }
    if (small !== bmp) small.recycle()
    bmp.recycle()
    bestColor
}.getOrDefault(TvColors.Pink)

private fun createTvBlurredBackdrop(bytes: ByteArray, targetSize: Int = 96, radius: Int = 5, passes: Int = 3): ImageBitmap? = runCatching {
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
private fun TvAmbientNowPlayingContent(
    now: ZonedDateTime,
    media: TvMediaSummary,
    proxyImage: suspend (String) -> ByteArray?,
) {
    var art by remember(media.artworkPath) { mutableStateOf<ImageBitmap?>(null) }
    var blurredArt by remember(media.artworkPath) { mutableStateOf<ImageBitmap?>(null) }
    var targetAccent by remember(media.artworkPath) { mutableStateOf(TvColors.Pink) }
    val accentColor by animateColorAsState(targetAccent, tween(900, easing = TV_NP_EASE), label = "tv_np_accent")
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
        targetAccent = loaded?.third ?: TvColors.Pink
    }
    LaunchedEffect(media.title, media.artist) {
        lyrics = fetchTvSyncedLyrics(media.title, media.artist)
    }
    LaunchedEffect(media.entity.state, media.entity.dbl("media_position"), media.entity.str("media_position_updated_at"), media.title) {
        while (true) {
            val baseSec = media.entity.dbl("media_position") ?: 0.0
            val updatedMs = media.entity.str("media_position_updated_at")?.let {
                runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
            }
            val elapsed = if (media.isPlaying && updatedMs != null) (System.currentTimeMillis() - updatedMs).coerceIn(0L, 3_600_000L) else 0L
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
    val npReduced = rememberTvReducedMotion()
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
    val playScale by animateFloatAsState(if (media.isPlaying) 1.0f else 0.92f, tween(520, easing = TV_NP_EASE), label = "tv_play_scale")

    Box(Modifier.fillMaxSize().background(Color(0xFF07080B))) {
        Crossfade(targetState = blurredArt, animationSpec = tween(1100, easing = TV_NP_EASE), label = "tv_bg_xfade") { bmp ->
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
                            (fadeIn(tween(520, easing = TV_NP_EASE)) +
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
                            val bh by animateFloatAsState(if (media.isPlaying) lvl else 0.22f, tween(if (media.isPlaying) 160 else 360), label = "tv_eq_h")
                            Box(Modifier.width(3.dp).height((13f * bh).dp).clip(RoundedCornerShape(50)).background(accentColor))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                AnimatedContent(
                    targetState = media.title to media.artist,
                    transitionSpec = {
                        (fadeIn(tween(420, easing = TV_NP_EASE)) + slideInVertically(tween(420, easing = TV_NP_EASE)) { (it * 0.22f).roundToInt() }) togetherWith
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
                            (fadeIn(tween(460, delayMillis = 60, easing = TV_NP_EASE)) +
                                slideInVertically(tween(520, easing = TV_NP_EASE)) { (it * 0.42f).roundToInt() } +
                                scaleIn(tween(480, easing = TV_NP_EASE), initialScale = 0.94f)) togetherWith
                                (fadeOut(tween(300, easing = TV_NP_EASE)) +
                                    slideOutVertically(tween(380, easing = TV_NP_EASE)) { -(it * 0.36f).roundToInt() })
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
private fun AmbientChip(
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
