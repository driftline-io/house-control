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
