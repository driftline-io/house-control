package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.EnergyWatchConfig
import com.houseconsole.app.core.ResolvedEnergyWatchState
import com.houseconsole.core.ha.BatteryPlanMode
import com.houseconsole.core.ha.PhaseLoadLevel
import com.houseconsole.core.ha.SpotPriceSlot
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Clean-room Energy Watch UI cards inspired by `fusewatch-homeassistant` (#1–#4):
 *  - #1 Per-phase amperage headroom bars & 5m staleness guard
 *  - #2 Dynamic wholesale spot pricing (Today + Tomorrow + negative prices + Solar Share + Good Moment pills)
 *  - #3 Gap-safe `Approximate` meter badge + Gas usage row
 *  - #4 Battery Arbitrage Plan + Carried-Over Value separation
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PhaseFuseHeadroomCard(
    watchState: ResolvedEnergyWatchState,
    ewConfig: EnergyWatchConfig,
    currencySymbol: String,
    onSaveConfig: (EnergyWatchConfig) -> Unit,
) {
    val t = LocalWc.current
    var editing by remember { mutableStateOf(false) }
    val snap = watchState.fuseSnapshot
    val sym = currencySymbol.ifBlank { "$" }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = t.solar, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Phase Load & Main Fuse", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    snap?.summary?.ifBlank { "Configure main breaker rating & phase meters" } ?: "Tap edit to set main fuse (${ewConfig.mainFuseAmps.roundToInt()}A) or spot/gas meters",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (snap?.stale == true) t.alert else t.inkMuted,
                )
            }
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable { editing = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Edit, "Configure Energy Watch", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
        }

        if (snap != null && snap.phases.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val capAmps = (snap.limitAmps ?: snap.fuseAmps).coerceAtLeast(10.0)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                snap.phases.forEach { ph ->
                    val frac = ((ph.amp ?: 0.0) / capAmps).toFloat().coerceIn(0f, 1f)
                    val barCol = when {
                        snap.stale -> t.inkDim
                        ph.level == PhaseLoadLevel.FULL -> t.alert
                        ph.level == PhaseLoadLevel.TIGHT -> t.solar
                        else -> Color(0xFF16A34A)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                buildString {
                                    append("${ph.name} · ")
                                    append(ph.amp?.let { "${"%.1f".format(Locale.US, it)} A" } ?: "—")
                                    if (ph.feedingToGrid) append(" · Feeding grid")
                                },
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                            )
                            Text(
                                ph.watt?.let { "${abs(it).roundToInt()} W" } ?: ph.level.name.lowercase().replaceFirstChar { it.uppercase() },
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = barCol,
                            )
                        }
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(t.sunken)) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(if (ph.feedingToGrid) barCol.copy(alpha = 0.55f) else barCol))
                        }
                    }
                }
            }
        }

        // Gas meter daily summary & Approximate meter integrity badge (#3)
        val dayCost = watchState.dayCostSummary
        val gasUsed = watchState.gasUsedToday
        if (gasUsed != null || dayCost?.approximate == true) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (gasUsed != null) {
                    val costTxt = watchState.gasCostToday?.let { " (${sym}${"%.2f".format(Locale.US, it)})" }.orEmpty()
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.LocalFireDepartment, null, tint = t.solar, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Gas today: ${"%.2f".format(Locale.US, gasUsed)} m³$costTxt", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink)
                    }
                }
                if (dayCost?.approximate == true) {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(t.solar.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.WarningAmber, null, tint = t.solar, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Approximate (${dayCost.uncertainReason.ifBlank { "gap" }})", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.solar)
                    }
                }
            }
        }
    }

    if (editing) {
        EnergyWatchConfigDialog(
            initial = ewConfig,
            sym = sym,
            onDismiss = { editing = false },
            onSave = { next -> onSaveConfig(next); editing = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DynamicSpotPricingCard(
    watchState: ResolvedEnergyWatchState,
    currencySymbol: String,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val slots = watchState.spotSlots
    val gm = watchState.goodMoment
    val bat = watchState.batteryArbitrage
    if (slots.isEmpty() && gm == null && bat == null) return
    val sym = currencySymbol.ifBlank { "$" }
    var chosenIdx by remember(slots.size) { mutableIntStateOf(-1) }
    val fmtTime = remember(homeZone) { DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).withZone(homeZone) }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.ElectricCar, null, tint = t.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Spot Pricing & Good Moments", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(gm?.reason ?: "Dynamic tariff slots (Today & Tomorrow)", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }

        if (gm != null || bat != null) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (gm != null) {
                    val goodCol = if (gm.isGoodNow) Color(0xFF16A34A) else t.inkMuted
                    Box(Modifier.clip(RoundedCornerShape(50)).background(goodCol.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Text(if (gm.isGoodNow) "Good Moment · On" else "Good Moment · Wait", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = goodCol)
                    }
                    val carCol = if (gm.carChargeNow) t.accent else t.inkMuted
                    Box(Modifier.clip(RoundedCornerShape(50)).background(carCol.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Text(if (gm.carChargeNow) "EV Charge Now ✓" else "Hold EV Charge", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = carCol)
                    }
                }
                if (bat != null && bat.currentMode != BatteryPlanMode.NONE) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(t.battery.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.BatteryChargingFull, null, tint = t.battery, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(bat.statusText, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.battery)
                        }
                    }
                }
            }
        }

        bat?.carriedOverValue?.let { carried ->
            Spacer(Modifier.height(6.dp))
            Text(
                "Provisional · ${sym}${"%.2f".format(Locale.US, carried)} charge carried to tomorrow (excluded from net spend)",
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = t.inkMuted,
            )
        }

        if (slots.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val inspected: SpotPriceSlot = slots.getOrNull(chosenIdx) ?: slots.first()
            Text(
                "${fmtTime.format(Instant.ofEpochSecond(inspected.startEpochSec))} · ${sym}${"%.3f".format(Locale.US, inspected.buyPerKwh)}/kWh" +
                    (if (inspected.isForecast) " (forecast)" else "") +
                    (if (inspected.solarBatteryShare + inspected.solarHouseShare > 0.01) " · ${((inspected.solarBatteryShare + inspected.solarHouseShare) * 100).roundToInt()}% solar" else ""),
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = t.ink,
            )
            Spacer(Modifier.height(6.dp))
            val minP = minOf(0.0, slots.minOf { minOf(it.buyPerKwh, it.lowForecastPerKwh ?: it.buyPerKwh) })
            val maxP = maxOf(0.05, slots.maxOf { maxOf(it.buyPerKwh, it.highForecastPerKwh ?: it.buyPerKwh) })
            val span = (maxP - minP).coerceAtLeast(0.05)

            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .pointerInput(slots.size) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width) * slots.size).toInt().coerceIn(0, slots.lastIndex)
                            chosenIdx = idx
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                val barW = (w / slots.size.coerceAtLeast(1)).coerceAtLeast(2f)
                val zeroY = (((maxP - 0.0) / span) * h).toFloat().coerceIn(4f, h - 4f)
                drawLine(t.border, Offset(0f, zeroY), Offset(w, zeroY), strokeWidth = 1.5f)
                slots.forEachIndexed { idx, slot ->
                    val x = idx * barW + 1f
                    val valY = (((maxP - slot.buyPerKwh) / span) * h).toFloat().coerceIn(0f, h)
                    val topY = minOf(zeroY, valY)
                    val barH = max(2f, abs(zeroY - valY))
                    val barCol = when {
                        idx == chosenIdx -> t.ink
                        slot.buyPerKwh < 0.0 -> Color(0xFF16A34A)
                        slot.isForecast -> t.inkMuted.copy(alpha = 0.28f)
                        slot.batteryMode == BatteryPlanMode.CHARGE -> t.battery
                        slot.batteryMode == BatteryPlanMode.SELL -> t.accent
                        else -> t.solar
                    }
                    drawRect(barCol, topLeft = Offset(x, topY), size = Size((barW - 2f).coerceAtLeast(1f), barH))
                    val solarPart = (slot.solarBatteryShare + slot.solarHouseShare).coerceIn(0.0, 1.0).toFloat()
                    if (solarPart > 0.01f && !slot.isForecast) {
                        drawRect(Color(0xFFF59E0B), topLeft = Offset(x, zeroY - barH * solarPart), size = Size((barW - 2f).coerceAtLeast(1f), barH * solarPart))
                    }
                }
            }
        }
    }
}

