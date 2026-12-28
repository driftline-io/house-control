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
                if (!reduced) {
                    for (i in 0 until dotCount) {
                        val t = ((livePhase + i.toFloat() / dotCount) % 1f)
                        val pt = cubicPoint(p0, c1, c2, p3, t)
                        drawCircle(endCol.copy(alpha = 0.35f), radius = 8.dp.toPx(), center = pt)
                        drawCircle(Color.White, radius = 3.5.dp.toPx(), center = pt)
                    }
                } else {
                    // Static flow markers + direction indicator so Reduced/Still stays clear without continuous motion
                    listOf(0.32f, 0.68f).forEach { t ->
                        val pt = cubicPoint(p0, c1, c2, p3, t)
                        drawCircle(Color.White.copy(alpha = 0.85f), radius = 3.2.dp.toPx(), center = pt)
                    }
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
                "%.2f kW".format(energy.evKw),
                "${chargingEv?.socPct ?: "--"}% · EV",
            )
        }
    }
}

@Composable
internal fun NodeLabelOverlay(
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
