package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Extracted phone "More" navigation sheet with per-tab numeric badges and Intercom quick action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneMoreNavigationSheet(
    activeTab: Tab?,
    gridTabs: List<Tab>,
    badges: Map<Tab, Int>,
    activeTimerCount: Int,
    onDismiss: () -> Unit,
    onSelectTab: (Tab) -> Unit,
    onCustomizeMenu: (() -> Unit)?,
    onTimers: (() -> Unit)?,
    onIntercom: (() -> Unit)?,
    onYouTubeMusic: (() -> Unit)?,
    onHomeAssistant: (() -> Unit)?,
) {
    val t = LocalWc.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = t.dockBg,
        contentColor = t.dockInk,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Navigate", style = WcType.headlineSm, color = t.dockInk)
                    Text(
                        "First 4 visible tabs sit in the bottom dock",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.dockInkMuted,
                    )
                }
                if (onCustomizeMenu != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x18FFFFFF))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(50))
                            .clickable { onDismiss(); onCustomizeMenu() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Tune, null, tint = t.dockInk, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Edit Menu", style = WcType.label, color = t.dockInk, maxLines = 1)
                    }
                }
            }
            gridTabs.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { tb ->
                        val active = tb == activeTab
                        val badge = badges[tb] ?: 0
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (active) t.dockInk else Color(0x12FFFFFF))
                                .border(1.dp, if (active) Color.Transparent else Color(0x18FFFFFF), RoundedCornerShape(16.dp))
                                .clickable { onDismiss(); onSelectTab(tb) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box {
                                Icon(tb.icon, null, tint = if (active) Color.Black else t.dockInk, modifier = Modifier.size(22.dp))
                                if (badge > 0) {
                                    Box(
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .clip(CircleShape)
                                            .background(WcTokens.Amber)
                                            .padding(horizontal = 4.dp, vertical = 1.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            if (badge > 9) "9+" else "$badge",
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.Black,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                tb.label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) Color.Black else t.dockInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (onTimers != null || onIntercom != null || onYouTubeMusic != null || onHomeAssistant != null) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1FFFFFFF)))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onTimers != null) {
                        MoreQuickActionChip(
                            icon = "clock-outline",
                            label = if (activeTimerCount > 0) "Timers ($activeTimerCount)" else "Timers",
                            tint = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted,
                            bg = if (activeTimerCount > 0) Color(0x28F2AE30) else Color(0x12FFFFFF),
                            modifier = Modifier.weight(1f),
                            onClick = { onDismiss(); onTimers() },
                        )
                    }
                    if (onIntercom != null) {
                        MoreQuickActionChip(
                            icon = "microphone",
                            label = "Intercom",
                            tint = t.dockInk,
                            bg = Color(0x12FFFFFF),
                            modifier = Modifier.weight(1f),
                            onClick = { onDismiss(); onIntercom() },
                        )
                    }
                    if (onYouTubeMusic != null) {
                        MoreQuickActionChip(
                            icon = "youtube-music",
                            label = "Music",
                            tint = t.dockInkMuted,
                            bg = Color(0x12FFFFFF),
                            modifier = Modifier.weight(1f),
                            onClick = { onDismiss(); onYouTubeMusic() },
                        )
                    }
                    if (onHomeAssistant != null) {
                        MoreQuickActionChip(
                            icon = "home-automation",
                            label = "HA",
                            tint = Color(0xFF41BDF5),
                            bg = Color(0x2203A9F4),
                            modifier = Modifier.weight(1f),
                            onClick = { onDismiss(); onHomeAssistant() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreQuickActionChip(
    icon: String,
    label: String,
    tint: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(MdiIcons.of(icon), null, tint = tint, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = t.dockInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
