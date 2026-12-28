package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant

@Composable
fun ParkingCard(entities: Map<String, Entity>, onToggle: () -> Unit) {
    val t = LocalWc.current
    val id = EntityResolver.parkingWatchId(Endpoints.currentConfig(), entities) ?: return
    val e = entities[id] ?: return
    WcCard(padding = 22.dp) {
        CardLabel("Parking"); Spacer(Modifier.height(14.dp))
        Row(
            Modifier.clip(RoundedCornerShape(50)).background(if (e.on) t.accent.copy(alpha = 0.14f) else t.sunken)
                .clickable(enabled = e.available, onClick = onToggle).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MdiIcon(if (e.on) "car-clock" else "car-off", t.ink, Modifier.size(26.dp)); Spacer(Modifier.width(12.dp))
            Text("Watch until free: ${if (!e.available) "Unavailable" else if (e.on) "Watching" else "Off"}", style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink)
        }
    }
}

private fun resolveAqiSensor(entities: Map<String, Entity>): Entity? {
    val id = Endpoints.currentConfig().entities.aqiEntity.trim()
    if (id.isNotBlank()) entities[id]?.takeIf { it.state.toDoubleOrNull() != null }?.let { return it }
    return entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "aqi" && it.state.toDoubleOrNull() != null }
}

private fun resolvePm25Sensor(entities: Map<String, Entity>): Entity? {
    val id = Endpoints.currentConfig().entities.pm25Entity.trim()
    if (id.isNotBlank()) entities[id]?.takeIf { it.state.toDoubleOrNull() != null }?.let { return it }
    return entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "pm25" && it.state.toDoubleOrNull() != null }
}

fun hasAirQualityData(entities: Map<String, Entity>): Boolean =
    resolveAqiSensor(entities) != null || resolvePm25Sensor(entities) != null

