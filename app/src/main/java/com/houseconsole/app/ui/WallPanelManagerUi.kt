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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

private val IDLE_TIMEOUT_OPTIONS = listOf(
    30 to "30s",
    60 to "1m",
    120 to "2m",
    180 to "3m",
    300 to "5m",
    600 to "10m",
    900 to "15m",
    0 to "Never",
)

private val RETURN_HOME_MIN_OPTIONS = listOf(0 to "Off", 2 to "2m", 5 to "5m", 10 to "10m", 15 to "15m")
private val ENTER_LUX_OPTIONS = listOf(2f to "2 lx", 5f to "5 lx", 10f to "10 lx", 20f to "20 lx")
private val EXIT_HOLD_OPTIONS = listOf(5 to "5s", 15 to "15s", 30 to "30s", 60 to "60s")
private val NIGHT_AFTER_HOURS = listOf(-1 to "Any time", 19 to "19:00", 20 to "20:00", 21 to "21:00", 22 to "22:00")
private val NIGHT_END_HOURS = listOf(-1 to "Any time", 6 to "06:00", 7 to "07:00", 8 to "08:00", 9 to "09:00")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IdleTimeoutChipsRow(
    idleTimeoutSec: Int,
    onSelect: (Int) -> Unit,
) {
    val t = LocalWc.current
    Spacer(Modifier.height(10.dp))
    Text("START AMBIENT AFTER IDLE", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
    Spacer(Modifier.height(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IDLE_TIMEOUT_OPTIONS.forEach { (secs, label) ->
            val sel = idleTimeoutSec == secs
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (sel) t.accent else t.sunken)
                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                    .clickable { onSelect(secs) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WallPanelIntelligenceSection(
    ambient: AmbientSettings,
    entities: Map<String, Entity>,
    deviceLux: Float?,
    showInAppIdleControls: Boolean,
    onUpdate: (AmbientSettings) -> Unit,
) {
    val t = LocalWc.current
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Photos & art at night", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text(
                if (ambient.photosAtNight) "Shows photo frame & Now Playing art at night" else "Pure-black dimmed clock only in dark/night mode",
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkMuted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = ambient.photosAtNight, onCheckedChange = { onUpdate(ambient.copy(photosAtNight = it)) })
    }

    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Knock / chime at night", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text(
                if (ambient.knockAtNight) "Plays doorbell chime when panel is in Night mode" else "Silent visual doorbell popup while panel is in Night mode",
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkMuted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = ambient.knockAtNight, onCheckedChange = { onUpdate(ambient.copy(knockAtNight = it)) })
    }

    if (showInAppIdleControls) {
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Re-sync after HA restart", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("Refreshes cameras & registries 60s after Home Assistant restarts", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = ambient.reloadAfterHaRestart, onCheckedChange = { onUpdate(ambient.copy(reloadAfterHaRestart = it)) })
        }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Leave sensitive screens alone", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("Never close Security, Camera Wall or Settings on idle timeout", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = ambient.leaveAloneOnSensitiveViews, onCheckedChange = { onUpdate(ambient.copy(leaveAloneOnSensitiveViews = it)) })
        }

        Spacer(Modifier.height(10.dp))
        Text("RETURN HOME AFTER IDLE", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RETURN_HOME_MIN_OPTIONS.forEach { (mins, label) ->
                SettingPill(label, ambient.idleReturnHomeMin == mins) { onUpdate(ambient.copy(idleReturnHomeMin = mins)) }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Lux room-darkness night mode", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                val extReading = ambient.luxEntityId.takeIf { it.isNotBlank() }?.let { entities[it]?.state }
                val liveLabel = when {
                    extReading != null -> "Live: $extReading lx"
                    deviceLux != null -> "Device: ${deviceLux.roundToInt()} lx"
                    else -> "Uses ambient light sensor or HA lux entity"
                }
                Text(liveLabel, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = ambient.luxNightEnabled, onCheckedChange = { onUpdate(ambient.copy(luxNightEnabled = it)) })
        }

        if (ambient.luxNightEnabled) {
            val luxCandidates = remember(entities.keys) {
                entities.values.filter { e ->
                    e.domain == "sensor" && e.available && (
                        e.str("device_class") == "illuminance" ||
                            e.str("unit_of_measurement").orEmpty().lowercase() in setOf("lx", "lux")
                        )
                }.sortedBy { it.name.lowercase() }.take(8)
            }
            val nightEntityCandidates = remember(entities.keys) {
                entities.values.filter { e ->
                    (e.domain == "alarm_control_panel") ||
                        ((e.domain == "input_boolean" || e.domain == "binary_sensor") &&
                            listOf("night", "sleep", "bed").any { tok -> tok in e.id.lowercase() || tok in e.name.lowercase() })
                }.sortedBy { it.name.lowercase() }.take(8)
            }

            Spacer(Modifier.height(8.dp))
            Text("DARK THRESHOLD & EXIT HOLD", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ENTER_LUX_OPTIONS.forEach { (lx, label) ->
                    SettingPill("<= $label", ambient.enterDarkBelowLux == lx) {
                        onUpdate(ambient.copy(enterDarkBelowLux = lx, exitDarkAboveLux = (lx * 2f).coerceAtLeast(lx + 3f)))
                    }
                }
                EXIT_HOLD_OPTIONS.forEach { (sec, label) ->
                    SettingPill("Hold $label", ambient.exitHoldSec == sec) { onUpdate(ambient.copy(exitHoldSec = sec)) }
                }
            }

            if (luxCandidates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("ROOM LUX SENSOR", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingPill("Device sensor", ambient.luxEntityId.isBlank()) { onUpdate(ambient.copy(luxEntityId = "")) }
                    luxCandidates.forEach { cand ->
                        SettingPill(cand.name, ambient.luxEntityId == cand.id) { onUpdate(ambient.copy(luxEntityId = cand.id)) }
                    }
                }
            }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val haSocket = (ctx.applicationContext as? com.houseconsole.app.HouseApp)?.ha
            LuxAutoCalibrateButton(
                targetLuxEntityId = ambient.luxEntityId.ifBlank { luxCandidates.firstOrNull()?.id.orEmpty() },
                ambient = ambient,
                ha = haSocket,
                onApply = onUpdate,
            )

            if (nightEntityCandidates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("HOUSE NIGHT TRIGGER", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingPill("None", ambient.houseNightEntityId.isBlank()) { onUpdate(ambient.copy(houseNightEntityId = "")) }
                    nightEntityCandidates.forEach { cand ->
                        SettingPill(cand.name, ambient.houseNightEntityId == cand.id) { onUpdate(ambient.copy(houseNightEntityId = cand.id)) }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text("NIGHT NOT BEFORE / ENDS BY", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NIGHT_AFTER_HOURS.forEach { (hr, lbl) ->
                    SettingPill("After $lbl", ambient.nightNotBeforeHour == hr) { onUpdate(ambient.copy(nightNotBeforeHour = hr)) }
                }
                NIGHT_END_HOURS.forEach { (hr, lbl) ->
                    SettingPill("End $lbl", ambient.nightEndsByHour == hr) { onUpdate(ambient.copy(nightEndsByHour = hr)) }
                }
            }
        }
    }
}
