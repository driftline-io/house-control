package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.SharedTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun AmbientTimerPill(
    timer: SharedTimer,
    nowMs: Long,
    onOpenTimers: (() -> Unit)?,
    onWake: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillNowMs = if (!timer.isPaused && timer.endEpochMs > 0L) clockNow() else nowMs
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xFF1A140B).copy(alpha = 0.86f))
            .border(1.dp, Color(0xFFF2AE30).copy(alpha = 0.5f), RoundedCornerShape(50))
            .clickable { onOpenTimers?.invoke() ?: onWake() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Timer, null, tint = Color(0xFFF2AE30), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text("${timer.label} · ${formatCountdown(timer.remainingSec(pillNowMs))}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
    }
}

@Composable
internal fun AmbientModeSwitcherBar(
    displayMode: String,
    activeMode: String,
    autoCalmMorph: Boolean,
    manuallyChosen: Boolean,
    showNowPlayingFull: Boolean,
    showNowPlayingPill: Boolean,
    enabledModePairs: List<Pair<String, String>>,
    onSelectAuto: () -> Unit,
    onSelectMode: (String) -> Unit,
    onToggleNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val switcherBorder by animateColorAsState(
        targetValue = ambientModeAccent(displayMode).copy(alpha = 0.22f),
        animationSpec = tween(if (isStill) 0 else 550, easing = AMBIENT_EASE_OUT),
        label = "ambient_switcher_border",
    )
    Row(
        modifier
            .navigationBarsPadding()
            .padding(bottom = 16.dp)
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.42f))
            .border(1.dp, switcherBorder, RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (autoCalmMorph && !manuallyChosen) Color(0xFF4DB6F2).copy(alpha = 0.24f) else Color.Transparent)
                .border(1.dp, if (autoCalmMorph && !manuallyChosen) Color(0xFF4DB6F2).copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(50))
                .clickable(onClick = onSelectAuto)
                .padding(horizontal = 11.dp, vertical = 6.dp),
        ) {
            Text(
                "Auto",
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = if (autoCalmMorph && !manuallyChosen) Color.White else Color.White.copy(alpha = 0.56f),
            )
        }
        enabledModePairs.forEach { (id, lbl) ->
            val sel = !showNowPlayingFull && activeMode == id && (!autoCalmMorph || manuallyChosen)
            val accent = ambientModeAccent(id)
            val bg by animateColorAsState(
                targetValue = if (sel) accent.copy(alpha = 0.24f) else Color.Transparent,
                animationSpec = tween(if (isStill) 0 else 380, easing = AMBIENT_EASE_OUT),
                label = "ambient_pill_bg_$id",
            )
            val border by animateColorAsState(
                targetValue = if (sel) accent.copy(alpha = 0.42f) else Color.Transparent,
                animationSpec = tween(if (isStill) 0 else 380, easing = AMBIENT_EASE_OUT),
                label = "ambient_pill_border_$id",
            )
            val txtCol by animateColorAsState(
                targetValue = if (sel) Color.White else Color.White.copy(alpha = 0.56f),
                animationSpec = tween(if (isStill) 0 else 320),
                label = "ambient_pill_txt_$id",
            )
            val pillScale by animateFloatAsState(
                targetValue = if (sel) 1.03f else 1f,
                animationSpec = tween(if (isStill) 0 else 360, easing = AMBIENT_EASE_OUT),
                label = "ambient_pill_scale_$id",
            )
            Box(
                Modifier
                    .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                    .clip(RoundedCornerShape(50))
                    .background(bg)
                    .border(1.dp, border, RoundedCornerShape(50))
                    .clickable { onSelectMode(id) }
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(lbl, style = WcType.label.copy(fontSize = 10.5.sp), color = txtCol)
            }
        }
        if (showNowPlayingPill) {
            val npAccent = ambientModeAccent("now_playing")
            val npBg by animateColorAsState(
                targetValue = if (showNowPlayingFull) npAccent.copy(alpha = 0.42f) else Color.Transparent,
                animationSpec = tween(if (isStill) 0 else 380, easing = AMBIENT_EASE_OUT),
                label = "ambient_pill_bg_np",
            )
            val npBorder by animateColorAsState(
                targetValue = if (showNowPlayingFull) npAccent.copy(alpha = 0.55f) else Color.Transparent,
                animationSpec = tween(if (isStill) 0 else 380, easing = AMBIENT_EASE_OUT),
                label = "ambient_pill_border_np",
            )
            val npTxt by animateColorAsState(
                targetValue = Color.White.copy(alpha = if (showNowPlayingFull) 1f else 0.65f),
                animationSpec = tween(if (isStill) 0 else 320),
                label = "ambient_pill_txt_np",
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(npBg)
                    .border(1.dp, npBorder, RoundedCornerShape(50))
                    .clickable(onClick = onToggleNowPlaying)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text("Now Playing", style = WcType.label.copy(fontSize = 10.5.sp), color = npTxt)
            }
        }
    }
}

@Composable
internal fun AmbientDoorbellPopInCard(
    trigger: ChoreographyEngine.DoorbellPipTrigger,
    proxyImage: suspend (String) -> ByteArray,
    modifier: Modifier = Modifier,
    onWake: () -> Unit,
    onDismiss: () -> Unit,
) {
    var frame by remember(trigger.cameraEntityId, trigger.triggeredAtMs) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(trigger.cameraEntityId, trigger.triggeredAtMs) {
        val path = "/api/camera_proxy/${trigger.cameraEntityId}"
        while (true) {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = proxyImage(path)
                    if (bytes.isNotEmpty()) BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() else null
                }.getOrNull()
            }
            if (bmp != null) frame = bmp
            delay(1_500L)
        }
    }
    Column(
        modifier
            .width(290.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xE80A0F1A))
            .border(1.5.dp, Color(0xFF4DB6F2).copy(alpha = 0.6f), RoundedCornerShape(20.dp))
            .clickable(onClick = onWake)
            .padding(9.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF04070E)),
        ) {
            if (frame != null) {
                Image(frame!!, trigger.cameraName, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xD9F25F58))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Color.White))
                Spacer(Modifier.width(5.dp))
                Text("FRONT DOOR", style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = Color.White)
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("close", Color.White, Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(trigger.cameraName, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${trigger.triggerLabel} · Tap to open console", style = WcType.label.copy(fontSize = 10.sp), color = Color.White.copy(alpha = 0.7f), maxLines = 1)
    }
}

@Composable
internal fun AmbientPill(bg: Color, border: Color, content: @Composable () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}
