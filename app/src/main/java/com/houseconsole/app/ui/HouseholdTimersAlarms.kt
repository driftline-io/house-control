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

private val TIMER_AMBER = Color(0xFFDF840C)
private val TIMER_EMERALD = Color(0xFF119B67)
private val TIMER_RED = Color(0xFFD93832)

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

    // Audible alarm/timer chime while overlay is displayed
    DisposableEffect(ringingTimer?.id, ringingAlarm?.id) {
        val ringtone: Ringtone? = runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            RingtoneManager.getRingtone(ctx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                isLooping = true
                play()
            }
        }.getOrNull()
        onDispose { runCatching { ringtone?.stop() } }
    }

    val pulse = if (LocalReducedMotion.current) 1.0f else rememberInfiniteTransition(label = "ring_pulse").animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "ring_scale",
    ).value

    val isAlarm = ringingAlarm != null
    val title = ringingAlarm?.label ?: ringingTimer?.label ?: "Timer"
    val sub = if (isAlarm) formatAlarmClock(ringingAlarm!!.hour, ringingAlarm.minute) else "Shared household timer finished"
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
                            if (isAlarm) onSnoozeAlarm(ringingAlarm!!.id)
                            else onAddMinuteTimer(ringingTimer!!.id)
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
                            if (isAlarm) onStopAlarm(ringingAlarm!!.id)
                            else onDismissTimer(ringingTimer!!.id)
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
        }
    }
}

