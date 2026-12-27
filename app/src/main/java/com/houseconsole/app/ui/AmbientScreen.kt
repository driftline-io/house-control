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
import com.houseconsole.core.ha.NightSkyEngine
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

internal val AMBIENT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
internal val AMBIENT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.getDefault())
internal val AMBIENT_EVT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mma", Locale.getDefault())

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
internal val AMBIENT_EASE_OUT = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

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
internal fun AmbientHeroHeader(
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
