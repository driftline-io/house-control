package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.ChoreSlipstreamEngine
import com.houseconsole.app.core.EmpathyPulseEngine
import com.houseconsole.app.core.HouseRunwayEngine
import com.houseconsole.app.core.MorningWhisperEngine

/** Returns the curated Calm Family preset for Overview without noisy telemetry cards. */
fun calmFamilyOverviewLayout(): OverviewLayout = OverviewLayout(
    order = DEFAULT_OVERVIEW_CARDS.map { it.key },
    hidden = DEFAULT_HIDDEN_OVERVIEW_CARDS + setOf("presence", "notes", "life_modes", "vehicle"),
    autoReorderWhenAway = false,
    wideCards = DEFAULT_WIDE_OVERVIEW_CARDS,
)

/**
 * Single calm collapsible card combining non-urgent top Overview highlights
 * (Morning Brief, House Runway, Chore Slipstream cues, and Rest-Day Empathy Pulse)
 * so the Hero Header leads cleanly on phones instead of stacking four competing banners.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodaysHighlightsCard(
    todayKey: String,
    isTablet: Boolean,
    morningBrief: MorningWhisperEngine.MorningBrief?,
    runwayPlan: HouseRunwayEngine.RunwayPlan?,
    slipstreamCues: List<ChoreSlipstreamEngine.SlipstreamCue>,
    empathyPlan: EmpathyPulseEngine.EmpathyPlan?,
    empathyApplied: Boolean,
    onListenMorning: (String) -> Unit,
    onDismissMorning: () -> Unit,
    onPrepRunway: () -> Unit,
    onDismissRunway: () -> Unit,
    onTriggerSlipstream: (ChoreSlipstreamEngine.SlipstreamCue) -> Unit,
    onDismissSlipstream: (String) -> Unit,
    onApplyEmpathy: () -> Unit,
    onUndoEmpathy: () -> Unit,
    onDismissEmpathy: () -> Unit,
) {
    val count = (if (morningBrief != null) 1 else 0) +
        (if (runwayPlan != null) 1 else 0) +
        slipstreamCues.size +
        (if (empathyPlan != null) 1 else 0)
    if (count == 0) return

    val t = LocalWc.current
    var expanded by rememberSaveable(todayKey, isTablet) { mutableStateOf(isTablet) }
    val leadSummary = morningBrief?.headline
        ?: runwayPlan?.headline
        ?: slipstreamCues.firstOrNull()?.title
        ?: empathyPlan?.headline
        ?: "House highlights"

    @Composable
    fun HighlightPill(label: String, bg: Color, fg: Color, onClick: () -> Unit) {
        Text(
            label,
            style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(bg)
                .clickable(onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }

    WcCard(padding = if (expanded) 16.dp else 12.dp) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon("auto-fix", t.accent, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "TODAY'S HIGHLIGHTS · $count",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold),
                    color = t.accent,
                )
                if (!expanded) {
                    Text(leadSummary, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(6.dp))
            MdiIcon(if (expanded) "chevron-up" else "chevron-down", t.inkMuted, Modifier.size(18.dp))
        }

        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                morningBrief?.let { brief ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(brief.headline, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        brief.bullets.take(3).forEach { b -> Text("• $b", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HighlightPill("Listen", t.accent.copy(alpha = 0.14f), t.accent) { onListenMorning(brief.spokenSummary) }
                            HighlightPill("Dismiss", t.surface, t.inkMuted, onDismissMorning)
                        }
                    }
                }
                runwayPlan?.let { rp ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rp.headline, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(rp.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HighlightPill("Prep EV", t.accent.copy(alpha = 0.14f), t.accent, onPrepRunway)
                            HighlightPill("Hide", t.surface, t.inkMuted, onDismissRunway)
                        }
                    }
                }
                slipstreamCues.forEach { cue ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cue.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(cue.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (cue.targetAreaId != null && !cue.whisperOnly) {
                                HighlightPill("Light Path", t.lights.copy(alpha = 0.18f), t.ink) { onTriggerSlipstream(cue) }
                            }
                            HighlightPill("Dismiss", t.surface, t.inkMuted) { onDismissSlipstream(cue.id) }
                        }
                    }
                }
                empathyPlan?.let { emp ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(emp.headline, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(emp.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HighlightPill(if (empathyApplied) "Undo Dim" else "Gentle Dim", t.accent.copy(alpha = 0.14f), t.accent) {
                                if (empathyApplied) onUndoEmpathy() else onApplyEmpathy()
                            }
                            HighlightPill("Dismiss", t.surface, t.inkMuted, onDismissEmpathy)
                        }
                    }
                }
            }
        }
    }
}
