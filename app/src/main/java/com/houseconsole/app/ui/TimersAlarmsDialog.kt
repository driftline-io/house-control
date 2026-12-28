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
internal fun TimerActionPill(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(bg).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(text, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun StepperPill(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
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

internal fun dayShort(dow: Int): String = when (dow) {
    1 -> "Mon"; 2 -> "Tue"; 3 -> "Wed"; 4 -> "Thu"; 5 -> "Fri"; 6 -> "Sat"; else -> "Sun"
}
