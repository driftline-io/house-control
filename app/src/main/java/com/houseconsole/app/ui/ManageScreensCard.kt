package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreFleetHealth
import com.houseconsole.core.ha.FleetConsoleNode
import com.houseconsole.core.ha.RawDeltaEntity
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScreensAndConsolesFleetCard(entities: Map<String, Entity>) {
    val t = LocalWc.current
    val nodes = remember(entities) {
        CoreFleetHealth.collectNodes(
            entities.values.map { e ->
                RawDeltaEntity(e.id, e.state, e.attrs, e.lastChanged)
            },
        )
    }
    if (nodes.isEmpty()) return
    val onlineCount = nodes.count { it.available }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(t.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("tablet-dashboard", t.accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Screens & Consoles", style = WcType.headlineSm, color = t.ink)
                Text(
                    "$onlineCount/${nodes.size} online · battery, thermals & screen wake",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            nodes.forEach { node -> FleetNodeRow(node) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FleetNodeRow(node: FleetConsoleNode) {
    val t = LocalWc.current
    val tempWarn = (node.batteryTempC ?: 0.0) >= 43.0
    val statusCol = when {
        !node.available -> t.alert
        tempWarn -> WcTokens.Amber
        node.screenOn == true -> t.accent2
        else -> t.inkMuted
    }
    val statusLabel = when {
        !node.available -> "Offline"
        node.screenOn == true -> "Screen awake"
        node.screenOn == false -> "Screen asleep"
        else -> "Connected"
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, if (!node.available || tempWarn) statusCol.copy(alpha = 0.4f) else t.border, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(node.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(statusLabel, style = WcType.label.copy(fontSize = 11.sp), color = statusCol)
                node.batteryTempC?.let { temp ->
                    Text(
                        String.format(Locale.US, "%.1f°C", temp),
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = if (tempWarn) t.alert else t.inkMuted,
                    )
                }
                node.lux?.let { lx ->
                    Text("$lx lx", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                }
                if (node.motionOn == true) {
                    Text("Motion", style = WcType.label.copy(fontSize = 11.sp), color = t.accent)
                }
            }
        }
        node.batteryPct?.let { pct ->
            Spacer(Modifier.width(8.dp))
            val batCol = when {
                pct <= 20 -> t.alert
                node.charging == true -> t.accent2
                else -> t.ink
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(batCol.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(
                    if (node.charging == true) "$pct% ⚡" else "$pct%",
                    style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                    color = batCol,
                )
            }
        }
    }
}
