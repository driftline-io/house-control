package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * #1.2 / #2.2 / #4.2 / #5.2 Extracted Settings Hub catalog & row UI from Settings.kt.
 */
object SettingsCategoryCatalog {
    fun titleFor(categoryId: String): String = when (categoryId) {
        "appearance" -> "Appearance"
        "intercom" -> "Doorbell & Intercom"
        "rooms" -> "Rooms & Sync"
        "ai" -> "AI & Brain"
        "household" -> "Household"
        "kiosk" -> "Wall & Kiosk"
        "today" -> "Home Today"
        "all" -> "All Settings"
        else -> "Settings"
    }

    val chipItems: List<Triple<String, String, String>> = listOf(
        Triple("today", "Home Today", "check-circle-outline"),
        Triple("appearance", "Appearance", "palette"),
        Triple("intercom", "Intercom", "doorbell-video"),
        Triple("rooms", "Rooms & Sync", "home-edit-outline"),
        Triple("ai", "AI & Brain", "brain"),
        Triple("household", "Household", "account-group"),
        Triple("kiosk", "Wall & Kiosk", "tablet-dashboard"),
        Triple("all", "Show All", "format-list-bulleted"),
    )

    val iconsByCategory: Map<String, String> = mapOf(
        "today" to "check-circle-outline",
        "appearance" to "palette",
        "intercom" to "doorbell-video",
        "rooms" to "home-edit-outline",
        "ai" to "brain",
        "household" to "account-group",
        "kiosk" to "tablet-dashboard",
    )
}

@Composable
fun SettingsCategoryRow(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, t.accent, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MdiIcon("chevron-right", t.inkDim, Modifier.size(18.dp))
    }
}
