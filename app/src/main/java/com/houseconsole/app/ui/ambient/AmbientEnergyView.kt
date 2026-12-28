package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientLayoutCalculator
import com.houseconsole.app.core.TariffCalculator
import com.houseconsole.app.core.TariffConfig
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/* -------------------------------------------------------------------------- */
/* LIVE ENERGY AMBIENT SCREENSAVER                                            */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AmbientEnergyView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    energy: EnergyNow,
    hasData: Boolean,
    tariff: TariffConfig,
    temp: String?,
    rawCond: String?,
    cond: String?,
    driftX: Dp,
    driftY: Dp,
    pillBg: Color,
    pillBorder: Color,
    wide: Boolean,
) {
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val enReduced = LocalReducedMotion.current || isStill
    val enInf = if (!enReduced) rememberInfiniteTransition(label = "ambient_energy") else null
    val breatheState = enInf?.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(11_000, easing = LinearEasing), RepeatMode.Restart), label = "energy_breathe")
    val auraDriftState = enInf?.animateFloat(0f, (2.0 * PI).toFloat(), infiniteRepeatable(tween(42_000, easing = LinearEasing), RepeatMode.Restart), label = "energy_aura_drift")

    val solar = (energy.solarKw ?: 0.0).coerceAtLeast(0.0)
    val load = (energy.loadKw ?: 0.0).coerceAtLeast(0.0)
    val batKw = energy.batteryKw ?: 0.0
    val imp = (energy.importKw ?: 0.0).coerceAtLeast(0.0)
    val exp = (energy.exportKw ?: 0.0).coerceAtLeast(0.0)
    val evLive = energy.primaryEv?.takeIf { it.atHome && ((it.kw ?: 0.0) > 0.08 || it.charging.equals("charging", true) || it.cable.equals("on", true) || it.cable.equals("connected", true)) }
    val evKw = if (evLive != null && evLive.charging.equals("charging", true)) (energy.carKw ?: evLive.kw ?: 0.0).coerceAtLeast(0.0) else 0.0
    val showEvNode = evLive != null

    val flows = remember(solar, load, batKw, imp, exp, evKw) {
        computeAmbientEnergyFlows(solarKw = solar, loadKw = load, batteryKw = batKw, importKw = imp, exportKw = exp, carKw = evKw)
    }
    val conduitAnimator = remember { EnergyConduitAnimator() }
    val conduitFrameTickState = remember { mutableLongStateOf(0L) }
    val latestFlows = rememberUpdatedState(flows)
    val hasActiveFlows = flows.solarToHome > 0.05 || flows.solarToBattery > 0.05 || flows.solarToGrid > 0.05 ||
        flows.batteryToHome > 0.05 || flows.batteryToGrid > 0.05 || flows.gridToHome > 0.05 ||
        flows.gridToBattery > 0.05 || flows.homeToEv > 0.05

    LaunchedEffect(hasData, hasActiveFlows, enReduced, latestFlows.value) {
        if (!hasData) return@LaunchedEffect
        if (enReduced || !hasActiveFlows) {
            conduitAnimator.snapToSteady(latestFlows.value)
            conduitFrameTickState.longValue++
            return@LaunchedEffect
        }
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    conduitAnimator.step(dt, latestFlows.value)
                    conduitFrameTickState.longValue = frameNanos
                }
                lastNanos = frameNanos
            }
        }
    }
    val homeZone = LocalHomeZone.current
    val headline = remember(energy) { energyHeadline(energy) }
    val outlook = remember(energy, homeZone) { batteryOutlook(energy, homeZone) }
    val tariffPeriod = remember(tariff, now.hour) {
        if (tariff.enabled || tariff.importWindows.isNotEmpty()) TariffCalculator.currentPeriod(tariff, now.hour) else null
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
        animationSpec = tween(if (isStill) 0 else 1600, easing = FastOutSlowInEasing),
        label = "energy_primary_aura",
    )
    val secondaryAura by animateColorAsState(
        targetValue = when {
            solar > 0.35 -> Color(0xFF2FD494)
            exp > 0.25 -> colSolar
            else -> Color(0xFF588DFF)
        },
        animationSpec = tween(if (isStill) 0 else 1600, easing = FastOutSlowInEasing),
        label = "energy_secondary_aura",
    )
    val animatedSoc by animateFloatAsState(
        targetValue = ((energy.soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f),
        animationSpec = tween(if (isStill) 0 else 900, easing = FastOutSlowInEasing),
        label = "energy_soc_arc",
    )

    Box(Modifier.fillMaxSize().background(Color(0xFF03060C))) {
        Canvas(Modifier.fillMaxSize()) {
            val d = (auraDriftState?.value ?: 0f).toDouble()
            val breathe = breatheState?.value ?: 0f
            drawRect(brush = Brush.verticalGradient(listOf(Color(0xFF040812), Color(0xFF060D1A), Color(0xFF03050A))))
            val c1 = Offset(size.width * (0.50f + 0.22f * cos(d).toFloat()), size.height * (0.34f + 0.10f * sin(d * 0.8).toFloat()))
            val r1 = size.maxDimension * (0.58f + 0.04f * sin(breathe.toDouble()).toFloat())
            drawCircle(brush = Brush.radialGradient(listOf(primaryAura.copy(alpha = 0.18f), primaryAura.copy(alpha = 0.05f), Color.Transparent), c1, r1), radius = r1, center = c1)
            val c2 = Offset(size.width * (0.50f - 0.24f * sin(d * 0.7).toFloat()), size.height * (0.64f + 0.09f * cos(d).toFloat()))
            val r2 = size.maxDimension * 0.46f
            drawCircle(brush = Brush.radialGradient(listOf(secondaryAura.copy(alpha = 0.12f), Color.Transparent), c2, r2), radius = r2, center = c2)
        }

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
                now = now, metrics = metrics, primaryInk = Color(0xFFF3F6FB), mutedInk = Color(0xFFA0AEC0),
                pillBg = pillBg, pillBorder = pillBorder, driftX = driftX, driftY = driftY,
                eyebrow = energyEyebrow, eyebrowColor = energyEyebrowText, eyebrowDotColor = energyEyebrowDot,
                temp = temp, rawCond = rawCond, cond = cond, showWeatherPill = temp != null, wide = wide,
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
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = 24.dp)) {
                            Box(
                                Modifier.size(78.dp).clip(CircleShape).background(Color(0xFF2FD494).copy(alpha = 0.12f))
                                    .border(1.5.dp, Color(0xFF2FD494).copy(alpha = 0.42f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Bolt, null, tint = Color(0xFF2FD494), modifier = Modifier.size(34.dp)) }
                            Text("Energy Flow Ambient", style = WcType.headlineSm.copy(fontWeight = FontWeight.Light), color = Color(0xFFF1F5F9))
                            Text(
                                "Map solar, battery, grid or home load sensors in Settings → Connection & Home to animate live power flow here.",
                                style = WcType.bodySm, color = Color(0xFF9D9B95), textAlign = TextAlign.Center,
                            )
                        }
                    }
                } else {
                    BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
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
                            val calc = AmbientLayoutCalculator.computeEnergyNodeBounds(hPx / density)
                            nodeDiameterDp = calc.nodeDiameterDp.dp
                            homeDiameterDp = calc.homeDiameterDp.dp
                            nodeRadiusPx = (nodeDiameterDp.value * density) * 0.5f
                            homeRadiusPx = (homeDiameterDp.value * density) * 0.5f
                            cy = hPx * 0.5f
                            val wingX = minOf(wPx * 0.31f, hPx * 1.25f)
                                .coerceAtLeast(homeRadiusPx + nodeRadiusPx + 24f * density)
                                .coerceAtMost((wPx * 0.5f - nodeRadiusPx - 12f * density).coerceAtLeast(homeRadiusPx + nodeRadiusPx * 0.5f))
                            val wingY = calc.wingYDp * density
                            rx = wingX; ryTop = wingY; ryBot = wingY
                            pHome = Offset(cx, cy)
                            pSolar = Offset(cx - wingX, cy - wingY)
                            pBat = Offset(cx - wingX, cy + wingY)
                            pGrid = Offset(cx + wingX, if (showEvNode) cy - wingY else cy)
                            pEv = Offset(cx + wingX, cy + wingY)
                        } else {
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

                        AmbientEnergyConduitCanvas(
                            conduitFrameTick = { conduitFrameTickState.longValue },
                            breathe = { breatheState?.value ?: 0f },
                            wideLandscape = wideLandscape,
                            density = density, rx = rx, ryTop = ryTop, hPx = hPx,
                            nodeRadiusPx = nodeRadiusPx, homeRadiusPx = homeRadiusPx,
                            pHome = pHome, pSolar = pSolar, pBat = pBat, pGrid = pGrid, pEv = pEv,
                            showEvNode = showEvNode, solar = solar, headlineTone = headline.tone,
                            colSolar = colSolar, colHome = colHome, colEv = colEv,
                            flows = flows, conduitAnimator = conduitAnimator, enReduced = enReduced,
                        )

                        AmbientEnergyOrbitalNode(
                            center = pSolar, diameter = nodeDiameterDp, density = density, accent = colSolar,
                            icon = if (solar > 0.05) Icons.Filled.WbSunny else Icons.Filled.SolarPower,
                            label = "Solar", primary = if (solar > 0.01) powerText(solar) else "0 W",
                            secondary = if (solar > 0.05) "SOLAR" else energy.dSolar?.let { String.format(Locale.US, "%.1f kWh", it) } ?: "SOLAR",
                            wide = wide, active = solar > 0.05,
                        )
                        AmbientEnergyOrbitalNode(
                            center = pHome, diameter = homeDiameterDp, density = density, accent = colHome,
                            icon = Icons.Filled.Home, label = "Home", primary = powerText(energy.loadKw),
                            secondary = "HOME LOAD", wide = wide, active = load > 0.05,
                        )
                        val batPrimary = energy.soc?.let { "${it.roundToInt()}%" } ?: powerText(energy.batteryKw)
                        val batSub = when {
                            batKw > 0.08 -> "+${powerText(batKw)}"
                            batKw < -0.08 -> "-${powerText(batKw)}"
                            energy.soc != null -> "HOLDING"
                            else -> "BATTERY"
                        }
                        AmbientEnergyOrbitalNode(
                            center = pBat, diameter = nodeDiameterDp, density = density, accent = colBat,
                            icon = if (batKw > 0.08) Icons.Filled.BatteryChargingFull else Icons.Filled.BatteryStd,
                            label = "Battery", primary = batPrimary, secondary = batSub, wide = wide,
                            ringFraction = if (energy.soc != null) animatedSoc else null,
                            active = energy.soc != null || kotlin.math.abs(batKw) > 0.05,
                        )
                        val gridPrimary = when { exp > 0.05 -> powerText(exp); imp > 0.05 -> powerText(imp); else -> "0 W" }
                        val gridSub = when { exp > 0.05 -> "EXPORT"; imp > 0.05 -> "IMPORT"; else -> "GRID IDLE" }
                        AmbientEnergyOrbitalNode(
                            center = pGrid, diameter = nodeDiameterDp, density = density, accent = colGrid,
                            icon = Icons.Filled.ElectricalServices, label = "Grid", primary = gridPrimary,
                            secondary = gridSub, wide = wide, active = exp > 0.05 || imp > 0.05,
                        )
                        if (evLive != null) {
                            val evRing = evLive.battery?.let { (it / 100.0).toFloat().coerceIn(0f, 1f) }
                            val evPrim = if (evKw > 0.08) powerText(evKw) else evLive.battery?.let { "${it.roundToInt()}%" } ?: "Plugged"
                            val evSub = if (evKw > 0.08) {
                                evLive.battery?.let { "${it.roundToInt()}% · ${evLive.name}" } ?: evLive.name
                            } else evLive.name
                            AmbientEnergyOrbitalNode(
                                center = pEv, diameter = nodeDiameterDp, density = density, accent = colEv,
                                icon = Icons.Filled.ElectricCar, label = evLive.name, primary = evPrim,
                                secondary = evSub, wide = wide, ringFraction = evRing, active = evKw > 0.08,
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text(headline.title, style = WcType.body.copy(fontSize = if (wide) 18.sp else 15.sp, fontWeight = FontWeight.Medium), color = Color(0xFFF1F5F9), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subParts = listOfNotNull(
                            headline.detail.takeIf { it.isNotBlank() },
                            outlook.first.takeIf { it.isNotBlank() && it != "—" }?.let { "Battery: $it" },
                        )
                        if (subParts.isNotEmpty()) {
                            Text(subParts.joinToString(" · "), style = WcType.bodySm.copy(fontSize = if (wide) 13.sp else 11.5.sp), color = Color(0xFF9D9B95), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Spacer(Modifier.height(if (metrics.timeFontSp <= 56f) 6.dp else if (wide) 14.dp else 10.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        energy.dSolar?.let { ds ->
                            val rem = energy.forecastRemaining?.takeIf { it > 0.2 }?.let { String.format(Locale.US, " (+%.1f left)", it) }.orEmpty()
                            AmbientEnergyStatPill("Solar", "${String.format(Locale.US, "%.1f", ds)} kWh$rem", colSolar, pillBg, pillBorder)
                        }
                        energy.dLoad?.let { dl ->
                            AmbientEnergyStatPill("Home", "${String.format(Locale.US, "%.1f", dl)} kWh", colHome, pillBg, pillBorder)
                        }
                        energy.selfPowered?.let { sp ->
                            AmbientEnergyStatPill("Today", "$sp% self-powered", Color(0xFF2FD494), pillBg, pillBorder)
                        }
                        if (energy.dExport != null || energy.dImport != null) {
                            val parts = listOfNotNull(
                                energy.dExport?.let { "↑ ${String.format(Locale.US, "%.1f", it)}" },
                                energy.dImport?.let { "↓ ${String.format(Locale.US, "%.1f", it)}" },
                            )
                            AmbientEnergyStatPill("Grid", "${parts.joinToString(" · ")} kWh", if ((energy.dExport ?: 0.0) >= (energy.dImport ?: 0.0)) Color(0xFF9387F7) else Color(0xFF4DB6F2), pillBg, pillBorder)
                        }
                        energy.stored?.let { st ->
                            AmbientEnergyStatPill("Stored", "${String.format(Locale.US, "%.1f", st)} kWh", colBat, pillBg, pillBorder)
                        }
                    }
                }
            }
        }
    }
}
