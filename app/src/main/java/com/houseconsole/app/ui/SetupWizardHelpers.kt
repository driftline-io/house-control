package com.houseconsole.app.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.DiscoveredHaServer
import kotlinx.coroutines.launch

@Composable
internal fun SetupUrlFieldsSection(
    homeName: String,
    onHomeNameChange: (String) -> Unit,
    haLocalUrl: String,
    onHaLocalUrlChange: (String) -> Unit,
    haRemoteUrl: String,
    onHaRemoteUrlChange: (String) -> Unit,
    fieldColors: TextFieldColors,
) {
    OutlinedTextField(
        value = homeName,
        onValueChange = onHomeNameChange,
        label = { Text("Home Name (optional)") },
        placeholder = { Text("e.g. My Home (auto-filled from HA)") },
        singleLine = true,
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = haLocalUrl,
        onValueChange = onHaLocalUrlChange,
        label = { Text("Local Home Assistant URL") },
        placeholder = { Text("http://homeassistant.local:8123") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = haRemoteUrl,
        onValueChange = onHaRemoteUrlChange,
        label = { Text("Remote Home Assistant URL (optional)") },
        placeholder = { Text("https://ha.example.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        colors = fieldColors,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
internal fun SetupDiscoveredServersBanner(
    discoveredServers: List<DiscoveredHaServer>,
    haLocalUrl: String,
    onSelect: (DiscoveredHaServer) -> Unit,
) {
    if (discoveredServers.isEmpty()) return
    val t = LocalWc.current
    Spacer(Modifier.height(12.dp))
    Text("DISCOVERED ON YOUR WI-FI", style = WcType.label.copy(fontSize = 10.5.sp), color = t.accent2)
    Spacer(Modifier.height(6.dp))
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        discoveredServers.forEach { srv ->
            val selected = haLocalUrl.equals(srv.localUrl, ignoreCase = true)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) t.accent.copy(alpha = 0.14f) else t.sunken)
                    .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(12.dp))
                    .clickable { onSelect(srv) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("lan-connect", if (selected) t.accent else t.accent2, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(srv.serviceName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(srv.localUrl, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
                Text(if (selected) "Selected" else "Use", style = WcType.label.copy(fontSize = 11.sp), color = t.accent)
            }
        }
    }
}

@Composable
internal fun SetupAuthMethodFields(
    authMode: String,
    onSelectMode: (String) -> Unit,
    token: String,
    onTokenChange: (String) -> Unit,
    showToken: Boolean,
    onToggleShowToken: () -> Unit,
    signedIn: Boolean,
    oauthClientId: String,
    onOauthClientIdChange: (String) -> Unit,
    fieldColors: TextFieldColors,
) {
    val t = LocalWc.current
    Text("SIGN-IN METHOD", style = WcType.label, color = t.inkMuted)
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        listOf(
            AppConfig.AUTH_TOKEN to "Access Token",
            AppConfig.AUTH_OAUTH to "OAuth Sign-In",
        ).forEach { (mode, label) ->
            val selected = authMode == mode
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) t.accent else t.sunken)
                    .clickable { onSelectMode(mode) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = if (selected) t.onAccent else t.ink,
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    if (authMode == AppConfig.AUTH_TOKEN) {
        OutlinedTextField(
            value = token,
            onValueChange = onTokenChange,
            label = { Text("Long-Lived Access Token") },
            placeholder = { Text(if (signedIn) "Saved (leave blank to keep current)" else "Paste token from HA Profile → Security") },
            singleLine = true,
            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = onToggleShowToken) {
                    Text(if (showToken) "Hide" else "Show", color = t.accent, style = WcType.bodySm)
                }
            },
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "In Home Assistant, open your Profile → Security → Long-lived access tokens → Create token.",
            style = WcType.bodySm.copy(fontSize = 12.sp),
            color = t.inkMuted,
        )
        var showPairIntake by remember { mutableStateOf(false) }
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = { showPairIntake = true }) {
            Text("Use 10-Min Pairing Link", color = t.accent, style = WcType.bodySm)
        }
        if (showPairIntake) {
            QuickQrPairIntakeDialog(
                onPaired = { showPairIntake = false },
                onDismiss = { showPairIntake = false },
            )
        }
    } else {
        OutlinedTextField(
            value = oauthClientId,
            onValueChange = onOauthClientIdChange,
            label = { Text("OAuth Client ID URL") },
            placeholder = { Text("https://your-domain.com/app/") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "OAuth uses Home Assistant's browser login and requires a hosted Client ID URL that declares the app redirect URI.",
            style = WcType.bodySm.copy(fontSize = 12.sp),
            color = t.inkMuted,
        )
    }
}

@Composable
internal fun SetupDiscoveredHomeBanner(
    discoveredEntities: Map<String, Entity>,
    discoveredAreaCount: Int,
    onAutoDetectAfterAuth: (suspend () -> Int)?,
) {
    if (discoveredEntities.isEmpty() && discoveredAreaCount <= 0) return
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    Spacer(Modifier.height(14.dp))
    val lightCount = discoveredEntities.values.count { it.domain == "light" }
    val climateCount = discoveredEntities.values.count { it.domain == "climate" }
    val securityCount = discoveredEntities.values.count { it.domain in setOf("lock", "camera", "alarm_control_panel") }
    val solarCount = discoveredEntities.values.count { "solar" in it.id.lowercase() || "pv" in it.id.lowercase() || "battery_soc" in it.id.lowercase() }
    var autoDetectMsg by remember { mutableStateOf<String?>(null) }
    var autoDetecting by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.accent.copy(alpha = 0.08f))
            .border(1.dp, t.accent.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("YOUR HOME, DISCOVERED", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.9.sp), color = t.accent)
        Text(
            buildList {
                if (discoveredAreaCount > 0) add("$discoveredAreaCount areas")
                add("${discoveredEntities.size} entities")
                if (lightCount > 0) add("$lightCount lights")
                if (climateCount > 0) add("$climateCount climate")
                if (securityCount > 0) add("$securityCount security")
                if (solarCount > 0) add("solar/energy ready")
            }.joinToString(" · "),
            style = WcType.bodySm,
            color = t.ink,
        )
        if (onAutoDetectAfterAuth != null && discoveredEntities.isNotEmpty()) {
            OutlinedButton(
                enabled = !autoDetecting,
                onClick = {
                    autoDetecting = true
                    scope.launch {
                        val count = runCatching { onAutoDetectAfterAuth() }.getOrDefault(0)
                        autoDetectMsg = if (count > 0) {
                            "Matched $count solar, battery, EV, or appliance sensors automatically."
                        } else {
                            "Device mappings are already up to date."
                        }
                        autoDetecting = false
                    }
                },
            ) {
                Text(if (autoDetecting) "Scanning…" else "Auto-Detect Devices & Sensors")
            }
        }
        autoDetectMsg?.let { msg ->
            Text(msg, style = WcType.bodySm, color = t.accent2)
        }
    }
}