@Composable
fun AirCard(entities: Map<String, Entity>) {
    val t = LocalWc.current
    val aqi = resolveAqiSensor(entities).num()
    val pm25 = resolvePm25Sensor(entities).num()
    val hum = EntityResolver.weather(Endpoints.currentConfig(), entities)?.double("humidity")
    val (word, c) = Wx.aqi(aqi)
    WcCard(padding = 20.dp) {
        BentoHead("leaf", c, word, c)
        Spacer(Modifier.height(12.dp))
        Text("AIR QUALITY", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkDim)
        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.Bottom) {
            val primaryVal = aqi?.let { "${Math.round(it)}" } ?: pm25?.let { "${Math.round(it)}" } ?: "—"
            val primaryUnit = if (aqi != null) "  AQI" else if (pm25 != null) "  µg/m³ PM2.5" else "  AQI"
            TweenText(primaryVal, WcType.headlineLg.copy(fontSize = 34.sp, fontWeight = FontWeight.Light), t.ink)
            Text(primaryUnit, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 5.dp))
        }
        val airSub = listOfNotNull(
            if (aqi != null) pm25?.let { "PM2.5 ${Math.round(it)}" } else null,
            hum?.let { "Humidity ${Math.round(it)}%" },
        ).joinToString(" · ")
        if (airSub.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(airSub, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyCard(entities: Map<String, Entity>) {
    val t = LocalWc.current
    val people = EntityResolver.people(entities).filter {
        it.state.isNotBlank() && !it.state.equals("unknown", true) && !it.state.equals("unavailable", true)
    }
    if (people.isEmpty()) return
    WcCard(padding = 22.dp) {
        CardLabel("People at home")
        FlowRow(
            Modifier.fillMaxWidth().padding(top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            people.forEach { p ->
                val s = p.state
                val (label, c) = when (s) {
                    "home" -> "Home" to Color(0xFF0E8256)
                    "not_home" -> "Away" to t.inkMuted
                    else -> s.replaceFirstChar(Char::uppercase) to t.inkMuted
                }
                Column(Modifier.widthIn(min = 64.dp, max = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MdiIcon("account-circle", c, Modifier.size(40.dp))
                    Text(p.name.substringBefore(' ').ifEmpty { p.name }, style = WcType.body, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun SecurityCard(
    entities: Map<String, Entity>,
    onLockToggle: ((Boolean) -> Unit)? = null,
    onAlarmClick: (() -> Unit)? = null,
    onCameraWall: (() -> Unit)? = null,
    liveCameraIds: Set<String> = emptySet(),
    ha: HaSocket? = null,
    still: (suspend (String) -> ByteArray)? = null,
    onExplainEntity: ((String) -> Unit)? = null,
    onCamera: (String, String) -> Unit,
) {
    val t = LocalWc.current
    val cfg = Endpoints.currentConfig()
    val camEntities = EntityResolver.cameras(entities).take(6)
    val cams = camEntities.map { it.id to it.name }
    val alarmEntity = EntityResolver.primaryAlarm(entities)
    val alarm = alarmEntity?.state
    val alarmLabel = when (alarm) {
        "disarmed" -> "Disarmed"
        "armed_home" -> "Armed Home"
        "armed_away" -> "Armed Away"
        "armed_night" -> "Armed Night"
        "pending" -> "Pending"
        "triggered" -> "Triggered"
        else -> alarm ?: "Security"
    }
    val lock = EntityResolver.primaryLock(cfg, entities)?.takeIf { it.available }
    val locked = lock?.state == "locked"
    var confirmUnlock by remember { mutableStateOf(false) }
    LaunchedEffect(confirmUnlock) { if (confirmUnlock) { delay(4000); confirmUnlock = false } }
    WcCard(padding = 20.dp) {
        Box(Modifier.fillMaxWidth().then(if (alarmEntity != null && onAlarmClick != null) Modifier.clickable(onClick = onAlarmClick) else Modifier)) {
            BentoHead(if (locked) "shield-home" else "shield-alert", if (locked) Color(0xFF119B67) else Color(0xFFDF840C), alarmLabel, if (alarm == "triggered") t.alert else t.inkMuted)
        }
        Spacer(Modifier.height(12.dp))
        if (lock != null && onLockToggle != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (locked) "lock" else "lock-open-variant", if (locked) Color(0xFF119B67) else Color(0xFFDF840C), Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(lock.name.ifBlank { "Front door" }, style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (locked) "Locked" else "Unlocked", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
                Spacer(Modifier.width(8.dp))
                if (onExplainEntity != null) {
                    Text(
                        "Why?",
                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50)).clickable { onExplainEntity(lock.id) }.padding(horizontal = 10.dp, vertical = 7.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    when { !locked -> "Lock"; confirmUnlock -> "Tap to unlock"; else -> "Unlock" },
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                    color = if (!locked) t.onAccent else if (confirmUnlock) t.onAlert else t.ink,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(if (!locked) t.accent else if (confirmUnlock) t.alert else t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable {
                            if (!locked) onLockToggle(true)
                            else if (!confirmUnlock) confirmUnlock = true
                            else { confirmUnlock = false; onLockToggle(false) }
                        }.padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }
        val liveCams = if (ha != null && still != null) camEntities.filter { it.id in liveCameraIds } else emptyList()
        val buttonCams = if (liveCams.isNotEmpty()) camEntities.filter { it.id !in liveCameraIds }.map { it.id to it.name } else cams
        if (liveCams.isNotEmpty() && ha != null && still != null) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cols = if (maxWidth >= 420.dp && liveCams.size > 1) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    liveCams.chunked(cols).forEachIndexed { rowIdx, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEachIndexed { colIdx, cam ->
                                val idx = rowIdx * cols + colIdx
                                Box(Modifier.weight(1f)) {
                                    CameraWallTile(cam = cam, ha = ha, still = still, startDelayMs = idx * 450L) { onCamera(cam.id, cam.name) }
                                }
                            }
                            if (row.size < cols) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            if (buttonCams.isNotEmpty()) Spacer(Modifier.height(10.dp))
        }
        if (buttonCams.isNotEmpty()) {
            buttonCams.chunked(2).forEachIndexed { idx, row ->
                if (idx > 0) Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (id, name) ->
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(14.dp)).clickable { onCamera(id, name) }
                                .padding(horizontal = 12.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("cctv", t.inkMuted, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            MdiIcon("play-circle-outline", t.accent, Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        if (cams.size > 1 && onCameraWall != null) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.accent.copy(alpha = 0.12f))
                    .border(1.dp, t.accent.copy(alpha = 0.3f), RoundedCornerShape(14.dp)).clickable(onClick = onCameraWall).padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("view-grid", t.accent, Modifier.size(17.dp))
                Spacer(Modifier.width(7.dp))
                Text("View all ${cams.size} cameras", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
            }
        }
    }
}

private val BROADCAST_WS_REGEX = Regex("\\s+")

@Composable
fun BroadcastCard(onSend: suspend (String) -> Unit) {
    val t = LocalWc.current
    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val msg = text.trim().replace(BROADCAST_WS_REGEX, " ").take(300)
    fun send() { if (msg.isEmpty() || sending) return; sending = true; scope.launch { runCatching { onSend(msg) }; text = ""; sending = false } }
    WcCard(padding = 22.dp) {
        CardLabel("Broadcast"); Text("Say it on every speaker in the house", style = WcType.body, color = t.inkMuted, modifier = Modifier.padding(top = 4.dp))
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 16.dp, vertical = 16.dp)) {
                if (text.isEmpty()) Text("Dinner is ready…", style = WcType.body.copy(fontSize = 16.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(text, { text = it.take(300) }, textStyle = WcType.body.copy(fontSize = 16.sp, color = t.ink), cursorBrush = SolidColor(t.accent), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }), modifier = Modifier.fillMaxWidth())
            }
            Spacer(Modifier.width(10.dp))
            Row(Modifier.clip(RoundedCornerShape(50)).background(if (msg.isEmpty()) t.sunken.copy(alpha = 0.5f) else t.accent).clickable(enabled = msg.isNotEmpty()) { send() }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("bullhorn", if (msg.isEmpty()) t.inkMuted else t.onAccent, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp))
                Text(if (sending) "Sending…" else "Send", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (msg.isEmpty()) t.inkMuted else t.onAccent, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
fun isBedtimeNow(): Boolean = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current).hour !in 5..20

@Composable
fun BedtimeCard(
    entities: Map<String, Entity>,
    lightIds: List<String>,
    onSweep: (() -> Unit)? = null,
    onTuckIn: (() -> Unit)? = null,
    onGo: (Tab) -> Unit,
    onGoSpaceKey: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    if (!isBedtimeNow()) return
    val cfg = Endpoints.currentConfig()
    val items = buildBedtimeCheckRows(cfg, entities, lightIds)
    if (items.isEmpty()) return
    val warn = items.count { it.status == "warn" }
    WcCard(padding = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("weather-night", Color(0xFF6366F1), Modifier.size(26.dp)); Spacer(Modifier.width(10.dp)); CardLabel("Bedtime", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(if (warn == 0) "Ready for bed" else "$warn to check", style = WcType.body.copy(fontWeight = FontWeight.Medium), color = if (warn == 0) Color(0xFF0E8256) else Color(0xFFC8740A), maxLines = 1, softWrap = false)
        }
        items.forEach { i ->
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).clickable(enabled = i.tab != null || i.subView != null) { if (i.subView != null && onGoSpaceKey != null) onGoSpaceKey(i.subView) else i.tab?.let(onGo) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon(i.icon, t.ink, Modifier.size(22.dp)); Spacer(Modifier.width(12.dp)); Text(i.text, style = WcType.body, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                MdiIcon(when (i.status) { "ok" -> "check-circle"; "warn" -> "alert-circle"; else -> "information" }, when (i.status) { "ok" -> Color(0xFF13A46D); "warn" -> Color(0xFFDF840C); else -> Color(0xFF1684C4) }, Modifier.size(22.dp))
            }
        }
        if (warn > 0 && (onSweep != null || onTuckIn != null)) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSweep != null) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFF6366F1)).clickable(onClick = onSweep).padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("Lock Up & All Off", style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (onTuckIn != null) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color(0xFFDF840C).copy(alpha = 0.16f)).border(1.dp, Color(0xFFDF840C).copy(alpha = 0.45f), RoundedCornerShape(14.dp)).clickable(onClick = onTuckIn).padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text("House Tuck-In", style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFFC8740A), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
