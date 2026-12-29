package com.houseconsole.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.houseconsole.app.ui.LocalWc
import com.houseconsole.app.ui.MdiIcon
import com.houseconsole.app.ui.WcType
import com.houseconsole.app.update.Updater

@Composable
internal fun MainUpdateBar(
    status: Updater.Status,
    dismissedVersionCode: Int?,
    onInstall: (Updater.Offer) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!Updater.shouldShowBanner(status, dismissedVersionCode)) return
    val t = LocalWc.current
    val isFailed = status is Updater.Status.Failed
    val tint = if (isFailed) t.alert else t.accent
    val text = when (status) {
        is Updater.Status.Available -> "Update available (${status.offer.name})"
        is Updater.Status.Downloading -> "Downloading update ${status.offer.name}… ${status.pct}%"
        is Updater.Status.Installing -> "Installing update ${status.offer.name}…"
        is Updater.Status.Failed -> "Update failed: ${status.why}"
        Updater.Status.Idle -> return
    }
    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.28f), MaterialTheme.shapes.medium),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(
                if (isFailed) "alert-circle-outline" else "update",
                tint,
                Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text,
                Modifier.weight(1f),
                style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                color = if (isFailed) t.alert else t.ink,
            )
            when (status) {
                is Updater.Status.Available -> {
                    TextButton(onClick = onDismiss) {
                        Text("Later", color = t.inkMuted)
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable { onInstall(status.offer) }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            "Download & Install",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                }
                is Updater.Status.Failed -> {
                    if (status.offer != null) {
                        TextButton(onClick = { onInstall(status.offer) }) {
                            Text("Retry", color = t.alert)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss", color = t.inkMuted)
                    }
                }
                else -> Unit
            }
        }
        when (status) {
            is Updater.Status.Downloading -> LinearProgressIndicator(
                progress = { (status.pct / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = t.accent,
                trackColor = t.accent.copy(alpha = 0.20f),
            )
            is Updater.Status.Installing -> LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(3.dp),
                color = t.accent,
                trackColor = t.accent.copy(alpha = 0.20f),
            )
            else -> Unit
        }
    }
}

@Composable
internal fun ProtocolReadOnlyBanner(reason: String?) {
    if (reason.isNullOrBlank()) return
    val t = LocalWc.current
    val amber = if (t.dark) Color(0xFFF59E0B) else Color(0xFFB45309)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(Color(0xFFF59E0B).copy(alpha = if (t.dark) 0.18f else 0.12f))
            .border(1.dp, amber.copy(alpha = 0.45f), MaterialTheme.shapes.medium)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon("shield-alert-outline", amber, Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("HA Brain Read-Only Mode", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = amber)
            Text(reason, style = WcType.label, color = t.ink)
        }
    }
}
