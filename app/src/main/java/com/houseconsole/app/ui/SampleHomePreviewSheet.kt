package com.houseconsole.app.ui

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.SampleHomeCatalog

/**
 * Interactive offline trial preview launched from Setup Step 1 ("Try a sample home").
 * Demonstrates rooms, lighting, Comfort Profiles, solar/weather glance, and Bedtime Check
 * without touching Home Assistant or requesting credentials.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SampleHomePreviewDialog(
    onExit: () -> Unit,
) {
    val t = LocalWc.current
    var sample by remember { mutableStateOf(SampleHomeCatalog.SampleHomeState()) }
    var activeTab by remember { mutableStateOf("Rooms") }

    Dialog(
        onDismissRequest = onExit,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(t.canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("SAMPLE HOME PREVIEW", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.4.sp), color = t.accent)
                    Text(sample.homeName, style = WcType.headlineSm, color = t.ink)
                    Text("Offline demo — no account or hub connected", style = WcType.bodySm, color = t.inkMuted)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(onClick = onExit)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("Close", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
            }

            // Interactive preview tab strip
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Rooms", "Energy & Weather", "Bedtime").forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (selected) t.accent else t.sunken)
                            .border(1.dp, if (selected) Color.Transparent else t.border, RoundedCornerShape(50))
                            .clickable { activeTab = tab }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(tab, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (selected) t.onAccent else t.ink)
                    }
                }
            }

            if (activeTab == "Energy & Weather") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WcCard(modifier = Modifier.weight(1f), padding = 14.dp) {
                        Text("WEATHER", style = WcType.label, color = t.inkMuted)
                        Spacer(Modifier.height(4.dp))
                        Text(sample.weatherSummary, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    }
                    WcCard(modifier = Modifier.weight(1f), padding = 14.dp) {
                        Text("SOLAR & BATTERY", style = WcType.label, color = t.inkMuted)
                        Spacer(Modifier.height(4.dp))
                        Text("${sample.solarKw} kW solar · ${sample.batteryPct}%", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.solar)
                    }
                }
                WcCard(padding = 16.dp) {
                    val surplus = (sample.solarKw - sample.homeLoadKw).coerceAtLeast(0.0)
                    Text("LIVE ENERGY FLOW", style = WcType.label, color = t.inkMuted)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Home load ${sample.homeLoadKw} kW · Solar surplus ${"%.1f".format(surplus)} kW",
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "During peak sun, surplus power charges the battery and shifts flexible loads automatically — 100% locally.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }

            if (activeTab == "Bedtime") {
                WcCard(padding = 16.dp) {
                    Text("BEDTIME & COMFORT CHECK", style = WcType.label, color = t.inkMuted)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Home", "Eco", "Night").forEach { profile ->
                            val active = sample.activeProfile == profile
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) t.accent else t.sunken)
                                    .border(1.dp, if (active) Color.Transparent else t.border, RoundedCornerShape(50))
                                    .clickable { sample = SampleHomeCatalog.applyProfile(sample, profile) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(profile, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (active) t.onAccent else t.ink)
                            }
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sample.frontDoorLocked) t.battery.copy(alpha = 0.16f) else t.alert.copy(alpha = 0.16f))
                                .clickable { sample = SampleHomeCatalog.toggleFrontDoorLock(sample) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                if (sample.frontDoorLocked) "Front Door Locked" else "Front Door Unlocked",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = if (sample.frontDoorLocked) t.battery else t.alert,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (sample.bedtimeChecked) "Ready check: ${sample.bedtimeSummary}" else "${sample.lightsOnCount}/${sample.totalLightsCount} lights on · Tap Bedtime Check to settle",
                            style = WcType.bodySm,
                            color = if (sample.bedtimeChecked) t.battery else t.inkMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.ev.copy(alpha = 0.16f))
                                .clickable { sample = SampleHomeCatalog.runBedtimeCheck(sample) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text("Bedtime Check", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ev)
                        }
                    }
                }
            }

            if (activeTab == "Rooms") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WcCard(modifier = Modifier.weight(1f), padding = 14.dp) {
                        Text("WEATHER", style = WcType.label, color = t.inkMuted)
                        Spacer(Modifier.height(4.dp))
                        Text(sample.weatherSummary, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    }
                    WcCard(modifier = Modifier.weight(1f), padding = 14.dp) {
                        Text("SOLAR & BATTERY", style = WcType.label, color = t.inkMuted)
                        Spacer(Modifier.height(4.dp))
                        Text("${sample.solarKw} kW solar · ${sample.batteryPct}%", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.solar)
                    }
                }
                Text("SAMPLE ROOMS (TAP LIGHTS OR STEP TEMP)", style = WcType.label, color = t.inkMuted)
                sample.rooms.forEach { room ->
                    WcCard(padding = 14.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(room.name, style = WcType.headlineSm, color = t.ink)
                                Text(room.perimeterNote, style = WcType.label, color = t.inkMuted)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    Modifier.clip(RoundedCornerShape(8.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(8.dp))
                                        .clickable { sample = SampleHomeCatalog.nudgeRoomTemp(sample, room.id, -0.5) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) { Text("−", style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = t.ink) }
                                Text("${room.tempC}°C", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Box(
                                    Modifier.clip(RoundedCornerShape(8.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(8.dp))
                                        .clickable { sample = SampleHomeCatalog.nudgeRoomTemp(sample, room.id, 0.5) }
                                        .padding(horizontal = 9.dp, vertical = 4.dp),
                                ) { Text("+", style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = t.ink) }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            room.lights.forEach { light ->
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (light.on) WcTokens.Amber.copy(alpha = 0.18f) else t.sunken)
                                        .border(1.dp, if (light.on) WcTokens.Amber.copy(alpha = 0.45f) else t.border, RoundedCornerShape(14.dp))
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        Modifier.clickable { sample = SampleHomeCatalog.toggleLight(sample, light.id) },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        MdiIcon(if (light.on) "lightbulb-on" else "lightbulb-outline", if (light.on) WcTokens.Amber else t.inkMuted, Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (light.on) "${light.name} · ${light.brightnessPct}%" else "${light.name} · Off",
                                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                            color = if (light.on) t.ink else t.inkMuted,
                                        )
                                    }
                                    if (light.on) {
                                        Text(
                                            "−",
                                            style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                                            color = t.ink,
                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(t.surface)
                                                .clickable { sample = SampleHomeCatalog.setLightBrightness(sample, light.id, light.brightnessPct - 15) }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                        Text(
                                            "+",
                                            style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                                            color = t.ink,
                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(t.surface)
                                                .clickable { sample = SampleHomeCatalog.setLightBrightness(sample, light.id, light.brightnessPct + 15) }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onExit,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = t.accent, contentColor = t.onAccent),
            ) {
                Text("Connect My Home Assistant", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
