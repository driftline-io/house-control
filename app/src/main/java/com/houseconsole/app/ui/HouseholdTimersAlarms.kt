package com.houseconsole.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.SharedTimer
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.util.Locale

internal val TIMER_AMBER = Color(0xFFDF840C)
internal val TIMER_EMERALD = Color(0xFF119B67)
internal val TIMER_RED = Color(0xFFD93832)

/* -------------------------------------------------------------------------- */
/* PURE ALARM & SUNRISE EVALUATOR (UNIT-TESTABLE)                             */
/* -------------------------------------------------------------------------- */

object AlarmEvaluator {
    /** Key uniquely identifying a minute occurrence ("2026-12-06T07:00") so stopped alarms don't re-fire that minute. */
    fun fireKey(now: ZonedDateTime): String =
        "${now.toLocalDate()}T%02d:%02d".format(Locale.US, now.hour, now.minute)

    /** Next epoch-ms trigger for an enabled alarm (including snooze), or null if disabled. */
    fun nextTriggerMs(alarm: LocalAlarm, now: ZonedDateTime): Long? {
        if (!alarm.enabled) return null
        val nowMs = now.toInstant().toEpochMilli()
        if (alarm.snoozedUntilMs > nowMs) return alarm.snoozedUntilMs

        for (dayOffset in 0..7) {
            val candDate = now.toLocalDate().plusDays(dayOffset.toLong())
            val dow = candDate.dayOfWeek.value // 1=Mon..7=Sun
            if (alarm.weekdays.isNotEmpty() && dow !in alarm.weekdays) continue
            val candZdt = candDate.atTime(alarm.hour.coerceIn(0, 23), alarm.minute.coerceIn(0, 59)).atZone(now.zone)
            val candMs = candZdt.toInstant().toEpochMilli()
            if (candMs >= nowMs - 59_000L && fireKey(candZdt) != alarm.lastFiredKey) {
                return candMs
            }
        }
        return null
    }

    /**
     * Returns `0f..1f` sunrise ramp progress when an enabled alarm with `sunriseMinutes > 0`
     * is within its pre-alarm brightening window (`0f` = no active sunrise, `1f` = alarm time).
     */
    fun sunriseProgress(alarms: List<LocalAlarm>, now: ZonedDateTime): Float {
        val nowMs = now.toInstant().toEpochMilli()
        var best = 0f
        for (a in alarms) {
            if (!a.enabled || a.sunriseMinutes <= 0) continue
            val targetMs = nextTriggerMs(a, now) ?: continue
            val diffMs = targetMs - nowMs
            val windowMs = a.sunriseMinutes * 60_000L
            if (diffMs in 0L..windowMs) {
                val p = (1.0 - diffMs.toDouble() / windowMs.toDouble()).toFloat().coerceIn(0f, 1f)
                if (p > best) best = p
            }
        }
        return best
    }

    /** Returns the first alarm that should be actively ringing right now. */
    fun activeRingingAlarm(alarms: List<LocalAlarm>, now: ZonedDateTime): LocalAlarm? {
        val nowMs = now.toInstant().toEpochMilli()
        val key = fireKey(now)
        for (a in alarms) {
            if (!a.enabled) continue
            if (a.snoozedUntilMs in 1L..nowMs) return a
            val dow = now.dayOfWeek.value
            val dayOk = a.weekdays.isEmpty() || dow in a.weekdays
            if (dayOk && a.hour == now.hour && a.minute == now.minute && a.lastFiredKey != key) {
                return a
            }
        }
        return null
    }
}

fun formatCountdown(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val rem = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, rem)
    else String.format(Locale.US, "%02d:%02d", m, rem)
}

fun formatAlarmClock(hour: Int, minute: Int): String {
    val h12 = when {
        hour % 12 == 0 -> 12
        else -> hour % 12
    }
    val ap = if (hour < 12) "AM" else "PM"
    return String.format(Locale.US, "%d:%02d %s", h12, minute, ap)
}

/* -------------------------------------------------------------------------- */
/* COMPACT ACTIVE TIMER BAR (OVERVIEW & AMBIENT)                              */
/* -------------------------------------------------------------------------- */

