package com.houseconsole.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLiveState
import kotlinx.coroutines.launch

/**
 * 10-foot Family Presence & Home Security (Locks, Alarm Panel, Entry Covers) screen.
 */
@Composable
fun TvFamilySecurityScreen(
    live: TvLiveState,
    ha: TvHaClient,
) {
    val scope = rememberCoroutineScope()
    val family = remember(live.visibleEntities) { TvDomainResolver.resolveFamily(live.visibleEntities) }
    val security = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveSecurity(live.visibleEntities, live.sharedConfig.entities)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 28.dp, end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        // Family Presence
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val homeCount = family.count { it.isHome }
                Text("FAMILY PRESENCE  ·  $homeCount OF ${family.size} HOME", style = TvType.eyebrow, color = TvColors.Teal)
                if (family.isEmpty()) {
                    Text("No Home Assistant person.* entities found.", style = TvType.body, color = TvColors.InkMuted)
                } else {
                    family.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { member ->
                                val col = if (member.isHome) TvColors.Emerald else TvColors.Sky
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(TvColors.Surface)
                                        .border(1.dp, if (member.isHome) col.copy(alpha = 0.45f) else TvColors.Border, RoundedCornerShape(20.dp))
                                        .padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        Modifier.size(48.dp).clip(CircleShape).background(col.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(if (member.isHome) Icons.Filled.Home else Icons.Filled.Person, null, tint = col, modifier = Modifier.size(24.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(member.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(member.state, style = TvType.bodySm, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        member.batteryPct?.let { b ->
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Icon(Icons.Filled.BatteryStd, null, tint = TvColors.InkMuted, modifier = Modifier.size(13.dp))
                                                Text("$b%", style = TvType.bodySm.copy(fontSize = 12.sp), color = TvColors.InkMuted)
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Security Locks & Entry Covers
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("LOCKS & ENTRY ACCESS  ·  HOLD OK TO UNLOCK OR OPEN", style = TvType.eyebrow, color = TvColors.Emerald)
                val locks = security.locks
                if (locks.isEmpty() && security.entryCovers.isEmpty()) {
                    Text("No locks or entry covers configured.", style = TvType.body, color = TvColors.InkMuted)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        locks.take(3).forEach { lock ->
                            val isLocked = lock.state == "locked"
                            if (isLocked && !live.isRestricted) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("lock", "unlock", lock.id) } },
                                    accent = TvColors.Emerald,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Lock, null, tint = TvColors.Emerald, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(lock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (holding) "Keep holding OK…" else "Locked · Hold OK to unlock", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.Emerald, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else if (isLocked) {
                                TvFocusCard(
                                    onClick = {},
                                    accent = TvColors.Emerald,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Lock, null, tint = TvColors.Emerald, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(lock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Locked · Restricted", style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("lock", "lock", lock.id) } },
                                    accent = TvColors.Amber,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(lock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Unlocked · Press OK to lock", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        security.entryCovers.take((3 - locks.size).coerceAtLeast(0)).forEach { cover ->
                            val isOpen = cover.state == "open" || cover.state == "opening"
                            if (!isOpen && !live.isRestricted) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("cover", "open_cover", cover.id) } },
                                    accent = TvColors.Amber,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Blinds, null, tint = TvColors.Sky, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(cover.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (holding) "Keep holding OK…" else "Closed · Hold OK to open", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else if (!isOpen) {
                                TvFocusCard(
                                    onClick = {},
                                    accent = TvColors.Sky,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Blinds, null, tint = TvColors.Sky, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(cover.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Closed · Restricted", style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("cover", "close_cover", cover.id) } },
                                    accent = TvColors.Amber,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Blinds, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(cover.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Open · Press OK to close", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        val used = (locks.size + security.entryCovers.size).coerceAtMost(3)
                        repeat(3 - used) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Alarm Control Panel
        security.alarm?.let { alarm ->
            item {
                val disarmed = alarm.state == "disarmed"
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("ALARM PANEL  ·  ${alarm.state.replace('_', ' ').uppercase()}", style = TvType.eyebrow, color = if (disarmed) TvColors.Sky else TvColors.Rose)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (disarmed) {
                            TvFocusCard(
                                onClick = { scope.launch { ha.callService("alarm_control_panel", "alarm_arm_home", alarm.id) } },
                                accent = TvColors.Emerald,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Emerald, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Arm Home", style = TvType.h3, color = TvColors.Ink)
                                        Text("Perimeter sensors active", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                            TvFocusCard(
                                onClick = { scope.launch { ha.callService("alarm_control_panel", "alarm_arm_away", alarm.id) } },
                                accent = TvColors.Amber,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Amber, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Arm Away", style = TvType.h3, color = TvColors.Ink)
                                        Text("Full house protection", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                            Spacer(Modifier.weight(1f))
                        } else if (!live.isRestricted) {
                            TvHoldToConfirmCard(
                                onConfirmed = { scope.launch { ha.callService("alarm_control_panel", "alarm_disarm", alarm.id) } },
                                accent = TvColors.Rose,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) { _, holding, _ ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Rose, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Disarm Alarm", style = TvType.h3, color = TvColors.Ink)
                                        Text(if (holding) "Keep holding OK…" else "Hold OK to disarm", style = TvType.bodySm, color = TvColors.Rose)
                                    }
                                }
                            }
                            Spacer(Modifier.weight(2f))
                        } else {
                            Text(
                                "Disarming is restricted in this profile.",
                                style = TvType.body,
                                color = TvColors.InkMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}
