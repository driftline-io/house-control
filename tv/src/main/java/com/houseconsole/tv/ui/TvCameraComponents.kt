package com.houseconsole.tv.ui

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun rememberTvReducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun readScale(): Boolean = runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0.1f
    }.getOrDefault(false)
    var reduced by remember(ctx) { mutableStateOf(readScale()) }
    DisposableEffect(ctx) {
        val obs = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = readScale() }
        }
        runCatching { ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs) }
        onDispose { runCatching { ctx.contentResolver.unregisterContentObserver(obs) } }
    }
    return reduced
}

internal fun resolveTvCameraBadge(
    available: Boolean,
    hasFrame: Boolean,
    fetchFailed: Boolean,
    isLiveHls: Boolean = false,
    hlsPlaying: Boolean = false,
): Pair<String, Color> = when {
    !available || (fetchFailed && !hasFrame && !isLiveHls) -> "OFFLINE" to TvColors.Red
    isLiveHls && hlsPlaying -> "LIVE" to TvColors.Emerald
    isLiveHls -> "BUFFERING" to TvColors.Amber
    fetchFailed -> "STALE" to TvColors.Amber
    hasFrame -> "SNAPSHOT" to TvColors.Sky
    else -> "CONNECTING" to TvColors.Amber
}

internal fun resolveTvDoorbellPipBadge(
    available: Boolean,
    hasFrame: Boolean,
    fetchFailed: Boolean,
): Pair<String, Color> = when {
    !available || (fetchFailed && !hasFrame) -> "DOORBELL · OFFLINE" to Color(0xD9F25F58)
    hasFrame -> "DOORBELL · SNAPSHOT" to Color(0xD91976D2)
    else -> "DOORBELL · CONNECTING" to Color(0xD9B45309)
}

@Composable
internal fun TvCameraStatusBadge(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    bgColor: Color = Color.Black.copy(alpha = 0.58f),
    fontSize: TextUnit = 10.sp,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Text(label, style = TvType.eyebrow.copy(fontSize = fontSize), color = Color.White)
    }
}

@Composable
internal fun TvDoorbellQuickRepliesRow(
    sentReplyLabel: String?,
    porchLightId: String?,
    porchLightOn: Boolean,
    onQuickReply: (label: String, message: String) -> Unit,
    onTogglePorchLight: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val (firstLabel, firstMsg) = "Be right there" to "Just a moment, I will be right there."
        TvFocusCard(
            onClick = { onQuickReply(firstLabel, firstMsg) },
            accent = TvColors.Sky,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                if (sentReplyLabel == firstLabel) "Sent ✓" else firstLabel,
                style = TvType.bodySm.copy(fontSize = 11.sp),
                color = if (sentReplyLabel == firstLabel) TvColors.Emerald else TvColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val (secondLabel, secondMsg) = "Leave at door" to "Thanks, please leave the parcel by the front door."
        TvFocusCard(
            onClick = { onQuickReply(secondLabel, secondMsg) },
            accent = TvColors.Violet,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                if (sentReplyLabel == secondLabel) "Sent ✓" else secondLabel,
                style = TvType.bodySm.copy(fontSize = 11.sp),
                color = if (sentReplyLabel == secondLabel) TvColors.Emerald else TvColors.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (porchLightId != null) {
            TvFocusCard(
                onClick = { onTogglePorchLight(porchLightId) },
                accent = TvColors.Amber,
                active = porchLightOn,
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
            ) {
                Icon(
                    Icons.Filled.Lightbulb,
                    "Porch Light",
                    tint = if (porchLightOn) TvColors.Amber else TvColors.InkMuted,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}
