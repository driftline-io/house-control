package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/* -------------------------------------------------------------------------- */
/* 1.1 MULTI-CAMERA GRID / WALL VIEW                                          */
/* -------------------------------------------------------------------------- */

internal val ACTIVITY_DOMAINS = setOf("lock", "alarm_control_panel", "cover", "climate", "light", "person", "automation", "scene", "script")
internal val ACTIVITY_TIME = DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH)

@Composable
fun ActivityCard(
    online: Boolean,
    loadLogbook: suspend (Long, Long) -> List<HaSocket.LogbookEntry>,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<HaSocket.LogbookEntry>>(emptyList()) }
    var showAll by remember { mutableStateOf(false) }

    suspend fun refresh() {
        if (!online) return
        val now = System.currentTimeMillis()
        runCatching { loadLogbook(now - 12 * 3_600_000L, now) }
            .onSuccess { list ->
                entries = list
                    .filter { e ->
                        val dom = e.entityId?.substringBefore('.')
                        dom == null || dom in ACTIVITY_DOMAINS
                    }
                    .sortedByDescending { it.whenMs }
                    .take(40)
            }
    }

    LaunchedEffect(online) {
        if (!online) return@LaunchedEffect
        while (true) {
            refresh()
            delay(2 * 60_000L)
        }
    }

    if (entries.isEmpty()) return
    val zone = LocalHomeZone.current

    WcCard(padding = 18.dp, onClick = { showAll = true }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.History, null, tint = t.accent, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Text("RECENT ACTIVITY", style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable { scope.launch { refresh() } },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Refresh, "Refresh", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            entries.take(4).forEach { e ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(t.accent.copy(alpha = 0.7f)))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(e.message, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        ACTIVITY_TIME.format(Instant.ofEpochMilli(e.whenMs).atZone(zone)),
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkDim,
                    )
                }
            }
        }
    }

    if (showAll) {
        Dialog(onDismissRequest = { showAll = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable { showAll = false }.padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 540.dp)
                        .fillMaxWidth()
                        .heightIn(max = 620.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(t.surface)
                        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                        .padding(18.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Recent Activity (12h)", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { showAll = false },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(entries.indices.toList(), key = { idx -> val e = entries[idx]; "${idx}_${e.whenMs}_${e.name}" }) { idx ->
                            val e = entries[idx]
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(e.message, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(ACTIVITY_TIME.format(Instant.ofEpochMilli(e.whenMs).atZone(zone)), style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
                            }
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 1.4 HOME ASSISTANT PERSISTENT NOTIFICATIONS STRIP                          */
/* -------------------------------------------------------------------------- */

private val NOTIF_CLOCK_FMT = java.time.format.DateTimeFormatter.ofPattern("h:mma", java.util.Locale.getDefault())
private val NOTIF_DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.getDefault())
private val INITIALS_SPLIT_RE = Regex("\\s+")

/** Formats an HA `persistent_notification` ISO timestamp into relative + local clock (e.g. "14m ago · 3:35pm"). */
internal fun formatNotificationTimestamp(
    createdAtIso: String?,
    nowMs: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
): String? {
    val raw = createdAtIso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val instant = runCatching { java.time.OffsetDateTime.parse(raw).toInstant() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(raw) }.getOrNull()
        ?: return null
    val zdt = instant.atZone(zone)
    val nowZdt = java.time.Instant.ofEpochMilli(nowMs).atZone(zone)
    val diffSec = ((nowMs - instant.toEpochMilli()) / 1000L).coerceAtLeast(0L)
    val clockStr = NOTIF_CLOCK_FMT.format(zdt).lowercase()
    return when {
        diffSec < 60L -> "Just now"
        diffSec < 3600L -> "${diffSec / 60L}m ago · $clockStr"
        zdt.toLocalDate() == nowZdt.toLocalDate() -> "${diffSec / 3600L}h ago · $clockStr"
        zdt.toLocalDate() == nowZdt.toLocalDate().minusDays(1) -> "Yesterday · $clockStr"
        else -> {
            val days = java.time.temporal.ChronoUnit.DAYS.between(zdt.toLocalDate(), nowZdt.toLocalDate()).coerceAtLeast(1L)
            val dateStr = NOTIF_DATE_FMT.format(zdt)
            "${days}d ago · $dateStr, $clockStr"
        }
    }
}

@Composable
fun PersistentNotificationsCard(
    notifications: List<HaSocket.HaNotification>,
    onDismiss: (String) -> Unit,
) {
    if (notifications.isEmpty()) return
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val nowMs = clockNow()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.rise().fillMaxWidth()) {
        notifications.take(4).forEach { n ->
            var expanded by remember(n.id) { mutableStateOf(false) }
            val tsLabel = remember(n.createdAt, homeZone, nowMs / 30_000L) {
                formatNotificationTimestamp(n.createdAt, nowMs, zone = homeZone)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(WcTokens.Amber.copy(alpha = 0.14f))
                    .border(1.dp, WcTokens.Amber.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.NotificationsActive, null, tint = WcTokens.Amber, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            n.title.ifBlank { "Notification" },
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (tsLabel != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                tsLabel,
                                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.2.sp),
                                color = WcTokens.Amber,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    if (n.message.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            n.message.trim(),
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                            maxLines = if (expanded) 12 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(t.surface.copy(alpha = 0.7f)).clickable { onDismiss(n.id) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.ink, modifier = Modifier.size(16.dp)) }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3.2 FAMILY PRESENCE CARD (WHO'S HOME / AWAY)                               */
/* -------------------------------------------------------------------------- */

@Composable
fun FamilyPresenceCard(
    entities: Map<String, Entity>,
    onOpenFamily: (() -> Unit)? = null,
    onOpenHistory: ((Entity) -> Unit)? = null,
) {
    val people = remember(entities) { com.houseconsole.app.core.EntityResolver.people(entities) }
    if (people.isEmpty()) return
    val t = LocalWc.current
    val nowSec = clockNow() / 1000.0
    val homeCount = people.count { it.state.equals("home", ignoreCase = true) }

    fun matchPhoneBattery(person: Entity): Int? {
        val first = person.name.trim().lowercase().substringBefore(' ')
        val slug = person.id.substringAfter('.').lowercase()
        val tokens = listOf(first, slug).filter { it.length >= 3 }.distinct()
        val match = entities.values.firstOrNull { e ->
            e.domain == "sensor" &&
                e.str("device_class") == "battery" &&
                e.available &&
                tokens.any { tok -> tok in e.id.lowercase() || tok in e.name.lowercase() } &&
                ("phone" in e.id.lowercase() || "pixel" in e.id.lowercase() || "iphone" in e.id.lowercase() || "mobile" in e.id.lowercase() || "battery_level" in e.id.lowercase())
        } ?: entities.values.firstOrNull { e ->
            e.domain == "sensor" &&
                e.str("device_class") == "battery" &&
                e.available &&
                tokens.any { tok -> tok in e.id.lowercase() } &&
                "car" !in e.id.lowercase() && "tesla" !in e.id.lowercase() && "ev" !in e.id.lowercase()
        }
        return match?.state?.toDoubleOrNull()?.toInt()?.coerceIn(0, 100)
    }

    fun relativeSince(lastChangedSec: Double): String {
        if (lastChangedSec <= 0.0) return ""
        val diffMin = ((nowSec - lastChangedSec) / 60.0).toInt().coerceAtLeast(0)
        return when {
            diffMin < 2 -> "just now"
            diffMin < 60 -> "${diffMin}m ago"
            diffMin < 24 * 60 -> "${diffMin / 60}h ago"
            else -> "${diffMin / (24 * 60)}d ago"
        }
    }

    WcCard(padding = 18.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (onOpenFamily != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpenFamily) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2FD494).copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Group, null, tint = Color(0xFF2FD494), modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Text("WHO'S HOME", style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background((if (homeCount > 0) Color(0xFF2FD494) else t.inkMuted).copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    if (homeCount == 0) "Everyone away" else "$homeCount of ${people.size} home",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (homeCount > 0) Color(0xFF2FD494) else t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (onOpenFamily != null) {
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent.copy(alpha = 0.14f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Map ›",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.accent,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            people.forEach { person ->
                val isHome = person.state.equals("home", ignoreCase = true)
                val zoneLabel = when {
                    isHome -> "Home"
                    person.state.equals("not_home", ignoreCase = true) -> "Away"
                    else -> person.state.replace('_', ' ').replaceFirstChar { it.uppercase() }
                }
                val zoneColor = when {
                    isHome -> Color(0xFF2FD494)
                    person.state.equals("not_home", ignoreCase = true) -> t.inkMuted
                    else -> Color(0xFF4DB6F2)
                }
                val since = relativeSince(person.lastChanged)
                val phoneBat = remember(entities, person.id) { matchPhoneBattery(person) }
                val initials = person.name.trim().split(INITIALS_SPLIT_RE).take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("")

                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .then(if (onOpenHistory != null) Modifier.clickable { onOpenHistory(person) } else Modifier)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(zoneColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(initials.ifBlank { "?" }, style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = zoneColor)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(person.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (since.isNotBlank()) {
                            Text(
                                if (isHome) "Arrived $since" else "Since $since",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    if (phoneBat != null) {
                        val batColor = if (phoneBat <= 20) WcTokens.Amber else t.inkMuted
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (phoneBat <= 20) Icons.Filled.BatteryAlert else Icons.Filled.BatteryStd, null, tint = batColor, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(2.dp))
                            Text("$phoneBat%", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = batColor, maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier
                            .widthIn(max = 128.dp)
                            .clip(RoundedCornerShape(50))
                            .background(zoneColor.copy(alpha = 0.15f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            zoneLabel.ifBlank { "Unknown" },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = zoneColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
