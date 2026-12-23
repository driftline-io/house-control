package com.houseconsole.tv.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.TvHouseApp
import com.houseconsole.tv.core.TvPairingServer
import com.houseconsole.tv.core.TvQrEncoder
import kotlinx.coroutines.launch

/**
 * 10-foot Google TV / Android TV Setup screen.
 * Primary path: scan the on-screen QR code on a phone (same Wi-Fi) and paste the Home Assistant URL
 * & Long-Lived Access Token with the 6-digit TV PIN — zero painful remote typing!
 * Secondary path: manual D-pad / keyboard URL & token entry.
 */
@Composable
fun TvSetupScreen(
    app: TvHouseApp,
    onSignedIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showManual by remember { mutableStateOf(false) }
    var homeName by remember { mutableStateOf("") }
    var localUrl by remember { mutableStateOf("http://homeassistant.local:8123") }
    var remoteUrl by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val pairingServer = remember {
        TvPairingServer(scope) { sub ->
            val targetUrl = sub.localUrl.ifBlank { sub.remoteUrl }
            val verify = app.ha.testConnection(targetUrl, sub.token)
            if (verify.isSuccess) {
                val detectedHome = sub.homeName.ifBlank { verify.getOrDefault("Home Assistant") }
                val ok = app.store.saveLogin(
                    localUrl = sub.localUrl,
                    remoteUrl = sub.remoteUrl,
                    token = sub.token,
                    homeName = detectedHome,
                    pairedViaPhone = true,
                )
                if (ok) {
                    app.ha.start()
                    Result.success(detectedHome)
                } else {
                    Result.failure(IllegalArgumentException("Please enter a valid Home Assistant URL and token."))
                }
            } else {
                verify
            }
        }
    }

    val pairSession by pairingServer.session.collectAsState()
    val signedIn by app.store.signedIn.collectAsState()

    LaunchedEffect(signedIn) {
        if (signedIn) onSignedIn()
    }

    DisposableEffect(Unit) {
        pairingServer.start()
        onDispose { pairingServer.stop() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF101C33), TvColors.Bg),
                    center = Offset(320f, 180f),
                    radius = 1200f,
                ),
            )
            .padding(horizontal = 40.dp, vertical = 24.dp),
    ) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(TvColors.Sky.copy(alpha = 0.16f))
                        .border(1.dp, TvColors.Sky.copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Home, null, tint = TvColors.Sky, modifier = Modifier.size(22.dp))
                }
                Column {
                    Text("House Console for Google TV", style = TvType.h1, color = TvColors.Ink)
                    Text(
                        "Connect Home Assistant to turn your living-room TV into a smart-home console & ambient display.",
                        style = TvType.body,
                        color = TvColors.InkMuted,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            if (!showManual) {
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Left: Scannable QR Code + 6-digit PIN
                    Column(
                        Modifier
                            .weight(0.95f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(22.dp))
                            .background(TvColors.Surface)
                            .border(1.dp, TvColors.Border, RoundedCornerShape(22.dp))
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Filled.QrCode2, null, tint = TvColors.Sky, modifier = Modifier.size(18.dp))
                            Text("PAIR FROM YOUR PHONE", style = TvType.eyebrow, color = TvColors.Sky)
                        }
                        Spacer(Modifier.height(12.dp))

                        val qrMatrix = remember(pairSession.pairUrl) {
                            pairSession.pairUrl.takeIf { it.isNotBlank() }?.let {
                                runCatching { TvQrEncoder.encode(it) }.getOrNull()
                            }
                        }

                        if (qrMatrix != null) {
                            Box(
                                Modifier
                                    .size(176.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White)
                                    .padding(10.dp),
                            ) {
                                Canvas(Modifier.fillMaxSize()) {
                                    val cell = size.width / qrMatrix.size
                                    for (y in 0 until qrMatrix.size) {
                                        for (x in 0 until qrMatrix.size) {
                                            if (qrMatrix.get(x, y)) {
                                                drawRect(
                                                    color = Color(0xFF070A10),
                                                    topLeft = Offset(x * cell, y * cell),
                                                    size = Size(cell + 0.5f, cell + 0.5f),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(
                                Modifier
                                    .size(176.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(TvColors.BgElevated),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("Starting LAN pairing…", style = TvType.bodySm, color = TvColors.InkMuted)
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Text("PAIRING PIN", style = TvType.eyebrow, color = TvColors.InkDim)
                        Spacer(Modifier.height(2.dp))
                        val formattedPin = pairSession.pin.chunked(3).joinToString("  ")
                        Text(
                            formattedPin.ifBlank { "---  ---" },
                            style = TvType.display.copy(fontFamily = FontFamily.Monospace, letterSpacing = 3.sp),
                            color = TvColors.Ink,
                        )
                        if (pairSession.shortUrl.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(pairSession.shortUrl, style = TvType.bodySm.copy(fontFamily = FontFamily.Monospace), color = TvColors.Sky)
                        }
                    }

                    // Right: Easy 3-step guide + Manual fallback button
                    Column(
                        Modifier.weight(1.15f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Fast 10-second setup", style = TvType.h1, color = TvColors.Ink)
                        SetupStepRow(
                            "1",
                            "Scan the QR code with your phone",
                            "Use the same Wi-Fi network as this TV. Credentials stay 100% local.",
                            Icons.Filled.PhoneAndroid,
                        )
                        SetupStepRow(
                            "2",
                            "Enter the 6-digit PIN & Home Assistant details",
                            "Paste your Home Assistant URL and Long-Lived Access Token from your phone.",
                            Icons.Filled.Wifi,
                        )
                        SetupStepRow(
                            "3",
                            "Instant living-room sync",
                            "Rooms, cameras, solar/battery flow, climate zones, scenes & ambient screensavers.",
                            Icons.Filled.Home,
                        )
                        pairSession.statusMessage?.let { msg ->
                            Text(msg, style = TvType.bodySm, color = TvColors.Amber)
                        }
                        Spacer(Modifier.height(4.dp))
                        TvFocusCard(
                            onClick = { showManual = true },
                            accent = TvColors.Sky,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Filled.Keyboard, null, tint = TvColors.Sky, modifier = Modifier.size(20.dp))
                                Column {
                                    Text("Enter URL & Token Manually on TV", style = TvType.h3, color = TvColors.Ink)
                                    Text("Use a TV keyboard or D-pad instead of QR pairing", style = TvType.bodySm, color = TvColors.InkMuted)
                                }
                            }
                        }
                    }
                }
            } else {
                // Manual TV setup form
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = TvColors.Sky,
                    unfocusedBorderColor = TvColors.Border,
                    focusedTextColor = TvColors.Ink,
                    unfocusedTextColor = TvColors.Ink,
                    focusedLabelColor = TvColors.Sky,
                    unfocusedLabelColor = TvColors.InkMuted,
                    cursorColor = TvColors.Sky,
                    focusedContainerColor = TvColors.BgElevated,
                    unfocusedContainerColor = TvColors.BgElevated,
                )
                Column(
                    Modifier
                        .fillMaxWidth(0.72f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Border, RoundedCornerShape(24.dp))
                        .padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Manual Home Assistant Sign-In", style = TvType.h2, color = TvColors.Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        OutlinedTextField(
                            value = homeName,
                            onValueChange = { homeName = it },
                            label = { Text("Home Name (optional)") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = localUrl,
                            onValueChange = { localUrl = it },
                            label = { Text("Local Home Assistant URL") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1.4f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        OutlinedTextField(
                            value = remoteUrl,
                            onValueChange = { remoteUrl = it },
                            label = { Text("Remote HTTPS URL (optional)") },
                            singleLine = true,
                            colors = fieldColors,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text("Long-Lived Access Token") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            colors = fieldColors,
                            modifier = Modifier.weight(1.4f),
                        )
                    }
                    errorMsg?.let { Text(it, style = TvType.bodySm, color = TvColors.Rose) }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvFocusCard(
                            onClick = { showManual = false; errorMsg = null },
                            accent = TvColors.InkMuted,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                        ) {
                            Text("Back to QR Code", style = TvType.h3, color = TvColors.Ink)
                        }
                        TvFocusCard(
                            onClick = {
                                if (testing) return@TvFocusCard
                                testing = true
                                errorMsg = null
                                scope.launch {
                                    val target = localUrl.ifBlank { remoteUrl }
                                    val res = app.ha.testConnection(target, token)
                                    testing = false
                                    if (res.isSuccess) {
                                        val ok = app.store.saveLogin(
                                            localUrl = localUrl,
                                            remoteUrl = remoteUrl,
                                            token = token,
                                            homeName = homeName.ifBlank { res.getOrDefault("Home Assistant") },
                                            pairedViaPhone = false,
                                        )
                                        if (ok) {
                                            app.ha.start()
                                            onSignedIn()
                                        }
                                    } else {
                                        errorMsg = res.exceptionOrNull()?.message ?: "Connection failed"
                                    }
                                }
                            },
                            accent = TvColors.Emerald,
                            active = true,
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                        ) {
                            Text(if (testing) "Connecting…" else "Test & Connect", style = TvType.h3, color = TvColors.Ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupStepRow(
    num: String,
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(TvColors.Surface.copy(alpha = 0.72f))
            .border(1.dp, TvColors.BorderSubtle, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(TvColors.Sky.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = TvColors.Sky, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("$num. $title", style = TvType.h3, color = TvColors.Ink)
            Spacer(Modifier.height(1.dp))
            Text(subtitle, style = TvType.bodySm, color = TvColors.InkMuted)
        }
    }
}
