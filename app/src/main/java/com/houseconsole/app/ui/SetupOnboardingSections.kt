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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.QrEncoder
import com.houseconsole.app.core.QrDecoder
import com.houseconsole.app.ha.HaAlertCallClient
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ha.LanPairingManager
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * Two-Door landing selector shown on Step 0 of SetupWizard for brand-new installs:
 * - "Join a Home" (primary CTA): QR scan, 10-min `housecontrol://pair` link, or LAN PAKE invite
 * - "Set Up New Home": server discovery, URLs, and Token/OAuth sign-in
 */
@Composable
fun SetupTwoDoorStep0Selector(
    http: OkHttpClient,
    fieldColors: TextFieldColors,
    onSelectNewHome: () -> Unit,
    onScannedHaUrl: (url: String, token: String?) -> Unit,
    onPairBundle: (LanPairingManager.PairingBundle) -> Unit,
    onDevicePaired: (baseUrl: String, homeName: String, token: String) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var showQrScanner by remember { mutableStateOf(false) }
    var showManualJoin by remember { mutableStateOf(false) }
    var linkInput by remember { mutableStateOf("") }
    var pinInput by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf(android.os.Build.MODEL?.takeIf { it.isNotBlank() } ?: "House Control") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun redeemDeviceLink(link: QrDecoder.SetupQrResult.DevicePairingLink) {
        busy = true; errorMsg = null
        scope.launch {
            HaAlertCallClient.exchangePairingCode(http, link.baseUrl, link.code, deviceName)
                .onSuccess { res ->
                    busy = false
                    onDevicePaired(res.baseUrl, res.homeName, res.accessToken)
                }
                .onFailure { err ->
                    busy = false
                    errorMsg = err.message ?: "Pairing failed. Check the link and try again."
                    showManualJoin = true
                }
        }
    }

    if (showQrScanner) {
        LanPairingQrScannerDialog(
            onScanned = { raw ->
                showQrScanner = false
                when (val parsed = QrDecoder.parseSetupQrPayload(raw)) {
                    is QrDecoder.SetupQrResult.DevicePairingLink -> {
                        linkInput = parsed.uri
                        redeemDeviceLink(parsed)
                    }
                    is QrDecoder.SetupQrResult.PairingLink -> {
                        linkInput = parsed.uri
                        errorMsg = null
                        showManualJoin = true
                    }
                    is QrDecoder.SetupQrResult.HaUrl -> onScannedHaUrl(parsed.url, null)
                    is QrDecoder.SetupQrResult.CompanionJson -> onScannedHaUrl(parsed.url, parsed.token)
                    is QrDecoder.SetupQrResult.Invalid -> {
                        errorMsg = parsed.reason
                        showManualJoin = true
                    }
                }
            },
            onClose = { showQrScanner = false },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Welcome to House Control", style = WcType.headlineSm, color = t.ink)
        Text(
            "Local-first control for your home. Join an existing setup with a single scan, or connect your Home Assistant directly.",
            style = WcType.bodySm,
            color = t.inkMuted,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(t.accent.copy(alpha = 0.11f))
                .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MdiIcon("qrcode", t.accent, Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Join a Home", style = WcType.body.copy(fontWeight = FontWeight.Bold), color = t.ink)
                    Text("Scan an invite QR or paste a pairing link from another device.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
                    onClick = { showQrScanner = true },
                ) { Text(if (busy) "Connecting…" else "Scan QR Code") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { showManualJoin = !showManualJoin },
                ) { Text(if (showManualJoin) "Hide Code" else "Enter Link / Code", color = t.accent) }
            }
            if (showManualJoin) {
                OutlinedTextField(
                    value = linkInput,
                    onValueChange = { linkInput = it; errorMsg = null },
                    label = { Text("Pairing Link (housecontrol://pair or housepair://)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                val isLanLink = LanPairingManager.parsePairingInput(linkInput) != null
                if (isLanLink) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter(Char::isDigit).take(6); errorMsg = null },
                        label = { Text("6-Digit LAN Confirmation PIN") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    OutlinedTextField(
                        value = deviceName,
                        onValueChange = { deviceName = it },
                        label = { Text("This Device's Name") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                errorMsg?.let { Text(it, style = WcType.bodySm, color = t.alert) }
                Button(
                    enabled = !busy && linkInput.isNotBlank() && (!isLanLink || pinInput.length == 6),
                    colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
                    onClick = {
                        val parsedDevice = CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri(linkInput)
                        if (parsedDevice != null) {
                            redeemDeviceLink(QrDecoder.SetupQrResult.DevicePairingLink(parsedDevice.baseUrl, parsedDevice.code, linkInput.trim()))
                        } else if (isLanLink) {
                            busy = true; errorMsg = null
                            scope.launch {
                                val res = LanPairingManager.receiveFromSession(linkInput, pinInput, http)
                                busy = false
                                res.onSuccess { onPairBundle(it) }
                                    .onFailure { err -> errorMsg = err.message ?: "Pairing failed — check link, PIN, and Wi-Fi." }
                            }
                        } else {
                            errorMsg = "Unrecognized link. Expected housecontrol://pair?… or housepair://…"
                        }
                    },
                ) { Text(if (busy) "Joining…" else "Connect & Join") }
            } else {
                errorMsg?.let { Text(it, style = WcType.bodySm, color = t.alert) }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(t.sunken)
                .border(1.dp, t.border, RoundedCornerShape(16.dp))
                .clickable(onClick = onSelectNewHome)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MdiIcon("home-modern", t.ink, Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text("Set Up New Home", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text("Discover Home Assistant on Wi-Fi or enter its URL & token.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            MdiIcon("chevron-right", t.inkMuted, Modifier.size(20.dp))
        }
    }
}

/**
 * Unified 3-tab admin invite dialog consolidating:
 * 1. QR Device Pairing (single-use 10-min `housecontrol://pair` token)
 * 2. LAN Quick Transfer (same-Wi-Fi PAKE session with 6-digit PIN)
 * 3. Guest Magic Pass (time-limited guest access link)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnifiedInviteHouseholdDialog(
    appConfig: AppConfig,
    haAccounts: List<HaSocket.HaAccount>,
    entities: Map<String, com.houseconsole.app.ha.Entity>,
    areas: List<com.houseconsole.app.ha.Area>,
    onBuildBundle: ((String) -> LanPairingManager.PairingBundle?)?,
    onCopyText: (String) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var activeTab by remember { mutableIntStateOf(0) }
    val tabs = buildList {
        add(0 to "QR Device")
        if (onBuildBundle != null) add(1 to "LAN Transfer")
        add(2 to "Magic Pass")
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Invite to Home", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tabs.forEach { (id, label) ->
                        val sel = activeTab == id
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) t.accent else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                .clickable { activeTab = id }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(label, style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink)
                        }
                    }
                }
                when (activeTab) {
                    0 -> QrDevicePairingAdminCard(
                        haAccounts = haAccounts,
                        onCopyText = { _, link -> onCopyText(link) },
                    )
                    1 -> if (onBuildBundle != null) {
                        LanTransferInlineSection(
                            onBuildBundle = onBuildBundle,
                            haAccounts = haAccounts,
                            onCopyText = onCopyText,
                        )
                    }
                    2 -> {
                        val haUrl = appConfig.haRemoteUrl.ifBlank { appConfig.haLocalUrl }
                        val areaIds = remember(areas) { areas.map { it.id }.toSet() }
                        val summaries = remember(areas, entities) {
                            areas.map { a ->
                                val lightsCount = entities.values.count { it.domain == "light" }
                                AreaSummary(
                                    area = a,
                                    lightsOn = 0,
                                    lights = lightsCount,
                                    lightIds = emptyList(),
                                    coversOpen = 0,
                                    covers = 0,
                                    temp = null,
                                )
                            }
                        }
                        MagicPassIssuerSection(
                            haUrl = haUrl,
                            allowedAreaIds = areaIds,
                            wifiSsid = appConfig.entities.guestStay.wifiSsid,
                            wifiPassword = appConfig.entities.guestStay.wifiPassword,
                            welcomeNote = appConfig.entities.guestStay.guestName.let { if (it.isBlank()) "Welcome!" else "Welcome, $it!" },
                            summaries = summaries,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanTransferInlineSection(
    onBuildBundle: (String) -> LanPairingManager.PairingBundle?,
    haAccounts: List<HaSocket.HaAccount>,
    onCopyText: (String) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var selectedRole by remember { mutableStateOf(LanPairingManager.ROLE_ADULT) }
    var session by remember { mutableStateOf<LanPairingManager.ActiveSession?>(null) }
    var pairStatus by remember { mutableStateOf("Waiting for invitee on same Wi-Fi…") }
    var secondsLeft by remember { mutableIntStateOf(90) }
    DisposableEffect(selectedRole) {
        val created = onBuildBundle(selectedRole)?.let { b ->
            LanPairingManager.startSenderSession(scope, b) { pairStatus = "Invite delivered!" }
        }
        pairStatus = "Waiting for invitee on same Wi-Fi…"
        session = created
        onDispose { created?.close(); session = null }
    }
    LaunchedEffect(session) {
        val s = session ?: return@LaunchedEffect
        while (true) {
            val rem = ((s.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
            secondsLeft = rem
            if (rem <= 0) { pairStatus = "Expired — switch role to regenerate."; break }
            delay(1000L)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                LanPairingManager.ROLE_ADULT to "Adult",
                LanPairingManager.ROLE_KID to "Kid",
                LanPairingManager.ROLE_SENIOR to "Easy Read",
                LanPairingManager.ROLE_GUEST to "Guest",
                LanPairingManager.ROLE_ADMIN_DEVICE to "My Device",
            ).forEach { (id, lbl) ->
                val sel = selectedRole == id
                Text(
                    lbl,
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = if (sel) t.onAccent else t.inkMuted,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken)
                        .clickable { selectedRole = id }.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        val activeSession = session
        if (activeSession == null) {
            Text("Connect to home Wi-Fi and sign in first.", style = WcType.bodySm, color = t.alert)
        } else {
            val matrix = remember(activeSession.uri) { QrEncoder.encode(activeSession.uri) }
            androidx.compose.foundation.Canvas(
                Modifier.size(152.dp).clip(RoundedCornerShape(12.dp)).background(Color.White).padding(8.dp),
            ) {
                val cell = size.width / matrix.size.toFloat()
                for (y in 0 until matrix.size) for (x in 0 until matrix.size) {
                    if (matrix.get(x, y)) drawRect(Color.Black, androidx.compose.ui.geometry.Offset(x * cell, y * cell), androidx.compose.ui.geometry.Size(cell, cell))
                }
            }
            Text("PIN: ${activeSession.pin}", style = WcType.headlineSm.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold), color = t.accent)
            Text("$pairStatus (${secondsLeft}s)", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            if (haAccounts.isNotEmpty() && selectedRole != LanPairingManager.ROLE_ADMIN_DEVICE) {
                Text("Invitee signs in with their own HA account after transfer.", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
            }
            OutlinedButton(onClick = { onCopyText(activeSession.uri) }) { Text("Copy LAN Link") }
        }
    }
}
