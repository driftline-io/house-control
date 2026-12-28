package com.houseconsole.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import com.houseconsole.wear.WearHouseApp
import com.houseconsole.wear.core.WearAccessControl
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.core.WearGlanceSnapshot
import com.houseconsole.wear.core.WearLiveState
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// MARK: - 5. EV / Car Controls

@Composable
internal fun WearEvScreen(
    app: WearHouseApp,
    live: WearLiveState,
    onToast: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vehicles = remember(live.visibleEntities, live.sharedConfig, live.isRestricted) {
        if (live.isRestricted && !WearAccessControl.isTabAllowed("Vehicles", live.activePolicy)) emptyList()
        else WearDomainResolver.vehicles(live.visibleEntities, live.sharedConfig.entities)
    }
    var selectedIdx by remember { mutableIntStateOf(0) }
    val ev = vehicles.getOrNull(selectedIdx.coerceIn(0, (vehicles.size - 1).coerceAtLeast(0)))

    fun triggerEntity(id: String, label: String) {
        val domain = id.substringBefore('.')
        val service = when (domain) {
            "button" -> "press"
            "cover" -> "toggle"
            "lock" -> "unlock"
            "switch" -> "toggle"
            else -> "turn_on"
        }
        scope.launch {
            app.ha.callService(domain, service, listOf(id))
                .onSuccess { onToast(label) }
                .onFailure { onToast(it.message ?: "Failed") }
        }
    }

    WearListScaffold {
        item { WearSectionHeader(ev?.name ?: "Vehicle", ev?.stateLabel) }
        if (ev == null) {
            item { Text("No EV configured", color = WearColors.InkMuted, fontSize = 12.sp) }
            return@WearListScaffold
        }

        if (vehicles.size > 1) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    vehicles.forEachIndexed { idx, v ->
                        CompactChip(
                            onClick = { selectedIdx = idx },
                            label = { Text(v.name.take(8), fontSize = 10.sp, maxLines = 1, softWrap = false) },
                            colors = ChipDefaults.chipColors(
                                backgroundColor = if (idx == selectedIdx) WearColors.Accent else WearColors.Surface,
                                contentColor = if (idx == selectedIdx) Color.Black else WearColors.Ink,
                            ),
                        )
                    }
                }
            }
        }

        // OLED Battery Ring Gauge
        item {
            val pct = (ev.batteryPct ?: 0.0).toFloat().coerceIn(0f, 100f)
            val animEvFrac by androidx.compose.animation.core.animateFloatAsState(
                targetValue = pct / 100f,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.90f, stiffness = 240f),
                label = "wear_ev_ring",
            )
            val ringColor = when {
                ev.stateLabel == "Charging" -> WearColors.Emerald
                pct <= 20f -> WearColors.Coral
                else -> WearColors.Accent
            }
            Box(Modifier.size(116.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 8.dp.toPx()
                    val pad = stroke / 2f
                    val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                    drawArc(
                        color = WearColors.SurfaceElevated,
                        startAngle = 135f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = 135f,
                        sweepAngle = 270f * animEvFrac,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        text = ev.batteryPct?.let { "${it.roundToInt()}%" } ?: "—",
                        color = WearColors.Ink,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        softWrap = false,
                    )
                    ev.rangeKm?.let {
                        val rConv = if (live.isImperialDistance && ev.rangeUnit == "km") it * 0.621371 else it
                        val rUnit = if (live.isImperialDistance && ev.rangeUnit == "km") "mi" else ev.rangeUnit
                        Text("${rConv.roundToInt()} $rUnit", color = WearColors.InkMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val detail = when {
                        ev.stateLabel == "Driving" && ev.speedKmh != null -> {
                            val spd = if (live.isImperialDistance) "${(ev.speedKmh * 0.621371).roundToInt()} mph" else "${ev.speedKmh.roundToInt()} km/h"
                            spd
                        }
                        ev.stateLabel == "Charging" && ev.chargeKw != null -> "+${WearDomainResolver.formatKw(ev.chargeKw)}"
                        ev.insideTempC != null -> "Cabin ${ev.insideTempC.roundToInt()}°"
                        else -> ev.stateLabel
                    }
                    Text(detail, color = ringColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Quick 1-Tap Controls (Climate, Charge Port, Wake)
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ev.climateEntityId?.let { cid ->
                    val on = ev.climateOn == true
                    EvCircleAction(
                        label = if (on) "AC On" else "Climate",
                        icon = Icons.Filled.AcUnit,
                        tint = if (on) WearColors.Accent else WearColors.InkMuted,
                        active = on,
                    ) {
                        WearHaptics.click(ctx)
                        scope.launch {
                            app.ha.callService("climate", if (on) "turn_off" else "turn_on", listOf(cid))
                                .onSuccess { onToast(if (on) "Climate off" else "Climate on") }
                                .onFailure { onToast(it.message ?: "Failed") }
                        }
                    }
                }
                ev.chargePortEntityId?.let { pid ->
                    val portDomain = pid.substringBefore('.')
                    if (portDomain == "lock" || portDomain == "cover") {
                        HoldToConfirmCircle(
                            label = "Port",
                            icon = Icons.Filled.BatteryChargingFull,
                            accent = WearColors.Emerald,
                            onConfirmed = { triggerEntity(pid, "Charge port triggered") },
                        )
                    } else {
                        EvCircleAction(
                            label = "Port",
                            icon = Icons.Filled.BatteryChargingFull,
                            tint = WearColors.Emerald,
                        ) {
                            WearHaptics.click(ctx)
                            triggerEntity(pid, "Charge port toggled")
                        }
                    }
                }
                ev.wakeEntityId?.let { wid ->
                    EvCircleAction(
                        label = "Wake",
                        icon = Icons.Filled.PowerSettingsNew,
                        tint = WearColors.Gold,
                    ) {
                        WearHaptics.click(ctx)
                        triggerEntity(wid, "Waking ${ev.name}")
                    }
                }
            }
        }

        // Sensitive EV Actions (Hold-to-Confirm Unlock, Frunk, Trunk; 1-Tap Lock)
        ev.lockEntityId?.let { lid ->
            item {
                if (ev.locked == true) {
                    HoldToConfirmChip(
                        label = "Unlock ${ev.name}",
                        secondaryLabel = "Locked · Hold to unlock",
                        icon = Icons.Filled.Lock,
                        accent = WearColors.Emerald,
                        onConfirmed = {
                            scope.launch {
                                app.ha.callService("lock", "unlock", listOf(lid))
                                    .onSuccess { onToast("Unlocked ${ev.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                } else {
                    WearNavChip(
                        label = "Lock ${ev.name}",
                        secondary = "Unlocked · Tap to lock",
                        icon = Icons.Filled.LockOpen,
                        tint = WearColors.Coral,
                        onClick = {
                            scope.launch {
                                app.ha.callService("lock", "lock", listOf(lid))
                                    .onSuccess { onToast("Locked ${ev.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            }
        }

        if (ev.frunkEntityId != null || ev.trunkEntityId != null) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    ev.frunkEntityId?.let { fid ->
                        HoldToConfirmCircle(
                            label = "Frunk",
                            icon = Icons.Filled.DirectionsCar,
                            accent = WearColors.Coral,
                            onConfirmed = { triggerEntity(fid, "Frunk triggered") },
                        )
                    }
                    ev.trunkEntityId?.let { tid ->
                        HoldToConfirmCircle(
                            label = "Trunk",
                            icon = Icons.Filled.DoorFront,
                            accent = WearColors.Coral,
                            onConfirmed = { triggerEntity(tid, "Trunk triggered") },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EvCircleAction(
    label: String,
    icon: ImageVector,
    tint: Color,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (active) tint.copy(alpha = 0.22f) else WearColors.SurfaceElevated)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        }
        Text(label, color = WearColors.InkMuted, fontSize = 10.sp, maxLines = 1)
    }
}

// MARK: - 6. Live Energy OLED Glance

@Composable
internal fun WearEnergyScreen(
    live: WearLiveState,
    glance: WearGlanceSnapshot,
) {
    val e = remember(live.visibleEntities, live.sharedConfig) {
        WearDomainResolver.energy(live.visibleEntities, live.sharedConfig.entities)
    }
    val solar = e.solarKw ?: glance.solarKw
    val load = e.loadKw ?: glance.loadKw
    val soc = e.batterySoc ?: glance.batterySoc
    val batKw = e.batteryKw ?: glance.batteryKw
    val netGrid = e.netGridKw ?: glance.gridKw
    val freePower = e.freePower || glance.freePower

    WearListScaffold {
        item {
            WearSectionHeader(
                title = "Energy",
                subtitle = if (freePower) "Free Power Active" else e.batteryStateLabel,
            )
        }

        // OLED Dual-Arc Orbital Battery + Solar Gauge
        item {
            val socFrac = ((soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            val solFrac = ((solar ?: 0.0) / 10.0).toFloat().coerceIn(0f, 1f)
            val animSoc by androidx.compose.animation.core.animateFloatAsState(
                targetValue = socFrac,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.90f, stiffness = 240f),
                label = "wear_soc_ring",
            )
            val animSol by androidx.compose.animation.core.animateFloatAsState(
                targetValue = solFrac,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.90f, stiffness = 240f),
                label = "wear_sol_ring",
            )
            Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val outerStroke = 8.dp.toPx()
                    val innerStroke = 5.dp.toPx()
                    // Outer ring: Home Battery SoC
                    drawArc(
                        color = WearColors.SurfaceElevated,
                        startAngle = 135f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = Offset(outerStroke / 2f, outerStroke / 2f),
                        size = Size(size.width - outerStroke, size.height - outerStroke),
                        style = Stroke(outerStroke, cap = StrokeCap.Round),
                    )
                    drawArc(
                        color = WearColors.Emerald,
                        startAngle = 135f,
                        sweepAngle = 270f * animSoc,
                        useCenter = false,
                        topLeft = Offset(outerStroke / 2f, outerStroke / 2f),
                        size = Size(size.width - outerStroke, size.height - outerStroke),
                        style = Stroke(outerStroke, cap = StrokeCap.Round),
                    )
                    // Inner ring: Solar production
                    val inset = outerStroke + 7.dp.toPx()
                    drawArc(
                        color = WearColors.SurfaceElevated.copy(alpha = 0.7f),
                        startAngle = 135f,
                        sweepAngle = 270f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        style = Stroke(innerStroke, cap = StrokeCap.Round),
                    )
                    if (animSol > 0.01f) {
                        drawArc(
                            color = WearColors.Gold,
                            startAngle = 135f,
                            sweepAngle = 270f * animSol,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = Size(size.width - inset * 2, size.height - inset * 2),
                            style = Stroke(innerStroke, cap = StrokeCap.Round),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 20.dp)) {
                    Text(
                        text = soc?.let { "${it.roundToInt()}%" } ?: WearDomainResolver.formatKw(load),
                        color = WearColors.Ink,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = batKw?.let {
                            val sign = if (it > 0.05) "+" else ""
                            "$sign${WearDomainResolver.formatKw(it)}"
                        } ?: "Home Battery",
                        color = if ((batKw ?: 0.0) >= 0.0) WearColors.Emerald else WearColors.Gold,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Live Flow Metrics
        item {
            EnergyMetricRow("Solar", WearDomainResolver.formatKw(solar), Icons.Filled.WbSunny, WearColors.Gold)
        }
        item {
            EnergyMetricRow("Home Load", WearDomainResolver.formatKw(load), Icons.Filled.Home, WearColors.Accent)
        }
        item {
            val gridLabel = when {
                netGrid == null -> "Grid"
                netGrid < -0.05 -> "Exporting"
                netGrid > 0.05 -> "Importing"
                else -> "Grid Idle"
            }
            val gridColor = when {
                netGrid == null -> WearColors.InkMuted
                netGrid < -0.05 -> WearColors.Violet // Export = Violet (matches Android/TV/iOS)
                netGrid > 0.05 -> WearColors.Sky     // Import = Sky (no longer collides with Coral Alert!)
                else -> WearColors.InkMuted
            }
            EnergyMetricRow(
                label = gridLabel,
                value = netGrid?.let { WearDomainResolver.formatKw(abs(it)) } ?: "—",
                icon = Icons.Filled.ElectricBolt,
                tint = gridColor,
            )
        }
    }
}

@Composable
internal fun EnergyMetricRow(label: String, value: String, icon: ImageVector, tint: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(WearColors.Surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(10.dp))
        Text(label, color = WearColors.InkMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.size(6.dp))
        Text(value, color = WearColors.Ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

// MARK: - 7. Security, Locks & Alarm

