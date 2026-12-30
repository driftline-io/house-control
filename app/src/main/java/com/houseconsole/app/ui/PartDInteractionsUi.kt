package com.houseconsole.app.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CARE_FMT = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.US)

/** Chronological household Care Log modal (#24) for meds, pets, bins, and chores. */
@Composable
fun CareLogDialog(
    entries: List<HouseholdDFeatures.CareLogEntry>,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(22.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("check-circle-outline", Color(0xFF119B67), Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Care & Task Log", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Text("Close", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, modifier = Modifier.clickable(onClick = onClose).padding(6.dp))
            }
            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (entries.isEmpty()) {
                    Text("No care tasks or household check-offs configured yet.", style = WcType.bodySm, color = t.inkMuted)
                } else entries.forEach { entry ->
                    val whenLabel = if (entry.timestampMs > 0L) CARE_FMT.format(Instant.ofEpochMilli(entry.timestampMs).atZone(homeZone)) else "Not logged"
                    val statusColor = if (entry.isDue) WcTokens.Amber else Color(0xFF119B67)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("${entry.actorName} · $whenLabel", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Text(
                            if (entry.isDue) "Due" else "Logged",
                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = statusColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(statusColor.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Family privacy audit card + modal trigger (#27 Who Can See Me). */
@Composable
fun FamilyPrivacyAuditCard(
    config: AppConfig,
    entities: Map<String, Entity>,
    selfPersonId: String?,
    aiGatewayOn: Boolean = false,
    onStopSharing: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    var openDialog by remember { mutableStateOf(false) }
    val summary = remember(config, entities, selfPersonId, aiGatewayOn) {
        HouseholdDFeatures.buildPrivacySummary(config, entities, selfPersonId, aiGatewayOn = aiGatewayOn)
    }
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(blue.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { MdiIcon("shield-lock-outline", blue, Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Location Privacy Audit", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    if (summary.isLocationPaused) "Your live pin is currently paused"
                    else if (summary.locationSharedWith.isEmpty()) "Only you can see your location right now"
                    else "Visible in household to ${summary.locationSharedWith.size} ${if (summary.locationSharedWith.size == 1) "person" else "people"}",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "Who sees me",
                style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = t.onAccent,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable { openDialog = true }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
    if (openDialog) {
        WhoCanSeeMeDialog(
            summary = summary,
            onStopSharingLocation = {
                onStopSharing?.invoke()
                openDialog = false
            },
            onClose = { openDialog = false },
        )
    }
}

/** Inline button to ring a family member's misplaced phone (#28). */
@Composable
fun RingLostPhoneChip(
    personName: String,
    notifyService: String?,
    onRingPhone: (suspend (String) -> Result<Unit>)?,
) {
    if (notifyService.isNullOrBlank() || onRingPhone == null) return
    val scope = rememberCoroutineScope()
    var status by remember(notifyService) { mutableStateOf<String?>(null) }
    var busy by remember(notifyService) { mutableStateOf(false) }
    LaunchedEffect(status) {
        if (status != null) {
            delay(3500)
            status = null
        }
    }
    val emerald = Color(0xFF119B67)
    val blue = Color(0xFF1684C4)
    val tint = when {
        status?.startsWith("Failed") == true -> Color(0xFFD93832)
        status != null -> emerald
        else -> blue
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .clickable(enabled = !busy) {
                busy = true
                scope.launch {
                    val res = onRingPhone(notifyService)
                    busy = false
                    status = if (res.isSuccess) "Rang" else "Failed"
                }
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MdiIcon("bell-ring-outline", tint, Modifier.size(12.dp))
        Text(
            when {
                busy -> "Ringing…"
                status != null -> status!!
                else -> "Ring"
            },
            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Inline Live / 24h Rewind header bar & lazy recorder scrubber for 2D Floorplan (#26). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FloorplanRewindBar(
    hasLoader: Boolean,
    rewindMode: Boolean,
    loadingHistory: Boolean,
    hasHistory: Boolean,
    hoursAgo: Int,
    timeLabel: String,
    accent: Color,
    track: Color,
    onSetRewind: (Boolean) -> Unit,
    onHoursChange: (Int) -> Unit,
) {
    val t = LocalWc.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(false to "Live", true to "24h Rewind").forEach { (isRewind, label) ->
                if (!hasLoader && isRewind) return@forEach
                val sel = rewindMode == isRewind
                Text(
                    label.uppercase(),
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold),
                    color = if (sel) t.onAccent else t.inkMuted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) accent else t.sunken)
                        .clickable { onSetRewind(isRewind) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            if (rewindMode) {
                Text(
                    when {
                        loadingHistory -> "Loading 24h history…"
                        !hasHistory -> "No recorder history for this window"
                        hoursAgo == 0 -> "Now ($timeLabel)"
                        else -> "-${hoursAgo}h · $timeLabel"
                    },
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = if (!hasHistory && !loadingHistory) WcTokens.Amber else t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
        }
        if (rewindMode) {
            HairlineTimelineScrubber(
                hoursAgo = hoursAgo,
                accent = accent,
                track = track,
                onChange = onHoursChange,
            )
        }
    }
}

/** Role-scoped Invite to Home (LAN QR) dialog replacing blanket admin-token cloning. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InviteToHomeLanDialog(
    onBuildBundle: (String) -> com.houseconsole.app.ha.LanPairingManager.PairingBundle?,
    onCopyText: (String) -> Unit,
    haAccounts: List<com.houseconsole.app.ha.HaSocket.HaAccount> = emptyList(),
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var selectedRole by remember { mutableStateOf(com.houseconsole.app.ha.LanPairingManager.ROLE_ADULT) }
    var selectedAccountName by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<com.houseconsole.app.ha.LanPairingManager.ActiveSession?>(null) }
    var pairStatus by remember { mutableStateOf("Waiting for invitee on same Wi-Fi…") }
    var secondsLeft by remember { androidx.compose.runtime.mutableIntStateOf(90) }
    androidx.compose.runtime.DisposableEffect(selectedRole) {
        val bundle = onBuildBundle(selectedRole)
        pairStatus = "Waiting for invitee on same Wi-Fi…"
        val created = bundle?.let { b ->
            com.houseconsole.app.ha.LanPairingManager.startSenderSession(scope, b) {
                pairStatus = "Invite delivered!"
            }
        }
        session = created
        onDispose {
            created?.close()
            session = null
        }
    }
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        while (true) {
            val rem = ((s.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            secondsLeft = rem
            if (rem <= 0) {
                pairStatus = "Code expired — switch role or reopen for a new PIN."
                break
            }
            delay(1000L)
        }
    }
    val activeSession = session
    val roles = listOf(
        com.houseconsole.app.ha.LanPairingManager.ROLE_ADULT to "Adult",
        com.houseconsole.app.ha.LanPairingManager.ROLE_KID to "Kid",
        com.houseconsole.app.ha.LanPairingManager.ROLE_SENIOR to "Senior",
        com.houseconsole.app.ha.LanPairingManager.ROLE_GUEST to "Guest",
        com.houseconsole.app.ha.LanPairingManager.ROLE_ADMIN_DEVICE to "My Device",
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Invite to Home (LAN QR)") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    roles.forEach { (roleId, label) ->
                        val active = selectedRole == roleId
                        Text(
                            label,
                            style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = if (active) t.onAccent else t.inkMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (active) t.accent else t.sunken)
                                .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(50))
                                .clickable { selectedRole = roleId }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                val isAdminClone = selectedRole == com.houseconsole.app.ha.LanPairingManager.ROLE_ADMIN_DEVICE
                val activeAccounts = remember(haAccounts) { haAccounts.filter { it.isActive } }
                if (!isAdminClone && activeAccounts.isNotEmpty()) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        activeAccounts.forEach { acc ->
                            val picked = selectedAccountName == acc.name
                            Text(
                                acc.name + if (acc.isOwner || acc.isAdmin) " (Admin)" else "",
                                style = WcType.label.copy(fontSize = 11.sp),
                                color = if (picked) t.onAccent else t.ink,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (picked) t.accent2 else t.sunken)
                                    .border(1.dp, if (picked) t.accent2 else t.border, RoundedCornerShape(50))
                                    .clickable { selectedAccountName = if (picked) null else acc.name }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                Text(
                    when {
                        isAdminClone -> "Transfers your own Admin login & token — use only on another device you own."
                        !selectedAccountName.isNullOrBlank() -> "Role: ${com.houseconsole.app.ha.LanPairingManager.roleLabel(selectedRole)} · Have $selectedAccountName sign in with their HA account after scanning (no admin key shared)."
                        else -> "Role: ${com.houseconsole.app.ha.LanPairingManager.roleLabel(selectedRole)} · Shares Home URLs & UI preset safely. Invitee signs in with their own HA account (no admin key shared)."
                    },
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (isAdminClone) WcTokens.Amber else t.inkMuted,
                )
                if (activeSession == null) {
                    Text("Connect to home Wi-Fi and sign in first to share a pairing session.", style = WcType.bodySm, color = t.alert)
                } else {
                    val matrix = remember(activeSession.uri) { com.houseconsole.app.core.QrEncoder.encode(activeSession.uri) }
                    androidx.compose.foundation.Canvas(
                        Modifier.size(164.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(10.dp),
                    ) {
                        val cell = size.width / matrix.size.toFloat()
                        for (y in 0 until matrix.size) {
                            for (x in 0 until matrix.size) {
                                if (matrix.get(x, y)) {
                                    drawRect(
                                        color = Color.Black,
                                        topLeft = androidx.compose.ui.geometry.Offset(x * cell, y * cell),
                                        size = androidx.compose.ui.geometry.Size(cell, cell),
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "6-Digit Confirmation PIN: ${activeSession.pin}",
                        style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                        color = t.accent,
                    )
                    Text(activeSession.uri, style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = t.inkMuted)
                    Text("$pairStatus (${secondsLeft}s)", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
                Spacer(Modifier.height(6.dp))
                QrDevicePairingAdminCard(
                    haAccounts = haAccounts,
                    onCopyText = { _, link -> onCopyText(link) },
                )
            }
        },
        confirmButton = {
            activeSession?.let { s -> androidx.compose.material3.TextButton(onClick = { onCopyText(s.uri) }) { Text("Copy Link") } }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onClose) { Text("Close") }
        },
    )
}

/** Expandable LAN invite/pairing receiver card shown on Step 0 of SetupWizard. */
@Composable
fun LanPairingJoinCard(
    http: okhttp3.OkHttpClient,
    fieldColors: androidx.compose.material3.TextFieldColors,
    onScannedHaUrl: ((url: String, token: String?) -> Unit)? = null,
    onReceived: (com.houseconsole.app.ha.LanPairingManager.PairingBundle) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var showPairDialog by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var pairLinkInput by remember { mutableStateOf("") }
    var pairPinInput by remember { mutableStateOf("") }
    var pairBusy by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }

    if (showQrScanner) {
        LanPairingQrScannerDialog(
            onScanned = { raw ->
                when (val parsed = com.houseconsole.app.core.QrDecoder.parseSetupQrPayload(raw)) {
                    is com.houseconsole.app.core.QrDecoder.SetupQrResult.PairingLink -> {
                        pairLinkInput = parsed.uri
                        pairError = null
                        showPairDialog = true
                    }
                    is com.houseconsole.app.core.QrDecoder.SetupQrResult.HaUrl -> {
                        pairError = null
                        showPairDialog = false
                        onScannedHaUrl?.invoke(parsed.url, null)
                    }
                    is com.houseconsole.app.core.QrDecoder.SetupQrResult.CompanionJson -> {
                        pairError = null
                        showPairDialog = false
                        onScannedHaUrl?.invoke(parsed.url, parsed.token)
                    }
                    is com.houseconsole.app.core.QrDecoder.SetupQrResult.Invalid -> {
                        pairError = parsed.reason
                        showPairDialog = true
                    }
                }
            },
            onClose = { showQrScanner = false },
        )
    }

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.accent.copy(alpha = 0.10f))
            .border(1.dp, t.accent.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .clickable { showPairDialog = !showPairDialog }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("cellphone-link", t.accent, Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Have an invite or pairing link?", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
                Text("Scan QR or import with your 6-digit PIN", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
            MdiIcon(if (showPairDialog) "chevron-up" else "chevron-down", t.accent, Modifier.size(18.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable { showQrScanner = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text("Scan QR", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent)
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.surface)
                    .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                    .clickable { showPairDialog = !showPairDialog }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(if (showPairDialog) "Hide Code Form" else "Enter Code", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
            }
        }
    }
    androidx.compose.animation.AnimatedVisibility(visible = showPairDialog) {
        Column(
            Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = pairLinkInput, onValueChange = { pairLinkInput = it; pairError = null },
                label = { Text("Invite / Pairing Link (housepair://ip:port/token)") },
                singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth(),
            )
            androidx.compose.material3.OutlinedTextField(
                value = pairPinInput, onValueChange = { pairPinInput = it.filter(Char::isDigit).take(6); pairError = null },
                label = { Text("6-Digit Confirmation PIN") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                colors = fieldColors, modifier = Modifier.fillMaxWidth(),
            )
            pairError?.let { Text(it, style = WcType.bodySm, color = t.alert) }
            androidx.compose.material3.Button(
                enabled = !pairBusy && pairLinkInput.isNotBlank() && pairPinInput.length == 6,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
                onClick = {
                    scope.launch {
                        pairBusy = true; pairError = null
                        val res = com.houseconsole.app.ha.LanPairingManager.receiveFromSession(pairLinkInput, pairPinInput, http)
                        pairBusy = false
                        res.onSuccess { bundle -> showPairDialog = false; onReceived(bundle) }
                            .onFailure { err -> pairError = err.message ?: "Pairing failed — check code, PIN & Wi-Fi" }
                    }
                },
            ) { Text(if (pairBusy) "Connecting…" else "Connect & Import") }
        }
    }
}
