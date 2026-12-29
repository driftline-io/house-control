package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CarRepair
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Light
import androidx.compose.material.icons.filled.Masks
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Roofing
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.assistant.AssistantLogEntry
import com.houseconsole.app.assistant.Autonomy
import com.houseconsole.app.assistant.BrainLogSync
import com.houseconsole.app.assistant.DayPlan
import com.houseconsole.app.assistant.FeedAction
import com.houseconsole.app.assistant.FeedItem
import com.houseconsole.app.assistant.HomeAdmin
import com.houseconsole.app.assistant.OneButtonSuggestion
import com.houseconsole.app.assistant.PersonRhythm
import com.houseconsole.app.assistant.WeeklyDigest
import com.houseconsole.app.assistant.formatMinute
import com.houseconsole.app.core.DayPlanApproval
import com.houseconsole.app.core.MaintenanceTask
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/* -------------------------------------------------------------------------- */
/* ICONS & TINTS                                                              */
/* -------------------------------------------------------------------------- */

private fun assistantVector(name: String): ImageVector = when (name) {
    "account-clock" -> Icons.Filled.PersonSearch
    "heart-pulse" -> Icons.Filled.MonitorHeart
    "check-decagram" -> Icons.Filled.Verified
    "newspaper-variant-outline" -> Icons.Filled.Newspaper
    "calendar-heart" -> Icons.Filled.Favorite
    "battery-alert-variant-outline" -> Icons.Filled.BatteryAlert
    "air-filter" -> Icons.Filled.Air
    "smoke-detector" -> Icons.Filled.Sensors
    "car-wrench" -> Icons.Filled.CarRepair
    "home-roof" -> Icons.Filled.Roofing
    "wrench" -> Icons.Filled.Build
    "thermometer-lines" -> Icons.Filled.Thermostat
    "outdoor-lamp" -> Icons.Filled.Light
    "walk" -> Icons.AutoMirrored.Filled.DirectionsWalk
    "weather-hazy" -> Icons.Filled.Masks
    "weather-sunny-alert" -> Icons.Filled.WbSunny
    "home-export-outline" -> Icons.Filled.Home
    "brain" -> Icons.Filled.Psychology
    "gesture-tap" -> Icons.Filled.TouchApp
    else -> MdiIcons.of(name)
}

@Composable
fun AssistantIcon(name: String, tint: Color, modifier: Modifier = Modifier) {
    val v = remember(name) { assistantVector(name) }
    Icon(v, null, modifier, tint = tint)
}

private val EMERALD = Color(0xFF119B67)
private val RED = Color(0xFFD93832)
private val INDIGO = Color(0xFF6366F1)

@Composable
private fun severityTint(sev: String): Color {
    val t = LocalWc.current
    return when (sev) {
        "urgent" -> RED
        "warn" -> WcTokens.Amber
        "good" -> EMERALD
        else -> t.accent
    }
}

