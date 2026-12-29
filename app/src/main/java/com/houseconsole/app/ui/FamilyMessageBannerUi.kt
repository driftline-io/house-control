package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import kotlinx.coroutines.delay

/**
 * Floating heads-up notification banner when a new message / voice note arrives for someone on the console.
 * Includes 1-tap quick reply chips and a button to jump straight into their Family Chat thread.
 */
@Composable
fun IncomingFamilyMessageBanner(
    message: FamilyMessage?,
    onOpenChat: (FamilyMessage) -> Unit,
    onQuickReply: (FamilyMessage, String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayVoice: ((FamilyMessage) -> Unit)? = null,
    isPlayingVoice: Boolean = false,
    selfName: String = "Family",
) {
    val t = LocalWc.current
    val indigo = Color(0xFF6366F1)

    LaunchedEffect(message?.id, isPlayingVoice) {
        if (message != null && !isPlayingVoice) {
            delay(18_000L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        val m = message ?: return@AnimatedVisibility
        val isGroup = m.recipientPersonId == FamilyMessaging.FAMILY_GROUP_ID
        val initials = m.senderName.trim().split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "F" }

        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(if (t.dark) Color(0xF2141822) else Color(0xFAFFFFFF))
                .border(1.5.dp, indigo.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                .clickable { onOpenChat(m) }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(indigo.copy(alpha = 0.18f))
                        .border(1.5.dp, indigo, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (m.isVoiceNote) {
                        Icon(Icons.Filled.GraphicEq, null, tint = indigo, modifier = Modifier.size(19.dp))
                    } else {
                        Text(initials, style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = indigo)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isGroup) "${m.senderName} · Family" else m.senderName,
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            if (m.isVoiceNote) "VOICE NOTE" else "MESSAGE",
                            style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                            color = indigo,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        if (m.isVoiceNote) "🎤 ${m.text.ifBlank { FamilyMessaging.voiceNoteSummaryText(m.audioDurationSec) }}" else m.text,
                        style = WcType.bodySm.copy(fontSize = 13.5.sp),
                        color = t.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp))
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (com.houseconsole.app.core.HouseholdDFeatures.isCallFamilyAlert(m)) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF119B67)).clickable { onQuickReply(m, com.houseconsole.app.core.HouseholdDFeatures.buildComingReply(selfName)) }.padding(horizontal = 11.dp, vertical = 6.dp)) {
                        Text("I'm on my way!", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), color = Color.White)
                    }
                    Box(Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.accent.copy(alpha = 0.45f), RoundedCornerShape(50)).clickable { onQuickReply(m, com.houseconsole.core.ha.UrgentReceiptPolicy.formatSeenAck(selfName)) }.padding(horizontal = 11.dp, vertical = 6.dp)) {
                        Text("Seen ✓", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent)
                    }
                }
                if (m.isVoiceNote && onPlayVoice != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable { onPlayVoice(m) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            if (isPlayingVoice) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            if (isPlayingVoice) "Stop" else "Play",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(indigo)
                        .clickable { onOpenChat(m) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text("Open chat", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                }
                FamilyMessaging.quickReplies().forEach { reply ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { onQuickReply(m, reply) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(reply, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = t.ink)
                    }
                }
            }
        }
    }
}
