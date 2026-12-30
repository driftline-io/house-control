package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddOverviewCardSheet(
    layout: OverviewLayout,
    onToggleVisible: (String) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    ModalBottomSheet(onDismissRequest = onClose, containerColor = t.surface) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Overview Cards", style = WcType.headlineSm, color = t.ink)
                    Text("Toggle cards shown on this device", style = WcType.bodySm, color = t.inkMuted)
                }
                Text(
                    "Reset",
                    style = WcType.bodySm,
                    color = t.accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable(onClick = onReset).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OverviewCardCategory.entries.forEach { cat ->
                    val defs = DEFAULT_OVERVIEW_CARDS.filter { it.category == cat }
                    if (defs.isNotEmpty()) {
                        item(key = "hdr_${cat.name}") {
                            Text(cat.title.uppercase(), style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp), color = t.inkMuted, modifier = Modifier.padding(top = 4.dp))
                        }
                        items(defs.size, key = { idx -> defs[idx].key }) { idx ->
                            val def = defs[idx]
                            val shown = def.key !in layout.hidden
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(if (shown) t.accent.copy(alpha = if (t.dark) 0.14f else 0.08f) else t.sunken)
                                    .border(1.dp, if (shown) t.accent.copy(alpha = 0.35f) else t.border, RoundedCornerShape(14.dp))
                                    .clickable { onToggleVisible(def.key) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(def.icon, null, tint = if (shown) t.accent else t.inkMuted, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(def.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                    Text(if (shown) "Visible" else "Hidden", style = WcType.label.copy(fontSize = 9.5.sp), color = if (shown) t.accent else t.inkMuted)
                                }
                                Icon(if (shown) Icons.Filled.Check else Icons.Filled.Add, null, tint = if (shown) t.accent else t.inkMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
