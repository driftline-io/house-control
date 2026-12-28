package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket

/**
 * Quick-access modal hosting [IntercomCard] from the top bar or navigation rail (#9).
 */
@Composable
fun IntercomQuickDialog(
    entities: Map<String, Entity>,
    occupiedRoomNames: List<String>,
    platformOf: Map<String, String>,
    deviceOf: Map<String, HaSocket.Device>,
    areaOf: Map<String, String>,
    selfPersonId: String,
    allowFamilyTargets: Boolean,
    history: List<BroadcastHistoryEntry>,
    onPlayHistoryClip: (BroadcastHistoryEntry) -> Unit,
    onRebroadcastHistory: suspend (IntercomTarget, BroadcastHistoryEntry) -> String,
    onSendText: suspend (IntercomTarget, String) -> String,
    onSendVoice: suspend (IntercomTarget, RecordedVoiceClip) -> String,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Intercom & Broadcast", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(t.sunken)
                        .border(1.dp, t.border, CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(20.dp)) }
            }
            IntercomCard(
                entities = entities,
                occupiedRoomNames = occupiedRoomNames,
                platformOf = platformOf,
                deviceOf = deviceOf,
                areaOf = areaOf,
                selfPersonId = selfPersonId,
                allowFamilyTargets = allowFamilyTargets,
                history = history,
                onPlayHistoryClip = onPlayHistoryClip,
                onRebroadcastHistory = onRebroadcastHistory,
                onSendText = onSendText,
                onSendVoice = onSendVoice,
            )
        }
    }
}
