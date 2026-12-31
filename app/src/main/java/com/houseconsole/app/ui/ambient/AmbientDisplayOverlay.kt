package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * Multi-mode Ambient / Screensaver overlay for wall tablets & docked phones:
 * - **Classic Clock** (Digital / Analog / Minimal faces)
 * - **Photo Frame** (Immich album / timeline OR local Android photo folder with Ken Burns drift)
 * - **Weather Mood** (live animated atmospheric sky, clouds, sun rays, rain, snow, stars)
 * - **Live Night Sky** (real local-sidereal starfield + constellations + moon phase)
 * - **Auto Full-Screen Now Playing** (album art backdrop + playback controls + live synced lyrics)
 * - **Sunrise Alarm Glow** + **Active Shared Household Timer** indicator.
 */
@Composable
fun AmbientDisplayOverlay(
    entities: Map<String, Entity>,
    lightsOn: Int,
    rest: suspend (String) -> JsonElement,
    online: Boolean,
    onWake: () -> Unit,
    settings: AmbientSettings = AmbientSettings(),
    timers: List<SharedTimer> = emptyList(),
    sunriseProgress: Float = 0f,
    proxyArt: (suspend (String) -> ByteArray)? = null,
    onMediaAction: ((entityId: String, service: String) -> Unit)? = null,
    onChangeMode: ((String) -> Unit)? = null,
    onOpenTimers: (() -> Unit)? = null,
    screenHealthCare: Boolean = false,
    isPreview: Boolean = false,
    isNightDarkMode: Boolean = false,
    approachTier: com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier = com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.FAR_GALLERY,
    approachPersonName: String? = null,
    approachAreaName: String? = null,
    approachLightsOn: Int = lightsOn,
    approachTempC: Double? = null,
    onApproachAction: ((String) -> Unit)? = null,
    onWakeAt: ((Offset?) -> Unit)? = null,
) {
    val homeTimeZone = LocalHomeZone.current
    val nowMs = clockMinute()
    val now = Instant.ofEpochMilli(nowMs).atZone(homeTimeZone)
    val lateNight = now.hour >= 22 || now.hour < 6
    val primaryInk = if (lateNight) Color(0xFFDCE2EC) else Color(0xFFF3F6FB)
    val mutedInk = if (lateNight) Color(0xFF838FA4) else Color(0xFFA0AEC0)
    val pillBg = Color(0xFF0E1420).copy(alpha = 0.78f)
    val pillBorder = Color.White.copy(alpha = 0.10f)

    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    // Gentle animated burn-in drift every 2 minutes (±14 dp X, ±10 dp Y)
    val driftPhase = ((nowMs / 120_000L) % 6L).toInt()
    val targetDriftX = if (isStill) 0.dp else when (driftPhase) { 0 -> 0.dp; 1 -> 10.dp; 2 -> 14.dp; 3 -> 0.dp; 4 -> (-10).dp; else -> (-14).dp }
    val targetDriftY = if (isStill) 0.dp else when (driftPhase) { 0 -> 0.dp; 1 -> (-6).dp; 2 -> 6.dp; 3 -> 10.dp; 4 -> 4.dp; else -> (-8).dp }
    val driftX by animateDpAsState(targetDriftX, tween(if (isStill) 0 else 2400, easing = FastOutSlowInEasing), label = "ambient_drift_x")
    val driftY by animateDpAsState(targetDriftY, tween(if (isStill) 0 else 2400, easing = FastOutSlowInEasing), label = "ambient_drift_y")

    // Fetch upcoming events (today + tomorrow) and refresh the 3-event cluster live as time advances
    val cals = remember(entities.keys) { discoveredCalendars(entities) }
    var fetchedEvents by remember { mutableStateOf<List<Event>>(emptyList()) }
    LaunchedEffect(online, cals, homeTimeZone) {
        if (!online || cals.isEmpty()) return@LaunchedEffect
        while (true) {
            val today = ZonedDateTime.now(homeTimeZone).truncatedTo(ChronoUnit.DAYS)
            fetchedEvents = loadEvents(cals, today, today.plusDays(2), rest)
            delay(15 * 60_000L)
        }
    }
    val minuteBucket = nowMs / 60_000L
    val upcomingEvents = remember(fetchedEvents, minuteBucket) {
        selectAmbientUpcomingEvents(fetchedEvents, now, maxEvents = 3, maxGapMinutes = 120L)
    }

    val cfg = Endpoints.currentConfig()
    val homeTitle = EntityResolver.homeName(cfg, entities).uppercase()
    val temp = EntityResolver.currentWeatherTemp(cfg, entities)?.let { "${Math.round(it)}°" }
    val rawCond = EntityResolver.currentWeatherCondition(cfg, entities)
    val cond = rawCond?.let { Wx.label(it) }
    val x = EnergyNow(entities)
    val locked = EntityResolver.primaryLock(cfg, entities)?.let { it.state == "locked" }
    val playing = entities.values.filter { it.domain == "media_player" && it.state == "playing" }.maxByOrNull { it.lastChanged }
    val playingTitle = (playing?.attrs?.get("media_title") as? JsonPrimitive)?.content
        ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("undefined", true) && !it.equals("null", true) }
    val playingArtist = (playing?.attrs?.get("media_artist") as? JsonPrimitive)?.content
        ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("undefined", true) && !it.equals("null", true) }.orEmpty()

    val homeZone = entities["zone.home"] ?: entities.values.firstOrNull { it.domain == "zone" && it.double("latitude") != null }
    val homeLat = homeZone?.double("latitude") ?: -33.87
    val homeLon = homeZone?.double("longitude") ?: 151.21
    val sunElev = entities["sun.sun"]?.double("elevation") ?: if (now.hour in 7..18) 35.0 else -15.0
    val isNightAmbient = sunElev < -3.0

    var suppressNowPlaying by remember { mutableStateOf(false) }
    val suppressPhotosAtNight = isNightDarkMode && !settings.photosAtNight
    val showNowPlayingFull = !suppressPhotosAtNight && settings.autoNowPlaying && playing != null && playingTitle != null && !suppressNowPlaying
    var lastPlayingSnapshot by remember { mutableStateOf<Triple<Entity, String, String>?>(null) }
    if (playing != null && playingTitle != null) {
        lastPlayingSnapshot = Triple(playing, playingTitle, playingArtist)
    }
    val energyAvailable = hasEnergyData(entities)
    var autoCalmMorph by remember { mutableStateOf(!isPreview) }
    val contextualMode = remember(now.hour, rawCond, isNightAmbient, energyAvailable, x.solarKw, upcomingEvents.size, settings.enabledModes) {
        resolveContextualAmbientMode(
            hour = now.hour,
            rawCondition = rawCond,
            isNight = isNightAmbient,
            energyAvailable = energyAvailable,
            solarKw = x.solarKw,
            hasUpcomingMorningEvent = upcomingEvents.isNotEmpty(),
            enabledModes = settings.enabledModes,
        )
    }
    var activeMode by remember {
        mutableStateOf(
            if (isPreview) settings.effectiveMode() ?: contextualMode
            else contextualMode,
        )
    }
    var manuallyChosen by remember { mutableStateOf(false) }
    var lastSwitchWasManual by remember { mutableStateOf(false) }
    val enabledModePairs = remember(settings.enabledModes) {
        listOf("clock" to "Clock", "photos" to "Photos", "weather" to "Weather", "night_sky" to "Sky", "energy" to "Energy")
            .filter { (id, _) -> id in settings.enabledModes }
    }
    LaunchedEffect(autoCalmMorph, contextualMode, settings.enabledModes) {
        if (autoCalmMorph && !manuallyChosen && !isPreview) {
            if (activeMode != contextualMode) {
                lastSwitchWasManual = false
                activeMode = contextualMode
            }
        } else if (activeMode !in settings.enabledModes) {
            lastSwitchWasManual = false
            activeMode = contextualMode
        }
    }
    var dismissedDoorbellAtMs by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val activeDoorbellPop = remember(entities, cfg.entities.choreography, nowMs, dismissedDoorbellAtMs) {
        ChoreographyEngine.detectDoorbellPipTrigger(cfg, entities, nowMs = nowMs)
            ?.takeIf { it.triggeredAtMs > dismissedDoorbellAtMs }
    }
    val activeNapMode = remember(cfg.entities.lifeEventModes, nowMs) {
        LifeEventModesEngine.activeModes(cfg, nowMs)
            .firstOrNull { it.kind == LifeEventModesEngine.KIND_NAP }
    }

    val displayMode = when {
        suppressPhotosAtNight -> "clock"
        showNowPlayingFull -> "now_playing"
        else -> activeMode
    }
    var hasShownInitialMode by remember { mutableStateOf(false) }
    val transitionVeil = remember { Animatable(0f) }
    LaunchedEffect(displayMode, isStill) {
        val manual = lastSwitchWasManual
        lastSwitchWasManual = false
        if (hasShownInitialMode && !isStill) {
            transitionVeil.snapTo(0f)
            transitionVeil.animateTo(1f, tween(if (manual) 260 else 480, easing = FastOutSlowInEasing))
            transitionVeil.animateTo(0f, tween(if (manual) 560 else 960, easing = AMBIENT_EASE_OUT))
        } else {
            transitionVeil.snapTo(0f)
            hasShownInitialMode = true
        }
    }

    // Anti-burn-in / image-retention: gentle vsync-synced 3.2s low-luminance vertical curtain sweep once per hour while idle
    var refreshSweepProgress by remember { androidx.compose.runtime.mutableFloatStateOf(-1f) }
    val sweepAnim = remember { Animatable(0f) }
    LaunchedEffect(screenHealthCare, isPreview, isStill) {
        if (!screenHealthCare || isPreview || isStill) {
            refreshSweepProgress = -1f
            return@LaunchedEffect
        }
        while (true) {
            delay(60 * 60_000L)
            sweepAnim.snapTo(0f)
            sweepAnim.animateTo(1f, tween(3_200, easing = LinearEasing)) { refreshSweepProgress = value }
            refreshSweepProgress = -1f
        }
    }
    val activeTimer = remember(timers, nowMs) {
        timers.filter { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }
            .minByOrNull { it.remainingSec(nowMs) }
    }

    val isApproachBloom = approachTier == com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.NEAR_BLOOM && !suppressPhotosAtNight
    val approachLiftDp by animateFloatAsState(if (isApproachBloom) -18f else 0f, if (isStill) snap() else Motion.SpringSettle, label = "approach_clock_lift")
    val approachDimVeilAlpha by animateFloatAsState(if (isApproachBloom) 0f else 0.18f, if (isStill) snap() else Motion.SpringSettle, label = "approach_dim_veil")
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(if (suppressPhotosAtNight) Color.Black else Color(0xFF04060A))
            .pointerInput(onWake, onWakeAt) {
                detectTapGestures { offset -> if (onWakeAt != null) onWakeAt(offset) else onWake() }
            },
    ) {
        val wide = maxWidth >= 840.dp
        val heroMetrics = remember(wide, maxHeight) {
            computeAmbientHeroMetrics(wide = wide, screenHeightDp = maxHeight.value)
        }
        val zCounter = remember { floatArrayOf(0f) }

        AnimatedContent(
            targetState = displayMode,
            modifier = Modifier.fillMaxSize().graphicsLayer { translationY = approachLiftDp.dp.toPx() },
            transitionSpec = {
                val nextZ = ++zCounter[0]
                if (isStill) {
                    return@AnimatedContent ContentTransform(
                        targetContentEnter = androidx.compose.animation.EnterTransition.None,
                        initialContentExit = androidx.compose.animation.ExitTransition.None,
                        targetContentZIndex = nextZ,
                    )
                }
                val transform = when {
                    targetState == "now_playing" -> {
                        val enterMs = if (lastSwitchWasManual) 720 else 1050
                        val exitMs = if (lastSwitchWasManual) 500 else 760
                        (fadeIn(tween(enterMs, delayMillis = 70, easing = AMBIENT_EASE_OUT)) +
                            slideInVertically(tween(enterMs, easing = AMBIENT_EASE_OUT)) { (it * 0.055f).roundToInt() } +
                            scaleIn(tween(enterMs, easing = AMBIENT_EASE_OUT), initialScale = 0.96f)) togetherWith
                            (fadeOut(tween(exitMs, easing = FastOutSlowInEasing)) +
                                scaleOut(tween(exitMs, easing = AMBIENT_EASE_OUT), targetScale = 0.945f))
                    }

                    initialState == "now_playing" -> {
                        val enterMs = if (lastSwitchWasManual) 720 else 1050
                        val exitMs = if (lastSwitchWasManual) 480 else 720
                        (fadeIn(tween(enterMs, delayMillis = 70, easing = AMBIENT_EASE_OUT)) +
                            scaleIn(tween(enterMs, easing = AMBIENT_EASE_OUT), initialScale = 1.04f)) togetherWith
                            (fadeOut(tween(exitMs, easing = FastOutSlowInEasing)) +
                                slideOutVertically(tween(exitMs, easing = AMBIENT_EASE_OUT)) { (it * 0.045f).roundToInt() } +
                                scaleOut(tween(exitMs, easing = AMBIENT_EASE_OUT), targetScale = 0.97f))
                    }

                    lastSwitchWasManual -> {
                        val dir = ambientTransitionDirection(initialState, targetState)
                        (fadeIn(tween(680, delayMillis = 80, easing = AMBIENT_EASE_OUT)) +
                            slideInHorizontally(tween(820, easing = AMBIENT_EASE_OUT)) { dir * (it * 0.085f).roundToInt() } +
                            scaleIn(tween(820, easing = AMBIENT_EASE_OUT), initialScale = 1.045f)) togetherWith
                            (fadeOut(tween(520, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(620, easing = AMBIENT_EASE_OUT)) { -dir * (it * 0.055f).roundToInt() } +
                                scaleOut(tween(620, easing = AMBIENT_EASE_OUT), targetScale = 0.945f))
                    }

                    else -> {
                        (fadeIn(tween(1350, delayMillis = 160, easing = AMBIENT_EASE_OUT)) +
                            slideInVertically(tween(1500, easing = AMBIENT_EASE_OUT)) { (it * 0.03f).roundToInt() } +
                            scaleIn(tween(1500, easing = AMBIENT_EASE_OUT), initialScale = 1.04f)) togetherWith
                            (fadeOut(tween(1050, easing = FastOutSlowInEasing)) +
                                slideOutVertically(tween(1150, easing = AMBIENT_EASE_OUT)) { -(it * 0.02f).roundToInt() } +
                                scaleOut(tween(1150, easing = AMBIENT_EASE_OUT), targetScale = 0.96f))
                    }
                }
                ContentTransform(
                    targetContentEnter = transform.targetContentEnter,
                    initialContentExit = transform.initialContentExit,
                    targetContentZIndex = nextZ,
                    sizeTransform = null,
                )
            },
            label = "ambient_mode_transition",
        ) { mode ->
            when (mode) {
                "now_playing" -> {
                    val snap = if (playing != null && playingTitle != null) {
                        Triple(playing, playingTitle, playingArtist)
                    } else {
                        lastPlayingSnapshot
                    }
                    if (snap != null) AmbientNowPlayingView(snap.first, snap.second, snap.third, now, wide, settings.showLyrics, proxyArt, onMediaAction, onWake, heroMetrics.timeFontSp <= 56f, heroMetrics.bottomReserveDp.dp)
                }

                "photos" -> AmbientPhotoFrameView(settings = settings, now = now, temp = temp, rawCond = rawCond, cond = cond, wide = wide)

                "weather" -> AmbientWeatherMoodView(
                    now = now, metrics = heroMetrics, rawCond = rawCond, temp = temp, cond = cond,
                    sunElev = sunElev, driftX = driftX, driftY = driftY, wide = wide, upcomingEvents = upcomingEvents,
                )

                "night_sky" -> AmbientNightSkyView(
                    now = now, metrics = heroMetrics, latDeg = homeLat, lonDeg = homeLon,
                    temp = temp, rawCond = rawCond, cond = cond, pillBg = pillBg, pillBorder = pillBorder,
                    driftX = driftX, driftY = driftY, wide = wide,
                )

                "energy" -> AmbientEnergyView(
                    now = now, metrics = heroMetrics, energy = x, hasData = energyAvailable, tariff = cfg.entities.tariff,
                    temp = temp, rawCond = rawCond, cond = cond, driftX = driftX, driftY = driftY,
                    pillBg = pillBg, pillBorder = pillBorder, wide = wide,
                )

                else -> AmbientClockView(
                    settings = settings, now = now, metrics = heroMetrics, lateNight = lateNight, homeTitle = homeTitle,
                    primaryInk = primaryInk, mutedInk = mutedInk, pillBg = pillBg, pillBorder = pillBorder,
                    driftX = driftX, driftY = driftY, wide = wide, temp = temp, rawCond = rawCond, cond = cond,
                    soc = x.soc, locked = locked, lightsOn = lightsOn, playingTitle = playingTitle, upcomingEvents = upcomingEvents,
                )
            }
        }

        if (approachDimVeilAlpha > 0.005f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = approachDimVeilAlpha)))
        }

        if (!isPreview && settings.swallowWakeTouch && displayMode != "now_playing") {
            // Positioned above AnimatedContent and below mode switcher pills so wake touches never bleed through.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(settings.swallowWakeTouch, isPreview) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val tapOrigin = down.position
                            down.consume()
                            val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                            if (up != null) { up.consume(); if (onWakeAt != null) onWakeAt(tapOrigin) else onWake() }
                        }
                    },
            )
        }

        if (transitionVeil.value > 0.005f) {
            val v = transitionVeil.value
            val modeTint = ambientModeAccent(displayMode)
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to modeTint.copy(alpha = v * 0.06f),
                            0.55f to Color(0xFF04060A).copy(alpha = v * 0.14f),
                            1.0f to Color(0xFF020409).copy(alpha = v * 0.34f),
                        ),
                        center = center,
                        radius = size.maxDimension * 0.78f,
                    ),
                )
            }
        }

        if (sunriseProgress > 0.01f) {
            Canvas(Modifier.fillMaxSize()) {
                val p = sunriseProgress.coerceIn(0f, 1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFFFFB74D).copy(alpha = p * 0.25f),
                            Color(0xFFFF7043).copy(alpha = p * 0.45f),
                            Color(0xFFFFD54F).copy(alpha = p * 0.65f),
                        ),
                    ),
                )
            }
        }

        if (lateNight && displayMode == "night_sky") {
            Box(Modifier.fillMaxSize().background(Color(0x16450A0A)))
        }

        activeNapMode?.let { nap ->
            val asleepMin = ((nowMs - nap.startedAtMs).coerceAtLeast(0L) / 60_000L)
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(top = 16.dp, start = 20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xD91E1B4B))
                    .border(1.dp, Color(0xFF818CF8).copy(alpha = 0.55f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF818CF8)))
                Spacer(Modifier.width(7.dp))
                Text("Shh · ${nap.areaName.ifBlank { "Nap" }} (${asleepMin}m)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
        }

        if (activeDoorbellPop != null && proxyArt != null) {
            AmbientDoorbellPopInCard(
                trigger = activeDoorbellPop,
                proxyImage = proxyArt,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 64.dp, end = 22.dp),
                onWake = onWake,
                onDismiss = { dismissedDoorbellAtMs = activeDoorbellPop.triggeredAtMs },
            )
        }

        activeTimer?.let { tm ->
            AmbientTimerPill(
                timer = tm,
                nowMs = nowMs,
                onOpenTimers = onOpenTimers,
                onWake = onWake,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(top = 16.dp, end = 20.dp),
            )
        }

        ApproachBloomBar(
            visible = approachTier == com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.NEAR_BLOOM && !suppressPhotosAtNight && onApproachAction != null,
            personName = approachPersonName,
            areaName = approachAreaName,
            lightsOnInRoom = approachLightsOn,
            tempC = approachTempC,
            playingMediaTitle = playingTitle,
            frontDoorLocked = locked,
            onAction = { act -> onApproachAction?.invoke(act) },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 74.dp),
        )

        val showNowPlayingPill = !suppressPhotosAtNight && settings.autoNowPlaying && playing != null && playingTitle != null
        if (!suppressPhotosAtNight && onChangeMode != null && (enabledModePairs.size > 1 || (enabledModePairs.isNotEmpty() && showNowPlayingPill))) {
            AmbientModeSwitcherBar(
                displayMode = displayMode,
                activeMode = activeMode,
                autoCalmMorph = autoCalmMorph,
                manuallyChosen = manuallyChosen,
                showNowPlayingFull = showNowPlayingFull,
                showNowPlayingPill = showNowPlayingPill,
                enabledModePairs = enabledModePairs,
                onSelectAuto = {
                    autoCalmMorph = true
                    manuallyChosen = false
                    suppressNowPlaying = false
                    lastSwitchWasManual = true
                    activeMode = contextualMode
                },
                onSelectMode = { id ->
                    if (displayMode != id) lastSwitchWasManual = true
                    autoCalmMorph = false
                    suppressNowPlaying = true
                    manuallyChosen = true
                    activeMode = id
                    onChangeMode(id)
                },
                onToggleNowPlaying = {
                    lastSwitchWasManual = true
                    suppressNowPlaying = !suppressNowPlaying
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        } else {
            Text(
                "Tap anywhere to wake",
                style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp),
                color = mutedInk.copy(alpha = 0.42f),
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 18.dp),
            )
        }

        if (refreshSweepProgress in 0f..1f) {
            Canvas(Modifier.fillMaxSize()) {
                val bandH = size.height * 0.28f
                val y = (size.height + bandH) * refreshSweepProgress - bandH
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF232730).copy(alpha = 0.55f),
                            Color(0xFF383B42).copy(alpha = 0.72f),
                            Color(0xFF232730).copy(alpha = 0.55f),
                            Color.Transparent,
                        ),
                        startY = y,
                        endY = y + bandH,
                    ),
                )
            }
        }
    }
}
