package com.houseconsole.app.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val AMBIENT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val AMBIENT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())
private val AMBIENT_EVT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mma", Locale.getDefault())

/**
 * Picks up to [maxEvents] (default 3) upcoming events for Ambient mode: always includes the next
 * event, plus subsequent events that happen within [maxGapMinutes] (default 2 hours) of the
 * preceding event cluster. Falls back to same-day all-day events if no timed events remain.
 */
fun selectAmbientUpcomingEvents(
    events: List<Event>,
    now: ZonedDateTime,
    maxEvents: Int = 3,
    maxGapMinutes: Long = 120L,
): List<Event> {
    if (events.isEmpty() || maxEvents <= 0) return emptyList()
    val deduped = deduplicateSharedEvents(events)
    val timed = deduped
        .filter { !it.allDay && it.end.isAfter(now) }
        .sortedWith(compareBy<Event>({ it.start }, { it.end }, { it.summary.lowercase() }))
    if (timed.isNotEmpty()) {
        val first = timed.first()
        val out = mutableListOf(first)
        var latestEnd = if (first.end.isAfter(first.start)) first.end else first.start
        val maxGap = Duration.ofMinutes(maxGapMinutes)
        for (i in 1 until timed.size) {
            if (out.size >= maxEvents) break
            val cur = timed[i]
            if (Duration.between(latestEnd, cur.start) <= maxGap) {
                out += cur
                val curEnd = if (cur.end.isAfter(cur.start)) cur.end else cur.start
                if (curEnd.isAfter(latestEnd)) latestEnd = curEnd
            } else {
                break
            }
        }
        return out
    }
    val today = now.truncatedTo(ChronoUnit.DAYS)
    val allDay = deduped
        .filter { it.allDay && it.end.isAfter(today) }
        .sortedWith(compareBy<Event>({ it.start }, { it.summary.lowercase() }))
    val firstDay = allDay.firstOrNull()?.start?.toLocalDate() ?: return emptyList()
    return allDay.filter { it.start.toLocalDate() == firstDay }.take(maxEvents)
}

/**
 * Returns the eligible Ambient modes for the current time of day:
 * - Daytime: Clock, Weather & Energy (restricted to [enabledModes])
 * - Nighttime: Clock, Night Sky & Energy (restricted to [enabledModes])
 * Falls back to any enabled mode (or `"clock"`) if none of the preferred modes are enabled.
 */
fun ambientModesForTimeOfDay(
    enabledModes: Set<String>,
    isNight: Boolean,
    includeEnergy: Boolean = true,
): List<String> {
    val preferred = buildList {
        add("clock")
        add(if (isNight) "night_sky" else "weather")
        if (includeEnergy) add("energy")
    }
    val filtered = preferred.filter { it in enabledModes }
    if (filtered.isNotEmpty()) return filtered
    val fallback = listOf("clock", "weather", "night_sky", "energy", "photos").filter { it in enabledModes }
    return fallback.ifEmpty { listOf("clock") }
}

/**
 * #6 Auto-Calm Morphing resolver: picks the single most relevant ambient view for right now
 * (storm/rain → Weather, morning rush with upcoming event → Clock, sunny midday solar → Energy,
 * night → Night Sky), restricted to [enabledModes].
 */
fun resolveContextualAmbientMode(
    hour: Int,
    rawCondition: String?,
    isNight: Boolean,
    energyAvailable: Boolean,
    solarKw: Double?,
    hasUpcomingMorningEvent: Boolean,
    enabledModes: Set<String>,
): String {
    val condLow = rawCondition?.lowercase().orEmpty()
    val isBadWeather = "rain" in condLow || "pouring" in condLow || "lightning" in condLow || "hail" in condLow || "snow" in condLow || "exceptional" in condLow
    val preferred = when {
        isBadWeather && "weather" in enabledModes -> "weather"
        hour in 6..9 && hasUpcomingMorningEvent && "clock" in enabledModes -> "clock"
        !isNight && hour in 10..16 && energyAvailable && (solarKw == null || solarKw >= 0.3) && "energy" in enabledModes -> "energy"
        isNight && "night_sky" in enabledModes -> "night_sky"
        !isNight && "weather" in enabledModes -> "weather"
        "clock" in enabledModes -> "clock"
        else -> ambientModesForTimeOfDay(enabledModes, isNight, includeEnergy = energyAvailable).first()
    }
    return preferred
}

/** Picks a random Ambient mode for the current time of day, optionally avoiding [excludeMode]. */
fun pickRandomAmbientMode(
    enabledModes: Set<String>,
    isNight: Boolean,
    excludeMode: String? = null,
    includeEnergy: Boolean = true,
    random: kotlin.random.Random = kotlin.random.Random.Default,
): String {
    val pool = ambientModesForTimeOfDay(enabledModes, isNight, includeEnergy = includeEnergy)
    val candidates = if (excludeMode != null && pool.size > 1) pool.filter { it != excludeMode } else pool
    return candidates[random.nextInt(candidates.size)]
}

private val AMBIENT_MODE_ORDER = listOf("clock", "photos", "weather", "night_sky", "energy", "now_playing")
private val AMBIENT_EASE_OUT = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Returns +1 when moving forward along the ambient display order (Clock → Photos → Weather → Sky → Energy → Now Playing),
 * or -1 when moving backward, so manual switches glide naturally in the chosen direction.
 */
fun ambientTransitionDirection(fromMode: String, toMode: String): Int {
    val fromIdx = AMBIENT_MODE_ORDER.indexOf(fromMode).takeIf { it >= 0 } ?: 0
    val toIdx = AMBIENT_MODE_ORDER.indexOf(toMode).takeIf { it >= 0 } ?: 0
    return if (toIdx < fromIdx) -1 else 1
}

/** Accent tint used by the ambient switcher glow and subtle atmospheric transition bloom. */
internal fun ambientModeAccent(mode: String): Color = when (mode) {
    "weather" -> Color(0xFF4DB6F2)
    "night_sky" -> Color(0xFF818CF8)
    "energy" -> Color(0xFF2FD494)
    "photos" -> Color(0xFFF2AE30)
    "now_playing" -> Color(0xFFEC6E8A)
    else -> Color(0xFF93C5FD)
}

/** Directional live kW flow decomposition for the Energy ambient screensaver. */
data class AmbientEnergyFlows(
    val solarToHome: Double,
    val solarToBattery: Double,
    val solarToGrid: Double,
    val batteryToHome: Double,
    val batteryToGrid: Double,
    val gridToHome: Double,
    val gridToBattery: Double,
    val homeToEv: Double,
)

/**
 * Decomposes live inverter readings into clean non-overlapping directional kW flows between
 * Solar, Battery, Grid, Home, and optional EV charging.
 */
fun computeAmbientEnergyFlows(
    solarKw: Double?,
    loadKw: Double?,
    batteryKw: Double?,
    importKw: Double?,
    exportKw: Double?,
    carKw: Double? = null,
): AmbientEnergyFlows {
    val solar = (solarKw ?: 0.0).coerceAtLeast(0.0)
    val load = (loadKw ?: 0.0).coerceAtLeast(0.0)
    val batCharge = (batteryKw ?: 0.0).coerceAtLeast(0.0)
    val batDischarge = (-(batteryKw ?: 0.0)).coerceAtLeast(0.0)
    val imp = (importKw ?: 0.0).coerceAtLeast(0.0)
    val exp = (exportKw ?: 0.0).coerceAtLeast(0.0)
    val ev = (carKw ?: 0.0).coerceAtLeast(0.0)

    val solarToHome = minOf(solar, load)
    val solarAfterHome = (solar - solarToHome).coerceAtLeast(0.0)
    val solarToBattery = minOf(solarAfterHome, batCharge)
    val solarAfterBat = (solarAfterHome - solarToBattery).coerceAtLeast(0.0)
    val solarToGrid = minOf(solarAfterBat, exp)

    val loadAfterSolar = (load - solarToHome).coerceAtLeast(0.0)
    val batteryToHome = minOf(batDischarge, loadAfterSolar)
    val batAfterHome = (batDischarge - batteryToHome).coerceAtLeast(0.0)
    val expRemaining = (exp - solarToGrid).coerceAtLeast(0.0)
    val batteryToGrid = minOf(batAfterHome, expRemaining)

    val loadRemaining = (loadAfterSolar - batteryToHome).coerceAtLeast(0.0)
    val gridToHome = minOf(imp, loadRemaining)
    val impAfterHome = (imp - gridToHome).coerceAtLeast(0.0)
    val batChargeRemaining = (batCharge - solarToBattery).coerceAtLeast(0.0)
    val gridToBattery = minOf(impAfterHome, batChargeRemaining)

    return AmbientEnergyFlows(
        solarToHome = solarToHome,
        solarToBattery = solarToBattery,
        solarToGrid = solarToGrid,
        batteryToHome = batteryToHome,
        batteryToGrid = batteryToGrid,
        gridToHome = gridToHome,
        gridToBattery = gridToBattery,
        homeToEv = ev,
    )
}

/**
 * Shared typography and vertical-anchor metrics so Clock, Weather, Night Sky, and Energy
 * screensavers keep the time, date, and weather badge at the exact same scale and consistent
 * upper-center position when transitioning between modes.
 */
data class AmbientHeroMetrics(
    val topPaddingDp: Float,
    val bottomReserveDp: Float,
    val timeFontSp: Float,
    val timeLineHeightSp: Float,
    val dateFontSp: Float,
    val weatherFontSp: Float,
    val weatherIconDp: Float,
    val eyebrowFontSp: Float,
)

fun computeAmbientHeroMetrics(wide: Boolean, screenHeightDp: Float): AmbientHeroMetrics {
    val h = screenHeightDp.coerceAtLeast(320f)
    return when {
        h < 500f -> AmbientHeroMetrics(
            topPaddingDp = (h * 0.03f).coerceIn(10f, 18f),
            bottomReserveDp = 56f,
            timeFontSp = 54f,
            timeLineHeightSp = 56f,
            dateFontSp = 14f,
            weatherFontSp = 12.5f,
            weatherIconDp = 15f,
            eyebrowFontSp = 9.5f,
        )

        wide && h >= 720f -> AmbientHeroMetrics(
            topPaddingDp = (h * 0.08f).coerceIn(48f, 68f),
            bottomReserveDp = 76f,
            timeFontSp = 112f,
            timeLineHeightSp = 116f,
            dateFontSp = 20f,
            weatherFontSp = 15f,
            weatherIconDp = 19f,
            eyebrowFontSp = 11f,
        )

        wide -> AmbientHeroMetrics(
            topPaddingDp = (h * 0.075f).coerceIn(36f, 56f),
            bottomReserveDp = 72f,
            timeFontSp = 96f,
            timeLineHeightSp = 100f,
            dateFontSp = 18.5f,
            weatherFontSp = 14.5f,
            weatherIconDp = 18f,
            eyebrowFontSp = 10.5f,
        )

        else -> AmbientHeroMetrics(
            topPaddingDp = (h * 0.075f).coerceIn(44f, 72f),
            bottomReserveDp = 74f,
            timeFontSp = 86f,
            timeLineHeightSp = 90f,
            dateFontSp = 17.5f,
            weatherFontSp = 14f,
            weatherIconDp = 18f,
            eyebrowFontSp = 11f,
        )
    }
}