/* -------------------------------------------------------------------------- */
/* FULL TIMERS & ALARMS MANAGER DIALOG                                        */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimersAlarmsDialog(
    timers: List<SharedTimer>,
    alarms: List<LocalAlarm>,
    onStartTimer: (label: String, durationSec: Int) -> Unit,
    onPauseResumeTimer: (String) -> Unit,
    onAddMinuteTimer: (String) -> Unit,
    onDeleteTimer: (String) -> Unit,
    onSaveAlarms: (List<LocalAlarm>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var page by remember { mutableIntStateOf(0) } // 0 = Timers, 1 = Alarms
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
    }

    var customLabel by remember { mutableStateOf("") }
    var customMin by remember { mutableStateOf("10") }
    var editingAlarm by remember { mutableStateOf<LocalAlarm?>(null) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (page == 0) Icons.Filled.Timer else Icons.Filled.Alarm, null, tint = TIMER_AMBER, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Timers & Alarms", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }

                // Segmented switcher
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf("Shared Timers" to 0, "Sunrise Alarms" to 1).forEach { (lbl, idx) ->
                        val sel = page == idx
                        Box(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.surface else Color.Transparent)
                                .clickable { page = idx }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(lbl, style = WcType.bodySm.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium), color = if (sel) t.ink else t.inkMuted)
                        }
                    }
                }

                if (page == 0) {
                    val active = timers.filter { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }
                        .sortedBy { if (it.isRinging(nowMs)) -1 else it.remainingSec(nowMs) }
                    val hero = active.firstOrNull()
                    if (hero != null) {
                        val rem = hero.remainingSec(nowMs)
                        val frac = if (hero.durationSec > 0) (rem.toFloat() / hero.durationSec.toFloat()).coerceIn(0f, 1f) else 0f
                        val ringColor = if (hero.isRinging(nowMs)) TIMER_RED else TIMER_AMBER
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(t.sunken).padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(164.dp), contentAlignment = Alignment.Center) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawArc(
                                        color = t.border,
                                        startAngle = -90f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    drawArc(
                                        color = ringColor,
                                        startAngle = -90f,
                                        sweepAngle = 360f * frac,
                                        useCenter = false,
                                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                }
                                Column(
                                    Modifier.padding(horizontal = 18.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(formatCountdown(rem), style = WcType.headlineLg.copy(fontSize = 30.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                                    Text(hero.label, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TimerActionPill(if (hero.isPaused) "Resume" else "Pause", t.surface, t.ink) { onPauseResumeTimer(hero.id) }
                                TimerActionPill("+1 min", TIMER_AMBER.copy(alpha = 0.16f), TIMER_AMBER) { onAddMinuteTimer(hero.id) }
                                TimerActionPill(if (hero.isRinging(nowMs)) "Dismiss" else "Cancel", TIMER_RED.copy(alpha = 0.14f), TIMER_RED) { onDeleteTimer(hero.id) }
                            }
                        }

                        if (active.size > 1) {
                            active.drop(1).forEach { tm ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tm.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                        Text(if (tm.isPaused) "Paused" else "Synced to all devices", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                                    }
                                    Text(formatCountdown(tm.remainingSec(nowMs)), style = WcType.body.copy(fontWeight = FontWeight.Bold), color = TIMER_AMBER)
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        if (tm.isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                        "Pause",
                                        tint = t.inkMuted,
                                        modifier = Modifier.size(20.dp).clickable { onPauseResumeTimer(tm.id) },
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        "Cancel",
                                        tint = TIMER_RED,
                                        modifier = Modifier.size(20.dp).clickable { onDeleteTimer(tm.id) },
                                    )
                                }
                            }
                        }
                    }

                    Text("QUICK START (SYNCED ACROSS HOUSEHOLD)", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkDim)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "1m" to 60, "3m" to 180, "5m" to 300, "10m" to 600,
                            "15m" to 900, "20m" to 1200, "30m" to 1800, "45m" to 2700, "1h" to 3600,
                        ).forEach { (lbl, sec) ->
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                                    .clickable { onStartTimer(customLabel.trim().ifBlank { "$lbl Timer" }, sec); customLabel = "" }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            }
                        }
                    }

                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customLabel,
                            onValueChange = { customLabel = it },
                            label = { Text("Label (e.g. Oven)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = customMin,
                                onValueChange = { customMin = it.filter(Char::isDigit).take(3) },
                                label = { Text("Minutes") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(t.accent)
                                    .clickable {
                                        val mins = customMin.toIntOrNull()?.coerceIn(1, 720) ?: 10
                                        onStartTimer(customLabel.trim().ifBlank { "${mins}m Timer" }, mins * 60)
                                        customLabel = ""
                                    }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                            ) {
                                Text("Start", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                } else {
                    Text(
                        "Standalone alarms ring on this device even offline, with an optional gentle sunrise screen ramp beforehand.",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )
                    alarms.forEach { a ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).clickable { editingAlarm = a }) {
                                Text(formatAlarmClock(a.hour, a.minute), style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                val daysTxt = if (a.weekdays.isEmpty()) "Once" else if (a.weekdays.size == 7) "Every day" else if (a.weekdays == listOf(1, 2, 3, 4, 5)) "Weekdays" else a.weekdays.joinToString(" ") { dayShort(it) }
                                val sunTxt = if (a.sunriseMinutes > 0) "☀ ${a.sunriseMinutes}m sunrise" else null
                                val alarmMeta = listOfNotNull(a.label.takeIf { it.isNotBlank() }, daysTxt, sunTxt).joinToString(" · ")
                                Text(alarmMeta, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = a.enabled,
                                onCheckedChange = { on -> onSaveAlarms(alarms.map { if (it.id == a.id) it.copy(enabled = on, snoozedUntilMs = 0L) else it }) },
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Filled.DeleteOutline,
                                "Delete",
                                tint = TIMER_RED,
                                modifier = Modifier.size(20.dp).clickable { onSaveAlarms(alarms.filterNot { it.id == a.id }) },
                            )
                        }
                    }

                    editingAlarm?.let { ea ->
                        var lbl by remember(ea.id) { mutableStateOf(ea.label) }
                        var hr by remember(ea.id) { mutableIntStateOf(ea.hour) }
                        var mn by remember(ea.id) { mutableIntStateOf(ea.minute) }
                        var days by remember(ea.id) { mutableStateOf(ea.weekdays.toSet()) }
                        var sun by remember(ea.id) { mutableIntStateOf(ea.sunriseMinutes) }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(16.dp)).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("Configure Alarm", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            OutlinedTextField(value = lbl, onValueChange = { lbl = it }, label = { Text("Alarm label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                                StepperPill("Hour", "%02d".format(Locale.US, hr), { hr = (hr + 23) % 24 }, { hr = (hr + 1) % 24 })
                                Text(":", style = WcType.headlineMd, color = t.inkMuted)
                                StepperPill("Min", "%02d".format(Locale.US, mn), { mn = (mn + 55) % 60 }, { mn = (mn + 5) % 60 })
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                (1..7).forEach { d ->
                                    val sel = d in days
                                    Box(
                                        Modifier.weight(1f).height(32.dp).clip(CircleShape)
                                            .background(if (sel) t.accent else t.surface)
                                            .clickable { days = if (sel) days - d else days + d },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(dayShort(d).take(1), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.inkMuted, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Filled.WbTwilight, null, tint = TIMER_AMBER, modifier = Modifier.size(16.dp))
                                    Text("Sunrise ramp", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(0, 5, 10, 15, 30).forEach { m ->
                                        val sel = sun == m
                                        Box(
                                            Modifier.clip(RoundedCornerShape(50))
                                                .background(if (sel) TIMER_AMBER else t.surface)
                                                .clickable { sun = m }
                                                .padding(horizontal = 10.dp, vertical = 5.dp),
                                        ) {
                                            Text(if (m == 0) "Off" else "${m}m", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { editingAlarm = null }) { Text("Cancel") }
                                TextButton(onClick = {
                                    val saved = ea.copy(label = lbl.ifBlank { "Alarm" }, hour = hr, minute = mn, weekdays = days.sorted(), sunriseMinutes = sun, enabled = true, snoozedUntilMs = 0L)
                                    val next = if (alarms.any { it.id == saved.id }) alarms.map { if (it.id == saved.id) saved else it } else alarms + saved
                                    onSaveAlarms(next)
                                    editingAlarm = null
                                }) { Text("Save Alarm") }
                            }
                        }
                    } ?: Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.accent.copy(alpha = 0.14f))
                            .clickable { editingAlarm = LocalAlarm(id = "alarm_${System.currentTimeMillis()}") }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Sunrise Alarm", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimerActionPill(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(text, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun StepperPill(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    val t = LocalWc.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(t.surface).clickable(onClick = onMinus), contentAlignment = Alignment.Center) {
                Text("−", style = WcType.headlineSm, color = t.ink)
            }
            Text(value, style = WcType.headlineMd.copy(fontWeight = FontWeight.Bold), color = t.ink)
            Box(Modifier.size(32.dp).clip(CircleShape).background(t.surface).clickable(onClick = onPlus), contentAlignment = Alignment.Center) {
                Text("+", style = WcType.headlineSm, color = t.ink)
            }
        }
    }
}

private fun dayShort(dow: Int): String = when (dow) {
    1 -> "Mon"; 2 -> "Tue"; 3 -> "Wed"; 4 -> "Thu"; 5 -> "Fri"; 6 -> "Sat"; else -> "Sun"
}
