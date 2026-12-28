package com.houseconsole.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/* -------------------------------------------------------------------------- */
/* CLASSIC CLOCK FACE (DIGITAL / ANALOG / MINIMAL)                            */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
private val AMBIENT_DOW_FMT = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

@Composable
internal fun AmbientClockView(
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
    val reducedClock = LocalReducedMotion.current || LocalMotionLevel.current == MotionLevel.STILL
    val isRaining = rawCond in setOf("rainy", "pouring", "lightning-rainy")
    val bgInf = if (!reducedClock) rememberInfiniteTransition(label = "ambient_clock_bg") else null
    val zeroF = remember { mutableFloatStateOf(0f) }
    val orb1Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(42_000, easing = LinearEasing), RepeatMode.Restart), label = "orb1") else zeroF
    val orb2Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(59_000, easing = LinearEasing), RepeatMode.Restart), label = "orb2") else zeroF
    val orb3Phase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(73_000, easing = LinearEasing), RepeatMode.Restart), label = "orb3") else zeroF
    val washPhase = if (bgInf != null) bgInf.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(90_000, easing = LinearEasing), RepeatMode.Restart), label = "wash") else zeroF
    val rainAnim: State<Float> = if (isRaining && bgInf != null) bgInf.animateFloat(0f, 1f, infiniteRepeatable(tween(4_000, easing = LinearEasing), RepeatMode.Restart), label = "rain") else zeroF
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
                                    else -> AMBIENT_DOW_FMT.format(evDay)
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
internal fun AnalogAmbientClock(now: ZonedDateTime, primaryInk: Color, mutedInk: Color, modifier: Modifier) {
    val liveNow = if (LocalMotionLevel.current == MotionLevel.FULL) Instant.ofEpochMilli(clockNow()).atZone(LocalHomeZone.current) else now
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