@Composable
private fun Pill(label: String, bg: Color, fg: Color, border: Color? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/* -------------------------------------------------------------------------- */
/* THE ONE BUTTON                                                             */
/* -------------------------------------------------------------------------- */

@Composable
fun OneButtonCard(
    s: OneButtonSuggestion,
    onRun: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    var expanded by remember(s.key) { mutableStateOf(false) }
    val canExpand = s.details.size > 3
    BoxWithConstraints(
        Modifier
            .rise()
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(t.accent.copy(alpha = if (t.dark) 0.16f else 0.10f))
            .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        val compact = maxWidth < 460.dp && onDismiss != null
        val actions: @Composable () -> Unit = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onDismiss != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface.copy(alpha = if (t.dark) 0.65f else 0.85f))
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "Not now",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = t.inkMuted,
                            maxLines = 1,
                        )
                    }
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent)
                        .clickable(onClick = onRun)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        "Do it",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }

        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (compact) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(t.accent), contentAlignment = Alignment.Center) {
                        AssistantIcon(s.icon, Color.White, Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("✦ FOR YOU, RIGHT NOW", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = t.accent)
                        Text(s.label, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.reason, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (expanded && canExpand) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.surface.copy(alpha = if (t.dark) 0.50f else 0.72f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        s.details.forEach { line ->
                            Text("• $line", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (canExpand) Arrangement.SpaceBetween else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canExpand) {
                        Text(
                            if (expanded) "Hide list" else "Show all ${s.details.size}",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = t.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { expanded = !expanded }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                    actions()
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(t.accent), contentAlignment = Alignment.Center) {
                        AssistantIcon(s.icon, Color.White, Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("✦ FOR YOU, RIGHT NOW", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = t.accent)
                        Text(s.label, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                s.reason,
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (canExpand) {
                                Text(
                                    if (expanded) "Hide" else "Show all ${s.details.size}",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = t.accent,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable { expanded = !expanded }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    actions()
                }
                if (expanded && canExpand) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.surface.copy(alpha = if (t.dark) 0.50f else 0.72f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        s.details.forEach { line ->
                            Text("• $line", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* THE NOW FEED                                                               */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowFeedCard(
    items: List<FeedItem>,
    kidMode: Boolean,
    onAction: (FeedItem, FeedAction) -> Unit,
    onDismiss: (FeedItem) -> Unit,
    onNotUseful: (FeedItem) -> Unit,
    onGrant: (String) -> Unit,
    onDecline: (String) -> Unit,
) {
    if (items.isEmpty()) return
    val t = LocalWc.current
    var showAll by remember { mutableStateOf(false) }
    val shown = if (showAll) items else items.take(3)
    Column(Modifier.rise().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistantIcon("brain", t.accent, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("FOR YOU NOW", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.3.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
            if (items.size > 3) {
                Text(
                    if (showAll) "Show less" else "+${items.size - 3} more",
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { showAll = !showAll }.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
        shown.forEach { item ->
            SwipeToDismissCard(itemKey = item.id, cornerRadiusDp = 18, onDismiss = { onDismiss(item) }) {
                FeedRow(item, kidMode, onAction, onDismiss, onNotUseful, onGrant, onDecline)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedRow(
    item: FeedItem,
    kidMode: Boolean,
    onAction: (FeedItem, FeedAction) -> Unit,
    onDismiss: (FeedItem) -> Unit,
    onNotUseful: (FeedItem) -> Unit,
    onGrant: (String) -> Unit,
    onDecline: (String) -> Unit,
) {
    val t = LocalWc.current
    val tint = severityTint(item.severity)
    var whyOpen by remember(item.id) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (item.severity == "warn" || item.severity == "urgent") tint.copy(alpha = if (t.dark) 0.13f else 0.09f) else t.surface)
            .border(1.dp, if (item.severity == "warn" || item.severity == "urgent") tint.copy(alpha = 0.35f) else t.border, RoundedCornerShape(20.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                AssistantIcon(item.icon, tint, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.kind.label.uppercase(), style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 1.1.sp), color = tint)
                Text(item.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (item.detail.isNotBlank()) {
                    Text(item.detail, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
            }
            if (item.dismissible) {
                Spacer(Modifier.width(12.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable { onDismiss(item) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(14.dp)) }
            }
        }
        if (item.actions.isNotEmpty() || item.dismissible) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item.actions.forEachIndexed { i, a ->
                    if (i == 0) Pill(a.label, tint, Color.White) { onAction(item, a) }
                    else Pill(a.label, t.sunken, t.ink, t.border) { onAction(item, a) }
                }
                if (item.dismissible) {
                    Pill("Got it", t.sunken, t.inkMuted, t.border) { onDismiss(item) }
                }
            }
        }
        val offer = item.autonomyOffer
        if (offer != null && !kidMode) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(INDIGO.copy(alpha = if (t.dark) 0.18f else 0.10f)).padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.AutoAwesome, null, tint = INDIGO, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "You've done this a few times. Want the house to just handle it?",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = t.ink,
                    )
                }
                Spacer(Modifier.height(10.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Yes, automatically", INDIGO, Color.White) { onGrant(offer) }
                    Pill("Not yet", t.sunken, t.ink, t.border) { onDecline(offer) }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (whyOpen) "Hide why" else "Why am I seeing this?",
                style = WcType.label.copy(fontSize = 10.5.sp),
                color = t.inkDim,
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { whyOpen = !whyOpen }.padding(vertical = 4.dp, horizontal = 2.dp),
            )
            Spacer(Modifier.weight(1f))
            if (item.priority < 90) {
                Text(
                    "Not useful",
                    style = WcType.label.copy(fontSize = 10.5.sp),
                    color = t.inkDim,
                    modifier = Modifier.clip(RoundedCornerShape(50)).clickable { onNotUseful(item) }.padding(vertical = 4.dp, horizontal = 2.dp),
                )
            }
        }
        if (whyOpen) {
            Spacer(Modifier.height(4.dp))
            Text(item.why, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
        }
    }
}

/* -------------------------------------------------------------------------- */
/* TODAY'S PLAN                                                               */
/* -------------------------------------------------------------------------- */

@Composable
fun TodaysPlanCard(
    plan: DayPlan,
    approval: DayPlanApproval,
    executed: Set<String>,
    autonomy: Map<String, Int>,
    kidMode: Boolean,
    nowMinute: Int,
    brainRunning: Boolean,
    currency: String,
    onApprove: (Boolean) -> Unit,
    onToggle: (String) -> Unit,
) {
    val t = LocalWc.current
    val today = approval.dateIso == plan.dateIso
    val approved = today && approval.approved && !approval.skipped
    val skipped = today && approval.skipped
    val disabled = if (today) approval.disabledStepIds.toSet() else emptySet()
    var expanded by remember(plan.dateIso, approved, skipped) { mutableStateOf(!approved && !skipped) }
    val saving = plan.steps.filter { it.id !in disabled }.sumOf { it.savingDollars }
    val activeCount = plan.steps.count { it.id !in disabled }
    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }, verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(INDIGO.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.AutoAwesome, null, tint = INDIGO, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("TODAY'S PLAN", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = INDIGO)
                Text(
                    when {
                        approved -> "Approved · the house is handling $activeCount ${if (activeCount == 1) "thing" else "things"}"
                        skipped -> "Skipped for today"
                        else -> "${plan.steps.size} ${if (plan.steps.size == 1) "thing" else "things"} the house can do for you"
                    },
                    style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                Text(
                    plan.headline + if (saving >= 0.1) " · saves ~$currency${String.format(Locale.US, "%.2f", saving)}" else "",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(if (expanded) "Hide" else "Show", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent)
        }
        if (expanded) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                plan.steps.forEach { s ->
                    val key = "${plan.dateIso}:${s.id}"
                    val done = key in executed
                    val off = s.id in disabled || skipped
                    val trusted = (autonomy[s.autonomyKey] ?: 0) >= Autonomy.AUTO
                    val past = nowMinute > s.timeMinute + 20
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formatMinute(s.timeMinute),
                            style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = if (off) t.inkDim else t.ink,
                            modifier = Modifier.width(58.dp),
                        )
                        AssistantIcon(s.icon, if (off) t.inkDim else INDIGO, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (off) t.inkDim else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                s.note + if (s.savingDollars >= 0.1) " · ~$currency${String.format(Locale.US, "%.2f", s.savingDollars)}" else "",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        when {
                            done -> StatusChip("Done", EMERALD)
                            off -> StatusChip("Off", t.inkDim)
                            trusted && !approved -> StatusChip("Auto", INDIGO)
                            s.reminderOnly -> StatusChip("Reminder", t.accent)
                            past -> StatusChip("Missed", t.inkDim)
                            else -> if (!kidMode && !skipped) Checkbox(checked = s.id !in disabled, onCheckedChange = { onToggle(s.id) }, modifier = Modifier.size(32.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (!kidMode) {
                when {
                    approved -> Text(
                        if (brainRunning) "The house brain will run these at the right times. Untick any step to skip it."
                        else "Approved — no House Brain is running, so steps only run while this app is open. Turn on House Brain on your wall tablet in Settings → Assistant.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = if (brainRunning) t.inkMuted else WcTokens.Amber,
                    )
                    skipped -> Pill("Undo skip", t.sunken, t.ink, t.border) { onApprove(true) }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Approve plan", INDIGO, Color.White) { onApprove(true); expanded = false }
                        Pill("Not today", t.sunken, t.ink, t.border) { onApprove(false); expanded = false }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(label: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(label, style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/* -------------------------------------------------------------------------- */
/* DIALOG FRAME                                                               */
/* -------------------------------------------------------------------------- */

@Composable
private fun AssistantDialog(title: String, subtitle: String?, onClose: () -> Unit, content: @Composable () -> Unit) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(t.canvas)
                .border(1.dp, t.border, RoundedCornerShape(26.dp))
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    if (subtitle != null) Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Close", tint = t.inkMuted, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    val t = LocalWc.current
    Text(text.uppercase(), style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.padding(top = 6.dp))
}

/* -------------------------------------------------------------------------- */
/* FAMILY RHYTHM                                                              */
/* -------------------------------------------------------------------------- */

@Composable
fun FamilyRhythmDialog(rhythms: List<PersonRhythm>, wake: String?, bed: String?, onClose: () -> Unit) {
    val t = LocalWc.current
    val zone = LocalHomeZone.current
    fun hm(ms: Long?) = ms?.let { val z = java.time.Instant.ofEpochMilli(it).atZone(zone); formatMinute(z.hour * 60 + z.minute) }
    AssistantDialog("Family rhythm", "The household's normal day, learned from presence history", onClose) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RhythmStat("Usually up", wake ?: "Learning…", Modifier.weight(1f))
            RhythmStat("Usually in bed", bed ?: "Learning…", Modifier.weight(1f))
        }
        if (rhythms.isEmpty()) Text("No people with location tracking found in Home Assistant.", style = WcType.bodySm, color = t.inkMuted)
        rhythms.forEach { r ->
            val (label, color) = when (r.status) {
                "home" -> "Home" to EMERALD
                "late" -> "${r.lateByMin}m later than usual" to WcTokens.Amber
                "on_track" -> "Out · on track" to t.accent
                "learning" -> "Still learning" to t.inkDim
                else -> "Out" to t.inkMuted
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(16.dp)).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    StatusChip(label, color)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    listOfNotNull(
                        r.usualLeave?.let { "Usually leaves ${formatMinute(it.minuteOfDay)} (±${it.spreadMin}m)" },
                        r.usualArrive?.let { "home ${formatMinute(it.minuteOfDay)} (±${it.spreadMin}m)" },
                    ).joinToString(" · ").ifBlank { "Not enough history yet — patterns appear after a few days." },
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
                val today = listOfNotNull(hm(r.leftToday)?.let { "left $it" }, hm(r.arrivedToday)?.let { "home $it" }).joinToString(" · ")
                if (today.isNotBlank()) Text("Today: $today", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink)
            }
        }
        Text(
            "Used only on your devices to notice when someone is unusually late or a room is unusually quiet. Turn alerts off in Settings → Assistant.",
            style = WcType.bodySm.copy(fontSize = 11.sp),
            color = t.inkDim,
        )
    }
}

@Composable
private fun RhythmStat(label: String, value: String, modifier: Modifier) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp)) {
        Text(label.uppercase(), style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/* -------------------------------------------------------------------------- */
/* HOME ADMIN                                                                 */
/* -------------------------------------------------------------------------- */

@Composable
fun HomeAdminDialog(
    tasks: List<MaintenanceTask>,
    acHours: Double,
    lowBatteries: List<Entity>,
    onDone: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: (String, Int) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val now = System.currentTimeMillis()
    var newTitle by remember { mutableStateOf("") }
    var newDays by remember { androidx.compose.runtime.mutableIntStateOf(90) }
    AssistantDialog("Home admin", "Maintenance the house keeps track of · AC has run ${acHours.toInt()}h", onClose) {
        SectionLabel("Maintenance")
        if (tasks.isEmpty()) Text("No tasks yet.", style = WcType.bodySm, color = t.inkMuted)
        tasks.sortedBy { HomeAdmin.daysUntilDue(it, now) }.forEach { task ->
            val days = HomeAdmin.daysUntilDue(task, now)
            val runLeft = if (task.runtimeHours > 0) (task.runtimeHours - (acHours - task.acHoursAtDone)).toInt() else null
            val due = days <= 0 || (runLeft != null && runLeft <= 0)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface)
                    .border(1.dp, if (due) WcTokens.Amber.copy(alpha = 0.45f) else t.border, RoundedCornerShape(16.dp)).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistantIcon(task.icon, if (due) WcTokens.Amber else t.accent, Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        (if (days <= 0) "Due now${if (days < 0) " · ${-days}d overdue" else ""}" else "Due in $days days") +
                            (runLeft?.let { " · ${it.coerceAtLeast(0)} AC hours left" } ?: "") + " · every ${task.intervalDays}d",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = if (due) WcTokens.Amber else t.inkMuted,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Pill("Done", if (due) WcTokens.Amber else t.sunken, if (due) Color.White else t.ink, if (due) null else t.border) { onDone(task.id) }
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(28.dp).clip(CircleShape).clickable { onRemove(task.id) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Remove", tint = t.inkDim, modifier = Modifier.size(14.dp))
                }
            }
        }
        SectionLabel("Add a task")
        OutlinedTextField(value = newTitle, onValueChange = { newTitle = it.take(60) }, singleLine = true, placeholder = { Text("e.g. Service the hot water system") }, modifier = Modifier.fillMaxWidth())
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(7, 30, 90, 180, 365).forEach { d ->
                val sel = d == newDays
                Pill(if (d == 365) "Yearly" else "${d}d", if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) { newDays = d }
            }
            Pill("Add", if (newTitle.isNotBlank()) t.accent else t.sunken, if (newTitle.isNotBlank()) Color.White else t.inkDim) {
                if (newTitle.isNotBlank()) { onAdd(newTitle, newDays); newTitle = "" }
            }
        }
        SectionLabel("Device batteries")
        if (lowBatteries.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Check, null, tint = EMERALD, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("All sensor batteries look healthy.", style = WcType.bodySm, color = t.inkMuted)
            }
        }
        lowBatteries.forEach { e ->
            val battPct = if (e.domain == "sensor") e.state.toDoubleOrNull()?.let { "${Math.round(it)}%" } else null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.BatteryAlert, null, tint = WcTokens.Amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(e.name, style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(battPct ?: "Low", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = WcTokens.Amber, maxLines = 1, softWrap = false)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* WEEKLY DIGEST                                                              */
/* -------------------------------------------------------------------------- */

@Composable
fun WeeklyDigestDialog(d: WeeklyDigest.Digest, onClose: () -> Unit) {
    val t = LocalWc.current
    AssistantDialog("Weekly digest", d.headline, onClose) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RhythmStat("Handled", "${d.handled}", Modifier.weight(1f))
            RhythmStat("Saved", "$${String.format(Locale.US, "%.2f", d.savings)}", Modifier.weight(1f))
        }
        SectionLabel("This week")
        if (d.lines.isEmpty()) Text("No automated actions recorded this week yet.", style = WcType.bodySm, color = t.inkMuted)
        d.lines.forEach { Text("• $it", style = WcType.bodySm, color = t.ink) }
        SectionLabel("Week ahead")
        if (d.weekAhead.isEmpty()) Text("Nothing on the calendar yet.", style = WcType.bodySm, color = t.inkMuted)
        d.weekAhead.forEach { Text("• $it", style = WcType.bodySm, color = t.ink) }
    }
}

/* -------------------------------------------------------------------------- */
/* ASSISTANT SETTINGS HUB                                                     */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantSettingsDialog(
    people: List<Entity>,
    areas: List<Area>,
    ownerId: String?,
    kidMode: Boolean,
    brainEnabled: Boolean,
    brainStatus: String,
    notifyPhones: Boolean,
    rhythmAlerts: Boolean,
    wellbeingAreas: List<String>,
    wellbeingByHour: Int,
    preCoolHotTempC: Double = 30.0,
    circadian: com.houseconsole.app.core.CircadianConfig = com.houseconsole.app.core.CircadianConfig(),
    vacation: com.houseconsole.app.core.VacationConfig = com.houseconsole.app.core.VacationConfig(),
    autonomy: Map<String, Int>,
    onOwner: (String?) -> Unit,
    onKidMode: (Boolean) -> Unit,
    onBrain: (Boolean) -> Unit,
    onNotifyPhones: (Boolean) -> Unit,
    onRhythmAlerts: (Boolean) -> Unit,
    onWellbeing: (List<String>, Int) -> Unit,
    onPreCoolHotTemp: (Double) -> Unit = {},
    onCircadian: (com.houseconsole.app.core.CircadianConfig) -> Unit = {},
    onRunTuckIn: (() -> Unit)? = null,
    onVacation: (com.houseconsole.app.core.VacationConfig) -> Unit = {},
    onAutonomy: (String, Int) -> Unit,
    onOpenRhythm: () -> Unit,
    onOpenAdmin: () -> Unit,
    onOpenDigest: () -> Unit,
    onOpenHealth: () -> Unit = {},
    onOpenVacationSchedule: () -> Unit = {},
    onOpenBrainLog: () -> Unit = {},
    recentBrainCount: Int = 0,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    AssistantDialog("Assistant", "How the house thinks, acts and talks to the family", onClose) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (recentBrainCount > 0) "Brain log ($recentBrainCount)" else "Brain log", INDIGO, Color.White, null, onOpenBrainLog)
            Pill("Family rhythm", t.sunken, t.ink, t.border, onOpenRhythm)
            Pill("Home admin", t.sunken, t.ink, t.border, onOpenAdmin)
            Pill("Home health", t.sunken, t.ink, t.border, onOpenHealth)
            Pill("Weekly digest", t.sunken, t.ink, t.border, onOpenDigest)
        }

        SectionLabel("House brain")
        ToggleRow("Run the always-on house brain on this device", "Best on the wall tablet. It runs today's plan, trusted automations and phone alerts even when nobody's looking.", brainEnabled, onBrain)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(brainStatus, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.accent, modifier = Modifier.weight(1f))
            Pill("Activity log →", t.sunken, t.ink, t.border, onOpenBrainLog)
        }

        SectionLabel("Who uses this device")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill("Shared device", if (ownerId == null) t.accent else t.sunken, if (ownerId == null) Color.White else t.ink, if (ownerId == null) null else t.border) { onOwner(null) }
            people.forEach { p ->
                val sel = p.id == ownerId
                Pill(p.name, if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) { onOwner(p.id) }
            }
        }
        ToggleRow("Simple view (kids)", "Hides admin, energy coaching and security suggestions, and plan approval.", kidMode, onKidMode)

        SectionLabel("Family alerts")
        ToggleRow("Push important alerts to family phones", "Sent via the Home Assistant companion app (notify.mobile_app_*).", notifyPhones, onNotifyPhones)
        ToggleRow("Late-arrival alerts", "Notice when someone is much later home than usual.", rhythmAlerts, onRhythmAlerts)

        SectionLabel("Adaptive circadian lighting")
        ToggleRow(
            "Shift color temperature & brightness with the sun",
            "Warm amber at dawn/evening (${circadian.minKelvin}K) → crisp daylight (${circadian.maxKelvin}K). Yields automatically when you adjust a light manually.",
            circadian.enabled,
        ) { onCircadian(circadian.copy(enabled = it)) }
        if (onRunTuckIn != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill("Sun-Mirror Defaults", Color(0xFFDF840C).copy(alpha = 0.16f), Color(0xFFDF840C), null) {
                    onCircadian(
                        circadian.copy(
                            enabled = true,
                            minKelvin = 2200,
                            maxKelvin = 5500,
                            adjustBrightness = true,
                            minBrightnessPct = 25,
                            maxBrightnessPct = 100,
                        ),
                    )
                }
                Pill("House Tuck-In Now", Color(0xFF6366F1), Color.White, null, onRunTuckIn)
            }
        }
        if (circadian.enabled) {
            ToggleRow("Also adjust brightness along the sun curve", "Dims gently in the evening (${circadian.minBrightnessPct}%–${circadian.maxBrightnessPct}%).", circadian.adjustBrightness) {
                onCircadian(circadian.copy(adjustBrightness = it))
            }
            Text("Rooms using circadian lighting:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
            if (areas.isEmpty()) {
                Text("No areas configured in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    areas.sortedBy { it.name }.forEach { a ->
                        val sel = a.id in circadian.areaIds
                        Pill(a.name, if (sel) Color(0xFFDF840C) else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) {
                            val next = if (sel) circadian.areaIds - a.id else circadian.areaIds + a.id
                            onCircadian(circadian.copy(areaIds = next))
                        }
                    }
                }
            }
        }

        SectionLabel("Vacation presence simulator")
        ToggleRow(
            "Simulate lived-in evening lighting while away",
            "Replays natural room lighting between ${formatMinute(vacation.activeFromHour * 60)} and ${formatMinute(vacation.activeUntilHour * 60)} whenever everyone is away (auto-arms after ${vacation.autoAfterHours}h).",
            vacation.enabled,
        ) { onVacation(vacation.copy(enabled = it)) }
        Pill("View lighting schedule & rooms", t.sunken, t.ink, t.border, onOpenVacationSchedule)

        SectionLabel("Solar pre-cooling")
        val unitPrefs = LocalUnitPrefs.current
        Text("Only show solar pre-cool advice when today's forecast peak reaches:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(26, 28, 30, 32, 34, 36).forEach { deg ->
                val sel = kotlin.math.round(preCoolHotTempC).toInt() == deg
                val lbl = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(deg.toDouble(), unitPrefs, decimals = 0)
                Pill(lbl, if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) {
                    onPreCoolHotTemp(deg.toDouble())
                }
            }
        }

        SectionLabel("Morning wellbeing check")
        Text("Get a gentle alert if there's been no activity in these rooms by:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(8, 9, 10, 11).forEach { h ->
                val sel = h == wellbeingByHour
                Pill(formatMinute(h * 60), if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) { onWellbeing(wellbeingAreas, h) }
            }
        }
        if (areas.isEmpty()) {
            Text("No areas configured in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                areas.sortedBy { it.name }.forEach { a ->
                    val sel = a.id in wellbeingAreas
                    Pill(a.name, if (sel) EMERALD else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) {
                        onWellbeing(if (sel) wellbeingAreas - a.id else wellbeingAreas + a.id, wellbeingByHour)
                    }
                }
            }
        }

        if (!kidMode) {
            SectionLabel("What the house may do on its own")
            Text("Suggest = ask first · Auto = do it, tell me & offer undo · Silent = just do it", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            Autonomy.ELIGIBLE.forEach { (key, label) ->
                val level = autonomy[key] ?: Autonomy.SUGGEST
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(16.dp)).padding(14.dp)) {
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(Autonomy.SUGGEST, Autonomy.AUTO, Autonomy.SILENT).forEach { lv ->
                            val sel = lv == level
                            val c = if (lv == Autonomy.SUGGEST) t.accent else INDIGO
                            Pill(Autonomy.label(lv), if (sel) c else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) { onAutonomy(key, lv) }
                        }
                    }
                }
            }
            Text("Never automated: unlocking doors, emergencies and cooking appliances.", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(16.dp))
            .clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/* -------------------------------------------------------------------------- */
/* HOUSE BRAIN ACTIVITY LOG ("What did the brain do & why?")                  */
/* -------------------------------------------------------------------------- */

internal fun brainKindColor(kind: String): Color = when (kind) {
    "auto" -> INDIGO
    "plan" -> EMERALD
    "flow" -> Color(0xFF8B5CF6)
    "circadian" -> WcTokens.Amber
    "vacation" -> Color(0xFF1684C4)
    "energy" -> Color(0xFF13A46D)
    "promise", "hold" -> Color(0xFF14B8A6)
    "notify" -> Color(0xFF588DFF)
    "emergency" -> Color(0xFFD93832)
    "anomaly" -> WcTokens.Amber
    "accepted" -> Color(0xFF63625D)
    else -> INDIGO
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BrainActivityLogDialog(
    entries: List<AssistantLogEntry>,
    brainStatus: String,
    areas: List<Area>,
    areaOf: Map<String, String>,
    has3d: Boolean,
    currencySymbol: String = "$",
    onRefresh: () -> Unit,
    onUndo: (List<ServiceCallSpec>, String) -> Unit,
    onShowIn3d: (String, String?) -> Unit,
    onOpenRules: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val zone = LocalHomeZone.current
    val timeFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    val dateFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }
    val nowMs = System.currentTimeMillis()
    val today = remember(nowMs / 60_000L, zone) { LocalDate.now(zone) }

    var query by remember { mutableStateOf("") }
    var actionsOnly by remember { mutableStateOf(true) }
    var selectedKind by remember { mutableStateOf("all") }

    val sorted = remember(entries) { entries.sortedByDescending { it.ts } }
    val count24h = remember(sorted, nowMs) { sorted.count { nowMs - it.ts <= 86_400_000L && BrainLogSync.isBrainAction(it) } }
    val countAutoTotal = remember(sorted) { sorted.count { BrainLogSync.isBrainAction(it) } }

    val kindFilters = remember(sorted) {
        val present = sorted.map { it.kind }.toSet()
        val ordered = listOf("auto", "plan", "flow", "circadian", "vacation", "energy", "promise", "hold", "notify", "accepted", "anomaly", "emergency", "appliance")
        val kept = ordered.filter { it in present || it in setOf("auto", "plan", "flow", "circadian", "vacation", "energy") }
        listOf("all" to "All") + kept.map { it to BrainLogSync.kindLabel(it) }
    }

    val q = query.trim().lowercase()
    val filtered = remember(sorted, actionsOnly, selectedKind, q) {
        sorted.filter { e ->
            val modeOk = !actionsOnly || BrainLogSync.isBrainAction(e)
            val kindOk = selectedKind == "all" || e.kind == selectedKind
            val qOk = q.isEmpty() ||
                e.title.lowercase().contains(q) ||
                e.reason.lowercase().contains(q) ||
                e.areaName.lowercase().contains(q) ||
                e.device.lowercase().contains(q) ||
                e.actions.any { it.lowercase().contains(q) } ||
                e.entityIds.any { it.lowercase().contains(q) }
            modeOk && kindOk && qOk
        }.take(150)
    }

    val grouped = remember(filtered, today) {
        filtered.groupBy { e ->
            val d = Instant.ofEpochMilli(e.ts).atZone(zone).toLocalDate()
            when (d) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> dateFmt.format(d)
            }
        }
    }

    AssistantDialog(
        title = "House Brain log",
        subtitle = "When the house acted on its own and why — synced across your devices",
        onClose = onClose,
    ) {
        // Active brain banner + quick controls
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(t.sunken)
                .border(1.dp, t.border, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Psychology, null, tint = INDIGO, modifier = Modifier.size(18.dp))
            Text(
                brainStatus,
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = t.ink,
                modifier = Modifier.weight(1f),
            )
            if (onOpenRules != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable { onOpenRules() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Filled.Tune, null, tint = t.ink, modifier = Modifier.size(13.dp))
                        Text("Rules", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                    }
                }
            }
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(t.surface)
                    .border(1.dp, t.border, CircleShape)
                    .clickable(onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Refresh, "Refresh brain log", tint = t.ink, modifier = Modifier.size(16.dp))
            }
        }

        // Summary counters
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RhythmStat("Last 24h", "$count24h", Modifier.weight(1f))
            RhythmStat("Brain actions", "$countAutoTotal", Modifier.weight(1f))
            RhythmStat("Total logged", "${sorted.size}", Modifier.weight(1f))
        }

        // Search
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Search action, reason, device or room") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // Scope toggle (Brain actions only vs All activity)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(
                label = "Brain actions only",
                bg = if (actionsOnly) INDIGO else t.sunken,
                fg = if (actionsOnly) Color.White else t.ink,
                border = if (actionsOnly) null else t.border,
            ) { actionsOnly = true }
            Pill(
                label = "All activity",
                bg = if (!actionsOnly) INDIGO else t.sunken,
                fg = if (!actionsOnly) Color.White else t.ink,
                border = if (!actionsOnly) null else t.border,
            ) { actionsOnly = false }
        }

        // Category chips
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            kindFilters.forEach { (key, label) ->
                val sel = selectedKind == key
                val tint = if (key == "all") t.accent else brainKindColor(key)
                Pill(
                    label = label,
                    bg = if (sel) tint else t.sunken,
                    fg = if (sel) Color.White else t.ink,
                    border = if (sel) null else t.border,
                ) { selectedKind = key }
            }
        }

        if (filtered.isEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(16.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    if (sorted.isEmpty()) "No House Brain activity logged yet."
                    else "No matching House Brain entries.",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                Text(
                    if (sorted.isEmpty()) {
                        "Whenever the House Brain runs trusted automations, today's plan, flows, circadian lighting, vacation lights, energy schedules, or promises, each action and the exact reason why will appear here."
                    } else if (actionsOnly) {
                        "Try switching to \"All activity\" or clearing your filter."
                    } else {
                        "Try clearing your search or choosing \"All\"."
                    },
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
            }
        } else {
            grouped.forEach { (dayHeader, dayEntries) ->
                SectionLabel(dayHeader)
                dayEntries.forEach { entry ->
                    val kindColor = brainKindColor(entry.kind)
                    val clock = timeFmt.format(Instant.ofEpochMilli(entry.ts).atZone(zone))
                    val areaId = entry.entityIds.firstNotNullOfOrNull { areaOf[it] }
                        ?: areas.firstOrNull { it.name.equals(entry.areaName, ignoreCase = true) }?.id
                    val undoSpecs = entry.undo.map { it.toSpec() }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(t.surface)
                            .border(1.dp, t.border, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Top metadata row: Kind chip + time + device + savings
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(kindColor.copy(alpha = if (t.dark) 0.22f else 0.14f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    BrainLogSync.kindLabel(entry.kind),
                                    style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                    color = kindColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                            Text(clock, style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.align(Alignment.CenterVertically))
                            if (entry.areaName.isNotBlank()) {
                                Text("· ${entry.areaName}", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.CenterVertically))
                            }
                            if (entry.savedDollars >= 0.05) {
                                Text(
                                    "~$currencySymbol${String.format(Locale.US, "%.2f", entry.savedDollars)} saved",
                                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = EMERALD,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                        }

                        // What it did
                        Text(
                            entry.title,
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                            color = t.ink,
                        )

                        // Why it did it (highlighted callout)
                        if (entry.reason.isNotBlank()) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(kindColor.copy(alpha = if (t.dark) 0.12f else 0.07f))
                                    .border(1.dp, kindColor.copy(alpha = 0.22f), RoundedCornerShape(11.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Icon(Icons.Filled.Info, null, tint = kindColor, modifier = Modifier.size(14.dp).padding(top = 2.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "WHY",
                                        style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.Bold),
                                        color = kindColor,
                                    )
                                    Text(
                                        entry.reason,
                                        style = WcType.bodySm.copy(fontSize = 12.sp, lineHeight = 16.5.sp),
                                        color = t.ink,
                                    )
                                }
                            }
                        }

                        // Exact devices / actions touched
                        if (entry.actions.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                entry.actions.take(8).forEach { actTxt ->
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(t.sunken)
                                            .border(1.dp, t.border, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(actTxt, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (entry.actions.size > 8) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(t.sunken)
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text("+${entry.actions.size - 8} more", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                                    }
                                }
                            }
                        }

                        // Footer: source device + quick actions (Undo / 3D)
                        if (entry.device.isNotBlank() || undoSpecs.isNotEmpty() || (has3d && areaId != null)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (entry.device.isNotBlank()) {
                                    Text(
                                        if (BrainLogSync.isBrainAction(entry)) "By ${entry.device}" else "Recorded on ${entry.device}",
                                        style = WcType.bodySm.copy(fontSize = 11.sp),
                                        color = t.inkDim,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }
                                if (undoSpecs.isNotEmpty()) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(t.sunken)
                                            .border(1.dp, t.border, RoundedCornerShape(50))
                                            .clickable { onUndo(undoSpecs, entry.title) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.AutoMirrored.Filled.Undo, null, tint = t.ink, modifier = Modifier.size(13.dp))
                                            Text("Undo", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                        }
                                    }
                                }
                                if (has3d && areaId != null) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(t.accent.copy(alpha = 0.14f))
                                            .clickable {
                                                onShowIn3d(areaId, entry.title)
                                                onClose()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text("3D", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
