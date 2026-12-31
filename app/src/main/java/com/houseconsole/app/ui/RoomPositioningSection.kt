package com.houseconsole.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.houseconsole.app.positioning.RoomPositioningManager
import com.houseconsole.app.positioning.WifiFingerprintScanner
import kotlinx.coroutines.delay

/**
 * Room Positioning & Wi-Fi RSSI Calibration section inside Settings.
 * Lets the user toggle room detection, view live detected room + confidence, run 10-second
 * multi-scan room calibrations with live BSSID/RSSI readouts, manage profiles, and export/import JSON.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoomPositioningSection(
    manager: RoomPositioningManager,
    areas: List<AreaSummary>,
    pausedUntilIdle: Boolean = false,
) {
    val t = LocalWc.current
    val clipboard = LocalClipboardManager.current

    val enabled by manager.enabled.collectAsStateWithLifecycle()
    val autoMorph by manager.autoMorphRoom.collectAsStateWithLifecycle()
    val detected by manager.detectedRoom.collectAsStateWithLifecycle()
    val profile by manager.profile.collectAsStateWithLifecycle()
    val calibrating by manager.calibrating.collectAsStateWithLifecycle()
    val lastScan by manager.lastScan.collectAsStateWithLifecycle()

    var hasPerm by remember { mutableStateOf(manager.hasPermissions()) }
    var roomNameInput by remember { mutableStateOf("") }
    var selectedAreaId by remember { mutableStateOf<String?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var importOpen by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(3500)
            feedback = null
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPerm = manager.hasPermissions()
        if (hasPerm) {
            manager.onPermissionsGranted()
            pendingAction?.invoke()
            pendingAction = null
        } else {
            feedback = "Location & Nearby Wi-Fi permissions are required for Wi-Fi scanning."
        }
    }

    fun withPermissions(action: () -> Unit) {
        hasPerm = manager.hasPermissions()
        if (hasPerm) action()
        else {
            pendingAction = action
            permLauncher.launch(WifiFingerprintScanner.requiredPermissions())
        }
    }

    val connectedSsid = remember(hasPerm, lastScan) { manager.currentConnectedSsid() }

    WcCard(padding = 20.dp) {
        // Header + master toggle
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("ROOM POSITIONING", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
                Spacer(Modifier.height(2.dp))
                Text("Wi-Fi RSSI fingerprinting", style = WcType.bodySm, color = t.inkDim)
            }
            Switch(
                checked = enabled,
                onCheckedChange = { on ->
                    if (on) withPermissions { manager.setEnabled(true) }
                    else manager.setEnabled(false)
                },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = t.accent,
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = t.sunken,
                    uncheckedBorderColor = t.border,
                    uncheckedThumbColor = Color.White,
                ),
            )
        }

        // Live status card
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(if (enabled && detected != null) t.accent.copy(alpha = 0.12f) else t.sunken)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon("crosshairs-gps", if (enabled && detected != null) t.accent else t.inkMuted, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val roomText = detected?.roomName ?: if (profile.rooms.isEmpty()) "Not calibrated yet" else "Detecting…"
                Text(roomText, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                val sub = buildList {
                    detected?.let { d ->
                        add("${(d.confidence * 100).toInt()}% confidence")
                        val ageSec = ((System.currentTimeMillis() - d.lastUpdatedMs) / 1000L).coerceAtLeast(0)
                        add(if (ageSec < 5) "just now" else if (ageSec < 60) "${ageSec}s ago" else "${ageSec / 60}m ago")
                    } ?: run {
                        add(if (enabled) "Waiting for scan" else "Detection off")
                    }
                    if (enabled && pausedUntilIdle) add("Paused until 1m idle")
                }.joinToString(" · ")
                Text(sub, style = WcType.bodySm, color = t.inkMuted)
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { withPermissions { manager.scanNow(); feedback = "Running burst scan…" } }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("wifi", t.accent, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Scan", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, softWrap = false)
            }
        }

        // Auto-room morphing toggle
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(t.sunken)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Auto-open current room", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text(
                    if (autoMorph) "Switches screen to the room you walk into" else "Shows a subtle Follow-Me pill on Overview instead",
                    style = WcType.bodySm,
                    color = t.inkDim,
                )
            }
            Switch(
                checked = autoMorph,
                onCheckedChange = { manager.setAutoMorphRoom(it) },
                colors = SwitchDefaults.colors(
                    checkedTrackColor = t.accent,
                    checkedThumbColor = Color.White,
                    uncheckedTrackColor = t.surface,
                    uncheckedBorderColor = t.border,
                    uncheckedThumbColor = Color.White,
                ),
            )
        }

        // Optional UniFi SSID filter
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val activeFilter = profile.ssidFilter.joinToString(", ")
            Text(
                if (activeFilter.isEmpty()) "Network: All SSIDs" else "SSID filter: $activeFilter",
                style = WcType.bodySm,
                color = t.inkMuted,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (connectedSsid != null && connectedSsid !in profile.ssidFilter) {
                Text(
                    "Use \"$connectedSsid\"",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = t.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent.copy(alpha = 0.14f))
                        .clickable { manager.updateFilters(listOf(connectedSsid), profile.bssidPrefixes); feedback = "Filtering to SSID \"$connectedSsid\"" }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            } else if (profile.ssidFilter.isNotEmpty()) {
                Text(
                    "Show all",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .clickable { manager.updateFilters(emptyList(), emptyList()); feedback = "SSID filter cleared" }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }

        // Calibration capture section
        Spacer(Modifier.height(16.dp))
        Text("CALIBRATE A ROOM", style = WcType.label, color = t.inkMuted)
        Spacer(Modifier.height(8.dp))

        if (areas.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                areas.forEach { area ->
                    val sel = roomNameInput.equals(area.area.name, ignoreCase = true)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent else t.sunken)
                            .clickable(enabled = calibrating == null) {
                                roomNameInput = area.area.name
                                selectedAreaId = area.area.id
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(area.area.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = roomNameInput,
                onValueChange = {
                    roomNameInput = it
                    selectedAreaId = areas.firstOrNull { a -> a.area.name.equals(it.trim(), ignoreCase = true) }?.area?.id
                },
                placeholder = { Text("Room name (e.g. Kitchen)", style = WcType.bodySm, color = t.inkDim) },
                singleLine = true,
                enabled = calibrating == null,
                textStyle = WcType.bodySm.copy(color = t.ink),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = t.accent,
                    unfocusedBorderColor = t.border,
                    cursorColor = t.accent,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            if (calibrating == null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (roomNameInput.isNotBlank()) t.accent else t.sunken)
                        .clickable(enabled = roomNameInput.isNotBlank()) {
                            val name = roomNameInput.trim()
                            val areaId = selectedAreaId ?: areas.firstOrNull { it.area.name.equals(name, ignoreCase = true) }?.area?.id
                            withPermissions {
                                manager.startCalibration(name, areaId) { res ->
                                    feedback = res.fold(
                                        onSuccess = { "Saved \"$name\" (${it.aps.size} APs, ${it.samples.size} scans)" },
                                        onFailure = { "Calibration failed: ${it.message}" },
                                    )
                                }
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                ) {
                    Text(
                        "Calibrate (10s)",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = if (roomNameInput.isNotBlank()) Color.White else t.inkDim,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.alert.copy(alpha = 0.16f))
                        .clickable { manager.cancelCalibration(); feedback = "Calibration cancelled" }
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                ) {
                    Text("Cancel", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert, maxLines = 1, softWrap = false)
                }
            }
        }

        // Live calibration progress + visible BSSID/RSSI readout
        calibrating?.let { cal ->
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .padding(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Capturing \"${cal.roomName}\"…", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                    Text("${(cal.progress * 100).toInt()}% · ${cal.scansCaptured} scans", style = WcType.bodySm, color = t.accent)
                }
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { cal.progress },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
                    color = t.accent,
                    trackColor = t.border,
                    strokeCap = StrokeCap.Round,
                )
                if (cal.visibleAps.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    cal.visibleAps.take(6).forEach { ap ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                com.houseconsole.core.ha.HardwareIdRedactor.maskMac(ap.bssid, LocalRedactHardwareIds.current),
                                style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                color = t.ink,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                            )
                            Text(
                                ap.bandLabel,
                                style = WcType.label.copy(fontSize = 9.sp),
                                color = if (ap.isHighBand) t.accent else t.inkMuted,
                                modifier = Modifier.padding(horizontal = 6.dp),
                            )
                            Text(
                                "${ap.rssi} dBm",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = if (ap.rssi > -65) t.accent2 else t.inkMuted,
                            )
                        }
                    }
                }
            }
        }

        // Saved room profiles
        if (profile.rooms.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("CALIBRATED ROOMS (${profile.rooms.size})", style = WcType.label, color = t.inkMuted)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                profile.rooms.forEach { rm ->
                    val isCurrent = detected?.roomName.equals(rm.roomName, ignoreCase = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) t.accent.copy(alpha = 0.12f) else t.sunken)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(if (isCurrent) t.accent else t.inkDim))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(rm.roomName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            val hi = rm.aps.values.count { it.frequencyMhz >= 4900 }
                            Text("${rm.aps.size} APs ($hi 5/6GHz) · ${rm.samples.size} scans", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                        }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(enabled = calibrating == null) {
                                    roomNameInput = rm.roomName
                                    selectedAreaId = rm.areaId
                                    withPermissions {
                                        manager.startCalibration(rm.roomName, rm.areaId) { res ->
                                            feedback = res.fold(
                                                onSuccess = { "Updated \"${rm.roomName}\" (${it.aps.size} APs)" },
                                                onFailure = { "Calibration failed: ${it.message}" },
                                            )
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("refresh", t.inkMuted, Modifier.size(18.dp)) }
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(enabled = calibrating == null) { manager.deleteRoom(rm.roomName); feedback = "Deleted \"${rm.roomName}\"" },
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("delete-outline", t.alert, Modifier.size(18.dp)) }
                    }
                }
            }
        }

        // Export / Import JSON buttons
        Spacer(Modifier.height(14.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .clickable {
                        clipboard.setText(AnnotatedString(manager.exportJson()))
                        feedback = "Copied rooms_fingerprint.json to clipboard"
                    }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("content-copy", t.ink, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Export JSON", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .clickable { importOpen = true }
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("content-paste", t.ink, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import JSON", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            }
        }

        feedback?.let { msg ->
            Spacer(Modifier.height(10.dp))
            Text(msg, style = WcType.bodySm, color = t.accent)
        }
    }

    if (importOpen) {
        var raw by remember { mutableStateOf("") }
        var err by remember { mutableStateOf<String?>(null) }
        val shape = RoundedCornerShape(22.dp)
        Dialog(onDismissRequest = { importOpen = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(t.surface)
                    .border(1.dp, t.border, shape)
                    .padding(20.dp),
            ) {
                Text("Import rooms_fingerprint.json", style = WcType.headlineSm, color = t.ink)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = raw,
                    onValueChange = { raw = it; err = null },
                    placeholder = { Text("Paste exported JSON here…", style = WcType.bodySm, color = t.inkDim) },
                    textStyle = WcType.bodySm.copy(color = t.ink, fontSize = 12.sp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = t.accent, unfocusedBorderColor = t.border, cursorColor = t.accent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp),
                )
                err?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = WcType.bodySm, color = t.alert)
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .clickable { raw = clipboard.getText()?.text.orEmpty(); err = null }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) { Text("Paste", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink) }
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .clickable { importOpen = false }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) { Text("Cancel", style = WcType.bodySm, color = t.inkMuted) }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable {
                                manager.importJson(raw).fold(
                                    onSuccess = {
                                        feedback = "Imported ${it.rooms.size} room profile(s)"
                                        importOpen = false
                                    },
                                    onFailure = { err = it.message ?: "Invalid JSON" },
                                )
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) { Text("Import", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                }
            }
        }
    }
}
