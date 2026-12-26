package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.BatteryWatchEntry
import com.houseconsole.app.core.BatteryWatchStatus
import com.houseconsole.app.core.WasteBin
import com.houseconsole.app.core.WasteCollectionPolicy
import java.time.LocalDate

/**
 * #1 Color-coded Bin / Waste Collection Card.
 */
@Composable
fun WasteCollectionCard(
    bins: List<WasteBin>,
    today: LocalDate = LocalDate.now(),
    onMapSensors: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val sorted = remember(bins, today) { WasteCollectionPolicy.sortedByNext(bins, today) }

    WcCard(padding = 18.dp) {
        Text("BIN COLLECTION", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(10.dp))
        if (sorted.isEmpty()) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "No waste collection sensors mapped yet.",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                if (onMapSensors != null) {
                    Text(
                        "Map sensors →",
                        style = WcType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                        color = t.accent,
                        modifier = Modifier.clickable(onClick = onMapSensors).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sorted.forEach { bin ->
                    val tone = Color(bin.colorHex)
                    val countdown = WasteCollectionPolicy.countdownLabel(bin, today)
                    val urgent = countdown == "Today" || countdown == "Tomorrow"
                    val borderCol by animateColorAsState(
                        if (urgent) tone.copy(alpha = 0.6f) else t.border,
                        Motion.SpringColor,
                        label = "bin_border",
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, borderCol, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(tone.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon("trash-can-outline", tone, Modifier.size(17.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                bin.label,
                                style = WcType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (bin.nextDateIso.isNotBlank()) {
                                Text(
                                    bin.nextDateIso.take(10),
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                    color = t.inkMuted,
                                )
                            }
                        }
                        Text(
                            countdown,
                            style = WcType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                            color = if (urgent) tone else t.inkMuted,
                        )
                    }
                }
            }
        }
    }
}

/**
 * #2 Low-Battery Sensor Watch Card (critical/low batteries highlighted with semantic theme tones).
 */
@Composable
fun LowBatteryWatchCard(entries: List<BatteryWatchEntry>) {
    val t = LocalWc.current
    val criticalCount = entries.count { it.status == BatteryWatchStatus.CRITICAL }
    val lowCount = entries.count { it.status == BatteryWatchStatus.LOW }
    val headlineColor by animateColorAsState(
        if (criticalCount > 0) t.alert else t.ink,
        Motion.SpringColor,
        label = "bat_headline",
    )

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("BATTERY WATCH", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
                Text(
                    when {
                        criticalCount > 0 -> "$criticalCount critical · $lowCount low"
                        lowCount > 0 -> "$lowCount sensor${if (lowCount == 1) "" else "s"} low"
                        else -> "All sensors healthy"
                    },
                    style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = headlineColor,
                )
            }
        }
        if (entries.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                entries.take(10).forEach { e ->
                    val tone = when (e.status) {
                        BatteryWatchStatus.CRITICAL -> t.alert
                        BatteryWatchStatus.LOW -> t.solar
                        BatteryWatchStatus.OK -> t.accent2
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, if (e.status == BatteryWatchStatus.CRITICAL) tone.copy(alpha = 0.5f) else t.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(
                            if (e.status == BatteryWatchStatus.CRITICAL) "battery-alert" else "battery-low",
                            tone,
                            Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            e.name,
                            style = WcType.body.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${e.percent}%",
                            style = WcType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                            color = tone,
                        )
                    }
                }
            }
        }
    }
}
