package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.audio.TabletAudioEndpoint
import com.houseconsole.app.intercom.ActiveLanCall
import com.houseconsole.app.intercom.LanPeerIntercomManager

@Composable
fun TabletAudioEndpointCard(
    enabled: Boolean,
    endpoint: TabletAudioEndpoint,
    onRunProtected: ((() -> Unit) -> Unit) = { it() },
    onToggle: (Boolean) -> Unit,
) {
    val t = LocalWc.current
    val state by endpoint.state.collectAsStateWithLifecycle()
    @Suppress("DEPRECATION")
    val clip = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    WcCard(padding = 18.dp) {
        Text(
            "SYNCHRONIZED AUDIO RECEIVER",
            style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
            color = t.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Enable LAN Audio Endpoint", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    if (enabled && state.running) {
                        "Listening at http://${state.boundAddress}:${state.port} · ${state.status}"
                    } else {
                        "Off by default · Let HA or sibling tablets play synced streams on this device"
                    },
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
            )
        }
        if (enabled) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.accent.copy(alpha = 0.14f))
                        .clickable {
                            onRunProtected {
                                clip.setText(AnnotatedString(endpoint.ensureBearerToken()))
                                copied = true
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (copied) "Token Copied ✓" else "Copy Audio Token",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.accent,
                        maxLines = 1,
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .clickable {
                            onRunProtected {
                                endpoint.rotateToken()
                                copied = false
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text("Rotate", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
            }
            state.lastError?.let { err ->
                Spacer(Modifier.height(6.dp))
                Text(err, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
            }
        }
    }
}

@Composable
fun LanPeerDiscoveryCard(
    enabled: Boolean,
    manager: LanPeerIntercomManager,
    onToggle: (Boolean) -> Unit,
) {
    val t = LocalWc.current
    val peers by manager.peers.collectAsStateWithLifecycle()

    WcCard(padding = 18.dp) {
        Text(
            "DIRECT LAN KIOSK CALLS",
            style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
            color = t.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Auto-Discover Sibling Tablets", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    if (enabled) {
                        if (peers.isEmpty()) "Listening on Wi-Fi · no sibling tablets seen yet" else "${peers.size} tablet${if (peers.size == 1) "" else "s"} ready on local network"
                    } else {
                        "Off by default · Direct room-to-room calls even if Home Assistant is offline"
                    },
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
            )
        }
        if (enabled && peers.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                peers.forEach { peer ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("tablet-dashboard", t.accent, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(peer.displayName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(peer.roomName.takeIf { it.isNotBlank() }, peer.host).joinToString(" · "),
                                style = WcType.label.copy(fontSize = 10.5.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                            )
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .clickable { manager.startCall(peer, video = false) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text("Call", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
                        if (peer.videoCapable) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(t.accent)
                                    .clickable { manager.startCall(peer, video = true) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) { Text("Video", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LanPeerCallOverlay(
    call: ActiveLanCall,
    remoteFrameBytes: ByteArray?,
    onAccept: () -> Unit,
    onHangup: () -> Unit,
) {
    val t = LocalWc.current
    val remoteBmp = rememberDecodedByteArrayBitmap(remoteFrameBytes, maxDimPx = 720)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.86f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        WcCard(padding = 24.dp, modifier = Modifier.padding(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "DIRECT LAN CALL · ${call.status.uppercase()}",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                    color = t.accent,
                )
                Text(call.peerName, style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                if (call.peerRoom.isNotBlank()) {
                    Text(call.peerRoom, style = WcType.bodySm, color = t.inkMuted)
                }
                if (remoteBmp != null) {
                    Image(
                        bitmap = remoteBmp,
                        contentDescription = "Remote tablet video",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    )
                } else {
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(t.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        MdiIcon(if (call.videoRequested) "video-outline" else "phone-in-talk", t.accent, Modifier.size(30.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (call.incoming && call.status == "ringing") {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF119B67))
                                .clickable(onClick = onAccept)
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                        ) { Text("Accept", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.alert)
                            .clickable(onClick = onHangup)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Text(
                            if (call.incoming && call.status == "ringing") "Decline" else "Hang Up",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                }
            }
        }
    }
}
