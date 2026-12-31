package com.houseconsole.app.ui

import androidx.compose.foundation.lazy.staggeredgrid.items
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** vacuum-control.js: state and battery, start/pause, dock, and its fan speeds. Tap the header to open the full slide-up sheet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VacuumCard(v: Entity, act: ApplianceActions, onOpen: (() -> Unit)? = null) {
    val t = LocalWc.current
    val isPool = v.id.contains("pool", ignoreCase = true) || v.name.contains("pool", ignoreCase = true)
    val offline = v.str("status") == "disconnected" || v.state == "unavailable"
    val active = !offline && v.state in setOf("cleaning", "returning")
    val batt = v.double("battery_level")?.toInt()?.coerceIn(0, 100)
    val statusText = if (offline) "Offline" else listOfNotNull(cap(v.state), batt?.let { "$it%" }).joinToString(" · ")
    WcCard(padding = 20.dp, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (active) (if (isPool) Color(0xFF1272AC) else WcTokens.Amber).copy(alpha = 0.16f) else t.sunken),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (isPool) "pool" else "robot-vacuum", if (active) (if (isPool) Color(0xFF1272AC) else WcTokens.Amber) else t.ink, Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(v.name, style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusText, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onOpen != null) MdiIcon("chevron-right", t.inkMuted, Modifier.size(22.dp))
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn(if (active) "pause" else "play", if (active) "Pause" else "Clean", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, if (active) "pause" else "start") }
            Btn("home-import-outline", if (isPool) "Lift" else "Dock", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "return_to_base") }
        }
        val speeds = v.strings("fan_speed_list")
        if (speeds.isNotEmpty()) {
            val cur = v.str("fan_speed")
            if (speeds.size <= 4) {
                Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(4.dp)) {
                    speeds.forEach { sp ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (sp == cur) t.surface else Color.Transparent).clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }.padding(horizontal = 4.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(cap(sp), style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else {
                FlowRow(
                    Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    speeds.forEach { sp ->
                        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(if (sp == cur) t.surface else Color.Transparent).clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(cap(sp), style = WcType.bodySm, color = t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/** Slide-up control sheet for both the robot vacuum cleaner and the robot pool cleaner. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VacuumSheet(v: Entity, act: ApplianceActions, onClose: () -> Unit) {
    val t = LocalWc.current
    val isPool = v.id.contains("pool", ignoreCase = true) || v.name.contains("pool", ignoreCase = true)
    val accent = if (isPool) Color(0xFF1272AC) else WcTokens.Amber
    val offline = v.str("status") == "disconnected" || v.state == "unavailable"
    val active = !offline && v.state in setOf("cleaning", "returning")
    val batt = v.double("battery_level")?.toInt()?.coerceIn(0, 100)
    val statusAttr = v.str("status")?.takeIf { it.isNotBlank() && !it.equals(v.state, ignoreCase = true) }
    val speeds = v.strings("fan_speed_list")
    val curSpeed = v.str("fan_speed")?.takeIf { it.isNotBlank() }

    ModalBottomSheet(onDismissRequest = onClose, containerColor = t.surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 20.dp),
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) accent.copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon(if (isPool) "pool" else "robot-vacuum", if (active) accent else t.ink, Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (isPool) "POOL CLEANER" else "ROBOT VACUUM", style = WcType.label, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(v.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (batt != null) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("battery-outline", if (batt <= 20) t.alert else t.inkMuted, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("$batt%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                    }
                }
            }

            // Live state hero pill
            Row(
                Modifier
                    .padding(top = 18.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) accent.copy(alpha = 0.12f) else t.sunken)
                    .then(if (active) Modifier.border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp)) else Modifier)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (offline) t.inkDim else if (active) accent else t.accent2))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (offline) "Offline" else cap(v.state), style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!offline && statusAttr != null) {
                        Text(cap(statusAttr), style = WcType.bodySm, color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (curSpeed != null && !offline) {
                    Spacer(Modifier.width(8.dp))
                    Text(cap(curSpeed), style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = accent, maxLines = 1, softWrap = false)
                }
            }

            // Primary controls
            Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (offline) t.sunken else accent)
                        .clickable(enabled = !offline) { act.vacuum(v.id, if (active) "pause" else "start") }
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MdiIcon(if (active) "pause" else "play", if (offline) t.inkDim else t.onAccent, Modifier.size(24.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(if (active) "Pause" else "Start", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (offline) t.inkDim else t.onAccent)
                }
                Btn("stop", "Stop", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "stop") }
                Btn("home-import-outline", if (isPool) "Lift" else "Dock", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "return_to_base") }
            }

            // Mode / Suction speed chips
            if (speeds.isNotEmpty()) {
                Text(
                    if (isPool) "CLEANING MODE" else "SUCTION POWER",
                    style = WcType.label,
                    color = t.inkMuted,
                    modifier = Modifier.padding(top = 20.dp, bottom = 10.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    speeds.forEach { sp ->
                        val sel = sp == curSpeed
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) accent else t.sunken)
                                .clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(cap(sp), style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (sel) t.onAccent else t.ink)
                        }
                    }
                }
            }
        }
    }
}

/** switch-control.js, plainly: a switch's name, state and toggle. */
@Composable
fun SwitchCard(s: Entity, act: ApplianceActions) { WcCard(padding = 20.dp) { Head("toggle-switch-outline", s.name, cap(s.state), s.on) { act.toggle(s.id) } } }