@Composable
private fun AmbientHeroHeader(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    primaryInk: Color,
    mutedInk: Color,
    pillBg: Color,
    pillBorder: Color,
    driftX: Dp,
    driftY: Dp,
    eyebrow: String? = null,
    eyebrowColor: Color = mutedInk.copy(alpha = 0.72f),
    eyebrowDotColor: Color? = null,
    temp: String? = null,
    rawCond: String? = null,
    cond: String? = null,
    weatherIconTint: Color? = null,
    showWeatherPill: Boolean = true,
    clockFace: String = "digital",
    wide: Boolean = false,
) {
    val weatherLabel = listOfNotNull(temp, cond).joinToString(" · ")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationX = driftX.toPx()
                translationY = driftY.toPx()
            }
            .padding(horizontal = if (wide) 36.dp else 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Fixed-height eyebrow slot keeps the clock vertical baseline identical across all modes
        Box(
            modifier = Modifier.height(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (!eyebrow.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (eyebrowDotColor != null) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(eyebrowDotColor))
                    }
                    Text(
                        eyebrow,
                        style = WcType.label.copy(
                            fontSize = metrics.eyebrowFontSp.sp,
                            letterSpacing = 1.6.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = eyebrowColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))

        if (clockFace == "analog") {
            AnalogAmbientClock(
                now = now,
                primaryInk = primaryInk,
                mutedInk = mutedInk,
                modifier = Modifier.size(if (wide) 196.dp else 160.dp),
            )
            Spacer(Modifier.height(10.dp))
        } else {
            Text(
                AMBIENT_TIME.format(now),
                style = WcType.headlineXl.copy(
                    fontSize = metrics.timeFontSp.sp,
                    lineHeight = metrics.timeLineHeightSp.sp,
                    fontWeight = FontWeight.ExtraLight,
                    letterSpacing = 2.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = primaryInk,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.height(4.dp))
        }

        Text(
            AMBIENT_DATE.format(now),
            style = WcType.headlineSm.copy(
                fontSize = metrics.dateFontSp.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = 0.5.sp,
            ),
            color = mutedInk,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (showWeatherPill && weatherLabel.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            AmbientPill(pillBg, pillBorder) {
                WxIcon(rawCond, weatherIconTint ?: Wx.color(rawCond).copy(alpha = 0.9f), metrics.weatherIconDp.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    weatherLabel,
                    style = WcType.bodySm.copy(
                        fontSize = metrics.weatherFontSp.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = primaryInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Multi-mode Ambient / Screensaver overlay for wall tablets & docked phones:
 * - **Classic Clock** (Digital / Analog / Minimal faces)
 * - **Photo Frame** (Immich album / timeline OR local Android photo folder with Ken Burns drift)
 * - **Weather Mood** (live animated atmospheric sky, clouds, sun rays, rain, snow, stars)
 * - **Live Night Sky** (real local-sidereal starfield + constellations + moon phase)
 * - **Auto Full-Screen Now Playing** (album art backdrop + playback controls + live synced lyrics)
 * - **Sunrise Alarm Glow** + **Active Shared Household Timer** indicator.
 */
@OptIn(ExperimentalLayoutApi::class)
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
) {
    val homeTimeZone = LocalHomeZone.current
    val nowMs = clockMinute()
    val now = Instant.ofEpochMilli(nowMs).atZone(homeTimeZone)
    val lateNight = now.hour >= 22 || now.hour < 6
    val primaryInk = if (lateNight) Color(0xFFDCE2EC) else Color(0xFFF3F6FB)
    val mutedInk = if (lateNight) Color(0xFF838FA4) else Color(0xFFA0AEC0)
    val pillBg = Color(0xFF0E1420).copy(alpha = 0.78f)
    val pillBorder = Color.White.copy(alpha = 0.10f)

    // Gentle animated burn-in drift every 2 minutes (±14 dp X, ±10 dp Y)
    val driftPhase = ((nowMs / 120_000L) % 6L).toInt()
    val targetDriftX = when (driftPhase) { 0 -> 0.dp; 1 -> 10.dp; 2 -> 14.dp; 3 -> 0.dp; 4 -> (-10).dp; else -> (-14).dp }
    val targetDriftY = when (driftPhase) { 0 -> 0.dp; 1 -> (-6).dp; 2 -> 6.dp; 3 -> 10.dp; 4 -> 4.dp; else -> (-8).dp }
    val driftX by animateDpAsState(targetDriftX, tween(2400, easing = FastOutSlowInEasing), label = "ambient_drift_x")
    val driftY by animateDpAsState(targetDriftY, tween(2400, easing = FastOutSlowInEasing), label = "ambient_drift_y")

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

    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val homeTitle = com.houseconsole.app.core.EntityResolver.homeName(cfg, entities).uppercase()
    val temp = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(cfg, entities)?.let { "${Math.round(it)}°" }
    val rawCond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(cfg, entities)
    val cond = rawCond?.let { Wx.label(it) }
    val x = EnergyNow(entities)
    val locked = com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)?.let { it.state == "locked" }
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
    val showNowPlayingFull = settings.autoNowPlaying && playing != null && playingTitle != null && !suppressNowPlaying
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
    var manualModeEpoch by remember { mutableStateOf(0) }
    // When Auto-Calm Morph is active, smoothly track contextual changes (rain, morning rush, midday solar, night sky)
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
    // Live Doorbell / Front-Motion Camera Pop-In on Wall Tablet Ambient (#6 + #4)
    var dismissedDoorbellAtMs by remember { mutableStateOf(0L) }
    val activeDoorbellPop = remember(entities, cfg.entities.choreography, nowMs, dismissedDoorbellAtMs) {
        com.houseconsole.app.core.ChoreographyEngine.detectDoorbellPipTrigger(cfg, entities, nowMs = nowMs)
            ?.takeIf { it.triggeredAtMs > dismissedDoorbellAtMs }
    }
    val activeNapMode = remember(cfg.entities.lifeEventModes, nowMs) {
        com.houseconsole.app.core.LifeEventModesEngine.activeModes(cfg, nowMs)
            .firstOrNull { it.kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_NAP }
    }

    val displayMode = if (showNowPlayingFull) "now_playing" else activeMode
    var hasShownInitialMode by remember { mutableStateOf(false) }
    val transitionVeil = remember { Animatable(0f) }
    LaunchedEffect(displayMode) {
        val manual = lastSwitchWasManual
        lastSwitchWasManual = false
        if (hasShownInitialMode) {
            transitionVeil.snapTo(0f)
            transitionVeil.animateTo(
                targetValue = 1f,
                animationSpec = tween(if (manual) 260 else 480, easing = FastOutSlowInEasing),
            )
            transitionVeil.animateTo(
                targetValue = 0f,
                animationSpec = tween(if (manual) 560 else 960, easing = AMBIENT_EASE_OUT),
            )
        } else {
            hasShownInitialMode = true
        }
    }

    // Anti-burn-in / image-retention: gentle vsync-synced 3.2s low-luminance vertical curtain sweep once per hour while idle
    var refreshSweepProgress by remember { mutableStateOf(-1f) }
    val sweepAnim = remember { Animatable(0f) }
    LaunchedEffect(screenHealthCare, isPreview) {
        if (!screenHealthCare || isPreview) {
            refreshSweepProgress = -1f
            return@LaunchedEffect
        }
        while (true) {
            delay(60 * 60_000L)
            sweepAnim.snapTo(0f)
            sweepAnim.animateTo(1f, tween(3_200, easing = LinearEasing)) {
                refreshSweepProgress = value
            }
            refreshSweepProgress = -1f
        }
    }
    val activeTimer = remember(timers, nowMs) {
        timers.filter { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }
            .minByOrNull { it.remainingSec(nowMs) }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF04060A))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onWake),
    ) {
        val wide = maxWidth >= 840.dp
        val heroMetrics = remember(wide, maxHeight) {
            computeAmbientHeroMetrics(wide = wide, screenHeightDp = maxHeight.value)
        }
        val zCounter = remember { floatArrayOf(0f) }

        AnimatedContent(
            targetState = displayMode,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val nextZ = ++zCounter[0]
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
                        // Crisp directional parallax glide + subtle camera focus-settle zoom
                        val dir = ambientTransitionDirection(initialState, targetState)
                        (fadeIn(tween(680, delayMillis = 80, easing = AMBIENT_EASE_OUT)) +
                            slideInHorizontally(tween(820, easing = AMBIENT_EASE_OUT)) { dir * (it * 0.085f).roundToInt() } +
                            scaleIn(tween(820, easing = AMBIENT_EASE_OUT), initialScale = 1.045f)) togetherWith
                            (fadeOut(tween(520, easing = FastOutSlowInEasing)) +
                                slideOutHorizontally(tween(620, easing = AMBIENT_EASE_OUT)) { -dir * (it * 0.055f).roundToInt() } +
                                scaleOut(tween(620, easing = AMBIENT_EASE_OUT), targetScale = 0.945f))
                    }

                    else -> {
                        // Dreamy, unhurried atmospheric cross-dissolve for automatic ambient rotations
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

                "photos" -> {
                    AmbientPhotoFrameView(
                        settings = settings,
                        now = now,
                        temp = temp,
                        rawCond = rawCond,
                        cond = cond,
                        wide = wide,
                    )
                }

                "weather" -> {
                    AmbientWeatherMoodView(
                        now = now,
                        metrics = heroMetrics,
                        rawCond = rawCond,
                        temp = temp,
                        cond = cond,
                        sunElev = sunElev,
                        driftX = driftX,
                        driftY = driftY,
                        wide = wide,
                        upcomingEvents = upcomingEvents,
                    )
                }

                "night_sky" -> {
                    AmbientNightSkyView(
                        now = now,
                        metrics = heroMetrics,
                        latDeg = homeLat,
                        lonDeg = homeLon,
                        temp = temp,
                        rawCond = rawCond,
                        cond = cond,
                        pillBg = pillBg,
                        pillBorder = pillBorder,
                        driftX = driftX,
                        driftY = driftY,
                        wide = wide,
                    )
                }

                "energy" -> {
                    AmbientEnergyView(
                        now = now,
                        metrics = heroMetrics,
                        energy = x,
                        hasData = energyAvailable,
                        tariff = cfg.entities.tariff,
                        temp = temp,
                        rawCond = rawCond,
                        cond = cond,
                        driftX = driftX,
                        driftY = driftY,
                        pillBg = pillBg,
                        pillBorder = pillBorder,
                        wide = wide,
                    )
                }

                else -> {
                    AmbientClockView(
                        settings = settings,
                        now = now,
                        metrics = heroMetrics,
                        lateNight = lateNight,
                        homeTitle = homeTitle,
                        primaryInk = primaryInk,
                        mutedInk = mutedInk,
                        pillBg = pillBg,
                        pillBorder = pillBorder,
                        driftX = driftX,
                        driftY = driftY,
                        wide = wide,
                        temp = temp,
                        rawCond = rawCond,
                        cond = cond,
                        soc = x.soc,
                        locked = locked,
                        lightsOn = lightsOn,
                        playingTitle = playingTitle,
                        upcomingEvents = upcomingEvents,
                    )
                }
            }
        }

        // Subtle radial atmospheric veil + mode-tinted light bloom during display transitions
        if (transitionVeil.value > 0.005f) {
            val v = transitionVeil.value
            val modeTint = ambientModeAccent(displayMode)
            Canvas(Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.maxDimension * 0.78f
                drawRect(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to modeTint.copy(alpha = v * 0.06f),
                            0.55f to Color(0xFF04060A).copy(alpha = v * 0.14f),
                            1.0f to Color(0xFF020409).copy(alpha = v * 0.34f),
                        ),
                        center = center,
                        radius = maxR,
                    ),
                )
            }
        }

        // Sunrise alarm pre-wake warm dawn glow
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

        // Melatonin-safe subtle warm red-shift veil during deep late-night hours (23:00–05:30)
        if (lateNight && displayMode == "night_sky") {
            Box(Modifier.fillMaxSize().background(Color(0x16450A0A)))
        }

        // Active Nap / Baby Asleep calm badge (top-left)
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
                Text(
                    "Shh · ${nap.areaName.ifBlank { "Nap" }} (${asleepMin}m)",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
            }
        }

        // #6 Live Doorbell / Front-Motion Camera Pop-In Card over Ambient
        if (activeDoorbellPop != null && proxyArt != null) {
            AmbientDoorbellPopInCard(
                trigger = activeDoorbellPop,
                proxyImage = proxyArt,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 64.dp, end = 22.dp),
                onWake = onWake,
                onDismiss = { dismissedDoorbellAtMs = activeDoorbellPop.triggeredAtMs },
            )
        }

        // Active household timer floating pill (top-right); isolate 1Hz clock to the pill itself
        activeTimer?.let { tm ->
            val pillNowMs = if (!tm.isPaused && tm.endEpochMs > 0L) clockNow() else nowMs
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 16.dp, end = 20.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1A140B).copy(alpha = 0.86f))
                    .border(1.dp, Color(0xFFF2AE30).copy(alpha = 0.5f), RoundedCornerShape(50))
                    .clickable { onOpenTimers?.invoke() ?: onWake() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Timer, null, tint = Color(0xFFF2AE30), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("${tm.label} · ${formatCountdown(tm.remainingSec(pillNowMs))}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
        }

        // Subtle quick screensaver mode switcher at bottom (only enabled modes)
        val showNowPlayingPill = settings.autoNowPlaying && playing != null && playingTitle != null
        if (onChangeMode != null && (enabledModePairs.size > 1 || (enabledModePairs.isNotEmpty() && showNowPlayingPill))) {
            val switcherBorder by animateColorAsState(
                targetValue = ambientModeAccent(displayMode).copy(alpha = 0.22f),
                animationSpec = tween(550, easing = AMBIENT_EASE_OUT),
                label = "ambient_switcher_border",
            )
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.42f))
                    .border(1.dp, switcherBorder, RoundedCornerShape(50))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Auto-Calm Morphing pill
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (autoCalmMorph && !manuallyChosen) Color(0xFF4DB6F2).copy(alpha = 0.24f) else Color.Transparent)
                        .border(1.dp, if (autoCalmMorph && !manuallyChosen) Color(0xFF4DB6F2).copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(50))
                        .clickable {
                            autoCalmMorph = true
                            manuallyChosen = false
                            suppressNowPlaying = false
                            lastSwitchWasManual = true
                            activeMode = contextualMode
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(
                        "Auto",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (autoCalmMorph && !manuallyChosen) Color.White else Color.White.copy(alpha = 0.56f),
                    )
                }
                enabledModePairs.forEach { (id, lbl) ->
                    val sel = !showNowPlayingFull && activeMode == id && (!autoCalmMorph || manuallyChosen)
                    val accent = ambientModeAccent(id)
                    val bg by animateColorAsState(
                        targetValue = if (sel) accent.copy(alpha = 0.24f) else Color.Transparent,
                        animationSpec = tween(380, easing = AMBIENT_EASE_OUT),
                        label = "ambient_pill_bg_$id",
                    )
                    val border by animateColorAsState(
                        targetValue = if (sel) accent.copy(alpha = 0.42f) else Color.Transparent,
                        animationSpec = tween(380, easing = AMBIENT_EASE_OUT),
                        label = "ambient_pill_border_$id",
                    )
                    val txtCol by animateColorAsState(
                        targetValue = if (sel) Color.White else Color.White.copy(alpha = 0.56f),
                        animationSpec = tween(320),
                        label = "ambient_pill_txt_$id",
                    )
                    val pillScale by animateFloatAsState(
                        targetValue = if (sel) 1.03f else 1f,
                        animationSpec = tween(360, easing = AMBIENT_EASE_OUT),
                        label = "ambient_pill_scale_$id",
                    )
                    Box(
                        Modifier
                            .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                            .clip(RoundedCornerShape(50))
                            .background(bg)
                            .border(1.dp, border, RoundedCornerShape(50))
                            .clickable {
                                if (displayMode != id) lastSwitchWasManual = true
                                autoCalmMorph = false
                                suppressNowPlaying = true
                                manuallyChosen = true
                                activeMode = id
                                manualModeEpoch++
                                onChangeMode(id)
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    ) {
                        Text(lbl, style = WcType.label.copy(fontSize = 10.5.sp), color = txtCol)
                    }
                }
                if (showNowPlayingPill) {
                    val npAccent = ambientModeAccent("now_playing")
                    val npBg by animateColorAsState(
                        targetValue = if (showNowPlayingFull) npAccent.copy(alpha = 0.42f) else Color.Transparent,
                        animationSpec = tween(380, easing = AMBIENT_EASE_OUT),
                        label = "ambient_pill_bg_np",
                    )
                    val npBorder by animateColorAsState(
                        targetValue = if (showNowPlayingFull) npAccent.copy(alpha = 0.55f) else Color.Transparent,
                        animationSpec = tween(380, easing = AMBIENT_EASE_OUT),
                        label = "ambient_pill_border_np",
                    )
                    val npTxt by animateColorAsState(
                        targetValue = Color.White.copy(alpha = if (showNowPlayingFull) 1f else 0.65f),
                        animationSpec = tween(320),
                        label = "ambient_pill_txt_np",
                    )
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(npBg)
                            .border(1.dp, npBorder, RoundedCornerShape(50))
                            .clickable {
                                lastSwitchWasManual = true
                                suppressNowPlaying = !suppressNowPlaying
                            }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    ) {
                        Text("Now Playing", style = WcType.label.copy(fontSize = 10.5.sp), color = npTxt)
                    }
                }
            }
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

