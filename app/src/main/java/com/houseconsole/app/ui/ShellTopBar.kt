package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val TOPBAR_TIME = java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ENGLISH)
private val TOPBAR_TIME_12 = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH)
private val TOPBAR_MONTH = java.time.format.DateTimeFormatter.ofPattern("MMM", java.util.Locale.ENGLISH)

/** .wc-topbar: the page title beside the menu button; tappable calendar badge, weather pill, live clock, and settings cog at the right; a hairline under it. */
@Composable
fun TopBar(
    title: String,
    weather: String?,
    temp: String,
    wide: Boolean,
    onWeather: (() -> Unit)? = null,
    onCalendar: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onTimers: (() -> Unit)? = null,
    activeTimerCount: Int = 0,
    onIntercom: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    menu: @Composable () -> Unit,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val unitPrefs = LocalUnitPrefs.current
    val now = java.time.Instant.ofEpochMilli(clockMinute()).atZone(homeZone)
    val nowTime = (if (unitPrefs.use12HourClock) TOPBAR_TIME_12 else TOPBAR_TIME).format(now)
    val nowMonth = TOPBAR_MONTH.format(now).uppercase()
    val nowDay = "${now.dayOfMonth}"
    val gap = if (wide) 8.dp else 6.dp
    Column(Modifier.fillMaxWidth().background(t.canvas)) {
        val startPad = when {
            wide -> 24.dp
            onBack != null -> 66.dp
            else -> 20.dp
        }
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = startPad, end = if (wide) 16.dp else 12.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (wide && onBack != null) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                    Icon(MdiIcons.of("arrow-left"), "Back", tint = t.ink, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
            }
            if (wide && title.length <= 28) {
                androidx.compose.runtime.key(title) {
                    RisingText(
                        title,
                        WcType.pageTitle.copy(fontSize = 21.sp, fontWeight = FontWeight.SemiBold),
                        t.ink,
                        Modifier.weight(1f).padding(end = gap),
                    )
                }
            } else {
                val isStillTitle = LocalMotionLevel.current == MotionLevel.STILL
                val titleFade = remember(title) { androidx.compose.animation.core.Animatable(if (isStillTitle) 1f else 0f) }
                androidx.compose.runtime.LaunchedEffect(title, isStillTitle) {
                    if (isStillTitle) titleFade.snapTo(1f)
                    else titleFade.animateTo(1f, androidx.compose.animation.core.tween(320, easing = Motion.EaseOut))
                }
                Text(
                    title,
                    style = WcType.pageTitle.copy(fontSize = if (wide) 20.sp else 18.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = gap).graphicsLayer {
                        alpha = titleFade.value
                        translationY = (1f - titleFade.value) * 8.dp.toPx()
                    },
                )
            }
            if (onTimers != null && activeTimerCount > 0) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(t.solar.copy(alpha = 0.18f)).border(1.dp, t.solar.copy(alpha = 0.5f), CircleShape).clickable(onClick = onTimers), contentAlignment = Alignment.Center) {
                    Icon(MdiIcons.of("clock-outline"), "Timers & Alarms", tint = t.solar, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(gap))
            }
            if (onIntercom != null && !wide) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onIntercom), contentAlignment = Alignment.Center) {
                    Icon(MdiIcons.of("microphone"), "Intercom", tint = t.accent, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(gap))
            }
            if (onSearch != null) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onSearch), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Search, "Search", tint = t.ink, modifier = Modifier.size(19.dp))
                }
                Spacer(Modifier.width(gap))
            }
            if (wide) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).then(if (onCalendar != null) Modifier.clickable(onClick = onCalendar) else Modifier)
                        .semantics(mergeDescendants = true) { contentDescription = "Calendar $nowMonth $nowDay" },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(9.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().height(13.dp).background(t.sunken), contentAlignment = Alignment.Center) {
                            Text(nowMonth, style = WcType.label.copy(fontSize = 7.5.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold), color = t.inkMuted, maxLines = 1)
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(t.border))
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(nowDay, style = WcType.bodySm.copy(fontSize = 13.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.width(gap))
            }
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                    .then(if (onWeather != null) Modifier.clickable(onClick = onWeather) else Modifier)
                    .padding(horizontal = if (wide) 12.dp else 10.dp, vertical = 10.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Weather $temp" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WxIcon(weather, Wx.color(weather), 18.dp)
                Spacer(Modifier.width(4.dp))
                TweenText(temp, WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), t.ink)
            }
            if (wide) {
                Spacer(Modifier.width(10.dp))
                Text(
                    nowTime,
                    style = WcType.headlineSm.copy(fontSize = 20.sp, fontWeight = FontWeight.Light, letterSpacing = 0.6.sp, fontFeatureSettings = "tnum"),
                    color = t.ink,
                )
            }
            Spacer(Modifier.width(gap))
            menu()
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))
    }
}
