package com.houseconsole.app.house

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity

/**
 * Private 3D helper computing EV charger status tints and compact interactive chips
 * for EV chargers & linked furniture entities from [HomePlan.appliances].
 * Automatically excluded from `--no-3d` public exports along with `app/house/`.
 */
object HouseEvAndFurnitureHelper {
    enum class EvStatus(val label: String, val color: Color) {
        CHARGING("Charging", Color(0xFF16A34A)),
        PLUGGED("Plugged", Color(0xFF0EA5E9)),
        FAULT("Fault", Color(0xFFEF4444)),
        IDLE("Ready", Color(0xFF94A3B8)),
    }

    fun classifyEv(entity: Entity?): EvStatus {
        val st = entity?.state?.lowercase().orEmpty()
        val powerW = entity?.double("power") ?: if (entity?.str("unit_of_measurement") == "kW") (entity.state.toDoubleOrNull()?.times(1000.0) ?: 0.0) else (entity?.state?.toDoubleOrNull() ?: 0.0)
        return when {
            "fault" in st || "error" in st -> EvStatus.FAULT
            "charg" in st || powerW > 500.0 -> EvStatus.CHARGING
            "connect" in st || "plug" in st -> EvStatus.PLUGGED
            else -> EvStatus.IDLE
        }
    }

    @Composable
    fun LinkedEntityChipsBar(
        plan: HomePlan?,
        entities: Map<String, Entity>,
        onToggleEntity: (Entity) -> Unit,
        modifier: Modifier = Modifier,
    ) {
        val linked = plan?.appliances?.mapNotNull { dev -> dev.entity?.let { eid -> entities[eid]?.let { dev to it } } }.orEmpty()
        if (linked.isEmpty()) return
        Row(
            modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            linked.take(8).forEach { (dev, ent) ->
                val status = if (dev.evCharger) classifyEv(ent) else null
                val dotCol = status?.color ?: if (ent.on) Color(0xFFF59E0B) else Color(0xFF94A3B8)
                val label = if (status != null) "${dev.name.ifBlank { "EV" }} · ${status.label}" else dev.name.ifBlank { ent.name }
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xCC0E1420))
                        .border(1.dp, dotCol.copy(alpha = 0.55f), RoundedCornerShape(50))
                        .clickable(enabled = ent.available) { onToggleEntity(ent) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dotCol))
                    Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
        }
    }
}