@Composable
private fun EnergyWatchConfigDialog(
    initial: EnergyWatchConfig,
    sym: String,
    onDismiss: () -> Unit,
    onSave: (EnergyWatchConfig) -> Unit,
) {
    val t = LocalWc.current
    var fuseText by remember { mutableStateOf(initial.mainFuseAmps.roundToInt().toString()) }
    var limitText by remember { mutableStateOf(initial.limitAmps?.roundToInt()?.toString().orEmpty()) }
    var cheapText by remember { mutableStateOf("%.2f".format(Locale.US, initial.cheapThresholdPerKwh)) }
    var gasPriceText by remember { mutableStateOf("%.2f".format(Locale.US, initial.gasPricePerUnit)) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(t.surface).padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Fuse & Dynamic Pricing", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(30.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.inkMuted, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = fuseText, onValueChange = { fuseText = it }, label = { Text("Main fuse rating (A)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = limitText, onValueChange = { limitText = it }, label = { Text("Guarded load limit (A, optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = cheapText, onValueChange = { cheapText = it }, label = { Text("Good Moment max price ($sym/kWh)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = gasPriceText, onValueChange = { gasPriceText = it }, label = { Text("Gas rate ($sym/m³)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(onClick = {
                        onSave(
                            initial.copy(
                                mainFuseAmps = fuseText.toDoubleOrNull()?.coerceIn(10.0, 400.0) ?: initial.mainFuseAmps,
                                limitAmps = limitText.toDoubleOrNull()?.coerceIn(10.0, 400.0),
                                cheapThresholdPerKwh = cheapText.toDoubleOrNull() ?: initial.cheapThresholdPerKwh,
                                gasPricePerUnit = gasPriceText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: initial.gasPricePerUnit,
                            ),
                        )
                    }) { Text("Save") }
                }
            }
        }
    }
}
