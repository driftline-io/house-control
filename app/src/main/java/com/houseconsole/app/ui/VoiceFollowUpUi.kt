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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ai.AiHouseAnswer
import com.houseconsole.app.assistant.AiRouteResult
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy

/** Unified Smart Assistant answer card showing active engine + fallback transparency. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProviderWaterfallAnswerCard(
    query: String,
    loading: Boolean,
    result: AiRouteResult?,
    errorText: String?,
    ranActionKeys: Set<String>,
    speakEnabled: Boolean,
    onAsk: () -> Unit,
    onSpeakReply: ((String) -> Unit)?,
    onRunAiAction: ((String, ServiceCallSpec) -> Unit)?,
) {
    val t = LocalWc.current
    val routeAccent = Color(0xFF7C3AED)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(routeAccent.copy(alpha = if (t.dark) 0.18f else 0.10f))
            .border(1.dp, routeAccent.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
            .clickable(enabled = !loading, onClick = onAsk)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.AutoAwesome, null, tint = routeAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                if (loading) "Routing query…" else "Ask Smart Assistant: \"$query\"",
                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                color = routeAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (result != null && onSpeakReply != null && result.answer.answer.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(routeAccent.copy(alpha = 0.16f))
                        .clickable { onSpeakReply(result.answer.answer) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, "Speak reply", tint = routeAccent, modifier = Modifier.size(16.dp))
                }
            }
        }
        result?.let { route ->
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val activeName = CoreVoiceAndProviderPolicy.providerDisplayName(route.usedProvider)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(routeAccent.copy(alpha = 0.18f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(activeName, style = WcType.label.copy(fontSize = 10.sp), color = routeAccent)
                }
                if (route.fallbackUsed && route.firstChoiceProvider != null) {
                    Text(
                        "Fallback from ${CoreVoiceAndProviderPolicy.providerDisplayName(route.firstChoiceProvider)}",
                        style = WcType.bodySm.copy(fontSize = 10.5.sp),
                        color = t.inkMuted,
                    )
                } else if (speakEnabled) {
                    Text("Auto-spoken when done", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted)
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(route.answer.answer, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.ink)
            if (route.answer.actions.isNotEmpty() && onRunAiAction != null) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    route.answer.actions.forEachIndexed { idx, act ->
                        val key = "$idx:${act.call.entityId}:${act.call.service}"
                        val done = key in ranActionKeys
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (done) Color(0xFF119B67) else routeAccent)
                                .clickable(enabled = !done) { onRunAiAction(key, act.call) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (done) "✓ ${act.label}" else act.label,
                                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        errorText?.let { err ->
            Spacer(Modifier.height(4.dp))
            Text(err, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.alert)
        }
    }
}

/** #3 Hands-free 8s follow-up countdown pill inside voice search. */
@Composable
internal fun VoiceFollowUpBanner(
    remainingMs: Long,
    totalSec: Int,
    onListenNow: () -> Unit,
    onEndConversation: () -> Unit,
) {
    if (remainingMs <= 0L) return
    val t = LocalWc.current
    val secLeft = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    val frac = (remainingMs.toFloat() / (totalSec.coerceAtLeast(1) * 1000f)).coerceIn(0f, 1f)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.accent.copy(alpha = 0.12f))
            .border(1.dp, t.accent.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Mic, null, tint = t.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Follow-up window · ${secLeft}s (no wake phrase needed)",
                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Ask now",
                style = WcType.label.copy(fontWeight = FontWeight.Bold),
                color = t.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onListenNow)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "Done",
                style = WcType.label,
                color = t.inkMuted,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onEndConversation)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        LinearProgressIndicator(
            progress = { frac },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            color = t.accent,
            trackColor = t.accent.copy(alpha = 0.2f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LegacyGemmaAndAssistCards(
    query: String,
    gemmaLoading: Boolean,
    gemmaAnswer: AiHouseAnswer?,
    gemmaError: String?,
    ranActionKeys: Set<String>,
    assistLoading: Boolean,
    assistAnswer: HaSocket.AssistResult?,
    onAskGemmaClick: (() -> Unit)?,
    onAskAssistClick: (() -> Unit)?,
    onRunAiAction: ((String, ServiceCallSpec) -> Unit)?,
) {
    val t = LocalWc.current
    if (onAskGemmaClick != null) {
        Spacer(Modifier.height(8.dp))
        val gemmaAccent = Color(0xFF7C3AED)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(gemmaAccent.copy(alpha = if (t.dark) 0.18f else 0.10f))
                .border(1.dp, gemmaAccent.copy(alpha = 0.38f), RoundedCornerShape(14.dp))
                .clickable(enabled = !gemmaLoading, onClick = onAskGemmaClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.AutoAwesome, null, tint = gemmaAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    if (gemmaLoading) "Gemma is thinking on-device…" else "Ask Gemma (On-Device): \"$query\"",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = gemmaAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            gemmaError?.let { err ->
                Spacer(Modifier.height(4.dp))
                Text(err, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.alert)
            }
            gemmaAnswer?.let { ans ->
                Spacer(Modifier.height(5.dp))
                Text(ans.answer, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.ink)
                if (ans.actions.isNotEmpty() && onRunAiAction != null) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ans.actions.forEachIndexed { idx, act ->
                            val key = "$idx:${act.call.entityId}:${act.call.service}"
                            val done = key in ranActionKeys
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (done) Color(0xFF119B67) else gemmaAccent)
                                    .clickable(enabled = !done) { onRunAiAction(key, act.call) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    if (done) "✓ ${act.label}" else act.label,
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (onAskAssistClick != null) {
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(t.accent.copy(alpha = 0.14f))
                .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .clickable(enabled = !assistLoading, onClick = onAskAssistClick)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (assistLoading) "Asking Home Assistant…" else "Ask House: \"$query\"",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                assistAnswer?.let { ans ->
                    Spacer(Modifier.height(3.dp))
                    Text(
                        ans.speech,
                        style = WcType.bodySm.copy(fontSize = 12.5.sp),
                        color = if (ans.success) t.ink else t.alert,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
