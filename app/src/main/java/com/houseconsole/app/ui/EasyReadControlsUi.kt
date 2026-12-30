package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Easy Read 1.2s Hold-to-Confirm button preventing accidental "All Lights OFF" or "All AC OFF" taps.
 * Uses a smooth progress fill in normal motion and crisp stepped 25/50/75/100% border feedback in STILL.
 */
@Composable
fun EasyReadHoldOffButton(
    label: String,
    tint: Color,
    isSenior: Boolean,
    modifier: Modifier = Modifier,
    holdDurationMs: Long = 1_200L,
    onConfirmed: () -> Unit,
) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val scope = rememberCoroutineScope()
    var progress by remember { mutableFloatStateOf(0f) }
    var holding by remember { mutableStateOf(false) }
    var holdJob by remember { mutableStateOf<Job?>(null) }

    val steppedFrac = when {
        progress >= 0.99f -> 1f
        progress >= 0.75f -> 0.75f
        progress >= 0.50f -> 0.50f
        progress >= 0.25f -> 0.25f
        else -> 0f
    }
    val shownFrac = if (isStill) steppedFrac else progress
    val h = if (isSenior) 76.dp else 56.dp
    val txtSp = if (isSenior) 17.sp else 13.5.sp

    Box(
        modifier
            .height(h)
            .clip(RoundedCornerShape(18.dp))
            .background(tint.copy(alpha = if (t.dark) 0.22f else 0.14f))
            .border(
                if (isSenior || shownFrac > 0f) 2.5.dp else 1.dp,
                if (shownFrac > 0f) tint else tint.copy(alpha = 0.55f),
                RoundedCornerShape(18.dp),
            )
            .pointerInput(holdDurationMs) {
                detectTapGestures(
                    onPress = {
                        holding = true
                        progress = 0f
                        holdJob?.cancel()
                        holdJob = scope.launch {
                            val steps = 24
                            val dt = (holdDurationMs / steps).coerceAtLeast(25L)
                            for (i in 1..steps) {
                                delay(dt)
                                progress = i.toFloat() / steps.toFloat()
                            }
                            holding = false
                            progress = 0f
                            onConfirmed()
                        }
                        tryAwaitRelease()
                        if (holding) {
                            holdJob?.cancel()
                            holding = false
                            progress = 0f
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (shownFrac > 0f && !isStill) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(shownFrac)
                    .fillMaxHeight()
                    .background(tint.copy(alpha = 0.28f)),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                if (holding && isStill) "Hold ${(shownFrac * 100).toInt()}%" else label,
                style = WcType.body.copy(fontSize = txtSp, fontWeight = FontWeight.Bold),
                color = if (t.dark) tint else t.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (holding) "Keep holding…" else "Hold 1.2s",
                style = WcType.label.copy(fontSize = if (isSenior) 12.sp else 10.sp),
                color = t.inkMuted,
                maxLines = 1,
            )
        }
    }
}

/** High-contrast Easy Read cards for Locks, Blinds, and Who's Home (Presence). */
@Composable
fun EasyReadLocksBlindsPresenceSection(
    entities: Map<String, Entity>,
    isSenior: Boolean,
    onToggleLock: ((Entity) -> Unit)? = null,
    onCoverAction: ((Entity, String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val locks = remember(entities) { entities.values.filter { it.domain == "lock" }.take(4) }
    val covers = remember(entities) { entities.values.filter { it.domain == "cover" && it.str("device_class") in setOf("blind", "shade", "curtain", "shutter", null) }.take(4) }
    val people = remember(entities) { entities.values.filter { it.domain == "person" }.take(6) }
    if (locks.isEmpty() && covers.isEmpty() && people.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (people.isNotEmpty()) {
            Text("WHO'S HOME", style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                people.take(3).forEach { p ->
                    val home = p.state.equals("home", true)
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(t.surface)
                            .border(if (isSenior) 2.dp else 1.dp, if (home) t.battery else t.border, RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(p.name.substringBefore(' '), style = WcType.body.copy(fontSize = if (isSenior) 17.sp else 14.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (home) "Home" else "Away", style = WcType.label.copy(fontSize = if (isSenior) 13.sp else 11.sp, fontWeight = FontWeight.SemiBold), color = if (home) t.battery else t.inkMuted)
                    }
                }
            }
        }
        if (locks.isNotEmpty()) {
            Text("LOCKS", style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
            locks.forEach { l ->
                val locked = l.state == "locked"
                val col = if (locked) t.battery else WcTokens.Amber
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (isSenior) 72.dp else 56.dp).clip(RoundedCornerShape(18.dp))
                        .background(t.surface).border(if (isSenior) 2.dp else 1.dp, col.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(if (locked) "lock" else "lock-open-variant", col, Modifier.size(if (isSenior) 28.dp else 22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(l.name, style = WcType.body.copy(fontSize = if (isSenior) 18.sp else 15.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (locked) "Locked" else "Unlocked", style = WcType.bodySm.copy(fontSize = if (isSenior) 14.sp else 12.sp), color = col)
                    }
                    if (onToggleLock != null) {
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(col).clickable { onToggleLock(l) }
                                .padding(horizontal = 14.dp, vertical = if (isSenior) 10.dp else 8.dp),
                        ) { Text(if (locked) "Unlock" else "Lock", style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = Color.White) }
                    }
                }
            }
        }
        if (covers.isNotEmpty()) {
            Text("BLINDS", style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
            covers.forEach { cv ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = if (isSenior) 68.dp else 54.dp).clip(RoundedCornerShape(18.dp))
                        .background(t.surface).border(if (isSenior) 2.dp else 1.dp, t.border, RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("blinds", t.accent, Modifier.size(if (isSenior) 26.dp else 20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(cv.name, style = WcType.body.copy(fontSize = if (isSenior) 18.sp else 15.sp, fontWeight = FontWeight.Bold), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (onCoverAction != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(t.sunken).clickable { onCoverAction(cv, "open_cover") }.padding(horizontal = 12.dp, vertical = 8.dp)) { Text("Open", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.ink) }
                            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(t.sunken).clickable { onCoverAction(cv, "close_cover") }.padding(horizontal = 12.dp, vertical = 8.dp)) { Text("Close", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.ink) }
                        }
                    }
                }
            }
        }
    }
}
