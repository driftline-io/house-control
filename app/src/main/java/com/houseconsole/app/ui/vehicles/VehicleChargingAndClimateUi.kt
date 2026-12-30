package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HouseUnits
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun VehicleChargingCard(
    v: VehicleSnapshot,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val badge = when {
        v.isCharging -> v.chargePowerKw?.let { "${"%.1f".format(Locale.US, it)} kW" } ?: "CHARGING"
        v.cablePlugged == true -> "PLUGGED IN"
        v.chargingState != null -> v.chargingState.replace('_', ' ').uppercase()
        else -> "IDLE"
    }

    WcCard(padding = 20.dp) {
        BentoHead("ev-station", if (v.isCharging) emerald else t.inkMuted, badge, if (v.isCharging) emerald else t.inkMuted)
        Spacer(Modifier.height(10.dp))
        Text("Charging & Battery", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        val unitPrefs = LocalUnitPrefs.current
        val stats = buildList {
            if (v.isHybrid) {
                v.fuelPct?.let { add("Fuel" to "$it%") }
                v.fuelRangeKm?.let { add("Fuel Range" to "$it ${v.rangeUnit.ifBlank { "km" }}") }
            }
            v.chargePowerKw?.let { add("Power" to "${"%.1f".format(Locale.US, it)} kW") }
            v.chargeRate?.let {
                val rKmh = HouseUnits.speedToKmh(it, v.chargeRateUnit, unitPrefs.isImperialDistance && v.chargeRateUnit.isBlank())
                add("Rate" to HouseUnits.formatSpeedKmh(rKmh, unitPrefs.isImperialDistance))
            }
            if (v.chargerVoltageV != null || v.chargerCurrentA != null) {
                val vv = v.chargerVoltageV?.let { "${it}V" }.orEmpty()
                val aa = v.chargerCurrentA?.let { "${it}A" }.orEmpty()
                add("Supply" to listOf(vv, aa).filter { it.isNotBlank() }.joinToString(" · "))
            }
            v.energyAddedKwh?.let { add("Added" to "${"%.1f".format(Locale.US, it)} kWh") }
            v.estRangeKm?.let {
                val eKm = HouseUnits.distanceToKm(it.toDouble(), v.rangeUnit, unitPrefs.isImperialDistance && v.rangeUnit.isBlank())
                add("Est. Range" to HouseUnits.formatDistanceKm(eKm, unitPrefs.isImperialDistance))
            }
            val homeZone = LocalHomeZone.current
            v.timeToFullIso?.let { formatIsoEta(it, homeZone)?.let { eta -> add("Full at" to eta) } }
        }
        if (stats.isNotEmpty()) {
            StatPillGrid(stats)
            Spacer(Modifier.height(12.dp))
        }

        v.chargeSwitch?.let { sw ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Charging", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        when {
                            v.isCharging -> "Actively charging"
                            v.cablePlugged == true -> "Cable connected · paused"
                            else -> "Unplugged"
                        },
                        style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted,
                    )
                }
                Switch(checked = sw.on, onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", sw.id, emptyMap()) })
            }
            Spacer(Modifier.height(10.dp))
        }

        v.chargeLimitNumber?.let { num ->
            val minV = num.double("min")?.toFloat()?.takeIf { it.isFinite() } ?: 50f
            val maxV = (num.double("max")?.toFloat()?.takeIf { it.isFinite() } ?: 100f).coerceAtLeast(minV + 1f)
            val curV = (num.num()?.toFloat()?.takeIf { it.isFinite() } ?: 80f).coerceIn(minV, maxV)
            var draft by remember(curV) { mutableFloatStateOf(curV) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Charge limit", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("${draft.roundToInt()}%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = emerald, maxLines = 1, softWrap = false)
            }
            Slider(
                value = draft.coerceIn(minV, maxV), onValueChange = { draft = it }, valueRange = minV..maxV,
                onValueChangeFinished = { onCall("number", "set_value", num.id, mapOf("value" to draft.roundToInt())) },
                colors = SliderDefaults.colors(thumbColor = emerald, activeTrackColor = emerald),
            )
        }

        v.chargeCurrentNumber?.let { num ->
            val minV = num.double("min")?.toFloat()?.takeIf { it.isFinite() } ?: 1f
            val maxV = (num.double("max")?.toFloat()?.takeIf { it.isFinite() } ?: 32f).coerceAtLeast(minV + 1f)
            val curV = (num.num()?.toFloat()?.takeIf { it.isFinite() } ?: 16f).coerceIn(minV, maxV)
            var draft by remember(curV) { mutableFloatStateOf(curV) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Charge current", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("${draft.roundToInt()} A", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
            }
            Slider(
                value = draft.coerceIn(minV, maxV), onValueChange = { draft = it }, valueRange = minV..maxV,
                onValueChangeFinished = { onCall("number", "set_value", num.id, mapOf("value" to draft.roundToInt())) },
                colors = SliderDefaults.colors(thumbColor = t.accent, activeTrackColor = t.accent),
            )
        }

        v.chargeCableLock?.let { cl ->
            val locked = cl.state == "locked"
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken)
                    .clickable { onCall("lock", if (locked) "unlock" else "lock", cl.id, emptyMap()) }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (locked) "lock" else "lock-open-variant", t.inkMuted, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Charge cable lock", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                Text(if (cl.available) (if (locked) "Locked" else "Unlocked") else "—", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleClimateCard(
    v: VehicleSnapshot,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val warm = Color(0xFFDF840C)
    val clim = v.climateEntity
    val climOn = clim != null && clim.available && clim.state != "off"
    val unitPrefs = LocalUnitPrefs.current
    val isClimF = clim != null && HouseUnits.isEntityFahrenheit(clim, unitPrefs.haIsFahrenheit)
    val targetTemp = clim?.double("temperature") ?: if (isClimF) 70.0 else 21.0
    val (minTemp, maxTemp, climStep) = if (clim != null) {
        HouseUnits.climateMinMaxStep(clim, unitPrefs.haIsFahrenheit)
    } else {
        Triple(if (isClimF) 60.0 else 15.0, if (isClimF) 85.0 else 28.0, 1.0)
    }
    val stepSize = if (isClimF) 1.0 else maxOf(1.0, climStep)

    WcCard(padding = 20.dp) {
        BentoHead(
            icon = "air-conditioner",
            tint = if (climOn) blue else t.inkMuted,
            badge = when {
                v.defrostSwitch?.on == true -> "DEFROST"
                v.preconditioning == true -> "PRECONDITIONING"
                climOn -> "ACTIVE"
                else -> "OFF"
            },
            badgeColor = if (v.defrostSwitch?.on == true) warm else if (climOn) blue else t.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        Text("Cabin & Comfort", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp)) {
                Column {
                    Text("CABIN", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = t.inkDim)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        v.insideTempC?.let { HouseUnits.formatEntityTemp(it, clim?.str("temperature_unit"), unitPrefs, decimals = 0, includeUnit = true) } ?: "—",
                        style = WcType.headlineMd.copy(fontSize = 24.sp, fontWeight = FontWeight.Light), color = t.ink,
                    )
                }
            }
            Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp)) {
                Column {
                    Text("EXTERIOR", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = t.inkDim)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        v.outsideTempC?.let { HouseUnits.formatEntityTemp(it, clim?.str("temperature_unit"), unitPrefs, decimals = 0, includeUnit = true) } ?: "—",
                        style = WcType.headlineMd.copy(fontSize = 24.sp, fontWeight = FontWeight.Light), color = t.ink,
                    )
                }
            }
        }

        if (clim != null) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Target temperature", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (climOn) "HVAC running" else "Tap power or +/−", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = climOn, onCheckedChange = { onCall("climate", if (it) "turn_on" else "turn_off", clim.id, emptyMap()) })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape)
                            .clickable { onCall("climate", "set_temperature", clim.id, mapOf("temperature" to (targetTemp - stepSize).coerceAtLeast(minTemp))) },
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon("minus", t.ink, Modifier.size(16.dp)) }
                    Text(
                        HouseUnits.formatEntityTemp(targetTemp, clim.str("temperature_unit"), unitPrefs, decimals = 0, includeUnit = false),
                        style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape)
                            .clickable { onCall("climate", "set_temperature", clim.id, mapOf("temperature" to (targetTemp + stepSize).coerceAtMost(maxTemp))) },
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon("plus", t.ink, Modifier.size(16.dp)) }
                }
            }
        }

        v.defrostSwitch?.let { def ->
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (def.on) warm.copy(alpha = if (t.dark) 0.18f else 0.12f) else t.sunken)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("car-defrost-front", if (def.on) warm else t.inkMuted, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("Max Defrost", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                Switch(checked = def.on, onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", def.id, emptyMap()) })
            }
        }

        if (v.seatHeaters.isNotEmpty() || v.steeringHeater != null) {
            Spacer(Modifier.height(12.dp))
            Text("HEATERS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                v.seatHeaters.forEach { seat ->
                    val opts = seat.strings("options").ifEmpty { listOf("off", "low", "medium", "high") }
                    val label = seat.name.replace(v.name, "", ignoreCase = true).replace("Seat heater", "", ignoreCase = true).trim().ifBlank { seat.name }
                    HeaterSelectRow("car-seat-heater", "Seat · $label", seat.state, opts, warm) { opt ->
                        onCall("select", "select_option", seat.id, mapOf("option" to opt))
                    }
                }
                v.steeringHeater?.let { sh ->
                    if (sh.domain == "select") {
                        val opts = sh.strings("options").ifEmpty { listOf("off", "low", "high") }
                        HeaterSelectRow("steering", "Steering wheel", sh.state, opts, warm) { opt ->
                            onCall("select", "select_option", sh.id, mapOf("option" to opt))
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            MdiIcon("steering", if (sh.on) warm else t.inkMuted, Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Steering wheel heater", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                            Switch(checked = sh.on, onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", sh.id, emptyMap()) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HeaterSelectRow(
    icon: String,
    label: String,
    currentState: String,
    options: List<String>,
    warm: Color,
    onSelect: (String) -> Unit,
) {
    val t = LocalWc.current
    val cur = currentState.lowercase()
    val isActive = cur !in setOf("off", "unknown", "unavailable", "")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon(icon, if (isActive) warm else t.inkMuted, Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.take(4).forEach { opt ->
                val sel = cur == opt.lowercase()
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) (if (opt.equals("off", true)) t.surface else warm.copy(alpha = 0.22f)) else t.surface.copy(alpha = 0.55f))
                        .border(1.dp, if (sel) (if (opt.equals("off", true)) t.inkMuted else warm) else t.border, RoundedCornerShape(10.dp))
                        .clickable { onSelect(opt) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        opt.replaceFirstChar { it.uppercase() },
                        style = WcType.label.copy(fontSize = 10.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (sel && !opt.equals("off", true)) warm else if (sel) t.ink else t.inkMuted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
