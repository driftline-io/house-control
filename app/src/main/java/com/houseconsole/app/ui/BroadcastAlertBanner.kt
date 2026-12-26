package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.BroadcastAlert

/**
 * #5 Dismissible top banner for local parcel, appliance, security, and general house broadcasts.
 * Honors [Motion.EaseSheet], [LocalReducedMotion], and swipe-up-to-dismiss.
 */
@Composable
fun BroadcastAlertBanner(
    alert: BroadcastAlert?,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = alert != null,
        enter = if (reduced) {
            fadeIn(tween(Motion.MICRO_MS))
        } else {
            slideInVertically(tween(Motion.BASE_MS, easing = Motion.EaseSheet)) { -it } + fadeIn(tween(Motion.FAST_MS))
        },
        exit = if (reduced) {
            fadeOut(tween(Motion.MICRO_MS))
        } else {
            slideOutVertically(tween(Motion.LEAVE_MS, easing = Motion.EaseIn)) { -it } + fadeOut(tween(Motion.MICRO_MS))
        },
        modifier = modifier,
    ) {
        if (alert != null) {
            val accent = when (alert.category.lowercase()) {
                BroadcastAlert.CATEGORY_SECURITY -> t.alert
                BroadcastAlert.CATEGORY_PARCEL -> t.solar
                BroadcastAlert.CATEGORY_APPLIANCE -> t.cool
                else -> t.accent
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(t.surface)
                    .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    .pointerInput(alert.id) {
                        detectVerticalDragGestures { _, dragAmount ->
                            if (dragAmount < -18f) onDismiss(alert.id)
                        }
                    }
                    .clickable { onDismiss(alert.id) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(alert.icon, accent, Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        alert.title,
                        style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (alert.message.isNotBlank()) {
                        Text(
                            alert.message,
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                MdiIcon("close", t.inkDim, Modifier.size(18.dp))
            }
        }
    }
}