@Composable
fun ActiveTimerStrip(
    timers: List<SharedTimer>,
    onOpenTimers: () -> Unit,
    onDismissTimer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val live = timers.filter { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }
    if (live.isEmpty()) return

    LaunchedEffect(live.size) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
    }
    val next = live.minByOrNull { if (it.isRinging(nowMs)) -1 else it.remainingSec(nowMs) } ?: return
    val ringing = next.isRinging(nowMs)
    val accent = if (ringing) TIMER_RED else TIMER_AMBER

    WcCard(padding = 14.dp, modifier = modifier.clickable(onClick = onOpenTimers)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (ringing) Icons.Filled.NotificationsActive else Icons.Filled.Timer, null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (ringing) "${next.label} finished!" else next.label,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = if (ringing) TIMER_RED else t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val extra = if (live.size > 1) " · +${live.size - 1} more" else ""
                Text(
                    (if (next.isPaused) "Paused" else if (ringing) "Synced household timer" else "Shared household timer") + extra,
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (ringing) "00:00" else formatCountdown(next.remainingSec(nowMs)),
                style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
                color = accent,
                maxLines = 1,
                softWrap = false,
            )
            if (ringing) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(TIMER_RED).clickable { onDismissTimer(next.id) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("Dismiss", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* FULL-SCREEN RINGING OVERLAY (TIMERS & SUNRISE ALARMS)                      */
/* -------------------------------------------------------------------------- */

@Composable
fun RingingAlertOverlay(
    ringingTimer: SharedTimer?,
    ringingAlarm: LocalAlarm?,
    onAddMinuteTimer: (String) -> Unit,
    onDismissTimer: (String) -> Unit,
    onSnoozeAlarm: (String) -> Unit,
    onStopAlarm: (String) -> Unit,
) {
    if (ringingTimer == null && ringingAlarm == null) return
    val ctx = LocalContext.current
    var inBargePause by remember { mutableStateOf(false) }

    // Audible alarm/timer chime pulsed in 2s-on / 2s-off windows so "Stop" voice barge-in hears cleanly (#2)
    LaunchedEffect(ringingTimer?.id, ringingAlarm?.id) {
        val ringtone: Ringtone? = runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(ctx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
            }
        }.getOrNull()
        var elapsed = 0L
        try {
            while (true) {
                val phase = com.houseconsole.core.ha.RingPauseCadence.phaseAt(elapsed)
                inBargePause = phase.shouldOpenMic
                if (phase.isRingingBurst) {
                    if (ringtone?.isPlaying == false) runCatching { ringtone.play() }
                } else {
                    if (ringtone?.isPlaying == true) runCatching { ringtone.stop() }
                }
                kotlinx.coroutines.delay(250L)
                elapsed += 250L
            }
        } finally {
            inBargePause = false
            runCatching { ringtone?.stop() }
        }
    }

    val pulse = if (LocalReducedMotion.current) 1.0f else rememberInfiniteTransition(label = "ring_pulse").animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring_scale",
    ).value

    val isAlarm = ringingAlarm != null
    val title = ringingAlarm?.label ?: ringingTimer?.label ?: "Timer"
    val sub = if (ringingAlarm != null) formatAlarmClock(ringingAlarm.hour, ringingAlarm.minute) else "Shared household timer finished"
    val bgBrush = if (isAlarm) {
        Brush.verticalGradient(listOf(Color(0xFF1F160E), Color(0xFF45240E), Color(0xFF140E0A)))
    } else {
        Brush.verticalGradient(listOf(Color(0xFF191214), Color(0xFF3A1318), Color(0xFF120C0E)))
    }
    val accent = if (isAlarm) TIMER_AMBER else TIMER_RED

    Box(
        Modifier.fillMaxSize().background(bgBrush).padding(28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Box(
                Modifier.size(104.dp).scale(pulse).clip(CircleShape).background(accent.copy(alpha = 0.22f))
                    .border(2.dp, accent.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (isAlarm) Icons.Filled.Alarm else Icons.Filled.Timer,
                    null,
                    tint = accent,
                    modifier = Modifier.size(52.dp),
                )
            }
            Text(
                title,
                style = WcType.headlineLg.copy(fontSize = 34.sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Text(
                sub,
                style = WcType.body.copy(fontSize = 18.sp),
                color = Color.White.copy(alpha = 0.78f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.14f))
                        .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(50))
                        .clickable {
                            if (ringingAlarm != null) onSnoozeAlarm(ringingAlarm.id)
                            else if (ringingTimer != null) onAddMinuteTimer(ringingTimer.id)
                        }
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                ) {
                    Text(
                        if (isAlarm) "Snooze 9m" else "+1 min",
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accent)
                        .clickable {
                            if (ringingAlarm != null) onStopAlarm(ringingAlarm.id)
                            else if (ringingTimer != null) onDismissTimer(ringingTimer.id)
                        }
                        .padding(horizontal = 28.dp, vertical = 16.dp),
                ) {
                    Text(
                        if (isAlarm) "Stop" else "Dismiss",
                        style = WcType.body.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Text(
                if (inBargePause) "Listening now — say \"Stop\" or \"Snooze\"" else "2s alarm bursts with pause windows for voice \"Stop\"",
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = if (inBargePause) Color(0xFF4ADE80) else Color.White.copy(alpha = 0.65f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
