package com.houseconsole.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.family.BleProximityManager
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreBleProximity
import com.houseconsole.core.ha.HardwareIdRedactor

/**
 * Clean-room on-demand foreground BLE "Hotter / Colder" Proximity Radar dialog (#17).
 * Permissions are requested exclusively inside this dialog when started; all scanning
 * and GATT connections stop immediately upon dismissal.
 */
@Composable
fun BleProximityRadarDialog(
    initialTargetName: String,
    entities: Map<String, Entity>,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val motion = LocalMotionLevel.current
    val redactIds = LocalRedactHardwareIds.current

    val manager = remember(ctx) { BleProximityManager(ctx) }
    val state by manager.state.collectAsStateWithLifecycle()
    var queryFilter by remember(initialTargetName) { mutableStateOf(initialTargetName) }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        manager.refreshCapabilities()
        if (granted.values.all { it }) {
            manager.startScan(initialHint = queryFilter)
        }
    }

    DisposableEffect(manager) {
        manager.refreshCapabilities()
        if (manager.hasScanPermission()) {
            manager.startScan(initialHint = initialTargetName)
        }
        onDispose { manager.release() }
    }

    val selectedDev = remember(state.selectedAddress, state.devices) {
        state.devices.firstOrNull { it.address == state.selectedAddress }
    }

    val proxyRoomHint = remember(entities, selectedDev, initialTargetName) {
        val snapshots = entities.values.map { e ->
            CoreBleProximity.BtProxySnapshot(
                entityId = e.id,
                name = e.name,
                state = e.state,
                areaName = e.str("area_name") ?: e.str("room"),
                source = e.str("source"),
                mac = e.str("mac") ?: e.str("address"),
            )
        }
        CoreBleProximity.resolveHaBtProxyRoom(
            snapshots = snapshots,
            targetName = selectedDev?.name ?: initialTargetName,
            targetMac = selectedDev?.address,
        )
    }

    val zoneColor = when (state.reading.zone) {
        CoreBleProximity.WarmthZone.RIGHT_HERE -> t.accent2
        CoreBleProximity.WarmthZone.HOT -> t.alert
        CoreBleProximity.WarmthZone.WARM -> WcTokens.Amber
        CoreBleProximity.WarmthZone.COOL -> t.accent
        CoreBleProximity.WarmthZone.COLD, CoreBleProximity.WarmthZone.STALE -> t.inkMuted
    }

    val animStrength by animateFloatAsState(
        targetValue = state.reading.normalizedStrength,
        animationSpec = tween(durationMillis = if (motion == MotionLevel.FULL) 260 else 0),
        label = "ble_radar_ring",
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ON-DEMAND BLE RADAR", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.accent)
                    Text(
                        if (initialTargetName.isBlank()) "Find Device Nearby" else "Find $initialTargetName",
                        style = WcType.headlineSm,
                        color = t.ink,
                    )
                }
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(t.sunken)
                        .border(1.dp, t.border, CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(20.dp)) }
            }

            if (!proxyRoomHint.isNullOrBlank()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.accent2.opacity(0.12f))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MdiIcon("access-point-network", t.accent2, Modifier.size(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text("HA Bluetooth Proxy", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                        Text(proxyRoomHint, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    }
                }
            }

            state.errorMessage?.let { msg ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(WcTokens.Amber.copy(alpha = 0.14f))
                        .padding(12.dp),
                ) {
                    Text(msg, style = WcType.bodySm, color = t.ink)
                }
            }

            // Warmth Gauge Card
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(t.sunken)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(136.dp)) {
                        val c = center
                        val maxR = size.minDimension * 0.48f
                        drawCircle(zoneColor.copy(alpha = 0.18f), radius = maxR, center = c, style = Stroke(width = 3f))
                        val innerR = (maxR * (0.45f + animStrength * 0.50f)).coerceAtMost(maxR)
                        drawCircle(zoneColor.copy(alpha = 0.36f), radius = innerR, center = c, style = Stroke(width = 5f))
                        drawCircle(zoneColor.copy(alpha = 0.16f), radius = maxR * 0.42f, center = c)
                    }
                    MdiIcon("access-point-network", zoneColor, Modifier.size(28.dp))
                }
                Text(
                    if (selectedDev == null) "Select a nearby Bluetooth signal" else state.reading.zone.label,
                    style = WcType.headlineSm,
                    color = t.ink,
                )
                Text(
                    if (selectedDev == null) {
                        if (state.scanning) "Foreground BLE scan active — no background tracking" else "Grant Bluetooth access to start radar"
                    } else {
                        "${state.reading.zone.distanceHint} · ${CoreBleProximity.formatDbm(state.reading.smoothedRssi)}${if (state.connectedGattActive) " · Live GATT" else ""}"
                    },
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!state.permissionGranted || !state.scanning) {
                        BleActionPill("radar", "Start Radar", filled = true, accent = t.accent) {
                            if (manager.hasScanPermission()) {
                                manager.startScan(initialHint = queryFilter)
                            } else {
                                permLauncher.launch(manager.requiredPermissions())
                            }
                        }
                    }
                    BleActionPill(
                        if (state.audioEnabled) "volume-high" else "volume-off",
                        if (state.audioEnabled) "Chime On" else "Muted",
                        filled = state.audioEnabled,
                        accent = zoneColor,
                    ) { manager.setAudioEnabled(!state.audioEnabled) }
                    if (selectedDev != null) {
                        BleActionPill("close", "Clear", filled = false, accent = t.inkMuted) {
                            manager.clearSelection()
                        }
                    }
                }
            }

            OutlinedTextField(
                value = queryFilter,
                onValueChange = { queryFilter = it },
                label = { Text("Filter nearby Bluetooth devices") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            val q = queryFilter.trim()
            val shown = remember(state.devices, q) {
                if (q.isEmpty()) state.devices else state.devices.filter { it.name.contains(q, ignoreCase = true) }
            }

            LazyColumn(
                Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shown, key = { it.address }) { dev ->
                    val sel = dev.address == state.selectedAddress
                    val maskedMac = HardwareIdRedactor.maskMac(dev.address, redactIds)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (sel) zoneColor.copy(alpha = 0.14f) else t.sunken)
                            .border(1.dp, if (sel) zoneColor else t.border, RoundedCornerShape(12.dp))
                            .clickable { manager.selectDevice(dev.address) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(dev.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "$maskedMac${if (dev.connectable) " · Connectable" else ""}",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("${dev.rawRssi} dBm", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) zoneColor else t.ink)
                    }
                }
            }
        }
    }
}

@Composable
private fun BleActionPill(
    icon: String,
    label: String,
    filled: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(50))
            .background(if (filled) accent else accent.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MdiIcon(icon, if (filled) t.onAccent else accent, Modifier.size(16.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = if (filled) t.onAccent else accent,
            maxLines = 1,
        )
    }
}

private fun Color.opacity(alpha: Float): Color = copy(alpha = alpha)
