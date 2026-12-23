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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
    val isToolTab: Boolean = false,
) {
    Overview("Overview", "home-variant", "Home"),
    Areas("Areas", "view-grid", "Rooms"),
    Climate("Climate", "air-conditioner", "Climate"),
    Energy("Energy", "lightning-bolt", "Energy"),
    Weather("Weather", "weather-partly-cloudy", "Weather"),
    Lights("Lights", "lightbulb-group", "Lights"),
    Covers("Covers", "blinds", "Covers"),
    Devices("Devices", "home-automation", "Devices", isToolTab = true),
    Cars("Cars", "car-electric", "Cars"),
    Family("Family", "account-group", "Family"),
    Network("Network", "router-network", "Network", isToolTab = true),
    Security("Security", "shield-home", "Security"),
    Flows("Flows", "auto-fix", "Flows", isToolTab = true),
    Calendar("Calendar", "calendar-month", "Calendar", isToolTab = true),
    Media("Media", "play-box-multiple", "Media");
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
    tabOrder: List<Tab> = Tab.entries,
    hiddenTabs: Set<Tab> = emptySet(),
    allowHideOverview: Boolean = false,
    onTimers: (() -> Unit)? = null,
    activeTimerCount: Int = 0,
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
        val wide = maxWidth >= 840.dp && maxHeight >= 600.dp
        if (wide && !adaptiveBarOnly) {
            val primaryTabs = remember(orderedTabs) { orderedTabs.filterNot { it.isToolTab } }
            val toolTabs = remember(orderedTabs) { orderedTabs.filter { it.isToolTab } }
            Row(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .zIndex(1f)
                        .width(98.dp)
                        .fillMaxHeight()
                        .background(t.dockBg)
                        .statusBarsPadding()
                        .navigationBarsPadding(),
                ) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { translationX = (pixelShiftX * 0.6f).toPx(); translationY = pixelShiftY.toPx() }
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp, horizontal = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        primaryTabs.forEach { RailTab(it, it == tab, badges[it] ?: 0) { onTab(it) } }
                        if (toolTabs.isNotEmpty()) {
                            Box(Modifier.padding(vertical = 2.dp).width(44.dp).height(1.dp).background(Color(0x24FFFFFF)))
                            Text(
                                "TOOLS",
                                style = WcType.label.copy(fontSize = 8.5.sp, letterSpacing = 1.1.sp),
                                color = t.dockInkMuted.copy(alpha = 0.72f),
                                maxLines = 1,
                            )
                            toolTabs.forEach { RailTab(it, it == tab, badges[it] ?: 0) { onTab(it) } }
                        }
                        if (onTimers != null) {
                            Box(Modifier.padding(vertical = 2.dp).width(44.dp).height(1.dp).background(Color(0x24FFFFFF)))
                            Column(
                                Modifier
                                    .width(76.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (activeTimerCount > 0) Color(0x28F2AE30) else Color.Transparent)
                                    .clickable(onClick = onTimers)
                                    .padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box {
                                    Icon(
                                        MdiIcons.of("clock-outline"),
                                        "Timers & Alarms",
                                        tint = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted,
                                        modifier = Modifier.size(21.dp),
                                    )
                                    if (activeTimerCount > 0) {
                                        Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(Color(0xFFF2AE30)))
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text("Timers", fontSize = 10.sp, color = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted, maxLines = 1)
                            }
                        }
                        if (onYouTubeMusic != null || onHomeAssistant != null) {
                            Box(Modifier.padding(vertical = 2.dp).width(44.dp).height(1.dp).background(Color(0x26FFFFFF)))
                            if (onYouTubeMusic != null) {
                                Box(
                                    Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onYouTubeMusic),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(MdiIcons.of("youtube-music"), "YouTube Music", tint = t.dockInkMuted, modifier = Modifier.size(22.dp))
                                }
                            }
                            if (onHomeAssistant != null) {
                                Box(
                                    Modifier.size(48.dp).clip(CircleShape).background(Color(0x2903A9F4)).clickable(onClick = onHomeAssistant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(MdiIcons.of("home-automation"), "Home Assistant", tint = Color(0xFF41BDF5), modifier = Modifier.size(22.dp))
                                }
                            }
                        }
                        if (onCustomizeMenu != null) {
                            Spacer(Modifier.height(4.dp))
                            Row(
                                Modifier
                                    .width(76.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0x14FFFFFF))
                                    .clickable(onClick = onCustomizeMenu)
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.Tune, null, tint = t.dockInkMuted, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Edit", fontSize = 10.sp, fontWeight = FontWeight.Medium, color = t.dockInkMuted, maxLines = 1)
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
                            .statusBarsPadding()
                            .padding(14.dp)
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(t.surface)
                            .border(1.dp, t.border, CircleShape)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(MdiIcons.of("arrow-left"), "Back", tint = t.ink, modifier = Modifier.size(20.dp))
                    }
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
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onTab(tb)
                                    },
                                )
                            }
                            if (overflowTabs.isNotEmpty() || onTimers != null || onCustomizeMenu != null || onYouTubeMusic != null || onHomeAssistant != null) {
                                PhoneDockItem(
                                    icon = Icons.Filled.MoreHoriz,
                                    label = "More",
                                    active = activeInOverflow || moreOpen,
                                    badge = if (activeTimerCount > 0) activeTimerCount else 0,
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
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ModalBottomSheet(
                    onDismissRequest = { moreOpen = false },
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
                                        .clickable {
                                            moreOpen = false
                                            onCustomizeMenu()
                                        }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.Tune, null, tint = t.dockInk, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("Edit Menu", style = WcType.label, color = t.dockInk, maxLines = 1)
                                }
                            }
                        }

                        val gridTabs = overflowTabs.ifEmpty { orderedTabs }
                        gridTabs.chunked(3).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                row.forEach { tb ->
                                    val active = tb == tab
                                    val badge = badges[tb] ?: 0
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (active) t.dockInk else Color(0x12FFFFFF))
                                            .border(1.dp, if (active) Color.Transparent else Color(0x18FFFFFF), RoundedCornerShape(16.dp))
                                            .clickable {
                                                moreOpen = false
                                                onTab(tb)
                                            }
                                            .padding(horizontal = 8.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Box {
                                            Icon(tb.icon, null, tint = if (active) Color.Black else t.dockInk, modifier = Modifier.size(22.dp))
                                            if (badge > 0) {
                                                Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(CircleShape).background(WcTokens.Amber))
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

                        if (onTimers != null || onYouTubeMusic != null || onHomeAssistant != null) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1FFFFFFF)))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (onTimers != null) {
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (activeTimerCount > 0) Color(0x28F2AE30) else Color(0x12FFFFFF))
                                            .clickable { moreOpen = false; onTimers() }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(MdiIcons.of("clock-outline"), null, tint = if (activeTimerCount > 0) Color(0xFFF2AE30) else t.dockInkMuted, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (activeTimerCount > 0) "Timers ($activeTimerCount)" else "Timers",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = t.dockInk,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                if (onYouTubeMusic != null) {
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0x12FFFFFF))
                                            .clickable { moreOpen = false; onYouTubeMusic() }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(MdiIcons.of("youtube-music"), null, tint = t.dockInkMuted, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("YT Music", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = t.dockInk, maxLines = 1)
                                    }
                                }
                                if (onHomeAssistant != null) {
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color(0x2203A9F4))
                                            .clickable { moreOpen = false; onHomeAssistant() }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        Icon(MdiIcons.of("home-automation"), null, tint = Color(0xFF41BDF5), modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("HA", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = t.dockInk, maxLines = 1)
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

@Composable
private fun PhoneDockItem(
    icon: ImageVector,
    label: String,
    active: Boolean,
    badge: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val pillBg by androidx.compose.animation.animateColorAsState(if (active) t.dockInk else Color.Transparent, Motion.SpringColor, label = "dock_bg")
    val fgTint by androidx.compose.animation.animateColorAsState(if (active) Color.Black else t.dockInkMuted, Motion.SpringColor, label = "dock_fg")
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(pillBg)
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.height(19.dp), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = fgTint, modifier = Modifier.size(19.dp))
            if (badge > 0) {
                Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(if (active) t.accent else WcTokens.Amber))
            }
        }
        Text(
            label,
            style = WcType.bodySm.copy(
                fontSize = 10.sp,
                lineHeight = 11.sp,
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
private fun RailTab(tab: Tab, active: Boolean, badge: Int, onClick: () -> Unit) {
    val t = LocalWc.current
    val pillBg by androidx.compose.animation.animateColorAsState(if (active) t.dockInk else Color.Transparent, Motion.SpringColor, label = "rail_bg")
    val fgTint by androidx.compose.animation.animateColorAsState(if (active) Color.Black else t.dockInkMuted, Motion.SpringColor, label = "rail_fg")
    Column(
        Modifier
            .width(78.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(pillBg)
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.height(21.dp), contentAlignment = Alignment.Center) {
            Icon(tab.icon, tab.label, tint = fgTint, modifier = Modifier.size(21.dp))
            if (badge > 0) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(if (active) t.dockBg else t.accent))
        }
        Spacer(Modifier.height(1.dp))
        Text(
            tab.shortLabel,
            style = WcType.bodySm.copy(
                fontSize = 10.sp,
                lineHeight = 11.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                platformStyle = PlatformTextStyle(includeFontPadding = false),
            ),
            color = fgTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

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
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = startPad, end = if (wide) 16.dp else 12.dp, top = 8.dp, bottom = 8.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            if (wide && onBack != null) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) { Icon(MdiIcons.of("arrow-left"), "Back", tint = t.ink, modifier = Modifier.size(19.dp)) }
                Spacer(Modifier.width(12.dp))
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
                val titleFade = remember(title) { androidx.compose.animation.core.Animatable(0f) }
                androidx.compose.runtime.LaunchedEffect(title) { titleFade.animateTo(1f, androidx.compose.animation.core.tween(320, easing = Motion.EaseOut)) }
                Text(
                    title,
                    style = WcType.pageTitle.copy(fontSize = if (wide) 20.sp else 18.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = gap).graphicsLayer {
                        alpha = titleFade.value
                        translationY = (1f - titleFade.value) * 8.dp.toPx()
                    },
                )
            }
            // Show Timers shortcut in the top bar only when a timer is actively running (otherwise lives in the drawer/rail)
            if (onTimers != null && activeTimerCount > 0) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(t.solar.copy(alpha = 0.18f))
                        .border(1.dp, t.solar.copy(alpha = 0.5f), CircleShape)
                        .clickable(onClick = onTimers),
                    contentAlignment = Alignment.Center,
                ) { Icon(MdiIcons.of("clock-outline"), "Timers & Alarms", tint = t.solar, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(gap))
            }
            if (onSearch != null) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onSearch),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Search, "Search", tint = t.ink, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(gap))
            }
            // Mini Apple-style calendar icon on tablets only (on phones, Calendar lives in the drawer & tapping the Overview date)
            if (wide) {
                Column(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(9.dp))
                        .then(if (onCalendar != null) Modifier.clickable(onClick = onCalendar) else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(12.dp).background(t.sunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            nowMonth,
                            style = WcType.label.copy(fontSize = 7.5.sp, lineHeight = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(t.border))
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            nowDay,
                            style = WcType.bodySm.copy(fontSize = 13.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold),
                            color = t.ink,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.width(gap))
            }
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                    .then(if (onWeather != null) Modifier.clickable(onClick = onWeather) else Modifier)
                    .padding(horizontal = if (wide) 10.dp else 8.dp, vertical = 5.dp),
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
