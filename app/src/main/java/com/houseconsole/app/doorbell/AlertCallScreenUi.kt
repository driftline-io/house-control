package com.houseconsole.app.doorbell

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.houseconsole.app.HouseApp
import com.houseconsole.app.ha.HaAlertCallClient
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.MdiIcon
import com.houseconsole.app.ui.WcType
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Full-screen lock-screen UI for generalized & single-screen critical alert calls (#2, #3).
 * Displays preset badge, live active-entity chips, async camera snapshot (never blocking ring),
 * Speaker/Earpiece route toggle, guarded quick actions, and calm "Answered by ..." dismissal.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertCallScreenUi(
    ha: HaSocket,
    callId: String,
    initialPreset: String,
    initialTitle: String,
    initialBody: String,
    initialSingleScreen: Boolean,
    initialAudioOutput: String,
    allowControls: Boolean,
    onRunAfterUnlock: (() -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val deviceId = remember(ctx) { AlertCallLatencyTracer.deviceId(ctx) }
    val preset = remember(initialPreset) { CoreAlertCallsAndPairing.presetById(initialPreset) }
    val accent = remember(preset) { Color(preset.accentHex) }

    var snapshot by remember(callId) {
        mutableStateOf(
            CoreAlertCallsAndPairing.AlertCallSnapshot(
                callId = callId,
                preset = preset.id,
                state = CoreAlertCallsAndPairing.AlertCallState.RINGING,
                title = initialTitle.ifBlank { preset.title },
                body = initialBody.ifBlank { preset.defaultBody },
                singleScreen = initialSingleScreen,
                broadcast = preset.broadcast,
                audioOutput = CoreAlertCallsAndPairing.AudioOutputRoute.fromWire(initialAudioOutput),
            ),
        )
    }
    var audioRoute by remember(initialAudioOutput) {
        mutableStateOf(CoreAlertCallsAndPairing.AudioOutputRoute.fromWire(initialAudioOutput))
    }
    var snapshotBmp by remember { mutableStateOf<Bitmap?>(null) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var codePromptAction by remember { mutableStateOf<CoreAlertCallsAndPairing.AlertCallAction?>(null) }
    var pinInput by remember { mutableStateOf("") }

    fun applyAudioRoute(route: CoreAlertCallsAndPairing.AudioOutputRoute) {
        audioRoute = route
        AlertCallLatencyTracer.setDefaultAudioOutput(ctx, route.wire)
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = (route == CoreAlertCallsAndPairing.AudioOutputRoute.SPEAKER)
        }
    }

    // Apply preferred audio output on open and poll HA alert state for async snapshots & remote answer cancel.
    LaunchedEffect(callId) {
        applyAudioRoute(audioRoute)
        AlertCallLatencyTracer.mark(callId, "screen")
        if (callId.isBlank()) return@LaunchedEffect
        var markedLoaded = false
        while (true) {
            HaAlertCallClient.listAlerts(ha, limit = 12).onSuccess { list ->
                val live = list.calls.firstOrNull { it.callId == callId }
                if (live != null) {
                    snapshot = live
                    if (!markedLoaded) {
                        markedLoaded = true
                        AlertCallLatencyTracer.mark(callId, "loaded")
                        if (live.traceEnabled) {
                            launch { AlertCallLatencyTracer.submitReportIfTraced(ctx, ha, callId) }
                        }
                    }
                    val answeredElsewhere = live.state == CoreAlertCallsAndPairing.AlertCallState.ANSWERED &&
                        live.answeredBy.isNotBlank() &&
                        live.answeredBy != deviceId &&
                        !live.broadcast
                    if (answeredElsewhere || live.state in setOf(
                            CoreAlertCallsAndPairing.AlertCallState.CANCELLED,
                            CoreAlertCallsAndPairing.AlertCallState.MISSED,
                            CoreAlertCallsAndPairing.AlertCallState.ENDED,
                            CoreAlertCallsAndPairing.AlertCallState.DECLINED,
                        )
                    ) {
                        statusNotice = CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(live.state, live.answeredByName)
                        delay(2_800L)
                        onClose()
                        return@LaunchedEffect
                    }
                }
            }
            delay(1_500L)
        }
    }

    // Fetch non-blocking authenticated snapshot when HA signals it is ready.
    LaunchedEffect(snapshot.snapshotUrl) {
        val relUrl = snapshot.snapshotUrl
        if (relUrl.isBlank()) return@LaunchedEffect
        val app = ctx.applicationContext as HouseApp
        val base = (app.config.current.haLocalUrl.ifBlank { app.config.current.haRemoteUrl }).trimEnd('/')
        if (base.isBlank()) return@LaunchedEffect
        val token = app.auth.cachedAccessToken().orEmpty()
        val bmp = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$base$relUrl")
                    .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
                    .build()
                app.http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) null else BitmapFactory.decodeStream(res.body.byteStream())
                }
            }.getOrNull()
        }
        if (bmp != null) snapshotBmp = bmp
    }

    fun executeAction(action: CoreAlertCallsAndPairing.AlertCallAction, code: String? = null) {
        val runIt: () -> Unit = {
            when (action.kind) {
                "tel" -> {
                    val clean = action.target.filter { it.isDigit() || it == '+' }
                    if (clean.isNotBlank()) {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, "tel:$clean".toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
                "url" -> {
                    if (action.target.startsWith("https://", ignoreCase = true)) {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, action.target.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
                else -> {
                    scope.launch {
                        HaAlertCallClient.runAlertAction(ha, callId, deviceId, action.id, code)
                            .onSuccess { if (action.closeAfter || action.kind == "hangup") onClose() }
                            .onFailure { statusNotice = it.message ?: "Action refused" }
                    }
                }
            }
        }
        if (action.requiresUnlock) onRunAfterUnlock(runIt) else runIt()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B0D11))
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(accent.copy(alpha = 0.2f))
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(preset.icon, accent, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(preset.title.uppercase(), style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = accent)
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1A202B))
                    .clickable {
                        val next = if (audioRoute == CoreAlertCallsAndPairing.AudioOutputRoute.SPEAKER) {
                            CoreAlertCallsAndPairing.AudioOutputRoute.EARPIECE
                        } else CoreAlertCallsAndPairing.AudioOutputRoute.SPEAKER
                        applyAudioRoute(next)
                    }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("volume-high", Color(0xFFE2E8F0), Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    if (audioRoute == CoreAlertCallsAndPairing.AudioOutputRoute.SPEAKER) "Speaker" else "Earpiece",
                    style = WcType.label.copy(fontSize = 11.sp),
                    color = Color(0xFFE2E8F0),
                )
            }
        }

        Spacer(Modifier.height(22.dp))

        if (statusNotice != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF1E293B))
                    .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("check-circle", accent, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(statusNotice.orEmpty(), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
            Spacer(Modifier.height(14.dp))
        }

        Text(
            snapshot.title,
            style = WcType.headlineSm.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
            color = Color.White,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            snapshot.body,
            style = WcType.body,
            color = Color(0xFFCBD5E1),
            textAlign = TextAlign.Center,
        )

        Spacer(Modifier.height(20.dp))

        if (snapshotBmp != null) {
            Image(
                bitmap = snapshotBmp!!.asImageBitmap(),
                contentDescription = snapshot.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, Color(0xFF273244), RoundedCornerShape(20.dp)),
            )
            Spacer(Modifier.height(16.dp))
        } else {
            Box(
                Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f))
                    .border(2.dp, accent.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(preset.icon, accent, Modifier.size(44.dp))
            }
            Spacer(Modifier.height(18.dp))
        }

        if (snapshot.activeEntities.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                snapshot.activeEntities.forEach { chip ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF1F2937))
                            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("alert-circle-outline", accent, Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("${chip.name} · ${chip.state}", style = WcType.label.copy(fontSize = 11.sp), color = Color(0xFFF8FAFC))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        val customActions = snapshot.actions.filter { it.kind !in setOf("acknowledge", "hangup") }
        if (allowControls && customActions.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                customActions.forEach { action ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF1E293B))
                            .border(1.dp, Color(0xFF334155), RoundedCornerShape(50))
                            .clickable {
                                if (action.requiresCode) {
                                    pinInput = ""
                                    codePromptAction = action
                                } else {
                                    executeAction(action)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(if (action.requiresUnlock) "lock-open-outline" else action.icon, Color.White, Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(action.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFFDC2626))
                    .clickable {
                        scope.launch {
                            if (callId.isNotBlank()) HaAlertCallClient.declineAlertCall(ha, callId, deviceId)
                            onClose()
                        }
                    }
                    .padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("close", Color.White, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Decline", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF16A34A))
                    .clickable {
                        scope.launch {
                            if (callId.isNotBlank()) {
                                HaAlertCallClient.answerAlertCall(ha, callId, deviceId)
                                if (snapshot.singleScreen) HaAlertCallClient.hangupAlertCall(ha, callId, deviceId)
                            }
                            statusNotice = "Confirmed"
                            delay(450L)
                            onClose()
                        }
                    }
                    .padding(vertical = 15.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("check", Color.White, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (snapshot.singleScreen) "Confirm" else "Acknowledge", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
        }
    }

    codePromptAction?.let { act ->
        AlertDialog(
            onDismissRequest = { codePromptAction = null },
            title = { Text(act.label) },
            text = {
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    label = { Text("Enter PIN / Code") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val code = pinInput
                    codePromptAction = null
                    executeAction(act, code)
                }) { Text("Run") }
            },
            dismissButton = {
                TextButton(onClick = { codePromptAction = null }) { Text("Cancel") }
            },
        )
    }
}