/* -------------------------------------------------------------------------- */
/* CLASSIC CLOCK FACE (DIGITAL / ANALOG / MINIMAL)                            */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AmbientClockView(
    settings: AmbientSettings,
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    lateNight: Boolean,
    homeTitle: String,
    primaryInk: Color,
    mutedInk: Color,
    pillBg: Color,
    pillBorder: Color,
    driftX: Dp,
    driftY: Dp,
    wide: Boolean,
    temp: String?,
    rawCond: String?,
    cond: String?,
    soc: Double?,
    locked: Boolean?,
    lightsOn: Int,
    playingTitle: String?,
    upcomingEvents: List<Event>,
) {
    // Classic Clock (Digital / Analog / Minimal) with slowly drifting multi-orb ambient gradient
    val reducedClock = LocalReducedMotion.current
    val isRaining = rawCond in setOf("rainy", "pouring", "lightning-rainy")
    val bgInf = if (!reducedClock) rememberInfiniteTransition(label = "ambient_clock_bg") else null
    val zeroF = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val orb1Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(42_000, easing = LinearEasing), RepeatMode.Restart), label = "orb1") else zeroF
    val orb2Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(59_000, easing = LinearEasing), RepeatMode.Restart), label = "orb2") else zeroF
    val orb3Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(73_000, easing = LinearEasing), RepeatMode.Restart), label = "orb3") else zeroF
    val washPhase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(90_000, easing = LinearEasing), RepeatMode.Restart), label = "wash") else zeroF
    val rainAnim: androidx.compose.runtime.State<Float> = if (isRaining && bgInf != null) bgInf.animateFloat(0f, 1f, infiniteRepeatable(tween(4_000, easing = LinearEasing), RepeatMode.Restart), label = "rain") else zeroF
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val maxDim = size.maxDimension
            val a1 = orb1Phase.value.toDouble()
            val a2 = orb2Phase.value.toDouble()
            val a3 = orb3Phase.value.toDouble()
            val aw = washPhase.value.toDouble()

            // Subtle rotating directional linear wash over deep OLED black
            val washDx = (cos(aw) * w * 0.55).toFloat()
            val washDy = (sin(aw) * h * 0.55).toFloat()
            val washColors = if (lateNight) {
                listOf(Color(0xFF071124), Color(0xFF04060A), Color(0xFF080D1C))
            } else {
                listOf(Color(0xFF0A1730), Color(0xFF050811), Color(0xFF0A1822))
            }
            drawRect(
                brush = Brush.linearGradient(
                    colors = washColors,
                    start = Offset(w * 0.5f - washDx, h * 0.5f - washDy),
                    end = Offset(w * 0.5f + washDx, h * 0.5f + washDy),
                ),
            )

            // Three soft overlapping gradient orbs drifting along coprime Lissajous paths
            val orb1Col = if (lateNight) Color(0xFF1E3A8A) else Color(0xFF2155DB)
            val orb2Col = if (lateNight) Color(0xFF4C1D95) else Color(0xFF7C3AED)
            val orb3Col = if (lateNight) Color(0xFF115E59) else Color(0xFF4DB6F2)

            val c1 = Offset(
                w * (0.50f + 0.34f * cos(a1).toFloat() + 0.08f * sin(2.0 * a1).toFloat()),
                h * (0.48f + 0.32f * sin(a1 + 0.9).toFloat()),
            )
            val r1 = maxDim * (0.60f + 0.06f * sin(a1).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orb1Col.copy(alpha = if (lateNight) 0.16f else 0.24f),
                        orb1Col.copy(alpha = if (lateNight) 0.05f else 0.08f),
                        Color.Transparent,
                    ),
                    center = c1,
                    radius = r1,
                ),
                radius = r1,
                center = c1,
            )

            val c2 = Offset(
                w * (0.50f + 0.36f * sin(a2 + 2.1).toFloat()),
                h * (0.50f + 0.34f * cos(a2).toFloat() + 0.07f * cos(2.0 * a2).toFloat()),
            )
            val r2 = maxDim * (0.56f + 0.06f * cos(a2).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orb2Col.copy(alpha = if (lateNight) 0.12f else 0.18f),
                        orb2Col.copy(alpha = if (lateNight) 0.04f else 0.06f),
                        Color.Transparent,
                    ),
                    center = c2,
                    radius = r2,
                ),
                radius = r2,
                center = c2,
            )

            val c3 = Offset(
                w * (0.50f + 0.32f * cos(a3 + 4.0).toFloat() - 0.07f * cos(2.0 * a3).toFloat()),
                h * (0.52f + 0.30f * sin(a3 + 1.7).toFloat()),
            )
            val r3 = maxDim * (0.52f + 0.05f * sin(a3 + 0.5).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        orb3Col.copy(alpha = if (lateNight) 0.11f else 0.16f),
                        orb3Col.copy(alpha = if (lateNight) 0.03f else 0.05f),
                        Color.Transparent,
                    ),
                    center = c3,
                    radius = r3,
                ),
                radius = r3,
                center = c3,
            )

            if (isRaining) {
                val rainPhase = rainAnim.value
                val dropColor = Color(0xFF649EFF).copy(alpha = if (lateNight) 0.14f else 0.22f)
                for (i in 0 until 24) {
                    val xFrac = ((i * 37 + 13) % 100) / 100f
                    val yFrac = (((i * 23) / 100f) + rainPhase * (1f + (i % 3) * 0.25f)) % 1f
                    val x0 = w * xFrac
                    val y0 = h * yFrac
                    drawLine(dropColor, Offset(x0, y0), Offset(x0 - 4f, y0 + 22f), strokeWidth = 1.6f)
                }
            }
        }

        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = primaryInk,
                mutedInk = mutedInk,
                pillBg = pillBg,
                pillBorder = pillBorder,
                driftX = driftX,
                driftY = driftY,
                eyebrow = if (settings.clockFace != "minimal") homeTitle else null,
                temp = temp,
                rawCond = rawCond,
                cond = cond,
                showWeatherPill = settings.clockFace != "minimal",
                clockFace = settings.clockFace,
                wide = wide,
            )

            if (settings.clockFace != "minimal") {
                val hasSecondaryPills = soc != null || locked != null || lightsOn > 0 || playingTitle != null
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationX = driftX.toPx()
                            translationY = driftY.toPx()
                        }
                        .padding(horizontal = if (wide) 36.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (hasSecondaryPills) {
                        Spacer(Modifier.height(18.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            soc?.let { pct ->
                                AmbientPill(pillBg, pillBorder) {
                                    MdiIcon("battery-high", Color(0xFF2FD494).copy(alpha = 0.9f), Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("${Math.round(pct)}%", style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = primaryInk)
                                }
                            }
                            if (locked != null) {
                                val lockCol = if (locked) Color(0xFF2FD494) else WcTokens.Amber
                                AmbientPill(pillBg, pillBorder) {
                                    MdiIcon(if (locked) "lock" else "lock-open-variant", lockCol.copy(alpha = 0.9f), Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (locked) "Locked" else "Unlocked", style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = if (locked) primaryInk else WcTokens.Amber)
                                }
                            }
                            if (lightsOn > 0) {
                                AmbientPill(pillBg, pillBorder) {
                                    MdiIcon("lightbulb-group", WcTokens.Amber.copy(alpha = 0.9f), Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("$lightsOn lights on", style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = primaryInk)
                                }
                            }
                            if (playingTitle != null) {
                                AmbientPill(pillBg, pillBorder) {
                                    MdiIcon("music-note", Color(0xFFEC6E8A).copy(alpha = 0.9f), Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(playingTitle, style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = primaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    if (upcomingEvents.isNotEmpty()) {
                        Spacer(Modifier.height(20.dp))
                        val today = now.toLocalDate()
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            upcomingEvents.forEach { ev ->
                                val evDay = ev.start.toLocalDate()
                                val dayWord = when (evDay) {
                                    today -> "Today"
                                    today.plusDays(1) -> "Tomorrow"
                                    else -> DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH).format(evDay)
                                }
                                val whenStr = if (ev.allDay) "$dayWord · All day" else "$dayWord · ${AMBIENT_EVT_TIME.format(ev.start).lowercase()}"
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(pillBg)
                                        .border(1.dp, pillBorder, RoundedCornerShape(50))
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(7.dp).clip(CircleShape).background(ev.cal.color))
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        "$whenStr  ·  ${ev.summary}",
                                        style = WcType.bodySm.copy(fontSize = 13.5.sp),
                                        color = mutedInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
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

/* -------------------------------------------------------------------------- */
/* ANALOG CLOCK FACE                                                          */
/* -------------------------------------------------------------------------- */

@Composable
private fun AnalogAmbientClock(now: ZonedDateTime, primaryInk: Color, mutedInk: Color, modifier: Modifier) {
    val liveNow = Instant.ofEpochMilli(clockNow()).atZone(LocalHomeZone.current)
    Canvas(modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.46f
        drawCircle(color = mutedInk.copy(alpha = 0.25f), radius = r, center = Offset(cx, cy), style = Stroke(width = 2.dp.toPx()))
        for (i in 0 until 12) {
            val ang = (i * 30.0 - 90.0) * PI / 180.0
            val inner = if (i % 3 == 0) r * 0.80f else r * 0.88f
            val outer = r * 0.94f
            drawLine(
                color = if (i % 3 == 0) primaryInk.copy(alpha = 0.85f) else mutedInk.copy(alpha = 0.45f),
                start = Offset(cx + cos(ang).toFloat() * inner, cy + sin(ang).toFloat() * inner),
                end = Offset(cx + cos(ang).toFloat() * outer, cy + sin(ang).toFloat() * outer),
                strokeWidth = if (i % 3 == 0) 2.6.dp.toPx() else 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        val hourAng = (((liveNow.hour % 12) + liveNow.minute / 60.0) * 30.0 - 90.0) * PI / 180.0
        val minAng = ((liveNow.minute + liveNow.second / 60.0) * 6.0 - 90.0) * PI / 180.0
        val secAng = (liveNow.second * 6.0 - 90.0) * PI / 180.0
        drawLine(primaryInk, Offset(cx, cy), Offset(cx + cos(hourAng).toFloat() * r * 0.52f, cy + sin(hourAng).toFloat() * r * 0.52f), 4.5.dp.toPx(), StrokeCap.Round)
        drawLine(primaryInk.copy(alpha = 0.9f), Offset(cx, cy), Offset(cx + cos(minAng).toFloat() * r * 0.74f, cy + sin(minAng).toFloat() * r * 0.74f), 2.8.dp.toPx(), StrokeCap.Round)
        drawCircle(Color(0xFF4DB6F2), 4.dp.toPx(), Offset(cx + cos(secAng).toFloat() * r * 0.84f, cy + sin(secAng).toFloat() * r * 0.84f))
        drawCircle(primaryInk, 4.5.dp.toPx(), Offset(cx, cy))
    }
}

/* -------------------------------------------------------------------------- */
/* PHOTO FRAME SCREENSAVER (IMMICH + LOCAL FOLDER)                            */
/* -------------------------------------------------------------------------- */

@Composable
private fun AmbientPhotoFrameView(
    settings: AmbientSettings,
    now: ZonedDateTime,
    temp: String?,
    rawCond: String?,
    cond: String?,
    wide: Boolean,
) {
    val ctx = LocalContext.current
    var photoIds by remember(settings.immichUrl, settings.immichAlbumId, settings.localPhotoTreeUri) { mutableStateOf<List<String>>(emptyList()) }
    var currentIndex by remember { mutableIntStateOf(0) }
    var currentBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var photoHint by remember { mutableStateOf<String?>(null) }

    val immichOk = settings.immichUrl.isNotBlank() && settings.immichApiKey.isNotBlank()
    val localOk = settings.localPhotoTreeUri.isNotBlank()

    LaunchedEffect(settings.immichUrl, settings.immichApiKey, settings.immichAlbumId, settings.localPhotoTreeUri) {
        photoIds = emptyList()
        currentIndex = 0
        photoHint = null
        if (immichOk) {
            val fetched = fetchImmichAssetIds(settings.immichUrl, settings.immichApiKey, settings.immichAlbumId)
            if (fetched.isNotEmpty()) {
                photoIds = fetched.shuffled()
            } else {
                photoHint = "Couldn't load Immich photos — check URL, API key & album in Settings"
            }
        } else if (localOk) {
            val uris = listLocalTreeImages(ctx, settings.localPhotoTreeUri)
            if (uris.isNotEmpty()) photoIds = uris.shuffled()
            else photoHint = "No photos found in selected folder"
        } else {
            photoHint = "Configure an Immich server or local photo folder in Settings → Ambient"
        }
    }

    LaunchedEffect(photoIds, settings.photoIntervalSec) {
        if (photoIds.isEmpty()) return@LaunchedEffect
        val waitMs = settings.photoIntervalSec.coerceIn(10, 300) * 1000L
        while (true) {
            val id = photoIds[currentIndex % photoIds.size]
            val bmp = if (immichOk) {
                loadImmichThumbnail(settings.immichUrl, settings.immichApiKey, id)
            } else {
                loadLocalImage(ctx, id)
            }
            if (bmp != null) currentBitmap = bmp
            delay(waitMs)
            currentIndex = (currentIndex + 1) % photoIds.size
        }
    }

    // Subtle Ken Burns drift + diagonal pan (respects reduced motion)
    val reducedMotion = LocalReducedMotion.current
    val kbScale: Float
    val kbPanX: Float
    val kbPanY: Float
    if (reducedMotion) {
        kbScale = 1.0f; kbPanX = 0f; kbPanY = 0f
    } else {
        val inf = rememberInfiniteTransition(label = "ken_burns")
        kbScale = inf.animateFloat(
            initialValue = 1.04f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(tween(24_000, easing = LinearEasing), RepeatMode.Reverse),
            label = "kb_scale",
        ).value
        val panSign = if (currentIndex % 2 == 0) 1f else -1f
        val panFrac = inf.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(28_000, easing = Motion.EaseBreath), RepeatMode.Reverse),
            label = "kb_pan",
        ).value
        kbPanX = panFrac * panSign * 18f
        kbPanY = panFrac * -panSign * 10f
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF06080D))) {
        Crossfade(targetState = currentBitmap, animationSpec = tween(1200, easing = Motion.EaseOut), label = "photo_xfade") { bmp ->
            if (bmp != null) {
                Image(
                    bmp,
                    contentDescription = "Photo Frame",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = kbScale
                        scaleY = kbScale
                        translationX = kbPanX.dp.toPx()
                        translationY = kbPanY.dp.toPx()
                    },
                )
            }
        }
        // Bottom gradient scrim for crisp corner clock readability
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.15f), Color.Transparent, Color.Black.copy(alpha = 0.68f))),
            ),
        )
        if (photoHint != null && currentBitmap == null) {
            Text(
                photoHint!!,
                style = WcType.bodySm,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
            )
        }
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 32.dp, bottom = 74.dp),
        ) {
            Text(
                AMBIENT_TIME.format(now),
                style = WcType.headlineXl.copy(fontSize = if (wide) 82.sp else 58.sp, fontWeight = FontWeight.Light, fontFeatureSettings = "tnum"),
                color = Color.White,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(AMBIENT_DATE.format(now), style = WcType.body.copy(fontSize = 16.sp), color = Color.White.copy(alpha = 0.85f))
                if (temp != null) {
                    Text("·", color = Color.White.copy(alpha = 0.5f))
                    WxIcon(rawCond, Color.White, 18.dp)
                    Text(listOfNotNull(temp, cond).joinToString(" "), style = WcType.body.copy(fontSize = 15.sp), color = Color.White.copy(alpha = 0.9f))
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* WEATHER MOOD ANIMATED SCREENSAVER                                          */
/* -------------------------------------------------------------------------- */

@Composable
private fun AmbientWeatherMoodView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    rawCond: String?,
    temp: String?,
    cond: String?,
    sunElev: Double,
    driftX: Dp,
    driftY: Dp,
    wide: Boolean,
    upcomingEvents: List<Event>,
) {
    val wxReduced = LocalReducedMotion.current
    val inf = if (!wxReduced) rememberInfiniteTransition(label = "wx_mood") else null
    val anim = if (inf != null) inf.animateFloat(0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart), label = "wx_phase").value else 0f
    val skyDrift = if (inf != null) inf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(52_000, easing = LinearEasing), RepeatMode.Restart), label = "wx_sky_drift") else remember { androidx.compose.runtime.mutableFloatStateOf(0f) }

    val isNight = sunElev < -3.0
    val isTwilight = sunElev in -3.0..8.0
    val isRain = rawCond in setOf("rainy", "pouring", "lightning-rainy")
    val isSnow = rawCond in setOf("snowy", "snowy-rainy", "hail")
    val isCloudy = rawCond in setOf("cloudy", "partlycloudy", "fog", "windy")

    val skyColors = when {
        isRain -> listOf(Color(0xFF0E1726), Color(0xFF1E2D45), Color(0xFF0B111C))
        isNight -> listOf(Color(0xFF050A18), Color(0xFF0F1D3A), Color(0xFF070C17))
        isTwilight -> listOf(Color(0xFF1D234A), Color(0xFF8C4256), Color(0xFFE07A47))
        isCloudy -> listOf(Color(0xFF283A52), Color(0xFF475F7A), Color(0xFF1E2B3D))
        else -> listOf(Color(0xFF0C3B7A), Color(0xFF1E6FB8), Color(0xFF3FA0D8))
    }

    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val d = skyDrift.value.toDouble()
            // Slowly swaying sky gradient angle + gentle atmospheric glow orbs
            val tiltX = (sin(d) * size.width * 0.28).toFloat()
            drawRect(
                brush = Brush.linearGradient(
                    colors = skyColors,
                    start = Offset(size.width * 0.5f - tiltX, 0f),
                    end = Offset(size.width * 0.5f + tiltX, size.height),
                ),
            )
            val atmCenter = Offset(
                size.width * (0.50f + 0.34f * cos(d + 1.2).toFloat()),
                size.height * (0.42f + 0.26f * sin(d).toFloat()),
            )
            val atmCol = when {
                isTwilight -> Color(0xFFF2AE30)
                isNight -> Color(0xFF588DFF)
                isRain -> Color(0xFF4DB6F2)
                else -> Color(0xFF7DD3FC)
            }
            val atmR = size.maxDimension * 0.56f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(atmCol.copy(alpha = if (isNight) 0.14f else 0.20f), Color.Transparent),
                    atmCenter,
                    atmR,
                ),
                radius = atmR,
                center = atmCenter,
            )
            // Sun glow / Moon glow (gently breathing & swaying)
            if (!isRain && !isNight) {
                val sunCenter = Offset(
                    size.width * (0.76f + 0.08f * cos(d).toFloat()),
                    size.height * ((if (isTwilight) 0.56f else 0.22f) + 0.05f * sin(d).toFloat()),
                )
                val glow = if (isTwilight) Color(0xFFFFB74D) else Color(0xFFFFF3C4)
                val sunR = size.minDimension * (0.42f + 0.04f * sin(d).toFloat())
                drawCircle(
                    brush = Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0.14f), Color.Transparent), sunCenter, sunR),
                    radius = sunR,
                    center = sunCenter,
                )
            }
            if (isNight && !isRain) {
                for (i in 0 until 45) {
                    val sx = ((i * 73 + 19) % 100) / 100f * size.width
                    val sy = ((i * 41 + 11) % 68) / 100f * size.height
                    val twinkle = 0.35f + 0.55f * absSin((anim * 2f + i * 0.17f) * PI)
                    drawCircle(Color.White.copy(alpha = twinkle), radius = if (i % 5 == 0) 2.2f else 1.3f, center = Offset(sx, sy))
                }
            }
            if (isCloudy || isRain) {
                for (i in 0 until 5) {
                    val cx = (((i * 0.24f) + anim * (0.14f + i * 0.03f)) % 1.3f - 0.15f) * size.width
                    val cy = (0.14f + (i % 3) * 0.13f) * size.height
                    val r = size.minDimension * (0.16f + (i % 2) * 0.06f)
                    drawCircle(
                        brush = Brush.radialGradient(listOf(Color.White.copy(alpha = if (isRain) 0.10f else 0.18f), Color.Transparent), Offset(cx, cy), r),
                        radius = r,
                        center = Offset(cx, cy),
                    )
                }
            }
            if (isRain) {
                val drop = Color(0xFF93C5FD).copy(alpha = 0.42f)
                for (i in 0 until 48) {
                    val x = ((i * 31 + 7) % 100) / 100f * size.width
                    val y = (((i * 19) % 100) / 100f + anim * (3.0f + (i % 3) * 0.6f)) % 1f * size.height
                    drawLine(drop, Offset(x, y), Offset(x - 6f, y + 28f), strokeWidth = 1.8f, cap = StrokeCap.Round)
                }
            }
            if (isSnow) {
                for (i in 0 until 36) {
                    val baseX = ((i * 43 + 5) % 100) / 100f * size.width
                    val sway = sin((anim * 2f * PI + i).toDouble()).toFloat() * 14f
                    val y = (((i * 29) % 100) / 100f + anim * (1.2f + (i % 3) * 0.2f)) % 1f * size.height
                    drawCircle(Color.White.copy(alpha = 0.62f), radius = 2.5f + (i % 3), center = Offset(baseX + sway, y))
                }
            }
        }

        val weatherEyebrow = when {
            isRain -> "RAINY SKY"
            isSnow -> "SNOWFALL"
            isNight -> "CLEAR NIGHT"
            isTwilight -> "TWILIGHT"
            isCloudy -> "OVERCAST SKY"
            else -> "LIVE WEATHER"
        }
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = Color.White,
                mutedInk = Color.White.copy(alpha = 0.84f),
                pillBg = Color.Black.copy(alpha = 0.28f),
                pillBorder = Color.White.copy(alpha = 0.18f),
                driftX = driftX,
                driftY = driftY,
                eyebrow = weatherEyebrow,
                eyebrowColor = Color.White.copy(alpha = 0.72f),
                temp = temp,
                rawCond = rawCond,
                cond = cond ?: "Weather",
                weatherIconTint = Color.White,
                showWeatherPill = true,
                wide = wide,
            )
            if (upcomingEvents.isNotEmpty()) {
                Spacer(Modifier.height(22.dp))
                Column(
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = driftX.toPx()
                            translationY = driftY.toPx()
                        }
                        .padding(horizontal = if (wide) 36.dp else 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    upcomingEvents.forEach { ev ->
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.Black.copy(alpha = 0.26f))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(ev.cal.color))
                            Spacer(Modifier.width(9.dp))
                            Text(
                                "${ev.summary} · ${if (ev.allDay) "All day" else AMBIENT_EVT_TIME.format(ev.start).lowercase()}",
                                style = WcType.bodySm.copy(fontSize = 13.5.sp),
                                color = Color.White.copy(alpha = 0.86f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* LIVE NIGHT SKY (EXACT OVERHEAD STARS, PLANETS, MOON & ROTATING LABELS)     */
/* -------------------------------------------------------------------------- */

@Composable
private fun AmbientNightSkyView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    latDeg: Double,
    lonDeg: Double,
    temp: String?,
    rawCond: String?,
    cond: String?,
    pillBg: Color,
    pillBorder: Color,
    driftX: Dp,
    driftY: Dp,
    wide: Boolean,
) {
    val skyReduced = LocalReducedMotion.current
    val phase = if (!skyReduced) rememberInfiniteTransition(label = "sky_twinkle").animateFloat(0f, 1f, infiniteRepeatable(tween(7500, easing = LinearEasing), RepeatMode.Restart), label = "twinkle").value else 0.5f

    // Smooth ~15fps wall clock for gentle 2.6s label fade-in / fade-out and slow rolling star-name rotation
    var animNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeLabels by remember { mutableStateOf<List<NightSkyEngine.ActiveSkyLabel>>(emptyList()) }
    val scheduler = remember { NightSkyEngine.SkyLabelScheduler() }
    val density = LocalDensity.current.density

    // Exact Local Sidereal Time, Moon & Planet ephemeris for the current second above the house
    val epochSec = now.toInstant().epochSecond.toDouble()
    val jd = NightSkyEngine.julianDate(epochSec)
    val lstDeg = NightSkyEngine.localSiderealDegrees(jd, lonDeg)
    val moonEph = remember(epochSec.toLong() / 60L) { NightSkyEngine.moonPosition(jd) }
    val planetsEph = remember(epochSec.toLong() / 300L) { NightSkyEngine.planetPositions(jd) }

    // Summary for the shared hero eyebrow (depends only on sky ephemeris, independent of dome pixel bounds)
    val skySummary = remember(epochSec.toLong() / 60L, latDeg, lonDeg, moonEph, planetsEph) {
        val visibleStars = NightSkyEngine.BRIGHT_STARS.count { s ->
            NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg).altDeg > 0.5
        }
        val visiblePlanetNames = planetsEph.mapNotNull { p ->
            val hz = NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg)
            if (hz.altDeg > 1.0) p.name else null
        }
        val moonUp = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg).altDeg > 0.5
        val extras = buildList {
            add("$visibleStars stars overhead")
            if (visiblePlanetNames.isNotEmpty()) add(visiblePlanetNames.joinToString(", "))
            add(if (moonUp) "${moonEph.phaseName} up" else moonEph.phaseName)
        }
        "LIVE SKY · ${extras.joinToString(" · ")}"
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), Color(0xFF061024), Color(0xFF0A162E)))),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = Color(0xFFE6EEFF),
                mutedInk = Color(0xFF9D9B95),
                pillBg = pillBg,
                pillBorder = pillBorder,
                driftX = driftX,
                driftY = driftY,
                eyebrow = skySummary,
                eyebrowColor = Color(0xFF9D9B95).copy(alpha = 0.72f),
                temp = temp,
                rawCond = rawCond,
                cond = cond,
                showWeatherPill = temp != null,
                wide = wide,
            )

            Spacer(Modifier.height(if (metrics.timeFontSp <= 56f) 4.dp else if (wide) 8.dp else 10.dp))

            BoxWithConstraints(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                val canvasW = constraints.maxWidth.toFloat()
                val canvasH = constraints.maxHeight.toFloat()
                val cx = canvasW / 2f
                val cy = canvasH / 2f
                val skyR = (minOf(canvasW, canvasH) * 0.5f - 24f * density).coerceAtLeast(64f * density)

        // Project all real J2000 bright stars, planets, and Moon overhead (looking UP: N top, E left, S bottom, W right)
        val projectedStars = remember(epochSec.toLong() / 15L, latDeg, lonDeg, cx, cy, skyR) {
            buildList {
                for (s in NightSkyEngine.BRIGHT_STARS) {
                    val hz = NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg)
                    if (hz.altDeg <= 0.5) continue
                    val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                    add(
                        NightSkyEngine.ProjectedBody(
                            id = "star:${s.name}",
                            name = s.name,
                            subtitle = s.constellation,
                            x = pt.x,
                            y = pt.y,
                            altDeg = hz.altDeg,
                            azDeg = hz.azDeg,
                            mag = s.mag,
                            tintArgb = s.tintArgb,
                        ),
                    )
                }
            }
        }

        val projectedPlanets = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            planetsEph.mapNotNull { p ->
                val hz = NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= 1.0) return@mapNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                NightSkyEngine.ProjectedBody(
                    id = "planet:${p.name}",
                    name = p.name,
                    subtitle = "Planet",
                    x = pt.x,
                    y = pt.y,
                    altDeg = hz.altDeg,
                    azDeg = hz.azDeg,
                    mag = p.mag,
                    tintArgb = p.tintArgb,
                    isPlanet = true,
                )
            }
        }

        val projectedMoon = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            val hz = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg)
            if (hz.altDeg <= 0.5) null else {
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                NightSkyEngine.ProjectedBody(
                    id = "moon",
                    name = "Moon",
                    subtitle = moonEph.phaseName,
                    x = pt.x,
                    y = pt.y,
                    altDeg = hz.altDeg,
                    azDeg = hz.azDeg,
                    mag = -12.0f,
                    tintArgb = 0xFFFFF4CCL,
                    isMoon = true,
                )
            }
        }

        val allLabelable = remember(projectedStars, projectedPlanets, projectedMoon) {
            buildList {
                addAll(projectedStars)
                addAll(projectedPlanets)
                projectedMoon?.let { add(it) }
            }
        }

        // BoxWithConstraints is already bounded below the hero header and above the bottom switcher bar
        val excludedRects = emptyList<NightSkyEngine.SkyRect>()

        LaunchedEffect(allLabelable, cx, cy, skyR, canvasW, canvasH, density, wide) {
            val maxVis = if (wide) 5 else 4
            var prevNames: Set<String> = emptySet()
            var steadyUntilMs = 0L
            while (true) {
                val tNow = System.currentTimeMillis()
                animNowMs = tNow
                val next = scheduler.update(
                    nowMs = tNow,
                    bodies = allLabelable,
                    cx = cx,
                    cy = cy,
                    skyR = skyR,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    density = density,
                    maxVisible = maxVis,
                    excludedRects = excludedRects,
                )
                val nextNames = next.map { it.name }.toSet()
                if (nextNames != prevNames) {
                    prevNames = nextNames
                    steadyUntilMs = tNow + 1_200L
                }
                activeLabels = next
                // Recompose fast only while labels are actively crossfading; drop to 1 Hz when steady!
                delay(if (tNow < steadyUntilMs) 66L else 1_000L)
            }
        }

        val highlightedNames = remember(activeLabels) { activeLabels.map { it.name }.toSet() }
        val starByName = remember(projectedStars) { projectedStars.associateBy { it.name } }

        val milkyWayPts = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            NightSkyEngine.MILKY_WAY_EQUATOR.mapNotNull { g ->
                val hz = NightSkyEngine.equatorialToHorizontal(g.raHours, g.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= -4.0) return@mapNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg.coerceAtLeast(0.0), hz.azDeg, cx, cy, skyR)
                Triple(pt.x, pt.y, g.intensity * (hz.altDeg.coerceIn(0.0, 22.0) / 22.0).toFloat())
            }
        }

        val bgFieldPts = remember(epochSec.toLong() / 30L, latDeg, lonDeg, cx, cy, skyR) {
            NightSkyEngine.BACKGROUND_SPHERE_STARS.mapIndexedNotNull { idx, d ->
                val hz = NightSkyEngine.equatorialToHorizontal(d.raHours, d.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= 1.0) return@mapIndexedNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                Triple(Offset(pt.x, pt.y), d.mag, idx)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            // Subtle dome ambient depth
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF0E1D3A).copy(alpha = 0.55f), Color(0xFF050B18).copy(alpha = 0.35f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = skyR * 1.04f,
                ),
                radius = skyR * 1.04f,
                center = Offset(cx, cy),
            )

            // Live Milky Way band projected from the real IAU J2000 Galactic Equator
            val mwRadius = skyR * 0.24f
            for ((mx, my, intensity) in milkyWayPts) {
                if (intensity <= 0.02f) continue
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF6B8DD6).copy(alpha = 0.095f * intensity), Color.Transparent),
                        center = Offset(mx, my),
                        radius = mwRadius,
                    ),
                    radius = mwRadius,
                    center = Offset(mx, my),
                )
            }

            // Horizon ring (0° alt), subtle 45° altitude guide, and tiny zenith dot (directly overhead)
            drawCircle(Color.White.copy(alpha = 0.10f), skyR, Offset(cx, cy), style = Stroke(1.dp.toPx()))
            drawCircle(
                color = Color.White.copy(alpha = 0.045f),
                radius = skyR * 0.5f,
                center = Offset(cx, cy),
                style = Stroke(0.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))),
            )
            drawCircle(Color.White.copy(alpha = 0.16f), 1.6.dp.toPx(), Offset(cx, cy))

            // Real J2000 faint background sphere stars (rotating authentically with Earth's sidereal time)
            for ((pt, mag, idx) in bgFieldPts) {
                val tw = 0.18f + 0.38f * absSin((phase * 2f + idx * 0.19f) * PI)
                val r = if (mag < 3.7f) 1.35f else 0.9f
                drawCircle(Color(0xFFD6E4FF).copy(alpha = tw), radius = r, center = pt)
            }

            // Constellation lines (subtly brightened when one of their stars is spotlighted)
            for ((a, b) in NightSkyEngine.CONSTELLATION_EDGES) {
                val pa = starByName[a] ?: continue
                val pb = starByName[b] ?: continue
                val lit = a in highlightedNames || b in highlightedNames
                drawLine(
                    color = Color(0xFF93C5FD).copy(alpha = if (lit) 0.34f else 0.16f),
                    start = Offset(pa.x, pa.y),
                    end = Offset(pb.x, pb.y),
                    strokeWidth = (if (lit) 1.15f else 0.85f).dp.toPx(),
                )
            }

            // Real bright catalog stars at their exact current Alt/Az positions
            for (s in projectedStars) {
                val pt = Offset(s.x, s.y)
                val tint = Color(s.tintArgb)
                val sizePx = ((2.9f - s.mag).coerceIn(0.85f, 4.3f)) * (0.95f + 0.25f * density).coerceAtMost(1.75f)
                val tw = 0.78f + 0.22f * absSin((phase * 2f + s.azDeg * 0.03) * PI)
                drawCircle(tint.copy(alpha = tw * 0.24f), radius = sizePx * 2.9f, center = pt)
                if (s.mag < 0.7f) {
                    val spike = sizePx * 3.1f
                    drawLine(tint.copy(alpha = tw * 0.30f), Offset(pt.x - spike, pt.y), Offset(pt.x + spike, pt.y), strokeWidth = 0.9f)
                    drawLine(tint.copy(alpha = tw * 0.30f), Offset(pt.x, pt.y - spike), Offset(pt.x, pt.y + spike), strokeWidth = 0.9f)
                }
                drawCircle(tint.copy(alpha = tw), radius = sizePx, center = pt)
            }

            // Live naked-eye planets currently above the horizon
            for (p in projectedPlanets) {
                val pt = Offset(p.x, p.y)
                val tint = Color(p.tintArgb)
                val pr = (3.4f + (-p.mag).coerceIn(0f, 3f) * 0.55f) * (density * 0.45f).coerceAtLeast(1f)
                drawCircle(tint.copy(alpha = 0.26f), radius = pr * 2.8f, center = pt)
                drawCircle(tint, radius = pr, center = pt)
                if (p.name == "Saturn") {
                    drawLine(
                        tint.copy(alpha = 0.78f),
                        Offset(pt.x - pr * 2.1f, pt.y + pr * 0.55f),
                        Offset(pt.x + pr * 2.1f, pt.y - pr * 0.55f),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Live Moon rendered at its exact real sky position when above the horizon
            projectedMoon?.let { m ->
                val mc = Offset(m.x, m.y)
                val mr = 10.5.dp.toPx()
                drawCircle(Color(0xFFFFF6D6).copy(alpha = 0.20f), mr * 2.3f, mc)
                drawCircle(Color(0xFFFFF4CC), mr, mc)
                val distFromNew = if (moonEph.phase <= 0.5) moonEph.phase else (1.0 - moonEph.phase)
                if (distFromNew < 0.46) {
                    val shift = (distFromNew * 2.0).toFloat() * mr * 1.9f
                    val dir = if (moonEph.phase <= 0.5) -1f else 1f
                    drawCircle(Color(0xFF061024), mr * 0.98f, Offset(mc.x + dir * shift, mc.y))
                }
            }

            // Subtle highlight rings + hairline leader ticks for the currently rotating star names
            for (lbl in activeLabels) {
                val a = lbl.alphaAt(animNowMs, scheduler.fadeMs)
                if (a <= 0.01f) continue
                val tint = Color(lbl.tintArgb)
                val sc = Offset(lbl.starX, lbl.starY)
                drawCircle(tint.copy(alpha = 0.42f * a), radius = 7.5.dp.toPx(), center = sc, style = Stroke(1.dp.toPx()))

                // Connect star halo cleanly to the nearest point on the label box
                val nearestX = lbl.starX.coerceIn(lbl.rect.left, lbl.rect.right)
                val nearestY = lbl.starY.coerceIn(lbl.rect.top, lbl.rect.bottom)
                val dx = nearestX - lbl.starX
                val dy = nearestY - lbl.starY
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 9f * density) {
                    val startPad = 8f * density / dist
                    val endPad = 3f * density / dist
                    val sx = lbl.starX + dx * startPad
                    val sy = lbl.starY + dy * startPad
                    val ex = nearestX - dx * endPad
                    val ey = nearestY - dy * endPad
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f * a),
                        start = Offset(sx, sy),
                        end = Offset(ex, ey),
                        strokeWidth = 0.85.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // Looking-up cardinal markers around the horizon dome (North top, East left, South bottom, West right)
        val cardOffset = skyR + 14f * density
        val cardinals = listOf(
            Triple("N", cx, cy - cardOffset),
            Triple("E", cx - cardOffset, cy),
            Triple("S", cx, cy + cardOffset),
            Triple("W", cx + cardOffset, cy),
        )
        cardinals.forEach { (dir, px, py) ->
            if (px in 6f..(canvasW - 6f) && py in 6f..(canvasH - 6f)) {
                Text(
                    dir,
                    style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
                    color = Color(0xFF9D9B95).copy(alpha = 0.55f),
                    modifier = Modifier.offset {
                        IntOffset((px - 5f * density).kotlinRound(), (py - 7f * density).kotlinRound())
                    },
                )
            }
        }

        // Slowly rotating, anti-clumped, zero-overlap star & planet names
        val labelShadow = remember { Shadow(Color(0xE602050D), Offset(0f, 1.5f), blurRadius = 6f) }
        activeLabels.forEach { lbl ->
            val a = lbl.alphaAt(animNowMs, scheduler.fadeMs)
            if (a > 0.01f) {
                Column(
                    Modifier
                        .offset { IntOffset(lbl.rect.left.kotlinRound(), lbl.rect.top.kotlinRound()) }
                        .graphicsLayer { alpha = a },
                ) {
                    Text(
                        lbl.name,
                        style = WcType.bodySm.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 14.sp,
                            shadow = labelShadow,
                        ),
                        color = Color(lbl.tintArgb).copy(alpha = 0.96f),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        lbl.subtitle,
                        style = WcType.label.copy(
                            fontSize = 9.5.sp,
                            letterSpacing = 0.4.sp,
                            lineHeight = 11.sp,
                            shadow = labelShadow,
                        ),
                        color = Color(0xFFA8B9D6).copy(alpha = 0.72f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
            }
        }
    }
}

private fun Float.kotlinRound(): Int = kotlin.math.round(this).toInt()

/* -------------------------------------------------------------------------- */
/* LIVE ENERGY FLOW AMBIENT SCREENSAVER (SOLAR · BATTERY · GRID · HOME · EV)  */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AmbientEnergyView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    energy: EnergyNow,
    hasData: Boolean,
    tariff: com.houseconsole.app.core.TariffConfig,
    temp: String?,
    rawCond: String?,
    cond: String?,
    driftX: Dp,
    driftY: Dp,
    pillBg: Color,
    pillBorder: Color,
    wide: Boolean,
) {
    val enReduced = LocalReducedMotion.current
    val enInf = if (!enReduced) rememberInfiniteTransition(label = "ambient_energy") else null
    val breathe = if (enInf != null) enInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(11_000, easing = LinearEasing), RepeatMode.Restart), label = "energy_breathe").value else 0f
    val auraDrift = if (enInf != null) enInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(42_000, easing = LinearEasing), RepeatMode.Restart), label = "energy_aura_drift").value else 0f

    val solar = (energy.solarKw ?: 0.0).coerceAtLeast(0.0)
    val load = (energy.loadKw ?: 0.0).coerceAtLeast(0.0)
    val batKw = energy.batteryKw ?: 0.0
    val imp = (energy.importKw ?: 0.0).coerceAtLeast(0.0)
    val exp = (energy.exportKw ?: 0.0).coerceAtLeast(0.0)
    val evLive = energy.primaryEv?.takeIf { it.atHome && ((it.kw ?: 0.0) > 0.08 || it.charging.equals("charging", true) || it.cable.equals("on", true) || it.cable.equals("connected", true)) }
    val evKw = if (evLive != null && evLive.charging.equals("charging", true)) (energy.carKw ?: evLive.kw ?: 0.0).coerceAtLeast(0.0) else 0.0
    val showEvNode = evLive != null

    val flows = remember(solar, load, batKw, imp, exp, evKw) {
        computeAmbientEnergyFlows(
            solarKw = solar,
            loadKw = load,
            batteryKw = batKw,
            importKw = imp,
            exportKw = exp,
            carKw = evKw,
        )
    }
    val conduitAnimator = remember { EnergyConduitAnimator() }
    var conduitFrameTick by remember { mutableLongStateOf(0L) }
    val latestFlows = rememberUpdatedState(flows)
    val hasActiveFlows = flows.solarToHome > 0.05 ||
        flows.solarToBattery > 0.05 ||
        flows.solarToGrid > 0.05 ||
        flows.batteryToHome > 0.05 ||
        flows.batteryToGrid > 0.05 ||
        flows.gridToHome > 0.05 ||
        flows.gridToBattery > 0.05 ||
        flows.homeToEv > 0.05
    LaunchedEffect(hasData, hasActiveFlows, enReduced, latestFlows.value) {
        if (!hasData) return@LaunchedEffect
        if (enReduced || !hasActiveFlows) {
            conduitAnimator.snapToSteady(latestFlows.value)
            conduitFrameTick++
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    conduitAnimator.step(dt, latestFlows.value)
                    conduitFrameTick = frameNanos
                }
                lastNanos = frameNanos
            }
        }
    }
    val homeZone = LocalHomeZone.current
    val headline = remember(energy) { energyHeadline(energy) }
    val outlook = remember(energy, homeZone) { batteryOutlook(energy, homeZone) }
    val tariffPeriod = remember(tariff, now.hour) {
        if (tariff.enabled || tariff.importWindows.isNotEmpty()) {
            com.houseconsole.app.core.TariffCalculator.currentPeriod(tariff, now.hour)
        } else null
    }
    val isFreePower = tariffPeriod != null && tariffPeriod.ratePerKwh <= 0.0001

    val colSolar = Color(0xFFF2AE30)
    val colBat = when {
        batKw > 0.08 -> Color(0xFF2FD494)
        batKw < -0.08 -> Color(0xFF2BC4B2)
        (energy.soc ?: 50.0) <= 15.0 -> Color(0xFFF2AE30)
        else -> Color(0xFF34D399)
    }
    val colHome = Color(0xFF649EFF)
    val colGrid = when {
        exp > 0.08 -> Color(0xFF9387F7)
        imp > 0.08 -> Color(0xFF4DB6F2)
        else -> Color(0xFF63625D)
    }
    val colEv = Color(0xFFEC6E8A)

    // Smoothly shift ambient mood tint according to what is currently powering the home
    val primaryAura by animateColorAsState(
        targetValue = when {
            !hasData -> Color(0xFF2FD494)
            isFreePower -> Color(0xFF2FD494)
            solar > 0.35 && solar >= load * 0.7 -> colSolar
            exp > 0.25 -> Color(0xFF9387F7)
            batKw < -0.1 -> Color(0xFF14B8A6)
            batKw > 0.1 -> Color(0xFF2FD494)
            imp > 0.2 -> Color(0xFF4DB6F2)
            else -> colHome
        },
        animationSpec = tween(1600, easing = FastOutSlowInEasing),
        label = "energy_primary_aura",
    )
    val secondaryAura by animateColorAsState(
        targetValue = when {
            solar > 0.35 -> Color(0xFF2FD494)
            exp > 0.25 -> colSolar
            else -> Color(0xFF588DFF)
        },
        animationSpec = tween(1600, easing = FastOutSlowInEasing),
        label = "energy_secondary_aura",
    )
    val animatedSoc by animateFloatAsState(
        targetValue = ((energy.soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f),
        animationSpec = tween(900, easing = FastOutSlowInEasing),
        label = "energy_soc_arc",
    )

    Box(Modifier.fillMaxSize().background(Color(0xFF03060C))) {
        // 1. Slow breathing OLED atmospheric energy backdrop
        Canvas(Modifier.fillMaxSize()) {
            val d = auraDrift.toDouble()
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF040812), Color(0xFF060D1A), Color(0xFF03050A)),
                ),
            )
            val c1 = Offset(
                size.width * (0.50f + 0.22f * cos(d).toFloat()),
                size.height * (0.34f + 0.10f * sin(d * 0.8).toFloat()),
            )
            val r1 = size.maxDimension * (0.58f + 0.04f * sin(breathe.toDouble()).toFloat())
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(primaryAura.copy(alpha = 0.18f), primaryAura.copy(alpha = 0.05f), Color.Transparent),
                    center = c1,
                    radius = r1,
                ),
                radius = r1,
                center = c1,
            )
            val c2 = Offset(
                size.width * (0.50f - 0.24f * sin(d * 0.7).toFloat()),
                size.height * (0.64f + 0.09f * cos(d).toFloat()),
            )
            val r2 = size.maxDimension * 0.46f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(secondaryAura.copy(alpha = 0.12f), Color.Transparent),
                    center = c2,
                    radius = r2,
                ),
                radius = r2,
                center = c2,
            )
        }

        // 2. Unified Hero Header (matching Clock / Weather / Sky size & position) + Live Energy Stage
        val tariffAccent = when {
            tariffPeriod == null -> null
            isFreePower -> Color(0xFF2FD494)
            tariffPeriod.isPeak -> Color(0xFFF2AE30)
            tariffPeriod.isOffPeak -> Color(0xFF4DB6F2)
            else -> Color(0xFF9D9B95)
        }
        val energyEyebrow = when {
            tariffPeriod == null -> "LIVE ENERGY"
            isFreePower -> "FREE POWER"
            else -> "${tariffPeriod.label.uppercase()} · ${tariff.currencySymbol}${String.format(Locale.US, "%.2f", tariffPeriod.ratePerKwh)}"
        }
        val energyEyebrowDot = tariffAccent ?: Color(0xFF2FD494)
        val energyEyebrowText = if (isFreePower) Color(0xFF4ADE80) else Color(0xFF9D9B95).copy(alpha = 0.78f)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = Color(0xFFF3F6FB),
                mutedInk = Color(0xFFA0AEC0),
                pillBg = pillBg,
                pillBorder = pillBorder,
                driftX = driftX,
                driftY = driftY,
                eyebrow = energyEyebrow,
                eyebrowColor = energyEyebrowText,
                eyebrowDotColor = energyEyebrowDot,
                temp = temp,
                rawCond = rawCond,
                cond = cond,
                showWeatherPill = temp != null,
                wide = wide,
            )

            Spacer(Modifier.height(if (metrics.timeFontSp <= 56f) 4.dp else if (wide) 8.dp else 10.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer {
                        translationX = driftX.toPx() * 0.65f
                        translationY = driftY.toPx() * 0.65f
                    }
                    .padding(horizontal = if (wide) 36.dp else 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            if (!hasData) {
                // Graceful placeholder when energy sensors haven't been mapped yet
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Box(
                            Modifier
                                .size(78.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF2FD494).copy(alpha = 0.12f))
                                .border(1.5.dp, Color(0xFF2FD494).copy(alpha = 0.42f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Bolt, null, tint = Color(0xFF2FD494), modifier = Modifier.size(34.dp))
                        }
                        Text(
                            "Energy Flow Ambient",
                            style = WcType.headlineSm.copy(fontWeight = FontWeight.Light),
                            color = Color(0xFFF1F5F9),
                        )
                        Text(
                            "Map solar, battery, grid or home load sensors in Settings → Connection & Home to animate live power flow here.",
                            style = WcType.bodySm,
                            color = Color(0xFF9D9B95),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                // Centerpiece: Live Animated Orbital Energy Constellation
                BoxWithConstraints(
                    modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                ) {
                    val density = LocalDensity.current.density
                    val wPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val hPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val wideLandscape = wPx > hPx * 1.50f

                    val nodeDiameterDp: Dp
                    val homeDiameterDp: Dp
                    val nodeRadiusPx: Float
                    val homeRadiusPx: Float
                    val cx = wPx * 0.5f
                    val cy: Float
                    val rx: Float
                    val ryTop: Float
                    val ryBot: Float
                    val pHome: Offset
                    val pSolar: Offset
                    val pBat: Offset
                    val pGrid: Offset
                    val pEv: Offset

                    if (wideLandscape) {
                        // Wide landscape 2-wing hub (Solar + Battery on left -> Home center -> Grid + EV on right)
                        val calc = com.houseconsole.app.core.AmbientLayoutCalculator.computeEnergyNodeBounds(hPx / density)
                        nodeDiameterDp = calc.nodeDiameterDp.dp
                        homeDiameterDp = calc.homeDiameterDp.dp
                        nodeRadiusPx = (nodeDiameterDp.value * density) * 0.5f
                        homeRadiusPx = (homeDiameterDp.value * density) * 0.5f
                        cy = hPx * 0.5f
                        val wingX = minOf(wPx * 0.31f, hPx * 1.25f)
                            .coerceAtLeast(homeRadiusPx + nodeRadiusPx + 24f * density)
                            .coerceAtMost((wPx * 0.5f - nodeRadiusPx - 12f * density).coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.5f))
                        val wingY = calc.wingYDp * density
                        rx = wingX
                        ryTop = wingY
                        ryBot = wingY
                        pHome = Offset(cx, cy)
                        pSolar = Offset(cx - wingX, cy - wingY)
                        pBat = Offset(cx - wingX, cy + wingY)
                        pGrid = Offset(cx + wingX, if (showEvNode) cy - wingY else cy)
                        pEv = Offset(cx + wingX, cy + wingY)
                    } else {
                        // Portrait / compact orbital diamond (Solar top, Battery left, Home center, Grid right, EV bottom)
                        val scale = (minOf(wPx, hPx) / (if (showEvNode) 375f else 280f) / density).coerceIn(0.74f, 1.0f)
                        nodeDiameterDp = ((if (wide) 104f else 86f) * scale).dp
                        homeDiameterDp = ((if (wide) 120f else 98f) * scale).dp
                        nodeRadiusPx = (nodeDiameterDp.value * density) * 0.5f
                        homeRadiusPx = (homeDiameterDp.value * density) * 0.5f
                        cy = hPx * (if (showEvNode) 0.50f else 0.54f)
                        rx = (if (wide) minOf(wPx * 0.30f, hPx * 0.58f) else wPx * 0.35f)
                            .coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.85f)
                            .coerceAtMost(wPx * 0.5f - nodeRadiusPx - 10f * density)
                        ryTop = (if (wide) hPx * 0.34f else hPx * 0.32f)
                            .coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.85f)
                            .coerceAtMost((cy - nodeRadiusPx - 6f * density).coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.6f))
                        ryBot = (if (wide) hPx * 0.34f else hPx * 0.31f)
                            .coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.85f)
                            .coerceAtMost(((hPx - cy) - nodeRadiusPx - 6f * density).coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.6f))
                        pHome = Offset(cx, cy)
                        pSolar = Offset(cx, cy - ryTop)
                        pBat = Offset(cx - rx, cy)
                        pGrid = Offset(cx + rx, cy)
                        pEv = Offset(cx, cy + ryBot)
                    }

                    Canvas(Modifier.fillMaxSize()) {
                        // Read frame tick strictly inside draw scope so only Canvas invalidates per frame
                        val activeFrame = conduitFrameTick
                        val pulse = 0.5f + 0.5f * sin(breathe.toDouble()).toFloat()

                        // Subtle orbital constellation guide ring around central Home hub
                        val guideR = if (wideLandscape) minOf(rx * 0.68f, hPx * 0.42f) else minOf(rx, ryTop)
                        drawCircle(
                            color = Color.White.copy(alpha = 0.045f),
                            radius = guideR,
                            center = pHome,
                            style = Stroke(
                                width = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 9.dp.toPx())),
                            ),
                        )
                        // Soft breathing halo around Home hub
                        val homeHaloR = homeRadiusPx * (1.42f + 0.08f * pulse)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(headline.tone.copy(alpha = 0.22f), Color.Transparent),
                                center = pHome,
                                radius = homeHaloR,
                            ),
                            radius = homeHaloR,
                            center = pHome,
                        )
                        // Solar corona scaled by live solar output
                        if (solar > 0.05) {
                            val sunBoost = (solar / 6.0).toFloat().coerceIn(0.25f, 1.0f)
                            val sunHaloR = nodeRadiusPx * (1.45f + 0.25f * sunBoost + 0.06f * pulse)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(colSolar.copy(alpha = 0.28f * sunBoost), Color.Transparent),
                                    center = pSolar,
                                    radius = sunHaloR,
                                ),
                                radius = sunHaloR,
                                center = pSolar,
                            )
                        }

                        // Helper to draw a stateful cubic Bezier power conduit that grows outward
                        // from source -> destination on start, and drains in-flight photons & line
                        // cleanly into the destination on stop.
                        fun drawConduit(
                            id: EnergyConduitId,
                            from: Offset,
                            to: Offset,
                            ctrl1: Offset,
                            ctrl2: Offset,
                            startCol: Color,
                            endCol: Color,
                            drawDormantGuide: Boolean = true,
                        ) {
                            if (activeFrame < 0L) return
                            if (drawDormantGuide) {
                                val guidePath = Path().apply {
                                    moveTo(from.x, from.y)
                                    cubicTo(ctrl1.x, ctrl1.y, ctrl2.x, ctrl2.y, to.x, to.y)
                                }
                                drawPath(
                                    path = guidePath,
                                    color = Color.White.copy(alpha = 0.065f),
                                    style = Stroke(
                                        width = 1.1.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 7.dp.toPx())),
                                    ),
                                )
                            }

                            val ch = conduitAnimator.channel(id)
                            if (!ch.hasVisibleState) return

                            val lineBrush = Brush.linearGradient(
                                colors = listOf(startCol, endCol),
                                start = from,
                                end = to,
                            )

                            // 1. Draw each active or draining Bezier segment [tailT .. headT] via exact de Casteljau split
                            for (seg in ch.segments) {
                                val span = seg.headT - seg.tailT
                                if (span <= 0.002f) continue
                                val sub = sliceCubicBezier(from, ctrl1, ctrl2, to, seg.tailT, seg.headT)
                                val subPath = Path().apply {
                                    moveTo(sub.p0.x, sub.p0.y)
                                    cubicTo(sub.c1.x, sub.c1.y, sub.c2.x, sub.c2.y, sub.p3.x, sub.p3.y)
                                }
                                val intensity = seg.intensity
                                val coreW = (1.5f + 2.5f * intensity).dp.toPx()
                                val glowW = coreW * 3.4f
                                val glowAlpha = 0.14f + 0.12f * intensity
                                drawPath(
                                    path = subPath,
                                    brush = Brush.linearGradient(
                                        colors = listOf(startCol.copy(alpha = glowAlpha), endCol.copy(alpha = glowAlpha)),
                                        start = from,
                                        end = to,
                                    ),
                                    style = Stroke(width = glowW, cap = StrokeCap.Round),
                                )
                                drawPath(
                                    path = subPath,
                                    brush = lineBrush,
                                    style = Stroke(width = coreW, cap = StrokeCap.Round),
                                )
                                // Soft luminous leading tip while the conduit is growing out toward the destination
                                if (seg.headT < 0.995f) {
                                    val tipCol = lerpColor(startCol, endCol, seg.headT)
                                    val tipR = coreW * 2.1f
                                    drawCircle(tipCol.copy(alpha = 0.34f), radius = tipR, center = sub.p3)
                                }
                            }

                            // 2. Crisp terminal contact pins at source (t = 0) & destination (t = 1)
                            val pinR = 2.6.dp.toPx()
                            val srcPin = ch.sourcePinAlpha()
                            if (srcPin > 0.01f) {
                                drawCircle(startCol.copy(alpha = 0.45f * srcPin), radius = pinR * 1.9f, center = from)
                                drawCircle(startCol.copy(alpha = srcPin), radius = pinR, center = from)
                            }
                            val dstPin = ch.destPinAlpha()
                            if (dstPin > 0.01f) {
                                drawCircle(endCol.copy(alpha = 0.45f * dstPin), radius = pinR * 1.9f, center = to)
                                drawCircle(endCol.copy(alpha = dstPin), radius = pinR, center = to)
                            }

                            // 3. In-flight luminous comet-tail photons (skipped when Reduced/Still motion is active)
                            if (!enReduced) for (p in ch.particles) {
                                val headR = (2.6f + 1.8f * p.intensity).dp.toPx()
                                val trailStep = (0.014f + 0.012f * p.intensity).coerceAtMost(0.024f)
                                var minTrailT = 0f
                                for (seg in ch.segments) {
                                    if (p.t >= seg.tailT - 0.03f && p.t <= seg.headT + 0.03f) {
                                        minTrailT = seg.tailT
                                        break
                                    }
                                }
                                for (step in 3 downTo 0) {
                                    val tt = (p.t - step * trailStep).coerceIn(minTrailT, 1f)
                                    val pt = cubicBezierPoint(from, ctrl1, ctrl2, to, tt)
                                    val col = lerpColor(startCol, endCol, tt)
                                    val fade = (1f - step * 0.24f)
                                    val edgeFade = (minOf(tt, 1f - tt) * 8f).coerceIn(0f, 1f)
                                    val a = fade * edgeFade
                                    if (a <= 0.01f) continue
                                    if (step == 0) {
                                        drawCircle(col.copy(alpha = 0.36f * a), radius = headR * 2.4f, center = pt)
                                        drawCircle(Color.White.copy(alpha = 0.94f * a), radius = headR * 0.72f, center = pt)
                                    } else {
                                        drawCircle(col.copy(alpha = 0.55f * a), radius = headR * (0.82f - step * 0.16f), center = pt)
                                    }
                                }
                            }
                        }

                        // Orthogonal-tangent cubic Bezier helper between two 12/3/6/9 o'clock ports
                        fun drawCardinalCurve(
                            id: EnergyConduitId,
                            fromCenter: Offset,
                            fromR: Float,
                            fromPort: CardinalPort,
                            toCenter: Offset,
                            toR: Float,
                            toPort: CardinalPort,
                            startCol: Color,
                            endCol: Color,
                            drawDormantGuide: Boolean = true,
                        ) {
                            val from = cardinalPortOffset(fromCenter, fromR, fromPort)
                            val to = cardinalPortOffset(toCenter, toR, toPort)
                            val fromHoriz = fromPort == CardinalPort.LEFT_9 || fromPort == CardinalPort.RIGHT_3
                            val toHoriz = toPort == CardinalPort.LEFT_9 || toPort == CardinalPort.RIGHT_3
                            val (c1, c2) = when {
                                // 90° quarter-ellipse bend (horizontal -> vertical, e.g. 9->12, 3->12, 3->6)
                                fromHoriz && !toHoriz -> {
                                    val k = 0.552f
                                    val dySign = if (toPort == CardinalPort.TOP_12) -1f else 1f
                                    val dy = kotlin.math.abs(to.y - from.y).coerceAtLeast(18f * density)
                                    Offset(from.x + (to.x - from.x) * k, from.y) to
                                        Offset(to.x, to.y + dySign * dy * k)
                                }
                                // 90° quarter-ellipse bend (vertical -> horizontal, e.g. 6->3, 6->9)
                                !fromHoriz && toHoriz -> {
                                    val k = 0.552f
                                    val dySign = if (fromPort == CardinalPort.BOTTOM_6) 1f else -1f
                                    val dy = kotlin.math.abs(to.y - from.y).coerceAtLeast(18f * density)
                                    Offset(from.x, from.y + dySign * dy * k) to
                                        Offset(to.x + (from.x - to.x) * k, to.y)
                                }
                                // Horizontal S-curve or straight horizontal spine (3<->9)
                                fromHoriz && toHoriz -> {
                                    val midX = (from.x + to.x) * 0.5f
                                    Offset(midX, from.y) to Offset(midX, to.y)
                                }
                                // Vertical straight spine (6->12 or 12->6)
                                else -> {
                                    val midY = (from.y + to.y) * 0.5f
                                    Offset(from.x, midY) to Offset(to.x, midY)
                                }
                            }
                            drawConduit(id, from, to, c1, c2, startCol, endCol, drawDormantGuide)
                        }

                        if (wideLandscape) {
                            // Wide 2-wing conduits — all attached strictly at 12, 3, 6, or 9 o'clock
                            // Solar (3 o'clock) -> Home (9 o'clock)
                            drawCardinalCurve(EnergyConduitId.SOLAR_HOME, pSolar, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, colSolar, colHome)
                            // Solar (6 o'clock) -> Battery (12 o'clock)
                            drawCardinalCurve(EnergyConduitId.SOLAR_BATTERY, pSolar, nodeRadiusPx, CardinalPort.BOTTOM_6, pBat, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF2FD494))
                            // Solar (3 o'clock) -> Grid (9 o'clock when EV shown, else 12 o'clock)
                            drawCardinalCurve(
                                EnergyConduitId.SOLAR_GRID,
                                pSolar,
                                nodeRadiusPx,
                                CardinalPort.RIGHT_3,
                                pGrid,
                                nodeRadiusPx,
                                if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.TOP_12,
                                colSolar,
                                Color(0xFF9387F7),
                            )
                            // Battery (3 o'clock) -> Home (9 o'clock)
                            drawCardinalCurve(EnergyConduitId.BATTERY_HOME, pBat, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, Color(0xFF2BC4B2), colHome)
                            // Grid (9 o'clock) -> Home (3 o'clock)
                            drawCardinalCurve(EnergyConduitId.GRID_HOME, pGrid, nodeRadiusPx, CardinalPort.LEFT_9, pHome, homeRadiusPx, CardinalPort.RIGHT_3, Color(0xFF4DB6F2), colHome)
                            // Grid -> Battery (Free Power / grid charging — stays rendered until in-flight drain finishes)
                            if (flows.gridToBattery > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.GRID_BATTERY)) {
                                drawCardinalCurve(
                                    EnergyConduitId.GRID_BATTERY,
                                    pGrid,
                                    nodeRadiusPx,
                                    if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.BOTTOM_6,
                                    pBat,
                                    nodeRadiusPx,
                                    CardinalPort.RIGHT_3,
                                    Color(0xFF4DB6F2),
                                    Color(0xFF2FD494),
                                    drawDormantGuide = false,
                                )
                            }
                            // Battery -> Grid (battery export — stays rendered until in-flight drain finishes)
                            if (flows.batteryToGrid > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.BATTERY_GRID)) {
                                drawCardinalCurve(
                                    EnergyConduitId.BATTERY_GRID,
                                    pBat,
                                    nodeRadiusPx,
                                    CardinalPort.RIGHT_3,
                                    pGrid,
                                    nodeRadiusPx,
                                    if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.BOTTOM_6,
                                    Color(0xFF2BC4B2),
                                    Color(0xFF9387F7),
                                    drawDormantGuide = false,
                                )
                            }
                            // Home (3 o'clock) -> EV (9 o'clock)
                            if (showEvNode) {
                                drawCardinalCurve(EnergyConduitId.HOME_EV, pHome, homeRadiusPx, CardinalPort.RIGHT_3, pEv, nodeRadiusPx, CardinalPort.LEFT_9, colHome, colEv)
                            }
                        } else {
                            // Portrait / square diamond — all attached strictly at 12, 3, 6, or 9 o'clock
                            // Solar (6 o'clock) -> Home (12 o'clock)
                            drawCardinalCurve(EnergyConduitId.SOLAR_HOME, pSolar, nodeRadiusPx, CardinalPort.BOTTOM_6, pHome, homeRadiusPx, CardinalPort.TOP_12, colSolar, colHome)
                            // Solar (9 o'clock) -> Battery (12 o'clock)
                            drawCardinalCurve(EnergyConduitId.SOLAR_BATTERY, pSolar, nodeRadiusPx, CardinalPort.LEFT_9, pBat, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF2FD494))
                            // Solar (3 o'clock) -> Grid (12 o'clock)
                            drawCardinalCurve(EnergyConduitId.SOLAR_GRID, pSolar, nodeRadiusPx, CardinalPort.RIGHT_3, pGrid, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF9387F7))
                            // Battery (3 o'clock) -> Home (9 o'clock)
                            drawCardinalCurve(EnergyConduitId.BATTERY_HOME, pBat, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, Color(0xFF2BC4B2), colHome)
                            // Grid (9 o'clock) -> Home (3 o'clock)
                            drawCardinalCurve(EnergyConduitId.GRID_HOME, pGrid, nodeRadiusPx, CardinalPort.LEFT_9, pHome, homeRadiusPx, CardinalPort.RIGHT_3, Color(0xFF4DB6F2), colHome)

                            // Grid (6 o'clock) <-> Battery (6 o'clock) smooth vertical-tangent U-arch below Home
                            val gSix = cardinalPortOffset(pGrid, nodeRadiusPx, CardinalPort.BOTTOM_6)
                            val bSix = cardinalPortOffset(pBat, nodeRadiusPx, CardinalPort.BOTTOM_6)
                            val archDipY = if (showEvNode) {
                                val gapY = ((pHome.y + homeRadiusPx) + (pEv.y - nodeRadiusPx)) * 0.5f
                                ((gapY - 0.25f * gSix.y) / 0.75f).coerceAtLeast(gSix.y + 18f * density)
                            } else {
                                (gSix.y + ryTop * 0.78f).coerceAtMost(hPx - 8f * density)
                            }
                            if (flows.gridToBattery > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.GRID_BATTERY)) {
                                drawConduit(
                                    id = EnergyConduitId.GRID_BATTERY,
                                    from = gSix,
                                    to = bSix,
                                    ctrl1 = Offset(gSix.x, archDipY),
                                    ctrl2 = Offset(bSix.x, archDipY),
                                    startCol = Color(0xFF4DB6F2),
                                    endCol = Color(0xFF2FD494),
                                    drawDormantGuide = false,
                                )
                            }
                            if (flows.batteryToGrid > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.BATTERY_GRID)) {
                                drawConduit(
                                    id = EnergyConduitId.BATTERY_GRID,
                                    from = bSix,
                                    to = gSix,
                                    ctrl1 = Offset(bSix.x, archDipY),
                                    ctrl2 = Offset(gSix.x, archDipY),
                                    startCol = Color(0xFF2BC4B2),
                                    endCol = Color(0xFF9387F7),
                                    drawDormantGuide = false,
                                )
                            }
                            // Home (6 o'clock) -> EV (12 o'clock)
                            if (showEvNode) {
                                drawCardinalCurve(EnergyConduitId.HOME_EV, pHome, homeRadiusPx, CardinalPort.BOTTOM_6, pEv, nodeRadiusPx, CardinalPort.TOP_12, colHome, colEv)
                            }
                        }
                    }

                    // Helper to position an orbital node cleanly centered at an Offset
                    @Composable
                    fun OrbitalNode(
                        center: Offset,
                        diameter: Dp,
                        accent: Color,
                        icon: ImageVector,
                        label: String,
                        primary: String,
                        secondary: String?,
                        ringFraction: Float? = null,
                        active: Boolean = true,
                    ) {
                        val halfPx = (diameter.value * density) * 0.5f
                        val animatedRing by animateFloatAsState(
                            targetValue = (ringFraction ?: 0f).coerceIn(0f, 1f),
                            animationSpec = Motion.SpringSettle,
                            label = "orbital_ring_${label}",
                        )
                        Box(
                            modifier = Modifier
                                .offset { IntOffset((center.x - halfPx).kotlinRound(), (center.y - halfPx).kotlinRound()) }
                                .size(diameter),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                val pad = 3.dp.toPx()
                                val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            Color(0xFF0E1626).copy(alpha = 0.94f),
                                            Color(0xFF070C16).copy(alpha = 0.96f),
                                        ),
                                    ),
                                )
                                drawCircle(
                                    color = if (active) accent.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.10f),
                                    style = Stroke(width = 1.4.dp.toPx()),
                                )
                                if (ringFraction != null) {
                                    // Track ring
                                    drawArc(
                                        color = Color.White.copy(alpha = 0.08f),
                                        startAngle = -90f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        topLeft = Offset(pad, pad),
                                        size = arcSize,
                                        style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    // Live fill arc (e.g. Battery SoC or EV SoC)
                                    drawArc(
                                        color = accent,
                                        startAngle = -90f,
                                        sweepAngle = 360f * animatedRing.coerceIn(0.02f, 1f),
                                        useCenter = false,
                                        topLeft = Offset(pad, pad),
                                        size = arcSize,
                                        style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                }
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(horizontal = if (diameter < 64.dp) 4.dp else 8.dp),
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = label,
                                    tint = if (active) accent else Color(0xFF63625D),
                                    modifier = Modifier.size(
                                        when {
                                            diameter >= 110.dp -> 22.dp
                                            diameter >= 72.dp -> 17.dp
                                            else -> 13.dp
                                        },
                                    ),
                                )
                                Spacer(Modifier.height(if (diameter < 64.dp) 1.dp else 2.dp))
                                Text(
                                    if (diameter < 72.dp) primary.replace(" kW", "k").replace(" W", "W") else primary,
                                    style = WcType.headlineSm.copy(
                                        fontSize = when {
                                            diameter >= 120.dp -> 21.sp
                                            diameter >= 100.dp -> 18.sp
                                            diameter >= 72.dp -> 14.5.sp
                                            else -> 10.sp
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = (-0.4).sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = Color(0xFFF4F5F7),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Clip,
                                )
                                if (diameter >= 58.dp) {
                                    if (!secondary.isNullOrBlank()) {
                                        Text(
                                            secondary,
                                            style = WcType.label.copy(fontSize = if (diameter < 72.dp) 7.5.sp else if (wide) 10.sp else 9.sp),
                                            color = if (active) accent.copy(alpha = 0.92f) else Color(0xFF63625D),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    } else {
                                        Text(
                                            label.uppercase(),
                                            style = WcType.label.copy(fontSize = if (diameter < 72.dp) 7.5.sp else if (wide) 9.5.sp else 8.5.sp, letterSpacing = 0.8.sp),
                                            color = Color(0xFF9D9B95),
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Top: Solar Node
                    OrbitalNode(
                        center = pSolar,
                        diameter = nodeDiameterDp,
                        accent = colSolar,
                        icon = if (solar > 0.05) Icons.Filled.WbSunny else Icons.Filled.SolarPower,
                        label = "Solar",
                        primary = if (solar > 0.01) powerText(solar) else "0 W",
                        secondary = if (solar > 0.05) "SOLAR" else energy.dSolar?.let { String.format(Locale.US, "%.1f kWh", it) } ?: "SOLAR",
                        active = solar > 0.05,
                    )

                    // Center: Home Hub
                    OrbitalNode(
                        center = pHome,
                        diameter = homeDiameterDp,
                        accent = colHome,
                        icon = Icons.Filled.Home,
                        label = "Home",
                        primary = powerText(energy.loadKw),
                        secondary = "HOME LOAD",
                        active = load > 0.05,
                    )

                    // Left: Battery Node with live SoC radial gauge
                    val batPrimary = energy.soc?.let { "${it.roundToInt()}%" } ?: powerText(energy.batteryKw)
                    val batSub = when {
                        batKw > 0.08 -> "+${powerText(batKw)}"
                        batKw < -0.08 -> "-${powerText(batKw)}"
                        energy.soc != null -> "HOLDING"
                        else -> "BATTERY"
                    }
                    OrbitalNode(
                        center = pBat,
                        diameter = nodeDiameterDp,
                        accent = colBat,
                        icon = if (batKw > 0.08) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
                        label = "Battery",
                        primary = batPrimary,
                        secondary = batSub,
                        ringFraction = if (energy.soc != null) animatedSoc else null,
                        active = energy.soc != null || kotlin.math.abs(batKw) > 0.05,
                    )

                    // Right: Grid Node
                    val gridPrimary = when {
                        exp > 0.05 -> powerText(exp)
                        imp > 0.05 -> powerText(imp)
                        else -> "0 W"
                    }
                    val gridSub = when {
                        exp > 0.05 -> "EXPORT"
                        imp > 0.05 -> "IMPORT"
                        else -> "GRID IDLE"
                    }
                    OrbitalNode(
                        center = pGrid,
                        diameter = nodeDiameterDp,
                        accent = colGrid,
                        icon = Icons.Filled.ElectricalServices,
                        label = "Grid",
                        primary = gridPrimary,
                        secondary = gridSub,
                        active = exp > 0.05 || imp > 0.05,
                    )

                    // Optional Bottom: EV Node when parked at home & plugged in / charging
                    if (evLive != null) {
                        val evRing = evLive.battery?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
                        val evPrim = if (evKw > 0.08) powerText(evKw) else evLive.battery?.let { "${it.roundToInt()}%" } ?: "Plugged"
                        val evSub = if (evKw > 0.08) {
                            evLive.battery?.let { "${it.roundToInt()}% · ${evLive.name}" } ?: evLive.name
                        } else {
                            evLive.name
                        }
                        OrbitalNode(
                            center = pEv,
                            diameter = nodeDiameterDp,
                            accent = colEv,
                            icon = Icons.Filled.ElectricCar,
                            label = evLive.name,
                            primary = evPrim,
                            secondary = evSub,
                            ringFraction = evRing,
                            active = evKw > 0.08,
                        )
                    }
                }

                // Semantic energy headline + battery outlook line
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier.padding(horizontal = 12.dp),
                ) {
                    Text(
                        headline.title,
                        style = WcType.body.copy(
                            fontSize = if (wide) 18.sp else 15.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = Color(0xFFF1F5F9),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subParts = listOfNotNull(
                        headline.detail.takeIf { it.isNotBlank() },
                        outlook.first.takeIf { it.isNotBlank() && it != "—" }?.let { "Battery: $it" },
                    )
                    if (subParts.isNotEmpty()) {
                        Text(
                            subParts.joinToString(" · "),
                            style = WcType.bodySm.copy(fontSize = if (wide) 13.sp else 11.5.sp),
                            color = Color(0xFF9D9B95),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(Modifier.height(if (metrics.timeFontSp <= 56f) 6.dp else if (wide) 14.dp else 10.dp))

                // Bottom daily telemetry pills (Solar Today, Home Today, Self-Powered, Grid Export/Import, Stored)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    energy.dSolar?.let { ds ->
                        val rem = energy.forecastRemaining?.takeIf { it > 0.2 }?.let { String.format(Locale.US, " (+%.1f left)", it) }.orEmpty()
                        AmbientEnergyStatPill(
                            label = "Solar",
                            value = "${String.format(Locale.US, "%.1f", ds)} kWh$rem",
                            accent = colSolar,
                            bg = pillBg,
                            border = pillBorder,
                        )
                    }
                    energy.dLoad?.let { dl ->
                        AmbientEnergyStatPill(
                            label = "Home",
                            value = "${String.format(Locale.US, "%.1f", dl)} kWh",
                            accent = colHome,
                            bg = pillBg,
                            border = pillBorder,
                        )
                    }
                    energy.selfPowered?.let { sp ->
                        AmbientEnergyStatPill(
                            label = "Today",
                            value = "$sp% self-powered",
                            accent = Color(0xFF2FD494),
                            bg = pillBg,
                            border = pillBorder,
                        )
                    }
                    if (energy.dExport != null || energy.dImport != null) {
                        val parts = listOfNotNull(
                            energy.dExport?.let { "↑ ${String.format(Locale.US, "%.1f", it)}" },
                            energy.dImport?.let { "↓ ${String.format(Locale.US, "%.1f", it)}" },
                        )
                        AmbientEnergyStatPill(
                            label = "Grid",
                            value = "${parts.joinToString(" · ")} kWh",
                            accent = if ((energy.dExport ?: 0.0) >= (energy.dImport ?: 0.0)) Color(0xFF9387F7) else Color(0xFF4DB6F2),
                            bg = pillBg,
                            border = pillBorder,
                        )
                    }
                    energy.stored?.let { st ->
                        AmbientEnergyStatPill(
                            label = "Stored",
                            value = "${String.format(Locale.US, "%.1f", st)} kWh",
                            accent = colBat,
                            bg = pillBg,
                            border = pillBorder,
                        )
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun AmbientEnergyStatPill(
    label: String,
    value: String,
    accent: Color,
    bg: Color,
    border: Color,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Text(label, style = WcType.label.copy(fontSize = 10.5.sp), color = Color(0xFF9D9B95))
        Text(value, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFFE6E8EB))
    }
}

/** Cardinal clock-face anchor ports (12, 3, 6, 9 o'clock) on a circular energy node. */
enum class CardinalPort { TOP_12, RIGHT_3, BOTTOM_6, LEFT_9 }

fun cardinalPortOffset(center: Offset, radius: Float, port: CardinalPort): Offset = when (port) {
    CardinalPort.TOP_12 -> Offset(center.x, center.y - radius)
    CardinalPort.RIGHT_3 -> Offset(center.x + radius, center.y)
    CardinalPort.BOTTOM_6 -> Offset(center.x, center.y + radius)
    CardinalPort.LEFT_9 -> Offset(center.x - radius, center.y)
}

private fun cubicBezierPoint(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t
    val x = uuu * p0.x + 3f * uu * t * p1.x + 3f * u * tt * p2.x + ttt * p3.x
    val y = uuu * p0.y + 3f * uu * t * p1.y + 3f * u * tt * p2.y + ttt * p3.y
    return Offset(x, y)
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = a.alpha + (b.alpha - a.alpha) * f,
    )
}

/* -------------------------------------------------------------------------- */
/* FULL-SCREEN NOW PLAYING AMBIENT VIEW (ARTWORK + CONTROLS + LYRICS)         */
/* -------------------------------------------------------------------------- */

private val NOW_PLAYING_DEFAULT_ACCENT = Color(0xFFEC6E8A)

private fun extractArtworkAccentColor(bytes: ByteArray): Color {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching NOW_PLAYING_DEFAULT_ACCENT
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, 16, 16, true)
        var bestScore = -1f
        var bestColor = NOW_PLAYING_DEFAULT_ACCENT
        val hsv = FloatArray(3)
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val px = small.getPixel(x, y)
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
                    bestColor = Color(android.graphics.Color.HSVToColor(hsv))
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
    val reduced = LocalReducedMotion.current
    val levels = if (!playing || reduced) {
        listOf(0.26f, 0.26f, 0.26f, 0.26f)
    } else {
        val inf = rememberInfiniteTransition(label = "eq")
        val b0 by inf.animateFloat(0.28f, 1.0f, infiniteRepeatable(tween(430, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq0")
        val b1 by inf.animateFloat(0.92f, 0.30f, infiniteRepeatable(tween(520, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq1")
        val b2 by inf.animateFloat(0.35f, 0.88f, infiniteRepeatable(tween(390, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq2")
        val b3 by inf.animateFloat(0.75f, 0.26f, infiniteRepeatable(tween(480, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "eq3")
        listOf(b0, b1, b2, b3)
    }
    Row(
        modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        levels.forEach { rawLvl ->
            val h by animateFloatAsState(
                targetValue = rawLvl,
                animationSpec = tween(if (playing && !reduced) 160 else 360),
                label = "eq_h",
            )
            Box(
                Modifier
                    .width(2.5.dp)
                    .height((12f * h).dp)
                    .clip(RoundedCornerShape(50))
                    .background(color),
            )
        }
    }
}

@Composable
private fun AmbientNowPlayingView(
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
    val reduced = LocalReducedMotion.current
    var artwork by remember(artPath) { mutableStateOf<ImageBitmap?>(null) }
    var blurredBackdrop by remember(artPath) { mutableStateOf<ImageBitmap?>(null) }
    var targetAccent by remember(artPath) { mutableStateOf(NOW_PLAYING_DEFAULT_ACCENT) }
    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(900, easing = Motion.EaseOut),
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
    val bgScale: Float
    val bgShiftX: Float
    val bgShiftY: Float
    if (isPlaying && !reduced) {
        val bgInf = rememberInfiniteTransition(label = "np_bg")
        bgScale = bgInf.animateFloat(1.14f, 1.28f, infiniteRepeatable(tween(19_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_scale").value
        bgShiftX = bgInf.animateFloat(-26f, 26f, infiniteRepeatable(tween(23_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_x").value
        bgShiftY = bgInf.animateFloat(-16f, 16f, infiniteRepeatable(tween(17_000, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "np_bg_y").value
    } else {
        bgScale = 1.16f; bgShiftX = 0f; bgShiftY = 0f
    }
    val bgAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.56f else 0.34f,
        animationSpec = tween(700, easing = Motion.EaseOut),
        label = "np_bg_alpha",
    )

    Box(Modifier.fillMaxSize().background(Color(0xFF07080B))) {
        Crossfade(
            targetState = blurredBackdrop,
            animationSpec = tween(1100, easing = Motion.EaseOut),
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
                            scaleX = bgScale
                            scaleY = bgScale
                            translationX = bgShiftX.dp.toPx()
                            translationY = bgShiftY.dp.toPx()
                            alpha = bgAlpha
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
                Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(42.dp),
            ) {
                NowPlayingCore(player, title, artist, artwork, accentColor, 240.dp, hasLyrics, lyricsOn, { lyricsOn = !lyricsOn }, onMediaAction, Modifier.weight(0.95f))
                LyricsPanel(player, title, artist, lightOnDark = true, accentColor = accentColor, modifier = Modifier.weight(1.15f).height(390.dp), preloaded = lyricsResult)
            }
        } else {
            Column(
                Modifier.align(Alignment.Center).fillMaxWidth().padding(start = 28.dp, end = 28.dp, bottom = if (compactLandscape) bottomReserveDp else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compactLandscape) 8.dp else 18.dp),
            ) {
                NowPlayingCore(player, title, artist, artwork, accentColor, if (compactLandscape) 128.dp else if (wide) 244.dp else 184.dp, hasLyrics, lyricsOn, { lyricsOn = !lyricsOn }, onMediaAction, Modifier.fillMaxWidth())
                if (showLyricsPanel && !compactLandscape) {
                    LyricsPanel(player, title, artist, lightOnDark = true, accentColor = accentColor, modifier = Modifier.fillMaxWidth().height(180.dp), preloaded = lyricsResult)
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
    artSize: androidx.compose.ui.unit.Dp,
    hasLyrics: Boolean,
    lyricsOn: Boolean,
    onToggleLyrics: () -> Unit,
    onMediaAction: ((String, String) -> Unit)?,
    modifier: Modifier,
) {
    val isPlaying = player.state == "playing"
    val durSec = player.double("media_duration")?.takeIf { it > 0.0 }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(player.id, isPlaying, durSec) {
        if (durSec == null || !isPlaying) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(250)
        }
    }

    // Living cover art breathe + play/pause lift — gated strictly on isPlaying & !reduced
    val reduced = LocalReducedMotion.current
    val breatheScale: Float
    val floatY: Float
    val haloScale: Float
    if (isPlaying && !reduced) {
        val artInf = rememberInfiniteTransition(label = "np_art")
        breatheScale = artInf.animateFloat(1.0f, 1.028f, infiniteRepeatable(tween(4_600, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "art_breathe").value
        floatY = artInf.animateFloat(-4f, 4f, infiniteRepeatable(tween(5_200, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "art_float").value
        haloScale = artInf.animateFloat(0.96f, 1.14f, infiniteRepeatable(tween(4_200, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "halo_scale").value
    } else {
        breatheScale = 1.0f; floatY = 0f; haloScale = 1.0f
    }
    val playScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.90f,
        animationSpec = tween(520, easing = AMBIENT_EASE_OUT),
        label = "play_scale",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 0.50f else 0.18f,
        animationSpec = tween(600, easing = AMBIENT_EASE_OUT),
        label = "halo_alpha",
    )

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Cover art stage with pulsing dynamic accent halo
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(artSize * 1.24f)
                    .graphicsLayer {
                        val s = if (isPlaying) haloScale else 0.88f
                        scaleX = s
                        scaleY = s
                        alpha = haloAlpha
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
                        val s = playScale * (if (isPlaying) breatheScale else 1f)
                        scaleX = s
                        scaleY = s
                        translationY = if (isPlaying) floatY.dp.toPx() else 0f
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
                        (fadeIn(tween(520, easing = AMBIENT_EASE_OUT)) +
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
                (fadeIn(tween(420, easing = AMBIENT_EASE_OUT)) +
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

/* -------------------------------------------------------------------------- */
/* IMMICH & LOCAL PHOTO HELPERS                                               */
/* -------------------------------------------------------------------------- */

private val photoHttp by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !com.houseconsole.app.core.Endpoints.isLocalAddress(req.url.toString())) {
                throw java.io.IOException("Blocked cleartext HTTP request to non-local Immich host")
            }
            chain.proceed(req)
        }
        .build()
}
private val photoJson = Json { ignoreUnknownKeys = true }

private suspend fun fetchImmichAssetIds(baseUrl: String, apiKey: String, albumId: String): List<String> = withContext(Dispatchers.IO) {
    val parsedBase = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return@withContext emptyList()
    runCatching {
        val req = if (albumId.isNotBlank()) {
            val url = parsedBase.newBuilder()
                .addPathSegment("api")
                .addPathSegment("albums")
                .addPathSegment(albumId.trim())
                .build()
            Request.Builder()
                .url(url)
                .header("x-api-key", apiKey.trim())
                .build()
        } else {
            val url = parsedBase.newBuilder()
                .addPathSegment("api")
                .addPathSegment("search")
                .addPathSegment("metadata")
                .build()
            val body = """{"type":"IMAGE","size":80}""".toRequestBody("application/json".toMediaType())
            Request.Builder()
                .url(url)
                .header("x-api-key", apiKey.trim())
                .post(body)
                .build()
        }
        photoHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val root = photoJson.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val arr = if (albumId.isNotBlank()) {
                root["assets"]?.jsonArray
            } else {
                root["assets"]?.jsonObject?.get("items")?.jsonArray
            }.orEmpty()
            arr.mapNotNull { (it.jsonObject["id"] as? JsonPrimitive)?.content }
        }
    }.getOrDefault(emptyList())
}

private suspend fun loadImmichThumbnail(baseUrl: String, apiKey: String, assetId: String): ImageBitmap? = withContext(Dispatchers.IO) {
    val parsedBase = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return@withContext null
    runCatching {
        val url = parsedBase.newBuilder()
            .addPathSegment("api")
            .addPathSegment("assets")
            .addPathSegment(assetId.trim())
            .addPathSegment("thumbnail")
            .addQueryParameter("size", "preview")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("x-api-key", apiKey.trim())
            .build()
        photoHttp.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val bytes = resp.body?.bytes() ?: return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
        }
    }.getOrNull()
}

private suspend fun listLocalTreeImages(ctx: Context, treeUriStr: String): List<String> = withContext(Dispatchers.IO) {
    runCatching {
        val treeUri = Uri.parse(treeUriStr)
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val out = mutableListOf<String>()
        ctx.contentResolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { cursor ->
            while (cursor.moveToNext() && out.size < 120) {
                val id = cursor.getString(0) ?: continue
                val mime = cursor.getString(1) ?: ""
                if (mime.startsWith("image/")) {
                    out += DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString()
                }
            }
        }
        out
    }.getOrDefault(emptyList())
}

private suspend fun loadLocalImage(ctx: Context, uriStr: String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {
        ctx.contentResolver.openInputStream(Uri.parse(uriStr))?.use { stream ->
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
        }
    }.getOrNull()
}

private fun absSin(rad: Double): Float = kotlin.math.abs(sin(rad)).toFloat()

@Composable
private fun AmbientDoorbellPopInCard(
    trigger: com.houseconsole.app.core.ChoreographyEngine.DoorbellPipTrigger,
    proxyImage: suspend (String) -> ByteArray,
    modifier: Modifier = Modifier,
    onWake: () -> Unit,
    onDismiss: () -> Unit,
) {
    var frame by remember(trigger.cameraEntityId, trigger.triggeredAtMs) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(trigger.cameraEntityId, trigger.triggeredAtMs) {
        val path = "/api/camera_proxy/${trigger.cameraEntityId}"
        while (true) {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = proxyImage(path)
                    if (bytes.isNotEmpty()) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() else null
                }.getOrNull()
            }
            if (bmp != null) frame = bmp
            delay(1_500L)
        }
    }
    Column(
        modifier
            .width(290.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xE80A0F1A))
            .border(1.5.dp, Color(0xFF4DB6F2).copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .clickable(onClick = onWake)
            .padding(9.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF04070E)),
        ) {
            if (frame != null) {
                androidx.compose.foundation.Image(frame!!, trigger.cameraName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xD9F25F58))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                Spacer(Modifier.width(5.dp))
                Text("FRONT DOOR", style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = Color.White)
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("close", Color.White, Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(trigger.cameraName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${trigger.triggerLabel} · Tap to open console", style = WcType.label.copy(fontSize = 10.sp), color = Color.White.copy(alpha = 0.7f), maxLines = 1)
    }
}

@Composable
private fun AmbientPill(bg: Color, border: Color, content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}
