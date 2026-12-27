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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.QuietHoursPolicy

/**
 * Clean Settings panel exposing controls for:
 *  - #1 On-Device Baby / Pet / Smoke Sound Monitor
 *  - #2 Scheduled Quiet Hours (Intercom & Doorbell)
 *  - #4 Doorbell 1-Tap Door / Gate Opener
 *  - #6 Local HA Whisper STT Voice Note Transcription
 *  - #8 Local-Only STUN/TURN Call Privacy
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntercomAndMonitorSettingsCard(
    entityConfig: EntityConfig,
    onUpdate: (EntityConfig) -> Unit,
) {
    val t = LocalWc.current
    val qh = entityConfig.quietHours
    val rtc = entityConfig.rtcPrivacy

    var openerDraft by remember(entityConfig.doorbellOpenerEntity) { mutableStateOf(entityConfig.doorbellOpenerEntity) }
    var openerLabelDraft by remember(entityConfig.doorbellOpenerLabel) { mutableStateOf(entityConfig.doorbellOpenerLabel) }
    var turnDraft by remember(rtc.customTurnUrl) { mutableStateOf(rtc.customTurnUrl) }

    @Composable
    fun ToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = t.ink)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            Spacer(Modifier.width(10.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(checkedTrackColor = t.accent),
            )
        }
    }

    @Composable
    fun Pill(label: String, selected: Boolean, onClick: () -> Unit) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (selected) t.accent else t.sunken)
                .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                color = if (selected) t.onAccent else t.ink,
            )
        }
    }

    var showAdvanced by remember { mutableStateOf(false) }

    WcCard(padding = 20.dp) {
        Text("INTERCOM, QUIET HOURS & PRIVACY", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
        Spacer(Modifier.height(10.dp))

        // #2 Scheduled Quiet Hours + #7.3 1-tap "Quiet for 2 hours" / Naptime preset
        ToggleRow(
            title = "Quiet Hours (${QuietHoursPolicy.formatWindow(qh)})",
            subtitle = "Silence chimes & ringtones while keeping gentle on-screen alerts",
            checked = qh.enabled,
            onCheckedChange = { onUpdate(entityConfig.copy(quietHours = qh.copy(enabled = it))) },
        )
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Quiet for 2 hours", false) {
                val now = java.time.LocalTime.now()
                onUpdate(
                    entityConfig.copy(
                        quietHours = qh.copy(
                            enabled = true,
                            startHour = now.hour,
                            startMinute = now.minute,
                            endHour = (now.hour + 2) % 24,
                            endMinute = now.minute,
                        ),
                    ),
                )
            }
            if (qh.enabled) {
                Pill("Start ${"%02d:00".format(qh.startHour)}", false) {
                    onUpdate(entityConfig.copy(quietHours = qh.copy(startHour = (qh.startHour + 1) % 24)))
                }
                Pill("End ${"%02d:00".format(qh.endHour)}", false) {
                    onUpdate(entityConfig.copy(quietHours = qh.copy(endHour = (qh.endHour + 1) % 24)))
                }
            }
        }
        if (qh.enabled) {
            ToggleRow(
                title = "Mute intercom chime",
                subtitle = "Show banner silently during quiet hours",
                checked = qh.muteIntercomChime,
                onCheckedChange = { onUpdate(entityConfig.copy(quietHours = qh.copy(muteIntercomChime = it))) },
            )
            ToggleRow(
                title = "Mute doorbell ringtone",
                subtitle = "Still wakes screen silently without ringing",
                checked = qh.muteDoorbellRing,
                onCheckedChange = { onUpdate(entityConfig.copy(quietHours = qh.copy(muteDoorbellRing = it))) },
            )
        }

        Spacer(Modifier.height(10.dp))
        // #7.2 Collapsible Advanced setup hides developer entity IDs & protocol strings
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(t.sunken)
                .clickable { showAdvanced = !showAdvanced }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(if (showAdvanced) "chevron-up" else "tune-variant", t.inkMuted, Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (showAdvanced) "Hide advanced setup" else "Advanced setup (door opener, transcription, relay)",
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = t.inkMuted,
            )
        }

        if (showAdvanced) {
            Spacer(Modifier.height(12.dp))
            Text("Doorbell 1-Tap Door / Gate Opener", style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = t.ink)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = openerDraft,
                onValueChange = {
                    openerDraft = it
                    onUpdate(entityConfig.copy(doorbellOpenerEntity = it.trim()))
                },
                label = { Text("Door or gate entity", style = WcType.bodySm) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = openerLabelDraft,
                onValueChange = {
                    openerLabelDraft = it
                    onUpdate(entityConfig.copy(doorbellOpenerLabel = it.trim().ifBlank { "Open Door" }))
                },
                label = { Text("Button label", style = WcType.bodySm) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!rtc.localOnly) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = turnDraft,
                    onValueChange = {
                        turnDraft = it
                        onUpdate(entityConfig.copy(rtcPrivacy = rtc.copy(customTurnUrl = it.trim())))
                    },
                    label = { Text("Custom relay server (turn:host:3478)", style = WcType.bodySm) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ToggleRow(
                    title = "Allow public STUN fallback",
                    subtitle = "Only used when no custom relay server is configured",
                    checked = rtc.allowPublicStun,
                    onCheckedChange = { onUpdate(entityConfig.copy(rtcPrivacy = rtc.copy(allowPublicStun = it))) },
                )
            }
        }
    }
}
