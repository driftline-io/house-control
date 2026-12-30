package com.houseconsole.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Doorbell
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallState
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEntity
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLivingGlanceItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Concise living-room glance strip for the Google TV dashboard (temp, doors, timers, next event).
 */
@Composable
fun TvLivingGlanceStrip(items: List<TvLivingGlanceItem>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { "${it.label}_${it.value}" }) { item ->
            val accent = when (item.accentKey) {
                "emerald" -> TvColors.Emerald
                "amber" -> TvColors.Amber
                "red" -> TvColors.Red
                "violet" -> TvColors.Violet
                else -> TvColors.Sky
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(TvColors.Surface)
                    .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(item.label, style = TvType.eyebrow.copy(fontSize = 9.5.sp), color = accent, maxLines = 1, softWrap = false)
                Text(item.value, style = TvType.bodySm.copy(fontSize = 12.5.sp), color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * 10-foot Coordinated Alert Call Overlay for Google TV.
 * Never steals D-pad focus when passive; Back dismisses locally; sensitive actions require Hold-OK.
 */
@Composable
fun TvAlertCallOverlay(
    call: CoreAlertCallsAndPairing.AlertCallSnapshot,
    ha: TvHaClient,
    isRestricted: Boolean,
    onAnswer: () -> Unit,
    onDecline: () -> Unit,
    onHangup: () -> Unit,
    onRunAction: (String) -> Unit,
    onDismissLocal: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val preset = CoreAlertCallsAndPairing.presetById(call.preset)
    val accent = Color(preset.accentHex)
    val icon = when (preset.id) {
        "water_leak" -> Icons.Filled.WaterDrop
        "fire_gas", "intrusion" -> Icons.Filled.Warning
        "parcel" -> Icons.Filled.LocalShipping
        "gate" -> Icons.Filled.Security
        else -> Icons.Filled.Doorbell
    }
    var snap by remember(call.callId, call.snapshotUrl) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(call.callId, call.snapshotUrl) {
        if (call.snapshotUrl.isBlank()) {
            snap = null
            return@LaunchedEffect
        }
        snap = withContext(Dispatchers.IO) {
            ha.proxyImage(call.snapshotUrl)?.let { decodeTvSampledBitmap(it, maxW = 640, maxH = 360) }
        }
    }

    Column(
        modifier
            .width(380.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xF50B101B))
            .border(2.dp, accent.copy(alpha = 0.85f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(call.title, style = TvType.h2, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val statusText = if (call.state == AlertCallState.RINGING) call.body
                else CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(call.state, call.answeredByName)
                Text(statusText, style = TvType.bodySm, color = if (call.state == AlertCallState.ANSWERED) TvColors.Emerald else TvColors.InkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        if (snap != null) {
            Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black)) {
                Image(snap!!, call.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (call.state == AlertCallState.RINGING) {
                TvFocusCard(
                    onClick = onAnswer,
                    accent = TvColors.Emerald,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Call, null, tint = TvColors.Emerald, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Answer", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                    }
                }
                TvFocusCard(
                    onClick = onDecline,
                    accent = TvColors.Red,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CallEnd, null, tint = TvColors.Red, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Decline", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                    }
                }
            } else {
                TvFocusCard(
                    onClick = onHangup,
                    accent = TvColors.Red,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CallEnd, null, tint = TvColors.Red, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("End Call", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                    }
                }
                TvFocusCard(
                    onClick = onDismissLocal,
                    accent = TvColors.InkMuted,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text("Hide", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (!isRestricted && call.actions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(call.actions.take(4), key = { it.id }) { act ->
                    if (CoreAlertCallsAndPairing.isSensitiveAlertAction(act)) {
                        TvHoldToConfirmCard(
                            onConfirmed = { onRunAction(act.id) },
                            accent = TvColors.Amber,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.height(44.dp),
                        ) { _, holding, _ ->
                            Text(if (holding) "Hold…" else "Hold: ${act.label}", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, softWrap = false)
                        }
                    } else {
                        TvFocusCard(
                            onClick = { onRunAction(act.id) },
                            accent = accent,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.height(44.dp),
                        ) {
                            Text(act.label, style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        Text("Press BACK to hide · Navigate here to answer", style = TvType.bodySm.copy(fontSize = 10.sp), color = TvColors.InkDim)
    }
}

/** Passive Doorbell / Front-Motion PiP card (never steals D-pad focus mid-scroll). */
@Composable
internal fun TvDoorbellPipCard(
    event: TvDomainResolver.TvDoorbellPipEvent,
    ha: TvHaClient,
    isRestricted: Boolean,
    onUnlock: (() -> Unit)?,
    onOpenCameras: () -> Unit,
    onDismiss: () -> Unit,
    porchLight: TvEntity? = null,
    onQuickReply: (String) -> Unit = {},
) {
    var frame by remember(event.camera.entity.id) { mutableStateOf<ImageBitmap?>(null) }
    var fetchFailed by remember(event.camera.entity.id, event.triggeredAtMs) { mutableStateOf(false) }
    var sentReplyLabel by remember(event.triggeredAtMs) { mutableStateOf<String?>(null) }
    val replyScope = rememberCoroutineScope()

    LaunchedEffect(event.camera.entity.id, event.triggeredAtMs, event.camera.entity.available) {
        if (!event.camera.entity.available) { fetchFailed = true; return@LaunchedEffect }
        while (true) {
            val bmp = withContext(Dispatchers.IO) { ha.proxyImage(event.camera.proxyPath)?.let { decodeTvSampledBitmap(it, maxW = 640, maxH = 360) } }
            if (bmp != null) { frame = bmp; fetchFailed = false } else { fetchFailed = true }
            delay(1_200L)
        }
    }

    Column(
        Modifier.width(340.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xF00B1120))
            .border(1.5.dp, TvColors.Sky.copy(alpha = 0.65f), RoundedCornerShape(20.dp)).padding(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(175.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF050811))) {
            if (frame != null) Image(frame!!, event.camera.entity.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Filled.Videocam, null, tint = TvColors.InkDim, modifier = Modifier.size(38.dp).align(Alignment.Center))
            Box(Modifier.fillMaxWidth().height(60.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))))
            val (pipBadgeLabel, pipBadgeBg) = resolveTvDoorbellPipBadge(event.camera.entity.available, frame != null, fetchFailed)
            TvCameraStatusBadge(pipBadgeLabel, Color.White, modifier = Modifier.align(Alignment.TopStart).padding(8.dp), bgColor = pipBadgeBg, fontSize = 9.5.sp)
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(event.camera.entity.name, style = TvType.h3, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(event.triggerLabel, style = TvType.bodySm.copy(fontSize = 11.sp), color = Color.White.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onUnlock != null && !isRestricted) {
                TvHoldToConfirmCard(onConfirmed = onUnlock, accent = TvColors.Emerald, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) { _, holding, _ ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Emerald, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(if (holding) "Hold…" else "Hold Unlock", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.Ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            TvFocusCard(onClick = onOpenCameras, accent = TvColors.Sky, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp), modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Videocam, null, tint = TvColors.Sky, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Theater", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            TvFocusCard(onClick = onDismiss, accent = TvColors.InkMuted, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
                Icon(Icons.Filled.Close, "Dismiss", tint = TvColors.InkMuted, modifier = Modifier.size(16.dp))
            }
        }
        Text("Press BACK to dismiss · Navigate here to reply", style = TvType.bodySm.copy(fontSize = 10.sp), color = TvColors.InkDim)
        if (!isRestricted) {
            Spacer(Modifier.height(6.dp))
            TvDoorbellQuickRepliesRow(
                sentReplyLabel = sentReplyLabel, porchLightId = porchLight?.id, porchLightOn = porchLight?.isOn == true,
                onQuickReply = { label, msg -> onQuickReply(msg); sentReplyLabel = label },
                onTogglePorchLight = { id -> replyScope.launch { ha.callService("light", "toggle", id) } },
            )
        }
    }
}
