package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.Endpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * First-run (and re-runnable from Settings) setup wizard:
 * Step 0: Home Assistant URL(s) + Long-Lived Access Token or OAuth sign-in
 * Step 2: Summary & Launch
 */
@Composable
fun SetupWizardScreen(
    initialConfig: AppConfig,
    signedIn: Boolean,
    authError: String?,
    http: OkHttpClient,
    onTestToken: suspend (url: String, token: String) -> Result<String>,
    onSaveToken: (config: AppConfig, token: String) -> Unit,
    onStartOAuth: (config: AppConfig) -> Unit,
    onFinish: (config: AppConfig) -> Unit,
    onPairBundle: ((com.houseconsole.app.ha.LanPairingManager.PairingBundle) -> Unit)? = null,
    initialLocationEnabled: Boolean = false,
    onSetLocationTracking: ((Boolean) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    initialStep: Int = 0,
    discoveredEntities: Map<String, com.houseconsole.app.ha.Entity> = emptyMap(),
    discoveredAreaCount: Int = 0,
    onAutoDetectAfterAuth: (suspend () -> Int)? = null,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    var step by remember(initialStep) { mutableIntStateOf(initialStep.coerceIn(0, 2)) }
    var showNewHomeForm by remember(initialConfig, signedIn) {
        mutableStateOf(signedIn || initialConfig.haLocalUrl.isNotBlank() || initialConfig.haRemoteUrl.isNotBlank())
    }
    val mdns = remember(ctx) { com.houseconsole.app.ha.HaMdnsDiscovery(ctx) }
    val discoveredServers by mdns.servers.collectAsStateWithLifecycle()
    androidx.compose.runtime.DisposableEffect(step) {
        if (step == 0) mdns.start() else mdns.stop()
        onDispose { mdns.stop() }
    }

    var homeName by remember(initialConfig) { mutableStateOf(initialConfig.homeName) }
    var haLocalUrl by remember(initialConfig) { mutableStateOf(initialConfig.haLocalUrl) }
    var haRemoteUrl by remember(initialConfig) { mutableStateOf(initialConfig.haRemoteUrl) }
    var authMode by remember(initialConfig) { mutableStateOf(initialConfig.authMode) }
    var token by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    var oauthClientId by remember(initialConfig) { mutableStateOf(initialConfig.oauthClientId) }

    var enable3d by remember(initialConfig) { mutableStateOf(false) }
    var houseLocalUrl by remember(initialConfig) { mutableStateOf(initialConfig.houseLocalUrl) }
    var houseRemoteUrl by remember(initialConfig) { mutableStateOf(initialConfig.houseRemoteUrl) }
    var easyDoorbell by remember(initialConfig) { mutableStateOf(initialConfig.entities.doorbellRingSound) }
    var easyLocation by remember(initialLocationEnabled) { mutableStateOf(initialLocationEnabled) }
    var easyBigText by remember(initialConfig) { mutableStateOf(initialConfig.uiMode == AppConfig.UI_MODE_SENIOR) }
    val locPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions(),
    ) { res ->
        val granted = res[android.Manifest.permission.ACCESS_FINE_LOCATION] == true || res[android.Manifest.permission.ACCESS_COARSE_LOCATION] == true
        easyLocation = granted
        if (granted) onSetLocationTracking?.invoke(true)
    }

    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var waitingOAuth by remember { mutableStateOf(false) }

    // Advance automatically when OAuth finishes
    LaunchedEffect(signedIn, waitingOAuth) {
        if (waitingOAuth && signedIn) {
            waitingOAuth = false
            statusMsg = "Signed in with Home Assistant."
            errorMsg = null
            step = 2
        }
    }
    LaunchedEffect(authError) {
        if (!authError.isNullOrBlank()) {
            waitingOAuth = false
            errorMsg = authError
        }
    }

    fun draftConfig(complete: Boolean = false) = initialConfig.copy(
        homeName = homeName.trim(),
        haLocalUrl = AppConfig.normalizeUrl(haLocalUrl),
        haRemoteUrl = AppConfig.normalizeUrl(haRemoteUrl, defaultHttps = true),
        authMode = authMode,
        oauthClientId = oauthClientId.trim(),
        enable3d = enable3d,
        device3dOverride = null,
        houseLocalUrl = AppConfig.normalizeUrl(houseLocalUrl),
        houseRemoteUrl = AppConfig.normalizeUrl(houseRemoteUrl, defaultHttps = true),
        homeWifiSsid = initialConfig.homeWifiSsid.ifBlank { Endpoints.currentWifiSsid().orEmpty() },
        uiMode = if (easyBigText) AppConfig.UI_MODE_SENIOR else initialConfig.uiMode,
        entities = initialConfig.entities.copy(doorbellRingSound = easyDoorbell),
        setupComplete = complete,
    )

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = t.ink,
        unfocusedTextColor = t.ink,
        focusedBorderColor = t.accent,
        unfocusedBorderColor = t.border,
        focusedLabelColor = t.accent,
        unfocusedLabelColor = t.inkMuted,
        cursorColor = t.accent,
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(t.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(t.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                        MdiIcon("home-automation", t.accent, Modifier.size(24.dp))
                    }
                    Column {
                        Text("House Control", style = WcType.headlineSm, color = t.ink)
                        Text(
                            when (step) {
                                0 -> "Connect your Home Assistant"
                                else -> "Ready to launch"
                            },
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                }
                if (onCancel != null) { TextButton(onClick = onCancel) { Text("Cancel", color = t.inkMuted) } }
            }
            // Step indicator
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Connect", "Finish").forEachIndexed { idx, label ->
                    val active = idx == step; val done = idx < step
                    Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(if (active) t.accent.copy(alpha = 0.14f) else t.sunken).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(if (active || done) t.accent else t.border), contentAlignment = Alignment.Center) {
                            Text(if (done) "✓" else "${idx + 1}", style = WcType.label.copy(fontSize = 11.sp), color = if (active || done) t.onAccent else t.inkMuted)
                        }
                        Text(label, style = WcType.bodySm.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal), color = if (active) t.ink else t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // Main step card
            WcCard(padding = 22.dp) {
                when (step) {
                    0 -> {
                        if (!showNewHomeForm) {
                            SetupTwoDoorStep0Selector(
                                http = http,
                                fieldColors = fieldColors,
                                onSelectNewHome = { showNewHomeForm = true; errorMsg = null; statusMsg = null },
                                onScannedHaUrl = { url, scannedToken ->
                                    val r = applyScannedHaQr(url, scannedToken, haLocalUrl, haRemoteUrl, authMode, token)
                                    haLocalUrl = r.haLocalUrl; haRemoteUrl = r.haRemoteUrl; authMode = r.authMode; token = r.token
                                    showNewHomeForm = true; errorMsg = null; statusMsg = r.statusMsg
                                },
                                onPairBundle = { bundle ->
                                    homeName = bundle.homeName; haLocalUrl = bundle.haLocalUrl; haRemoteUrl = bundle.haRemoteUrl
                                    authMode = bundle.authMode; oauthClientId = bundle.oauthClientId
                                    enable3d = bundle.enable3d; houseLocalUrl = bundle.houseLocalUrl; houseRemoteUrl = bundle.houseRemoteUrl
                                    easyBigText = bundle.suggestedUiMode == AppConfig.UI_MODE_SENIOR
                                    onPairBundle?.invoke(bundle)
                                    if (bundle.llatToken != null || bundle.refreshToken != null) { step = 2 }
                                    else { showNewHomeForm = true; statusMsg = "Invited — sign in below with your Home Assistant account." }
                                },
                                onDevicePaired = { baseUrl, pairedHome, pairedTok ->
                                    val isRem = baseUrl.startsWith("https://", true)
                                    if (isRem) haRemoteUrl = baseUrl else haLocalUrl = baseUrl
                                    if (pairedHome.isNotBlank()) homeName = pairedHome
                                    authMode = AppConfig.AUTH_TOKEN
                                    onSaveToken(draftConfig(complete = false), pairedTok)
                                    statusMsg = "Paired with ${pairedHome.ifBlank { "Home Assistant" }}"
                                    step = 2
                                },
                            )
                        } else {
                        SetupHaConnectionIntro()
                        SetupDiscoveredServersBanner(discoveredServers, haLocalUrl) { srv ->
                            haLocalUrl = srv.localUrl; if (homeName.isBlank()) homeName = srv.serviceName; errorMsg = null
                        }
                        if (onPairBundle != null) {
                            LanPairingJoinCard(http = http, fieldColors = fieldColors, onScannedHaUrl = { url, scannedToken ->
                                val r = applyScannedHaQr(url, scannedToken, haLocalUrl, haRemoteUrl, authMode, token)
                                haLocalUrl = r.haLocalUrl; haRemoteUrl = r.haRemoteUrl; authMode = r.authMode; token = r.token; errorMsg = null; statusMsg = r.statusMsg
                            }) { bundle ->
                                homeName = bundle.homeName; haLocalUrl = bundle.haLocalUrl; haRemoteUrl = bundle.haRemoteUrl
                                authMode = bundle.authMode; oauthClientId = bundle.oauthClientId
                                enable3d = bundle.enable3d; houseLocalUrl = bundle.houseLocalUrl; houseRemoteUrl = bundle.houseRemoteUrl
                                easyBigText = bundle.suggestedUiMode == AppConfig.UI_MODE_SENIOR
                                onPairBundle(bundle)
                                if (bundle.llatToken != null || bundle.refreshToken != null) { step = 2 }
                                else { statusMsg = "Invited (${com.houseconsole.app.ha.LanPairingManager.roleLabel(bundle.inviteRole)}) — sign in below with your Home Assistant account." }
                            }
                        }
                        Spacer(Modifier.height(16.dp))

                        SetupUrlFieldsSection(
                            homeName = homeName, onHomeNameChange = { homeName = it },
                            haLocalUrl = haLocalUrl, onHaLocalUrlChange = { haLocalUrl = it; errorMsg = null },
                            haRemoteUrl = haRemoteUrl, onHaRemoteUrlChange = { haRemoteUrl = it; errorMsg = null },
                            fieldColors = fieldColors,
                        )

                        Spacer(Modifier.height(18.dp))
                        SetupAuthMethodFields(
                            authMode = authMode,
                            onSelectMode = { authMode = it; errorMsg = null; statusMsg = null },
                            token = token,
                            onTokenChange = { token = it; errorMsg = null },
                            showToken = showToken,
                            onToggleShowToken = { showToken = !showToken },
                            signedIn = signedIn,
                            oauthClientId = oauthClientId,
                            onOauthClientIdChange = { oauthClientId = it; errorMsg = null },
                            fieldColors = fieldColors,
                        )

                        if (!errorMsg.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(errorMsg!!, style = WcType.bodySm, color = t.alert)
                        }
                        if (!statusMsg.isNullOrBlank()) {
                            Spacer(Modifier.height(12.dp))
                            Text(statusMsg!!, style = WcType.bodySm, color = t.accent2)
                        }

                        Spacer(Modifier.height(20.dp))
                        val haUrlsUnchanged = AppConfig.normalizeUrl(haLocalUrl) == initialConfig.haLocalUrl &&
                            AppConfig.normalizeUrl(haRemoteUrl, defaultHttps = true) == initialConfig.haRemoteUrl
                        val canKeepToken = authMode == AppConfig.AUTH_TOKEN &&
                            signedIn &&
                            initialConfig.authMode == AppConfig.AUTH_TOKEN &&
                            haUrlsUnchanged
                        val canKeepOAuth = authMode == AppConfig.AUTH_OAUTH &&
                            signedIn &&
                            initialConfig.authMode == AppConfig.AUTH_OAUTH &&
                            haUrlsUnchanged &&
                            oauthClientId.trim() == initialConfig.oauthClientId
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (canKeepOAuth) {
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = {
                                        errorMsg = null
                                        statusMsg = null
                                        if (oauthClientId.isBlank()) {
                                            errorMsg = "Enter your OAuth Client ID URL (or switch to Access Token)."
                                            return@OutlinedButton
                                        }
                                        waitingOAuth = true
                                        onStartOAuth(draftConfig(complete = false))
                                    },
                                ) {
                                    Text("Re-authenticate", color = t.ink)
                                }
                            }
                            Button(
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
                                onClick = {
                                    errorMsg = null
                                    statusMsg = null
                                    val testUrl = AppConfig.normalizeUrl(haLocalUrl.ifBlank { haRemoteUrl }, defaultHttps = haLocalUrl.isBlank())
                                    if (testUrl.isBlank()) {
                                        errorMsg = "Enter at least a local or remote Home Assistant URL."
                                        return@Button
                                    }
                                    if (authMode == AppConfig.AUTH_TOKEN) {
                                        if (token.isBlank() && canKeepToken) {
                                            // Keep existing saved token ONLY when HA URLs and auth mode are unchanged
                                            step = 2
                                            return@Button
                                        }
                                        if (token.isBlank()) {
                                            errorMsg = if (signedIn && !haUrlsUnchanged) {
                                                "Home Assistant URL changed — paste a fresh token to verify and sign in."
                                            } else {
                                                "Paste a Long-Lived Access Token from Home Assistant."
                                            }
                                            return@Button
                                        }
                                        busy = true
                                        scope.launch {
                                            val primary = AppConfig.normalizeUrl(haLocalUrl)
                                            val secondary = AppConfig.normalizeUrl(haRemoteUrl, defaultHttps = true)
                                            var res = if (primary.isNotBlank()) onTestToken(primary, token) else onTestToken(secondary, token)
                                            if (res.isFailure && primary.isNotBlank() && secondary.isNotBlank()) {
                                                res = onTestToken(secondary, token)
                                            }
                                            busy = false
                                            res.onSuccess { haLocationName ->
                                                if (homeName.isBlank() && haLocationName != "Home Assistant") {
                                                    homeName = haLocationName
                                                }
                                                onSaveToken(draftConfig(complete = false), token)
                                                statusMsg = "Connected to $haLocationName"
                                                step = 2
                                            }.onFailure { err ->
                                                errorMsg = err.message ?: "Could not connect to Home Assistant."
                                            }
                                        }
                                    } else if (canKeepOAuth) {
                                        // Already signed in via OAuth with unchanged URLs — skip re-auth!
                                        step = 2
                                    } else {
                                        if (oauthClientId.isBlank()) {
                                            errorMsg = "Enter your OAuth Client ID URL (or switch to Access Token)."
                                            return@Button
                                        }
                                        waitingOAuth = true
                                        onStartOAuth(draftConfig(complete = false))
                                    }
                                },
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = t.onAccent)
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(
                                    when {
                                        busy -> "Testing…"
                                        canKeepOAuth -> "Continue"
                                        authMode == AppConfig.AUTH_OAUTH -> "Sign in with Home Assistant"
                                        token.isBlank() && signedIn -> "Continue"
                                        else -> "Test & Continue"
                                    }
                                )
                            }
                        }
                        }
                    }

                    else -> {
                        Text("You're All Set", style = WcType.headlineSm, color = t.ink)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Your console is ready to connect to Home Assistant.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                        Spacer(Modifier.height(16.dp))

                        val cfg = draftConfig(complete = true)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SummaryRow("Home", cfg.homeName.ifBlank { "Auto from Home Assistant" })
                            SummaryRow("Home Assistant", cfg.haLocalUrl.ifBlank { cfg.haRemoteUrl })
                            if (cfg.haLocalUrl.isNotBlank() && cfg.haRemoteUrl.isNotBlank()) {
                                SummaryRow("Remote URL", cfg.haRemoteUrl)
                            }
                            SummaryRow("Auth", if (cfg.authMode == AppConfig.AUTH_OAUTH) "OAuth Sign-In" else "Long-Lived Access Token")
                        }

                        SetupWizardFinishFooter(
                            discoveredEntities = discoveredEntities,
                            discoveredAreaCount = discoveredAreaCount,
                            onAutoDetectAfterAuth = onAutoDetectAfterAuth,
                            easyDoorbell = easyDoorbell,
                            onDoorbellChange = { easyDoorbell = it },
                            easyLocation = easyLocation,
                            onRequestLocation = { want ->
                                easyLocation = want
                                if (want) locPermLauncher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                                else onSetLocationTracking?.invoke(false)
                            },
                            easyBigText = easyBigText,
                            onBigTextChange = { easyBigText = it },
                            onBack = { step = 2 },
                            onLaunch = {
                                onSetLocationTracking?.invoke(easyLocation)
                                onFinish(draftConfig(complete = true))
                            },
                        )
                    }
                }
            }
        }
    }
}
