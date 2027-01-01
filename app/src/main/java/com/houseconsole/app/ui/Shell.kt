package com.houseconsole.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/** The console's tabs (wall-console nav-dock.js), Areas covering rooms and 2D floorplans. */
enum class Tab(
    val label: String,
    val mdi: String,
    val shortLabel: String = label,
) {
    Overview("Home", "home-variant", "Home"),
    Areas("Rooms", "view-grid", "Rooms"),
    Family("Family", "account-group", "Family"),
    Security("Security", "shield-home", "Security"),
    Weather("Weather", "weather-partly-cloudy", "Weather"),
    Energy("Energy", "lightning-bolt", "Energy"),
    Cars("Vehicles", "car", "Vehicles"),
    Devices("Manage", "home-automation", "Manage");
    val icon: ImageVector get() = MdiIcons.of(mdi)
}

/**
 * The console's frame:
 * - Wide / Tablet: labeled 98dp left rail separating daily home destinations from tools, plus footer Edit trigger.
 * - Narrow / Phone: sleek floating 5-slot thumb dock (top 4 tabs + fast More navigation sheet), with no top-left hamburger reach.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsoleShell(
    tab: Tab?,
    onTab: (Tab) -> Unit,
    badges: Map<Tab, Int> = emptyMap(),
    criticalTabs: Set<Tab> = emptySet(),
    tabOrder: List<Tab> = Tab.entries,
    hiddenTabs: Set<Tab> = emptySet(),
    allowHideOverview: Boolean = false,
    onTimers: (() -> Unit)? = null,
    activeTimerCount: Int = 0,
    onIntercom: (() -> Unit)? = null,
    onYouTubeMusic: (() -> Unit)? = null,
    onHomeAssistant: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onCustomizeMenu: (() -> Unit)? = null,
    adaptiveBarOnly: Boolean = false,
    pixelShiftX: androidx.compose.ui.unit.Dp = 0.dp,
    pixelShiftY: androidx.compose.ui.unit.Dp = 0.dp,
    housePulse: com.houseconsole.app.core.HousePulseEngine.State? = null,
    content: @Composable (wide: Boolean) -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val orderedTabs = remember(tabOrder, hiddenTabs, allowHideOverview) { visibleTabsFor(tabOrder, hiddenTabs, allowHideOverview) }
    BoxWithConstraints(Modifier.fillMaxSize().background(t.canvas)) {
        if (housePulse != null) {
            HousePulseEdgeAura(pulse = housePulse, modifier = Modifier.zIndex(10f))
        }
        val wide = maxWidth >= 600.dp && maxHeight >= 520.dp
        if (wide && !adaptiveBarOnly) {
            val hasStatusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() > 0.dp
            val railShape = if (!t.dark && hasStatusBar) RoundedCornerShape(topEnd = 18.dp) else RectangleShape
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .zIndex(1f)
                        .width(98.dp)
                        .fillMaxHeight()
                        .then(if (!t.dark) Modifier.statusBarsPadding() else Modifier)
                        .clip(railShape)
                        .background(t.dockBg)
                        .then(if (t.dark) Modifier.statusBarsPadding() else Modifier)
                        .navigationBarsPadding(),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = (pixelShiftX * 0.6f).toPx(); translationY = pixelShiftY.toPx() }
                            .padding(vertical = 12.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            orderedTabs.forEach { RailTab(it, it == tab, badges[it] ?: 0, isCritical = it in criticalTabs) { onTab(it) } }
                            if (onTimers != null) {
                                Box(Modifier.padding(vertical = 2.dp).width(44.dp).height(1.dp).background(t.dockInkMuted.copy(alpha = 0.24f)))
                                Column(
                                    Modifier.width(76.dp).clip(RoundedCornerShape(14.dp)).background(if (activeTimerCount > 0) Color(0x28F2AE30) else Color.Transparent).clickable(onClick = onTimers).padding(vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box {
                                        Icon(MdiIcons.of("clock-outline"), "Timers & Alarms", tint = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted, modifier = Modifier.size(21.dp))
                                        if (activeTimerCount > 0) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(Color(0xFFF2AE30)))
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text("Timers", fontSize = 12.sp, lineHeight = 13.sp, color = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted, maxLines = 1)
                                }
                            }
                            if (onIntercom != null) {
                                Column(
                                    Modifier.width(76.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onIntercom).padding(vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Icon(MdiIcons.of("microphone"), "Intercom", tint = t.dockInkMuted, modifier = Modifier.size(21.dp))
                                    Spacer(Modifier.height(3.dp))
                                    Text("Intercom", fontSize = 12.sp, lineHeight = 13.sp, color = t.dockInkMuted, maxLines = 1)
                                }
                            }
                            if (onYouTubeMusic != null || onHomeAssistant != null) {
                                Box(Modifier.padding(vertical = 2.dp).width(44.dp).height(1.dp).background(t.dockInkMuted.copy(alpha = 0.24f)))
                                if (onYouTubeMusic != null) {
                                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onYouTubeMusic), contentAlignment = Alignment.Center) {
                                        Icon(MdiIcons.of("youtube-music"), "YouTube Music", tint = t.dockInkMuted, modifier = Modifier.size(22.dp))
                                    }
                                }
                                if (onHomeAssistant != null) {
                                    Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x2903A9F4)).clickable(onClick = onHomeAssistant), contentAlignment = Alignment.Center) {
                                        Icon(MdiIcons.of("home-automation"), "Home Assistant", tint = Color(0xFF41BDF5), modifier = Modifier.size(22.dp))
                                    }
                                }
                            }
                        }
                        if (onCustomizeMenu != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                Modifier
                                    .width(76.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(t.dockInk.copy(alpha = 0.10f))
                                    .clickable(onClick = onCustomizeMenu)
                                    .padding(vertical = 7.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Tune, null, tint = t.dockInkMuted, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Edit", fontSize = 12.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium, color = t.dockInkMuted, maxLines = 1)
                            }
                        }
                    }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clipToBounds(),
                ) {
                    CompositionLocalProvider(LocalBottomDockClearance provides 0.dp) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer { translationX = pixelShiftX.toPx(); translationY = pixelShiftY.toPx() },
                        ) { content(true) }
                    }
                }
            }
        } else {
            var moreOpen by remember { mutableStateOf(false) }
            BackHandler(moreOpen) { moreOpen = false }
            val showPhoneDock = !adaptiveBarOnly
            val pinnedCount = if (orderedTabs.size > 4 || onTimers != null || onCustomizeMenu != null || onYouTubeMusic != null || onHomeAssistant != null) 4 else orderedTabs.size
            val dockTabs = remember(orderedTabs, pinnedCount) { orderedTabs.take(pinnedCount) }
            val overflowTabs = remember(orderedTabs, pinnedCount) { orderedTabs.drop(pinnedCount) }
            val activeInOverflow = tab != null && tab in overflowTabs

            Box(Modifier.fillMaxSize().clipToBounds()) {
                CompositionLocalProvider(LocalBottomDockClearance provides if (showPhoneDock) 92.dp else 0.dp) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = pixelShiftX.toPx(); translationY = pixelShiftY.toPx() },
                    ) { content(false) }
                }

                // Back button fixed at top-left only inside nested views
                if (onBack != null) {
                    Box(
                        Modifier
                            .statusBarsPadding().padding(12.dp)
                            .graphicsLayer { translationX = pixelShiftX.toPx(); translationY = pixelShiftY.toPx() }
                            .size(48.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) { Icon(MdiIcons.of("arrow-left"), "Back", tint = t.ink, modifier = Modifier.size(20.dp)) }
                }

                // Floating thumb-zone bottom pill dock on phones, grounded with a seamless canvas fade
                // so scrolling cards/photos never peek out beneath the pill or behind the gesture bar.
                if (showPhoneDock && orderedTabs.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.32f to t.canvas.copy(alpha = 0.88f),
                                    0.58f to t.canvas,
                                    1f to t.canvas,
                                ),
                            ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 6.dp)
                                .shadow(16.dp, RoundedCornerShape(28.dp), ambientColor = Color(0x40000000), spotColor = Color(0x40000000))
                                .clip(RoundedCornerShape(28.dp))
                                .background(t.dockBg)
                                .border(1.dp, Color(0x1EFFFFFF), RoundedCornerShape(28.dp))
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            dockTabs.forEach { tb ->
                                val active = tb == tab
                                val badge = badges[tb] ?: 0
                                PhoneDockItem(
                                    icon = tb.icon,
                                    label = tb.shortLabel,
                                    active = active,
                                    badge = badge,
                                    isCritical = tb in criticalTabs,
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onTab(tb)
                                    },
                                )
                            }
                            if (overflowTabs.isNotEmpty() || onTimers != null || onCustomizeMenu != null || onYouTubeMusic != null || onHomeAssistant != null) {
                                val overflowBadgeSum = overflowTabs.sumOf { badges[it] ?: 0 }
                                PhoneDockItem(
                                    icon = Icons.Filled.MoreHoriz,
                                    label = "More",
                                    active = activeInOverflow || moreOpen,
                                    badge = overflowBadgeSum,
                                    isCritical = overflowTabs.any { it in criticalTabs },
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        moreOpen = true
                                    },
                                )
                            }
                        }
                        Spacer(
                            Modifier
                                .fillMaxWidth()
                                .background(t.canvas)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {}
                                .navigationBarsPadding(),
                        )
                    }
                }
            }

            if (moreOpen) {
                PhoneMoreNavigationSheet(
                    activeTab = tab,
                    gridTabs = overflowTabs.ifEmpty { orderedTabs },
                    badges = badges,
                    criticalTabs = criticalTabs,
                    activeTimerCount = activeTimerCount,
                    onDismiss = { moreOpen = false },
                    onSelectTab = onTab,
                    onCustomizeMenu = onCustomizeMenu,
                    onTimers = onTimers,
                    onIntercom = onIntercom,
                    onYouTubeMusic = onYouTubeMusic,
                    onHomeAssistant = onHomeAssistant,
                )
            }
        }
    }
}

@Composable
private fun PhoneDockItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    badge: Int,
    isCritical: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val pillBg by androidx.compose.animation.animateColorAsState(
        if (active) t.dockInk else Color.Transparent,
        if (isStill) androidx.compose.animation.core.snap() else Motion.SpringColor,
        label = "dock_bg",
    )
    val fgTint by androidx.compose.animation.animateColorAsState(
        if (active) Color.Black else t.dockInkMuted,
        if (isStill) androidx.compose.animation.core.snap() else Motion.SpringColor,
        label = "dock_fg",
    )
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(pillBg)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.width(28.dp).height(20.dp), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = fgTint, modifier = Modifier.size(19.dp))
            if (badge > 0) {
                val dotColor = when {
                    isCritical -> t.alert
                    active -> Color(0xFFD97706)
                    else -> WcTokens.Amber
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.5.dp, if (active) t.dockInk else t.dockBg, CircleShape),
                )
            }
        }
        Text(
            label,
            style = WcType.bodySm.copy(
                fontSize = 12.sp,
                lineHeight = 13.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            color = fgTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RailTab(tab: Tab, active: Boolean, badge: Int, isCritical: Boolean = false, onClick: () -> Unit) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val pillBg by androidx.compose.animation.animateColorAsState(
        if (active) t.dockInk else Color.Transparent,
        if (isStill) androidx.compose.animation.core.snap() else Motion.SpringColor,
        label = "rail_bg",
    )
    val fgTint by androidx.compose.animation.animateColorAsState(
        if (active) Color.Black else t.dockInkMuted,
        if (isStill) androidx.compose.animation.core.snap() else Motion.SpringColor,
        label = "rail_fg",
    )
    Column(
        Modifier
            .width(78.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(pillBg)
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.width(30.dp).height(22.dp), contentAlignment = Alignment.Center) {
            Icon(tab.icon, tab.label, tint = fgTint, modifier = Modifier.size(21.dp))
            if (badge > 0) {
                val dotColor = when {
                    isCritical -> t.alert
                    active -> Color(0xFFD97706)
                    else -> WcTokens.Amber
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.5.dp, if (active) t.dockInk else t.dockBg, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(1.dp))
        Text(
            tab.shortLabel,
            style = WcType.bodySm.copy(
                fontSize = 12.sp,
                lineHeight = 13.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            color = fgTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
