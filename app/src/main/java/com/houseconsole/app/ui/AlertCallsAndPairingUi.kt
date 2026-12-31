package com.houseconsole.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.QrEncoder
import com.houseconsole.app.doorbell.AlertCallLatencyTracer
import com.houseconsole.app.ha.HaSocket.HaAccount
import com.houseconsole.app.ha.HaAlertCallClient
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Settings card for generalized full-screen Alert Call presets (#1–#3) and
 * opt-in NTP-anchored push-to-ring latency & Doze diagnostics (#5).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertCallsPresetAndDiagnosticsCard() {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val app = ctx.applicationContext as HouseApp
    val scope = rememberCoroutineScope()
    val isAdmin by app.ha.isAdmin.collectAsStateWithLifecycle()
    var audioDefault by remember { mutableStateOf(AlertCallLatencyTracer.defaultAudioOutput(ctx)) }
    var traceEnabled by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var remoteTraces by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    val diagSnap = remember(ctx) { AlertCallLatencyTracer.captureDeviceDiagnostics(ctx) }
    val localTraces = remember(statusText) { AlertCallLatencyTracer.listLocalTraces(ctx) }

    LaunchedEffect(app.ha) {
        HaAlertCallClient.listAlerts(app.ha, limit = 5).onSuccess { snap ->
            traceEnabled = snap.traceLatency
            remoteTraces = snap.recentTraces
        }
    }

    Spacer(Modifier.height(14.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("bell-ring-outline", t.accent, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "ALERT CALL PRESETS & LATENCY DIAGNOSTICS",
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                color = t.inkMuted,
            )
        }
        Text(
            "Full-screen alerts warm camera HLS in parallel, sync first-to-answer cancels across phones, and keep critical hazards broadcasting until confirmed.",
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = t.inkMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CoreAlertCallsAndPairing.PRESETS.forEach { preset ->
                val accent = Color(preset.accentHex)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                        .clickable {
                            scope.launch {
                                HaAlertCallClient.startAlertCall(app.ha, preset = preset.id, isTest = true)
                                    .onSuccess { statusText = "Triggered test ${preset.title} alert." }
                                    .onFailure { statusText = it.message ?: "Connect HA Brain (v2.1+) to test." }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(preset.icon, accent, Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Test ${preset.title}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.ink, maxLines = 1, softWrap = false)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("speaker" to "Speaker", "earpiece" to "Earpiece").forEach { (id, label) ->
                val selected = audioDefault == id
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (selected) t.accent else t.surface)
                        .border(1.dp, if (selected) Color.Transparent else t.border, RoundedCornerShape(50))
                        .clickable {
                            audioDefault = id
                            AlertCallLatencyTracer.setDefaultAudioOutput(ctx, id)
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(label, style = WcType.label.copy(fontSize = 10.5.sp), color = if (selected) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                }
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable {
                        val yaml = "action: house_control.trigger_alert_call\ndata:\n  preset: water_leak\n  title: \"Laundry Leak\"\n  single_screen: true\n  broadcast: true"
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Alert Call YAML", yaml))
                        statusText = "Copied trigger_alert_call YAML."
                    }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("content-copy", t.inkMuted, Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text("Copy HA YAML", style = WcType.label.copy(fontSize = 10.5.sp), color = t.ink, maxLines = 1, softWrap = false)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon("speedometer", t.inkMuted, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Alert Latency & Doze Tracing", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    "Full-screen intent: ${if (diagSnap.fullScreenIntent) "OK" else "Blocked"} · Standby: ${diagSnap.standbyBucket} · Net: ${diagSnap.network}",
                    style = WcType.bodySm.copy(fontSize = 10.5.sp),
                    color = t.inkMuted,
                )
            }
            if (isAdmin) {
                Switch(
                    checked = traceEnabled,
                    onCheckedChange = { on ->
                        scope.launch {
                            HaAlertCallClient.setLatencyTracing(app.ha, on)
                                .onSuccess { traceEnabled = it; statusText = if (it) "Latency tracing enabled." else "Latency tracing disabled." }
                                .onFailure { statusText = it.message ?: "Admin required." }
                        }
                    },
                )
            }
        }
        val latestRemote = remoteTraces.firstOrNull()
        if (latestRemote != null) {
            val total = (latestRemote["total_ms"] as? JsonPrimitive)?.longOrNull
            val deliv = (latestRemote["delivery_ms"] as? JsonPrimitive)?.longOrNull
            val phone = (latestRemote["phone_ms"] as? JsonPrimitive)?.longOrNull
            val err = (latestRemote["sync_error_ms"] as? JsonPrimitive)?.longOrNull
            Text(
                "Latest trace: total ${total ?: "—"} ms · push ${deliv ?: "—"} ms · phone ${phone ?: "—"} ms (±${err ?: 0} ms)",
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = t.accent,
            )
        } else if (localTraces.isNotEmpty()) {
            val l = localTraces.first()
            Text(
                "Latest local trace: total ${l.totalMs ?: "—"} ms · phone ${l.phoneMs ?: "—"} ms (±${l.syncErrorMs} ms)",
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = t.accent,
            )
        }
        statusText?.let { msg ->
            Text(msg, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.accent)
        }
    }
}

/**
 * Admin card creating 10-minute single-use QR pairing codes that exchange once for revocable
 * per-device Home Assistant long-lived access tokens (#4).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QrDevicePairingAdminCard(
    haAccounts: List<HaAccount>,
    onCopyText: (String, String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val app = ctx.applicationContext as HouseApp
    val scope = rememberCoroutineScope()
    val cfg by app.config.config.collectAsStateWithLifecycle()
    var selectedUserId by remember(haAccounts) { mutableStateOf(haAccounts.firstOrNull()?.id.orEmpty()) }
    var useLocalUrl by remember { mutableStateOf(cfg.haRemoteUrl.isBlank()) }
    var pairing by remember { mutableStateOf<HaAlertCallClient.PairingQrResponse?>(null) }
    var devices by remember { mutableStateOf<List<HaAlertCallClient.PairedDeviceSummary>>(emptyList()) }
    var statusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(app.ha) {
        HaAlertCallClient.listPairedDevices(app.ha).onSuccess { devices = it }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("qrcode", t.accent, Modifier.size(18.dp))
            Spacer(Modifier.width(7.dp))
            Text("ONE-TIME 10-MIN QR PAIRING", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
        }
        Text(
            "Issues a single-use code valid for 10 minutes that creates a dedicated revocable Home Assistant token.",
            style = WcType.bodySm.copy(fontSize = 11.sp),
            color = t.inkMuted,
        )
        if (haAccounts.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                haAccounts.take(6).forEach { acct ->
                    val sel = selectedUserId == acct.id
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent else t.surface)
                            .clickable { selectedUserId = acct.id }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(acct.name.ifBlank { acct.id }, style = WcType.label.copy(fontSize = 10.5.sp), color = if (sel) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(true to "Local / VPN URL", false to "Remote URL").forEach { (isLocal, label) ->
                val enabled = if (isLocal) cfg.haLocalUrl.isNotBlank() else cfg.haRemoteUrl.isNotBlank()
                val sel = useLocalUrl == isLocal
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.surface)
                        .clickable(enabled = enabled) { useLocalUrl = isLocal }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(label, style = WcType.label.copy(fontSize = 10.5.sp), color = if (sel) t.onAccent else if (enabled) t.ink else t.inkDim, maxLines = 1, softWrap = false)
                }
            }
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(t.accent)
                .clickable {
                    val base = (if (useLocalUrl) cfg.haLocalUrl else cfg.haRemoteUrl).ifBlank { cfg.haLocalUrl }
                    if (selectedUserId.isBlank() || base.isBlank()) {
                        statusText = "Choose a Home Assistant user and URL first."
                        return@clickable
                    }
                    scope.launch {
                        HaAlertCallClient.createPairingQr(app.ha, selectedUserId, base)
                            .onSuccess { pairing = it; statusText = "Pairing QR ready (expires in 10 min)." }
                            .onFailure { statusText = it.message ?: "Pairing unavailable." }
                    }
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon("qrcode", t.onAccent, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Generate Pairing QR", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent)
        }
        pairing?.let { pq ->
            val matrix = remember(pq.deepLink) { runCatching { QrEncoder.encode(pq.deepLink) }.getOrNull() }
            if (matrix != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp)) {
                        Canvas(Modifier.size(168.dp)) {
                            val quiet = 2
                            val cell = size.minDimension / (matrix.size + quiet * 2)
                            for (y in 0 until matrix.size) {
                                for (x in 0 until matrix.size) {
                                    if (matrix.get(x, y)) {
                                        drawRect(Color(0xFF111315), Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { onCopyText("Pairing Link", pq.deepLink) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("content-copy", t.inkMuted, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy pairing link", style = WcType.label.copy(fontSize = 11.sp), color = t.ink)
            }
        }
        if (devices.isNotEmpty()) {
            Text("PAIRED DEVICES (${devices.size})", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
            devices.forEach { dev ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.surface)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(dev.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${dev.platform} · ${if (dev.hasPush) "push ready" else "WS only"}", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted)
                    }
                    MdiIcon(
                        "delete",
                        Color(0xFFEF4444),
                        Modifier
                            .size(20.dp)
                            .clickable {
                                scope.launch {
                                    HaAlertCallClient.revokePairedDevice(app.ha, dev.deviceId)
                                        .onSuccess {
                                            devices = devices.filterNot { it.deviceId == dev.deviceId }
                                            statusText = "Revoked ${dev.name} and deleted its HA token."
                                        }
                                        .onFailure { statusText = it.message ?: "Revoke failed." }
                                }
                            },
                    )
                }
            }
        }
        statusText?.let { msg ->
            Text(msg, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.accent)
        }
    }
}

/**
 * Dialog accepting a pasted or deep-linked `housecontrol://pair?url=...&code=...` URI,
 * exchanging the single-use code for a dedicated HA LLAT, and signing right in (#4).
 */
@Composable
fun QuickQrPairIntakeDialog(
    initialLink: String = "",
    onPaired: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as HouseApp
    val scope = rememberCoroutineScope()
    var linkDraft by remember(initialLink) { mutableStateOf(initialLink) }
    var deviceName by remember { mutableStateOf(Build.MODEL?.takeIf { it.isNotBlank() } ?: "House Control Phone") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Pair with 10-Min Link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Paste a housecontrol://pair link generated by an admin on another device.", style = WcType.bodySm)
                OutlinedTextField(
                    value = linkDraft,
                    onValueChange = { linkDraft = it; errorMsg = null },
                    label = { Text("Pairing Link") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    label = { Text("Device Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorMsg?.let { Text(it, style = WcType.bodySm, color = Color(0xFFEF4444)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && linkDraft.isNotBlank(),
                onClick = {
                    val parsed = CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri(linkDraft)
                    if (parsed == null) {
                        errorMsg = "Invalid pairing link or disallowed address."
                        return@TextButton
                    }
                    busy = true
                    errorMsg = null
                    scope.launch {
                        HaAlertCallClient.exchangePairingCode(app.http, parsed.baseUrl, parsed.code, deviceName)
                            .onSuccess { res ->
                                app.config.update { cur ->
                                    val isRemote = res.baseUrl.startsWith("https://", ignoreCase = true)
                                    cur.copy(
                                        homeName = res.homeName.ifBlank { cur.homeName },
                                        haLocalUrl = if (!isRemote) res.baseUrl else cur.haLocalUrl,
                                        haRemoteUrl = if (isRemote) res.baseUrl else cur.haRemoteUrl,
                                        setupComplete = true,
                                    )
                                }
                                app.auth.saveLongLivedToken(res.accessToken)
                                app.ha.start()
                                val did = AlertCallLatencyTracer.deviceId(ctx)
                                val pushSnap = com.houseconsole.app.doorbell.DoorbellPushPrefs.load(ctx, app.secrets)
                                val e2eKey = com.houseconsole.app.core.TofuTlsManager.getPushKey(app.secrets).orEmpty()
                                HaAlertCallClient.registerPairedDevice(
                                    ha = app.ha,
                                    deviceId = did,
                                    deviceName = deviceName,
                                    pushEndpoint = pushSnap.endpointUrl,
                                    pushSecret = pushSnap.payloadSecret,
                                    pushE2eKey = e2eKey,
                                )
                                busy = false
                                onPaired()
                            }
                            .onFailure {
                                busy = false
                                errorMsg = it.message ?: "Pairing failed."
                            }
                    }
                },
            ) { Text(if (busy) "Pairing…" else "Pair") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        },
    )
}