@Composable
internal fun SummaryRow(label: String, value: String) {
    val t = LocalWc.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
        Text(label, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, softWrap = false)
        Spacer(Modifier.width(12.dp))
        Text(
            value.ifBlank { "—" },
            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
            color = t.ink,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

internal data class ScannedHaQrResult(
    val haLocalUrl: String,
    val haRemoteUrl: String,
    val authMode: String,
    val token: String,
    val statusMsg: String,
)

internal fun applyScannedHaQr(
    url: String,
    scannedToken: String?,
    currentLocal: String,
    currentRemote: String,
    currentAuthMode: String,
    currentToken: String,
): ScannedHaQrResult {
    val isLocal = com.houseconsole.app.core.Endpoints.isLocalAddress(url)
    val hasToken = !scannedToken.isNullOrBlank()
    return ScannedHaQrResult(
        haLocalUrl = if (isLocal) url else currentLocal,
        haRemoteUrl = if (isLocal) currentRemote else url,
        authMode = if (hasToken) AppConfig.AUTH_TOKEN else currentAuthMode,
        token = if (hasToken) scannedToken else currentToken,
        statusMsg = if (hasToken) "Scanned Home Assistant URL and access token from QR." else "Scanned Home Assistant URL from QR — sign in below.",
    )
}

@Composable
internal fun SetupHaConnectionIntro() {
    val t = LocalWc.current
    var showSample by remember { mutableStateOf(false) }
    Text("Home Assistant Connection", style = WcType.headlineSm, color = t.ink)
    Spacer(Modifier.height(4.dp))
    Text(
        "Enter your Home Assistant address. Rooms, lights, climate, covers, media, weather, calendars, cameras, locks, and people are discovered automatically.",
        style = WcType.bodySm,
        color = t.inkMuted,
    )
    Spacer(Modifier.height(10.dp))
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.accent.copy(alpha = 0.12f))
            .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable { showSample = true }
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text("Try a sample home", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
    }
    if (showSample) {
        SampleHomePreviewDialog(onExit = { showSample = false })
    }
}

@Composable
internal fun SetupWizardFinishFooter(
    discoveredEntities: Map<String, Entity>,
    discoveredAreaCount: Int,
    onAutoDetectAfterAuth: (suspend () -> Int)?,
    easyDoorbell: Boolean,
    onDoorbellChange: (Boolean) -> Unit,
    easyLocation: Boolean,
    onRequestLocation: (Boolean) -> Unit,
    easyBigText: Boolean,
    onBigTextChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onLaunch: () -> Unit,
) {
    val t = LocalWc.current
    SetupDiscoveredHomeBanner(discoveredEntities, discoveredAreaCount, onAutoDetectAfterAuth)
    Spacer(Modifier.height(14.dp))
    EasyJoinQuickChoices(
        doorbell = easyDoorbell,
        onDoorbell = onDoorbellChange,
        location = easyLocation,
        onLocation = onRequestLocation,
        bigText = easyBigText,
        onBigText = onBigTextChange,
    )
    Spacer(Modifier.height(20.dp))
    var launching by remember { mutableStateOf(false) }
    LaunchedEffect(launching) {
        if (launching) {
            kotlinx.coroutines.delay(1_500L)
            launching = false
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        OutlinedButton(enabled = !launching, onClick = onBack) { Text("Back") }
        Button(
            enabled = !launching,
            colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
            onClick = {
                launching = true
                onLaunch()
            },
        ) { Text(if (launching) "Launching…" else "Launch Console") }
    }
}
