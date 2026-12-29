package com.houseconsole.app.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.core.ha.UrgentReceiptPolicy
import java.time.Instant
import java.time.format.DateTimeFormatter
import androidx.core.content.edit

/** Lightweight per-device store for unread tracking across Family Chat threads. */
object FamilyChatReadStore {
    private const val PREFS = "family_chat_reads"

    fun loadAll(context: Context): Map<String, Long> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return sp.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
    }

    fun markRead(context: Context, threadKey: String, ts: Long) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = sp.getLong(threadKey, 0L)
        if (ts > cur) {
            sp.edit { putLong(threadKey, ts) }
        }
    }
}

internal fun isUrgentFamilyMessage(text: String): Boolean =
    text.startsWith("🚨") || text.contains("[urgent]", ignoreCase = true) || text.contains("urgent:", ignoreCase = true)

@Composable
internal fun FamilyMessageBubbleFooter(
    msg: FamilyMessage,
    threadMessages: List<FamilyMessage>,
    isMine: Boolean,
    sending: Boolean,
    nudgedIds: MutableList<String>,
    nowMs: Long,
    timeFmt: DateTimeFormatter,
    emerald: Color,
    onNudge: (String) -> Unit,
) {
    val t = LocalWc.current
    val isUrgentMsg = isUrgentFamilyMessage(msg.text)
    val laterReplies = remember(threadMessages, msg.id) {
        threadMessages.filter { it.ts > msg.ts && it.ts <= msg.ts + 2L * 3_600_000L }.map { it.text }
    }
    val seenReaders = remember(laterReplies) { UrgentReceiptPolicy.extractSeenReaders(laterReplies) }
    val needsNudge = isMine && isUrgentMsg && msg.id !in nudgedIds &&
        UrgentReceiptPolicy.needsUnreadNudge(msg.ts, seenReaders, nowMs)

    Row(
        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            timeFmt.format(Instant.ofEpochMilli(msg.ts)),
            style = WcType.label.copy(fontSize = 9.5.sp),
            color = t.inkDim,
        )
        if (isMine && msg.pushSent) {
            Text(
                "· Push sent",
                style = WcType.label.copy(fontSize = 9.5.sp),
                color = emerald,
            )
        }
        if (isMine && (isUrgentMsg || seenReaders.isNotEmpty())) {
            if (seenReaders.isNotEmpty()) {
                Text(
                    "· ${UrgentReceiptPolicy.formatSeenSummary(seenReaders)}",
                    style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                    color = emerald,
                )
            } else if (needsNudge) {
                val amber = if (t.dark) Color(0xFFF59E0B) else Color(0xFFB45309)
                Text(
                    "· No receipt (5m) · Nudge",
                    style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                    color = amber,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = !sending) {
                            nudgedIds.add(msg.id)
                            onNudge("🚨 URGENT Nudge: please tap Seen on \"${msg.text.removePrefix("🚨 URGENT:").trim().take(40)}\"")
                        }
                        .padding(horizontal = 4.dp),
                )
            }
        }
    }
}
