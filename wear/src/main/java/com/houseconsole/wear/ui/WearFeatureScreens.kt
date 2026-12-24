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
                        val rUnit = if (live.isImperialDistance && ev.rangeUnit == "km") "mi" else ev.rangeUnit
                        Text("${it.roundToInt()} $rUnit", color = WearColors.InkMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun EnergyMetricRow(label: String, value: String, icon: ImageVector, tint: Color) {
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

@Composable
internal fun WearSecurityScreen(
    app: WearHouseApp,
    live: WearLiveState,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sec = remember(live.visibleEntities, live.sharedConfig) {
        WearDomainResolver.security(live.visibleEntities, live.sharedConfig.entities)
    }
    val hasAnySecurity = sec.locks.isNotEmpty() || sec.alarm != null || sec.openDoorsWindows.isNotEmpty() || sec.recentAlerts.isNotEmpty()

    WearListScaffold {
        item {
            WearSectionHeader(
                title = "Security",
                subtitle = when {
                    !hasAnySecurity -> "No sensors"
                    sec.unlockedCount > 0 -> "${sec.unlockedCount} unlocked"
                    sec.openDoorsWindows.isNotEmpty() -> "${sec.openDoorsWindows.size} open"
                    else -> "Protected"
                },
            )
        }
        if (!hasAnySecurity) {
            item {
                Text(
                    text = "No locks, alarms, or contact sensors configured",
                    color = WearColors.InkMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            return@WearListScaffold
        }

        // Locks
        if (sec.locks.isNotEmpty()) {
            items(sec.locks, key = { it.id }) { lock ->
                val locked = lock.state == "locked"
                if (locked) {
                    HoldToConfirmChip(
                        label = "Unlock ${lock.name}",
                        secondaryLabel = "Locked · Hold to unlock",
                        icon = Icons.Filled.Lock,
                        accent = WearColors.Emerald,
                        enabled = !live.isRestricted,
                        onConfirmed = {
                            scope.launch {
                                app.ha.callService("lock", "unlock", listOf(lock.id))
                                    .onSuccess { onToast("Unlocked ${lock.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                } else {
                    WearNavChip(
                        label = "Lock ${lock.name}",
                        secondary = "Unlocked · Tap to lock",
                        icon = Icons.Filled.LockOpen,
                        tint = WearColors.Coral,
                        onClick = {
                            scope.launch {
                                app.ha.callService("lock", "lock", listOf(lock.id))
                                    .onSuccess { onToast("Locked ${lock.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            }
        }

        // Alarm Panel
        sec.alarm?.let { alarm ->
            val disarmed = alarm.state == "disarmed"
            item { WearSectionHeader("Alarm", alarm.state.replace('_', ' ').replaceFirstChar { it.uppercase() }) }
            if (disarmed) {
                item {
                    WearNavChip(
                        label = "Arm Home",
                        icon = Icons.Filled.Shield,
                        tint = WearColors.Emerald,
                        onClick = {
                            scope.launch {
                                app.ha.callService("alarm_control_panel", "alarm_arm_home", listOf(alarm.id))
                                    .onSuccess { onToast("Armed Home") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
                item {
                    WearNavChip(
                        label = "Arm Away",
                        icon = Icons.Filled.Security,
                        tint = WearColors.Gold,
                        onClick = {
                            scope.launch {
                                app.ha.callService("alarm_control_panel", "alarm_arm_away", listOf(alarm.id))
                                    .onSuccess { onToast("Armed Away") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            } else {
                item {
                    HoldToConfirmChip(
                        label = "Disarm Alarm",
                        secondaryLabel = "${alarm.state.replace('_', ' ')} · Hold to disarm",
                        icon = Icons.Filled.Security,
                        accent = WearColors.Coral,
                        enabled = !live.isRestricted,
                        onConfirmed = {
                            scope.launch {
                                app.ha.callService("alarm_control_panel", "alarm_disarm", listOf(alarm.id))
                                    .onSuccess { onToast("Alarm disarmed") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            }
        }

        // Open Doors / Windows
        if (sec.openDoorsWindows.isNotEmpty()) {
            item { WearSectionHeader("Open Now", "${sec.openDoorsWindows.size} open") }
            items(sec.openDoorsWindows, key = { it.id }) { s ->
                EnergyMetricRow(s.name, "Open", Icons.Filled.DoorFront, WearColors.Coral)
            }
        }

        // Recent Motion / Safety
        if (sec.recentAlerts.isNotEmpty()) {
            item { WearSectionHeader("Active Sensors") }
            items(sec.recentAlerts, key = { it.id }) { a ->
                val isSafety = a.str("device_class") in setOf("smoke", "gas", "carbon_monoxide", "moisture", "safety")
                EnergyMetricRow(
                    label = a.name,
                    value = if (isSafety) "ALERT" else "Active",
                    icon = if (isSafety) Icons.Filled.Warning else Icons.Filled.NotificationsActive,
                    tint = if (isSafety) WearColors.Coral else WearColors.Gold,
                )
            }
        }
    }
}

// MARK: - 8. Family Presence & Voice Assist

@Composable
internal fun WearFamilyAssistScreen(
    app: WearHouseApp,
    live: WearLiveState,
    onLaunchVoiceInput: (prompt: String, onResult: (String) -> Unit) -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val family = remember(live.visibleEntities, live.sharedConfig) {
        WearDomainResolver.family(live.visibleEntities, live.sharedConfig.entities)
    }
    var asking by remember { mutableStateOf(false) }
    var lastSpoken by remember { mutableStateOf<String?>(null) }
    var lastReply by remember { mutableStateOf<String?>(null) }

    WearListScaffold {
        if (!live.isRestricted) {
            item { WearSectionHeader("Voice Assist") }
            item {
                WearNavChip(
                    label = if (asking) "Thinking…" else "Ask House Assist",
                    secondary = "Speak an HA command",
                    icon = Icons.Filled.Mic,
                    tint = WearColors.Violet,
                    onClick = {
                        if (asking) return@WearNavChip
                        onLaunchVoiceInput("Ask Home Assistant") { spoken ->
                            lastSpoken = spoken
                            asking = true
                            scope.launch {
                                val res = app.ha.runAssist(spoken)
                                lastReply = res.speech
                                asking = false
                                if (res.success) WearHaptics.confirm(ctx) else onToast(res.speech)
                            }
                        }
                    },
                )
            }
            if (!lastReply.isNullOrBlank()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(WearColors.SurfaceElevated)
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        lastSpoken?.let {
                            Text("“$it”", color = WearColors.InkMuted, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Text(lastReply!!, color = WearColors.Ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        item {
            WearSectionHeader("Family", if (family.isEmpty()) "No members" else "${family.count { it.isHome }} of ${family.size} home")
        }
        if (family.isEmpty()) {
            item { Text("No family trackers found", color = WearColors.InkMuted, fontSize = 12.sp) }
        } else {
            items(family, key = { it.id }) { m ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(WearColors.Surface)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (m.isPaused) Icons.Filled.VisibilityOff else Icons.Filled.Person,
                        contentDescription = m.name,
                        tint = when {
                            m.isPaused -> WearColors.InkMuted
                            m.isHome -> WearColors.Emerald
                            else -> WearColors.Accent
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.size(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, color = WearColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.locationLabel, color = if (m.isHome) WearColors.Emerald else WearColors.InkMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    m.batteryPct?.let { pct ->
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = "$pct%",
                            color = if (pct <= 20) WearColors.Coral else WearColors.InkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}
