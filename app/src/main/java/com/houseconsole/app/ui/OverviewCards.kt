package com.houseconsole.app.ui

import androidx.compose.ui.draw.clipToBounds
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import com.houseconsole.app.house
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Tune
import androidx.core.content.ContextCompat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.R
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

internal fun Entity?.num() = this?.state?.toDoubleOrNull()?.takeIf { it.isFinite() }
private fun Entity?.attr(k: String) = (this?.attrs?.get(k) as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content

@Composable
private fun CardLabel(text: String, modifier: Modifier = Modifier) = Text(text.uppercase(), style = WcType.label.copy(fontSize = 13.sp), color = LocalWc.current.inkMuted, modifier = modifier)

/** Whether AttentionStrip has any active alerts to show (avoids blank masonry grid cells). */
fun hasAttention(
    entities: Map<String, Entity>,
    areas: List<com.houseconsole.app.ha.Area> = emptyList(),
    areaOf: Map<String, String> = emptyMap(),
    context: Context? = null,
    unitPrefs: com.houseconsole.app.core.ResolvedUnitPrefs = com.houseconsole.app.core.ResolvedUnitPrefs.METRIC,
): Boolean {
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    if (com.houseconsole.app.core.EntityResolver.primaryAlarm(entities)?.state in setOf("triggered", "pending") ||
        entities.values.any { com.houseconsole.app.core.HouseholdMagic.isSafetyEmergencySensor(it, cfg) } ||
        com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)?.state == "unlocked"
    ) return true
    if (areas.isNotEmpty()) {
        val highMould = com.houseconsole.app.core.ClimateIntelligence.assessRoomMouldRisks(cfg, entities, areas, areaOf, unitPrefs = unitPrefs)
            .any {
                it.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH &&
                    !it.alreadyMitigating &&
                    (context == null || !MouldDismissStore.isDismissed(it.areaId, context))
            }
        if (highMould) return true
    }
    return false
}

/** Refined Tunet attention banners for active alarms, verified indoor safety/leak sensors, unlocked primary lock, and high mould risk. */
@Composable
fun AttentionStrip(
    entities: Map<String, Entity>,
    areas: List<com.houseconsole.app.ha.Area> = emptyList(),
    areaOf: Map<String, String> = emptyMap(),
    onOpenSecurity: () -> Unit = {},
    onOpenArea: (String) -> Unit = {},
    onLockDoor: (String) -> Unit = {},
    onMitigateMould: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    @Suppress("UNUSED_VARIABLE")
    val mouldRev = MouldDismissStore.revision
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    data class AlertItem(
        val key: String,
        val critical: Boolean,
        val icon: String,
        val eyebrow: String,
        val title: String,
        val subtitle: String,
        val accentDark: Color,
        val accentLight: Color,
        val actionLabel: String?,
        val onClick: () -> Unit,
        val onAction: (() -> Unit)?,
        val onDismiss: (() -> Unit)? = null,
    )

    val items = buildList {
        com.houseconsole.app.core.EntityResolver.primaryAlarm(entities)?.let { alarm ->
            if (alarm.state == "triggered" || alarm.state == "pending") {
                val triggered = alarm.state == "triggered"
                add(
                    AlertItem(
                        key = "alarm:${alarm.id}",
                        critical = true,
                        icon = "shield-alert",
                        eyebrow = if (triggered) "SECURITY · TRIGGERED" else "SECURITY · PENDING",
                        title = if (triggered) "Alarm Triggered" else "Alarm Pending",
                        subtitle = "${alarm.name} requires attention",
                        accentDark = Color(0xFFF87171),
                        accentLight = Color(0xFFC22F29),
                        actionLabel = "Security",
                        onClick = onOpenSecurity,
                        onAction = onOpenSecurity,
                    ),
                )
            }
        }
        entities.values
            .filter { com.houseconsole.app.core.HouseholdMagic.isSafetyEmergencySensor(it, cfg) }
            .forEach { sensor ->
                val dc = sensor.attr("device_class")?.lowercase()
                val (areaId, areaName) = com.houseconsole.app.core.HouseholdMagic.resolveEmergencyArea(sensor, areas, areaOf)
                val isLeak = dc == "moisture"
                val kindLabel = when (dc) {
                    "moisture" -> "WATER LEAK"
                    "smoke" -> "SMOKE"
                    "carbon_monoxide", "gas" -> "GAS / CO"
                    else -> "SAFETY"
                }
                val icon = when (dc) {
                    "moisture" -> "water-alert"
                    "smoke" -> "fire"
                    else -> "alert-octagon"
                }
                val where = areaName?.let { " in $it" } ?: ""
                add(
                    AlertItem(
                        key = "safety:${sensor.id}",
                        critical = true,
                        icon = icon,
                        eyebrow = if (areaName != null) "$kindLabel · ${areaName.uppercase()}" else kindLabel,
                        title = sensor.name,
                        subtitle = if (isLeak) "Moisture detected$where" else "Safety alert active$where",
                        accentDark = if (isLeak) Color(0xFF1684C4) else Color(0xFFF87171),
                        accentLight = if (isLeak) Color(0xFF1272AC) else Color(0xFFC22F29),
                        actionLabel = if (areaId != null) "Inspect" else "Security",
                        onClick = { if (areaId != null) onOpenArea(areaId) else onOpenSecurity() },
                        onAction = { if (areaId != null) onOpenArea(areaId) else onOpenSecurity() },
                    ),
                )
            }
        com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)?.takeIf { it.state == "unlocked" }?.let { lock ->
            add(
                AlertItem(
                    key = "lock:${lock.id}",
                    critical = false,
                    icon = "lock-open-variant",
                    eyebrow = "ENTRY · UNLOCKED",
                    title = lock.name,
                    subtitle = "Currently unlocked",
                    accentDark = Color(0xFFF2AE30),
                    accentLight = Color(0xFFC8740A),
                    actionLabel = "Lock",
                    onClick = onOpenSecurity,
                    onAction = { onLockDoor(lock.id) },
                ),
            )
        }
        if (areas.isNotEmpty()) {
            val riskWord = if (unitPrefs.isUsEnglish) "MOLD" else "MOULD"
            com.houseconsole.app.core.ClimateIntelligence.assessRoomMouldRisks(cfg, entities, areas, areaOf, unitPrefs = unitPrefs)
                .filter {
                    it.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH &&
                        !it.alreadyMitigating &&
                        !MouldDismissStore.isDismissed(it.areaId, ctx)
                }
                .take(2)
                .forEach { risk ->
                    val preferDry = risk.exhaustEntityId == null || risk.exhaustIsOn
                    val canAct = onMitigateMould != null && risk.primaryActionLabel != null
                    val detailSub = buildString {
                        if (risk.humiditySourceName.isNotBlank()) append("${risk.humiditySourceName} · ")
                        append(risk.guidanceText)
                    }
                    add(
                        AlertItem(
                            key = "mould:${risk.areaId}",
                            critical = false,
                            icon = "water-alert",
                            eyebrow = "$riskWord RISK · ${risk.areaName.uppercase()}",
                            title = "${risk.areaName} · ${Math.round(risk.humidityPct)}% RH",
                            subtitle = detailSub,
                            accentDark = Color(0xFFEC6E8A),
                            accentLight = Color(0xFFE11D48),
                            actionLabel = if (canAct) risk.primaryActionLabel else "Inspect",
                            onClick = { onOpenArea(risk.areaId) },
                            onAction = if (canAct) ({ onMitigateMould?.invoke(risk, preferDry) }) else ({ onOpenArea(risk.areaId) }),
                            onDismiss = { MouldDismissStore.dismiss(risk.areaId, ctx) },
                        ),
                    )
                }
        }
    }.sortedBy { !it.critical }

    if (items.isEmpty()) return

    val pulse by rememberInfiniteTransition(label = "attn").animateFloat(
        initialValue = 0.40f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
        label = "attn_dot",
    )

    Column(
        modifier = Modifier.rise().fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items.forEach { item ->
            val accent = if (t.dark) item.accentDark else item.accentLight
            val shape = RoundedCornerShape(20.dp)
            val bg = Brush.horizontalGradient(
                listOf(
                    accent.copy(alpha = if (t.dark) 0.16f else 0.11f),
                    t.surface.copy(alpha = if (t.dark) 0.88f else 0.94f),
                ),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(bg)
                    .border(1.dp, accent.copy(alpha = if (t.dark) 0.34f else 0.28f), shape)
                    .clickable(onClick = item.onClick)
                    .padding(horizontal = 15.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon(item.icon, accent, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(6.5.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = if (item.critical) pulse else 0.9f)),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            item.eyebrow,
                            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        item.title,
                        style = WcType.headlineSm.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        item.subtitle,
                        style = WcType.bodySm.copy(fontSize = 12.5.sp),
                        color = t.inkMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.actionLabel != null && item.onAction != null) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface.copy(alpha = if (t.dark) 0.82f else 0.96f))
                            .border(1.dp, accent.copy(alpha = 0.38f), RoundedCornerShape(50))
                            .clickable(onClick = item.onAction)
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            item.actionLabel,
                            style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                            color = accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (item.onDismiss != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(t.surface.copy(alpha = if (t.dark) 0.78f else 0.92f))
                            .clickable(onClick = item.onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.material3.Icon(
                            androidx.compose.material.icons.Icons.Filled.Close,
                            contentDescription = "Dismiss alert",
                            tint = t.inkMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Shared Tunet/Aeros Bento card header: tinted squircle icon on left, subtle status pill on right. */
@Composable
internal fun BentoHead(icon: String, tint: Color, badge: String? = null, badgeColor: Color = tint) {
    val t = LocalWc.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = if (t.dark) 0.16f else 0.12f)),
            contentAlignment = Alignment.Center,
        ) { MdiIcon(icon, tint, Modifier.size(19.dp)) }
        Spacer(Modifier.width(8.dp))
        Spacer(Modifier.weight(1f))
        if (!badge.isNullOrEmpty()) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(badgeColor.copy(alpha = if (t.dark) 0.16f else 0.12f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(badge.uppercase(), style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = badgeColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Right now: sleek Bento 2x2 quick-glance tiles (lights, climate, lock, media). */
@Composable
fun RightNow(entities: Map<String, Entity>, lightsOn: Int, lightsTotal: Int, onLights: () -> Unit, onClimate: () -> Unit, onMedia: () -> Unit, onSecurity: () -> Unit = {}) {
    val t = LocalWc.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val climate = entities.values.filter { it.domain == "climate" && it.state != "unavailable" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) }
    val lockEnt = com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)
    val lock = lockEnt?.state?.takeIf { it != "unavailable" && it != "unknown" }
    val playing = entities.values.count { it.domain == "media_player" && it.state == "playing" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) }
    data class Tile(val icon: String, val color: Color, val value: String, val label: String, val go: () -> Unit)
    val tiles = listOfNotNull(
        if (lightsTotal > 0) Tile("lightbulb-group", if (lightsOn > 0) t.lights else t.inkMuted, "$lightsOn", "of $lightsTotal lights", onLights) else null,
        if (climate.isNotEmpty()) climate.count { it.state != "off" }.let { on -> Tile("air-conditioner", if (on > 0) t.cool else t.inkMuted, "$on", "of ${climate.size} climate", onClimate) } else null,
        if (lockEnt != null) Tile(if (lock == "locked") "lock" else "lock-open-variant", if (lock == "locked") t.accent2 else if (lock != null) t.alert else t.inkMuted, lock?.split('_')?.joinToString(" ") { it.replaceFirstChar(Char::uppercase) } ?: "—", lockEnt.name.lowercase(), onSecurity) else null,
        if (playing > 0) Tile("speaker-play", t.ev, "$playing", "playing now", onMedia) else null,
    )
    if (tiles.isEmpty()) return
    WcCard(padding = 18.dp) {
        CardLabel("Right now")
        Spacer(Modifier.height(12.dp))
        tiles.chunked(2).forEachIndexed { rIdx, row ->
            if (rIdx > 0) Spacer(Modifier.height(10.dp))
            Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { tl ->
                    Row(
                        Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(16.dp)).clickable(onClick = tl.go).padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tl.color.copy(alpha = if (t.dark) 0.16f else 0.12f)), contentAlignment = Alignment.Center) {
                            MdiIcon(tl.icon, tl.color, Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                tl.value,
                                style = WcType.headlineSm.copy(fontSize = if (tl.value.length > 5) 14.5.sp else 17.sp, fontWeight = FontWeight.Medium),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(tl.label, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** pool-card.js: the water's temperature, the heater, the chemistry, the equipment buttons, the robot. */
@Composable
fun PoolCard(entities: Map<String, Entity>, onOpenRobot: ((String) -> Unit)? = null, onToggle: (String) -> Unit) {
    val t = LocalWc.current
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }
    val heater = ent(ec.poolHeater)?.takeIf { it.available }
    val water = ent(ec.poolWaterTemp).num()
    val equipment = listOf(
        Triple("Pump", "pump", ec.poolPump),
        Triple("Lights", "lightbulb", ec.poolLights),
        Triple("Jets", "hot-tub", ec.poolJets),
        Triple("Bubbles", "chart-bubble", ec.poolBubbles),
    ).filter { it.third.isNotBlank() && entities[it.third]?.available == true }
    if (water == null && heater == null) return
    val pumpOn = ent(ec.poolPump)?.on ?: true
    val heating = pumpOn && heater.attr("hvac_action") == "heating"
    val ph = ent(ec.poolPh).num()?.let { if (it > 14.0) it / 10.0 else it }
    val phSp = ent(ec.poolPhSetpoint).num()?.let { if (it > 14.0) it / 10.0 else it }
    val orp = ent(ec.poolOrp).num(); val swc = ent(ec.poolChlorinator).num()
    WcCard(padding = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardLabel("Pool", Modifier.weight(1f))
            if (heater != null) {
                Spacer(Modifier.width(8.dp))
                val heatText = if (t.dark) Color(0xFFFB923C) else Color(0xFFC2410C)
                val (txt, c) = if (heater.state == "off") "Heater off" to t.inkMuted else if (heating) "Heating" to heatText else "Heater on" to t.ink
                Row(Modifier.clip(RoundedCornerShape(50)).background(if (heating) Color(0xFFDF840C).copy(alpha = 0.18f) else t.sunken).padding(horizontal = 14.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (heating) { MdiIcon("fire", Color(0xFFEA580C), Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
                    Text(txt, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = c, maxLines = 1, softWrap = false)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            val compactPool = maxWidth < 300.dp
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                TweenText(
                    water?.let { "${it.toInt()}°" } ?: "—",
                    WcType.headlineXl.copy(fontSize = if (compactPool) 62.sp else 80.sp, lineHeight = if (compactPool) 66.sp else 84.sp),
                    Color(0xFF1272AC),
                )
                val target = heater?.double("temperature")
                if (heating && target != null && target != water) {
                    Text(
                        "→ ${target.toInt()}°",
                        style = WcType.headlineSm,
                        color = Color(0xFFEA580C),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(start = 8.dp, bottom = if (compactPool) 10.dp else 16.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.padding(bottom = if (compactPool) 8.dp else 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("pool-thermometer", t.inkMuted, Modifier.size(20.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Water", style = WcType.body.copy(fontSize = if (compactPool) 14.sp else 16.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        val stats = buildList {
            if (ph != null) { val diff = phSp?.let { Math.round((ph - it) * 10) / 10.0 }; val tone = diff?.let { if (Math.abs(it) <= 0.1) "ok" else if (it < 0) "low" else "high" }
                add(Triple("PH", "%.1f".format(ph), (if (tone == null) "" else if (tone == "ok") "On target ${"%.1f".format(phSp)}" else "${if (tone == "low") "Low" else "High"} · set ${"%.1f".format(phSp)}") to (tone != null && tone != "ok"))) }
            if (orp != null) add(Triple("ORP", "${orp.toInt()}", "mV" to false))
            if (swc != null && pumpOn) add(Triple("CHLORINATOR", "${swc.toInt()}%", "Output" to false))
        }
        stats.chunked(2).forEach { row ->
            Row(Modifier.padding(bottom = 10.dp).height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (label, value, sub) ->
                    Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(18.dp)) {
                        Text(label, style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted); TweenText(value, WcType.headlineMd.copy(fontWeight = FontWeight.Medium), t.ink)
                        if (sub.first.isNotEmpty()) Text(sub.first, style = WcType.body, color = if (sub.second) Color(0xFFC8740A) else t.inkMuted)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        ent(ec.poolPh)?.let { e -> val age = (System.currentTimeMillis() - e.lastChanged * 1000).toLong() / 60_000
            Text("Tested ${if (age < 60) "just now" else if (age < 1440) "${age / 60}h ago" else "${age / 1440}d ago"}", style = WcType.body, color = t.inkMuted, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.End) }
        if (equipment.isNotEmpty()) Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            equipment.forEach { (label, icon, id) ->
                val on = entities[id]?.on == true
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(if (on) Color(0xFF1272AC).copy(alpha = 0.14f) else t.sunken).then(if (on) Modifier.border(2.dp, Color(0xFF1684C4), RoundedCornerShape(16.dp)) else Modifier)
                    .clickable { onToggle(id) }.padding(horizontal = 4.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MdiIcon(icon, if (on) Color(0xFF1272AC) else t.ink, Modifier.size(26.dp)); Text(label, style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = if (on) Color(0xFF1272AC) else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        val poolBot = ent(ec.poolVacuum) ?: entities.values.firstOrNull { it.domain == "vacuum" && it.id.contains("pool", ignoreCase = true) }
        poolBot?.takeIf { it.state != "unavailable" }?.let { v ->
            Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(1.dp).background(t.border))
            val online = v.attr("status") != "disconnected"
            Row(
                Modifier
                    .padding(top = 12.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .then(if (onOpenRobot != null) Modifier.clickable { onOpenRobot(v.id) } else Modifier)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("pool", if (online && v.state == "cleaning") Color(0xFF1272AC) else t.inkMuted, Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text("Pool Robot", style = WcType.body.copy(fontSize = 15.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (!online) "Offline" else v.state.replaceFirstChar(Char::uppercase),
                    style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                v.attr("battery_level")?.toDoubleOrNull()?.toInt()?.let { pct ->
                    Spacer(Modifier.width(6.dp))
                    MdiIcon("battery-outline", t.inkMuted, Modifier.size(18.dp))
                    Text("$pct%", style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
                if (onOpenRobot != null) { Spacer(Modifier.width(6.dp)); MdiIcon("chevron-right", t.inkMuted, Modifier.size(20.dp)) }
            }
        }
    }
}

private data class PowerHour(val solar: Double?, val load: Double?, val soc: Double?)
private object PowerHoursCache {
    private const val TTL_MS = 5 * 60_000L
    private val byDay = mutableMapOf<Int, Pair<Long, List<PowerHour>>>()
    fun get(day: Int): List<PowerHour>? = byDay[day]?.second
    fun remainingMs(day: Int): Long = byDay[day]?.let { (TTL_MS - (System.currentTimeMillis() - it.first)).coerceAtLeast(0L) } ?: 0L
    fun put(day: Int, list: List<PowerHour>) { byDay[day] = System.currentTimeMillis() to list }
}

/** energy-card.js "Power" with energy-chart.js "Hourly power": the house's draw now, solar, battery and grid, then today's hours. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PowerCard(entities: Map<String, Entity>, online: Boolean = true, stats: suspend (List<String>, Long, Long, String) -> Map<String, List<JsonObject>>) {
    val t = LocalWc.current
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    val x = EnergyNow(entities)
    val consumed = x.loadKw
    val imp = x.importKw ?: 0.0; val exp = x.exportKw ?: 0.0
    val grid = if (exp > 0.1) "Exporting ${"%.2f".format(exp)} kW" else if (imp > 0.1) "Importing ${"%.2f".format(imp)} kW" else "Idle"
    val homeZone = LocalHomeZone.current
    var day by remember { mutableStateOf(0) }
    var hours by remember(day) { mutableStateOf(PowerHoursCache.get(day).orEmpty()) }
    LaunchedEffect(day, online, homeZone) {
        if (!online) return@LaunchedEffect
        val statIds = listOf(ec.pvPower, ec.loadPower, ec.batterySoc).filter { it.isNotBlank() }
        if (statIds.isEmpty()) return@LaunchedEffect
        val wait = PowerHoursCache.remainingMs(day)
        if (wait > 0L) delay(wait)
        while (true) {
            runCatching {
                val start = ZonedDateTime.now(homeZone).truncatedTo(ChronoUnit.DAYS).minusDays(day.toLong())
                val r = stats(statIds, start.toInstant().toEpochMilli(), start.plusDays(1).toInstant().toEpochMilli(), "hour")
                fun at(id: String) = if (id.isBlank()) emptyMap() else r[id].orEmpty().associate { o -> Instant.ofEpochMilli(((o["start"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L)).atZone(homeZone).hour to (o["mean"] as? JsonPrimitive)?.doubleOrNull }
                val s = at(ec.pvPower); val l = at(ec.loadPower); val b = at(ec.batterySoc)
                val list = (0 until 24).map { PowerHour(s[it], l[it], b[it]) }
                PowerHoursCache.put(day, list)
                hours = list
            }
            delay(5 * 60_000)
        }
    }
    WcCard(padding = 22.dp) {
        Row(verticalAlignment = Alignment.Top) {
            CardLabel("Power", Modifier.weight(1f).padding(top = 8.dp))
            TweenText(consumed?.let { "%.2f".format(it) } ?: "—", WcType.headlineLg.copy(fontWeight = FontWeight.Bold), t.ink)
            Text(" kW", style = WcType.headlineSm, color = t.ink, modifier = Modifier.padding(top = 14.dp))
        }
        Box(Modifier.padding(vertical = 18.dp).fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(t.sunken)) {
            Box(Modifier.fillMaxWidth(((x.soc ?: 0.0) / 100).toFloat().coerceIn(0f, 1f)).height(12.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF13A46D)))
        }
        Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatChip("solar-power-variant", Color(0xFF13A46D), "Solar now", "${"%.1f".format(maxOf(0.0, x.solarKw ?: 0.0))} kW", "${x.dSolar?.let { "%.1f".format(it) } ?: "—"} kWh today", Modifier.weight(1f).fillMaxHeight())
            val battPct = (x.soc ?: 0.0).toFloat()
            val battCharging = (x.batteryKw ?: 0.0) > 0.05
            StatChip(
                icon = "battery-outline",
                c = t.ink,
                label = "Battery",
                value = x.soc?.let { "${Math.round(it)}%" } ?: "—",
                sub = batteryOutlook(x, homeZone).first.replace("Lasts until about ", "Lasts to ").replace("Full at about ", "Full by ").removeSuffix(" tomorrow"),
                modifier = Modifier.weight(1f).fillMaxHeight(),
                iconContent = { BatteryLevelIcon(pct = battPct, charging = battCharging) },
            )
        }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("transmission-tower", t.inkMuted, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text("Grid", style = WcType.body.copy(fontSize = 15.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(grid, style = WcType.headlineSm.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, softWrap = false)
        }
        Box(Modifier.padding(vertical = 18.dp).fillMaxWidth().height(1.dp).background(t.border))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("HOURLY POWER", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Row(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).padding(3.dp)) {
                listOf("Today", "Yesterday").forEachIndexed { i, s ->
                    Text(
                        s,
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                        color = if (day == i) t.surface else t.ink,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(if (day == i) t.ink else Color.Transparent).clickable { day = i }.padding(horizontal = 11.dp, vertical = 6.dp),
                    )
                }
            }
        }
        val solarC = Color(0xFF13A46D); val loadC = Color(0xFFF97316); val socC = Color(0xFF1684C4)
        val top = maxOf(2.5, (hours.mapNotNull { it.solar } + hours.mapNotNull { it.load }).maxOrNull() ?: 0.0).let { Math.ceil(it / 2.5) * 2.5 }
        Row(Modifier.padding(top = 14.dp)) {
            Column(Modifier.height(170.dp).width(30.dp), verticalArrangement = Arrangement.SpaceBetween) { listOf(top, top / 2, 0.0, top / 2, top).forEach { Text(if (it == 0.0) "0" else "%.1f".format(it).removeSuffix(".0"), style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted) } }
            Canvas(Modifier.weight(1f).height(170.dp)) {
                val mid = size.height / 2; val slot = size.width / 24f
                for (k in 0..4) { val y = size.height * k / 4f; drawLine(if (k == 2) t.inkDim else t.border, Offset(0f, y), Offset(size.width, y), 2f, pathEffect = if (k == 2) null else PathEffect.dashPathEffect(floatArrayOf(6f, 8f))) }
                hours.forEachIndexed { i, h ->
                    val cx = slot * (i + 0.5f); val w = slot * 0.58f
                    h.solar?.takeIf { it > 0.02 }?.let { v -> drawLine(solarC, Offset(cx, mid - 4f), Offset(cx, (mid - 4f - (v / top * (mid - 4)).toFloat()).coerceAtMost(mid - 5f)), w, StrokeCap.Round) }
                    h.load?.takeIf { it > 0.02 }?.let { v -> drawLine(loadC, Offset(cx, mid + 4f), Offset(cx, (mid + 4f + (v / top * (mid - 4)).toFloat()).coerceAtLeast(mid + 5f)), w, StrokeCap.Round) }
                }
                val path = Path(); var started = false
                hours.forEachIndexed { i, h -> h.soc?.let { v -> val clamped = v.coerceIn(0.0, 100.0); val p = Offset(slot * (i + 0.5f), (size.height * (1 - clamped / 100)).toFloat()); if (!started) { path.moveTo(p.x, p.y); started = true } else path.lineTo(p.x, p.y) } }
                drawPath(path, socC, style = Stroke(5f))
            }
            Column(Modifier.height(170.dp).width(40.dp), verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) { listOf("100%", "", "50%", "", "0%").forEach { Text(it, style = WcType.bodySm.copy(fontSize = 12.sp), color = socC) } }
        }
        Row(Modifier.fillMaxWidth().padding(start = 30.dp, end = 40.dp, top = 6.dp)) { listOf("12am", "6am", "12pm", "6pm").forEach { Text(it, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, modifier = Modifier.weight(1f)) } }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            fun kwh(vals: List<Double?>) = vals.filterNotNull().sum()
            Legend(solarC, "Solar", "${"%.1f".format(kwh(hours.map { it.solar }))} kWh")
            Legend(loadC, "Usage", "${"%.1f".format(kwh(hours.map { it.load }))} kWh")
            Legend(socC, "Battery", hours.lastOrNull { it.soc != null }?.soc?.let { "${Math.round(it)}%" } ?: "—")
        }
    }
}

@Composable
private fun Legend(c: Color, label: String, value: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(6.dp))
        Text("$label ", style = WcType.bodySm, color = t.inkMuted); Text(value, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
    }
}

@Composable
private fun BatteryLevelIcon(pct: Float, charging: Boolean, modifier: Modifier = Modifier.size(22.dp)) {
    val t = LocalWc.current
    val level by animateFloatAsState((pct / 100f).coerceIn(0f, 1f), tween(500), label = "battIcon")
    val fillColor = when {
        pct <= 15f -> Color(0xFFD93832)
        pct <= 30f -> Color(0xFFDF840C)
        else -> Color(0xFF13A46D)
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        // Terminal cap centered at top
        val capW = w * 0.34f
        val capH = h * 0.11f
        val capLeft = (w - capW) / 2f
        drawRoundRect(
            color = t.ink,
            topLeft = Offset(capLeft, 0f),
            size = Size(capW, capH + stroke * 0.5f),
            cornerRadius = CornerRadius(1.2.dp.toPx(), 1.2.dp.toPx()),
        )
        // Outer battery body
        val bodyLeft = w * 0.19f
        val bodyTop = capH + stroke * 0.35f
        val bodyW = w * 0.62f
        val bodyH = h - bodyTop - stroke * 0.5f
        val bodyRadius = 2.4.dp.toPx()

        // Inner liquid fill clipped smoothly to inner rounded rect
        val inset = stroke * 1.15f
        val innerLeft = bodyLeft + inset
        val innerTop = bodyTop + inset
        val innerW = (bodyW - inset * 2f).coerceAtLeast(1f)
        val innerH = (bodyH - inset * 2f).coerceAtLeast(1f)
        val innerRadius = (bodyRadius - inset * 0.6f).coerceAtLeast(0.8.dp.toPx())
        if (level > 0.01f) {
            val clip = Path().apply {
                addRoundRect(RoundRect(innerLeft, innerTop, innerLeft + innerW, innerTop + innerH, CornerRadius(innerRadius, innerRadius)))
            }
            clipPath(clip) {
                val fillH = innerH * level
                drawRect(
                    color = fillColor,
                    topLeft = Offset(innerLeft, innerTop + innerH - fillH),
                    size = Size(innerW, fillH),
                )
            }
        }

        // Outer casing stroke
        drawRoundRect(
            color = t.ink,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyW, bodyH),
            cornerRadius = CornerRadius(bodyRadius, bodyRadius),
            style = Stroke(width = stroke),
        )

        // Subtle charging bolt when charging
        if (charging) {
            val cx = bodyLeft + bodyW / 2f
            val cy = bodyTop + bodyH / 2f
            val bw = bodyW * 0.42f
            val bh = bodyH * 0.48f
            val bolt = Path().apply {
                moveTo(cx + bw * 0.12f, cy - bh * 0.52f)
                lineTo(cx - bw * 0.48f, cy + bh * 0.06f)
                lineTo(cx - bw * 0.04f, cy + bh * 0.06f)
                lineTo(cx - bw * 0.14f, cy + bh * 0.52f)
                lineTo(cx + bw * 0.48f, cy - bh * 0.06f)
                lineTo(cx + bw * 0.04f, cy - bh * 0.06f)
                close()
            }
            drawPath(bolt, if (level > 0.45f) t.surface else t.ink)
        }
    }
}

@Composable
private fun StatChip(
    icon: String,
    c: Color,
    label: String,
    value: String,
    sub: String,
    modifier: Modifier,
    iconContent: (@Composable () -> Unit)? = null,
) {
    val t = LocalWc.current
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 11.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(t.surface), contentAlignment = Alignment.Center) {
            if (iconContent != null) iconContent() else MdiIcon(icon, c, Modifier.size(19.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = WcType.headlineSm.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** vehicle-bento.js: the car's range (or charge), its picture, battery bar, and the lock, where it is and inside temperature. */
@SuppressLint("MissingPermission")
internal fun readBestLastKnownLocation(ctx: Context): Pair<Double, Double>? {
    val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return null
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val now = System.currentTimeMillis()
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= 31) runCatching { lm.getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull()?.let(::add)
        runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()?.let(::add)
        runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()?.let(::add)
    }.filter { now - it.time < 30 * 60_000L }
    val best: Location = candidates.maxWithOrNull(
        compareBy<Location> { it.time / 60_000L }.thenByDescending { -it.accuracy },
    ) ?: return null
    return best.latitude to best.longitude
}

internal fun computeVehicleDirection(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, imperial: Boolean = false): Triple<Double, String, String>? {
    val r = Math.PI / 180.0
    val a1 = fromLat * r; val o1 = fromLon * r
    val a2 = toLat * r; val o2 = toLon * r
    val sinDLat = Math.sin((a2 - a1) / 2.0)
    val sinDLon = Math.sin((o2 - o1) / 2.0)
    val a = sinDLat * sinDLat + Math.cos(a1) * Math.cos(a2) * sinDLon * sinDLon
    val m = 2.0 * 6_371_000.0 * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    if (m < 1.0) return null
    val bearing = (Math.toDegrees(
        Math.atan2(
            Math.sin(o2 - o1) * Math.cos(a2),
            Math.cos(a1) * Math.sin(a2) - Math.sin(a1) * Math.cos(a2) * Math.cos(o2 - o1),
        ),
    ) + 360.0) % 360.0
    val cardinal = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(Math.round(bearing / 45.0) % 8).toInt()]
    val distStr = if (imperial) {
        val ft = m * 3.28084
        if (ft < 1000.0) "${(Math.round(ft / 10.0) * 10).toInt()} ft"
        else "%.1f mi".format(java.util.Locale.US, m / 1609.344)
    } else {
        when {
            m < 100.0 -> "${Math.round(m).toInt()} m"
            m < 1000.0 -> "${(Math.round(m / 10.0) * 10).toInt()} m"
            else -> "%.1f km".format(java.util.Locale.US, m / 1000.0)
        }
    }
    return Triple(bearing, cardinal, distStr)
}

@SuppressLint("MissingPermission")
@Composable
fun VehicleCard(
    entities: Map<String, Entity>,
    evConfig: com.houseconsole.app.core.EvConfig? = null,
    onClick: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val ctx = LocalContext.current
    val ev = evConfig ?: com.houseconsole.app.core.Endpoints.currentConfig().entities.resolvedEvs().firstOrNull() ?: return
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }
    val batt = ent(ev.batteryLevel).num()?.let { Math.round(it).toInt() }
    val rangeEnt = ent(ev.range)
    val rawRange = rangeEnt.num()
    val rangeKm = rawRange?.let {
        com.houseconsole.app.core.HouseUnits.distanceToKm(it, rangeEnt?.str("unit_of_measurement"), unitPrefs.haIsFahrenheit && rangeEnt?.str("unit_of_measurement").isNullOrBlank())
    }
    if (batt == null && rangeKm == null) return
    val charging = ent(ev.charging)?.state?.lowercase() == "charging"
    val power = ent(ev.power).num()
    val home = entities["zone.home"]; val car = ent(ev.location)
    val tracker = car?.state
    val atHome = car != null && com.houseconsole.app.core.EntityResolver.isEvAtHome(ev, entities)

    val isWall = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false) }
    val ownerId = remember(ctx) { runCatching { ctx.applicationContext.house.assistant.ownerPersonId() }.getOrNull() }
    var deviceLoc by remember { mutableStateOf(if (!isWall) readBestLastKnownLocation(ctx) else null) }

    // On handheld/phone devices, refresh live GPS once when the car is away so distance & bearing match where you are
    LaunchedEffect(isWall, atHome) {
        if (isWall || atHome) return@LaunchedEffect
        readBestLastKnownLocation(ctx)?.let { deviceLoc = it }
        val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if ((!hasFine && !hasCoarse) || Build.VERSION.SDK_INT < 30) return@LaunchedEffect
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@LaunchedEffect
        val provider = when {
            Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        } ?: return@LaunchedEffect
        val sig = CancellationSignal()
        val loc = runCatching {
            kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                cont.invokeOnCancellation { sig.cancel() }
                lm.getCurrentLocation(provider, sig, ctx.mainExecutor) { result ->
                    if (cont.isActive) cont.resumeWith(Result.success(result))
                }
            }
        }.getOrNull()
        if (loc != null) deviceLoc = loc.latitude to loc.longitude
    }

    val ownerCoords = ownerId?.let { entities[it] }?.let { p ->
        val lat = p.double("latitude"); val lon = p.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val homeCoords = home?.let { h ->
        val lat = h.double("latitude"); val lon = h.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val origin = if (isWall) homeCoords else (deviceLoc ?: ownerCoords ?: homeCoords)
    val dir = run {
        val carLat = car?.double("latitude"); val carLon = car?.double("longitude")
        if (origin == null || carLat == null || carLon == null) null
        else computeVehicleDirection(origin.first, origin.second, carLat, carLon, imperial = unitPrefs.isImperialDistance)
    }
    val lock = ent(ev.lock)?.state
    val speedKmh = com.houseconsole.app.core.EntityResolver.evSpeedKmh(ev, entities)
    val driving = speedKmh != null && speedKmh > com.houseconsole.app.core.EntityResolver.EV_DRIVING_SPEED_KMH
    val insideTempEnt = ent(ev.insideTemp)
    val insideTemp = insideTempEnt.num()?.let {
        com.houseconsole.app.core.HouseUnits.formatEntityTemp(it, insideTempEnt?.str("unit_of_measurement"), unitPrefs, decimals = 0, includeUnit = false)
    }
    val compassAzimuth = rememberDeviceCompassAzimuth(
        latitude = origin?.first,
        longitude = origin?.second,
        enabled = !isWall && !atHome && dir != null,
    )
    val carArrowAngle = rememberContinuousAngle(
        CompassMath.relativeArrowAngle(dir?.first ?: 0.0, compassAzimuth?.toDouble()),
    )
    val locBadge = if (atHome) "HOME" else if (dir != null) "${dir.third} ${dir.second}" else if (tracker != null) "AWAY" else ""
    val evTitle = ev.name.ifBlank { "Vehicle" }.uppercase()
    WcCard(padding = 20.dp, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF119B67).copy(alpha = if (t.dark) 0.16f else 0.12f)), contentAlignment = Alignment.Center) {
                MdiIcon("car-electric", Color(0xFF119B67), Modifier.size(19.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (locBadge.isNotEmpty()) {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!atHome && dir != null) {
                            MdiIcon("navigation", t.accent, Modifier.size(13.dp).rotate(carArrowAngle))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(locBadge, style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = if (atHome) Color(0xFF119B67) else t.inkMuted, maxLines = 1, softWrap = false)
                    }
                }
                if (insideTemp != null) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                        Text(insideTemp, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(evTitle, style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(batt?.let { "$it%" } ?: "—", WcType.headlineLg.copy(fontSize = 34.sp, fontWeight = FontWeight.Light), t.ink)
                    if (rangeKm != null) Text("  ${com.houseconsole.app.core.HouseUnits.formatDistanceKm(rangeKm, unitPrefs.isImperialDistance)}", style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text(
                    when {
                        driving -> "Driving · ${com.houseconsole.app.core.HouseUnits.formatSpeedKmh(speedKmh!!, unitPrefs.isImperialDistance)}"
                        charging -> power?.let { "Charging · ${"%.1f".format(it)} kW" } ?: "Charging"
                        lock == "locked" -> "Locked · unplugged"
                        lock == "unlocked" -> "Unlocked · unplugged"
                        else -> "Unplugged"
                    },
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = when {
                        driving -> t.accent
                        charging -> Color(0xFF119B67)
                        else -> t.inkDim
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            val visualState = resolveVehicleVisualState(driving = driving, charging = charging, atHome = atHome)
            VehicleStatusTile(visualState)
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(t.sunken)) {
            Box(Modifier.fillMaxWidth(((batt ?: 0) / 100f).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0xFF119B67)))
        }
    }
}

enum class VehicleVisualState { DRIVING, CHARGING, AT_HOME, AWAY }

internal fun resolveVehicleVisualState(
    driving: Boolean,
    charging: Boolean,
    atHome: Boolean,
): VehicleVisualState = when {
    driving -> VehicleVisualState.DRIVING
    charging -> VehicleVisualState.CHARGING
    atHome -> VehicleVisualState.AT_HOME
    else -> VehicleVisualState.AWAY
}

@Composable
private fun VehicleStatusTile(state: VehicleVisualState) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val bgColor = when (state) {
        VehicleVisualState.DRIVING -> t.accent.copy(alpha = if (t.dark) 0.18f else 0.12f)
        VehicleVisualState.CHARGING -> emerald.copy(alpha = if (t.dark) 0.17f else 0.12f)
        VehicleVisualState.AT_HOME -> emerald.copy(alpha = if (t.dark) 0.14f else 0.10f)
        VehicleVisualState.AWAY -> t.sunken
    }
    val borderMod = if (state == VehicleVisualState.AWAY) Modifier.border(1.dp, t.border, RoundedCornerShape(18.dp)) else Modifier

    Box(
        Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .then(borderMod),
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            VehicleVisualState.AT_HOME -> {
                // Car parked cleanly beneath a house/garage roofline
                Canvas(Modifier.size(46.dp)) {
                    val u = size.width / 46f
                    val roof = Path().apply {
                        moveTo(4f * u, 19.5f * u)
                        lineTo(23f * u, 6.5f * u)
                        lineTo(42f * u, 19.5f * u)
                    }
                    drawPath(
                        roof,
                        color = emerald,
                        style = Stroke(width = 3.0f * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.52f),
                        start = Offset(8f * u, 17.5f * u),
                        end = Offset(8f * u, 37.5f * u),
                        strokeWidth = 2.5f * u,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.52f),
                        start = Offset(38f * u, 17.5f * u),
                        end = Offset(38f * u, 37.5f * u),
                        strokeWidth = 2.5f * u,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.28f),
                        start = Offset(6f * u, 39.5f * u),
                        end = Offset(40f * u, 39.5f * u),
                        strokeWidth = 1.8f * u,
                        cap = StrokeCap.Round,
                    )
                }
                MdiIcon("car", emerald, Modifier.size(26.dp).offset(y = 5.dp))
            }

            VehicleVisualState.DRIVING -> {
                // Sleek side-profile car gliding with animated speed lines
                val inf = rememberInfiniteTransition(label = "ev_drive")
                val streak by inf.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Restart),
                    label = "ev_streak",
                )
                val bounce by inf.animateFloat(
                    initialValue = -0.45f,
                    targetValue = 0.45f,
                    animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_bounce",
                )
                val accent = t.accent
                Canvas(Modifier.size(48.dp)) {
                    val u = size.width / 48f
                    // Road baseline
                    drawLine(
                        color = accent.copy(alpha = 0.28f),
                        start = Offset(5f * u, 35.5f * u),
                        end = Offset(43f * u, 35.5f * u),
                        strokeWidth = 2.0f * u,
                        cap = StrokeCap.Round,
                    )
                    // 3 staggered speed streaks streaming behind the car
                    val rows = listOf(
                        Triple(19.0f, 7.0f, 0.0f),
                        Triple(23.5f, 9.0f, 0.33f),
                        Triple(28.0f, 6.0f, 0.66f),
                    )
                    for ((rowY, len, phaseOff) in rows) {
                        val p = (streak + phaseOff) % 1f
                        val alpha = kotlin.math.sin(p * Math.PI).toFloat().coerceIn(0f, 1f) * 0.78f
                        val rightX = (13.8f - p * 4.5f) * u
                        val leftX = (rightX - len * u).coerceAtLeast(2.5f * u)
                        if (rightX > leftX) {
                            drawLine(
                                color = accent.copy(alpha = alpha),
                                start = Offset(leftX, rowY * u),
                                end = Offset(rightX, rowY * u),
                                strokeWidth = 2.0f * u,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                    // Side-profile EV silhouette with true vector window & wheel-arch cutouts
                    val dy = bounce * u
                    val body = Path().apply {
                        moveTo(15.5f * u, 30.5f * u + dy)
                        lineTo(14.6f * u, 26.6f * u + dy)
                        cubicTo(14.4f * u, 24.0f * u + dy, 15.2f * u, 22.2f * u + dy, 17.3f * u, 21.5f * u + dy)
                        cubicTo(19.5f * u, 17.5f * u + dy, 22.0f * u, 16.0f * u + dy, 26.5f * u, 16.0f * u + dy)
                        cubicTo(30.5f * u, 16.0f * u + dy, 33.2f * u, 18.0f * u + dy, 35.8f * u, 21.5f * u + dy)
                        cubicTo(39.8f * u, 22.0f * u + dy, 42.5f * u, 23.6f * u + dy, 43.0f * u, 26.8f * u + dy)
                        cubicTo(43.2f * u, 28.8f * u + dy, 42.2f * u, 30.5f * u + dy, 40.5f * u, 30.5f * u + dy)
                        close()
                    }
                    val cutouts = Path().apply {
                        // Cabin window
                        moveTo(20.0f * u, 21.6f * u + dy)
                        cubicTo(21.6f * u, 18.6f * u + dy, 23.4f * u, 17.8f * u + dy, 26.6f * u, 17.8f * u + dy)
                        cubicTo(29.8f * u, 17.8f * u + dy, 31.8f * u, 19.2f * u + dy, 33.4f * u, 21.6f * u + dy)
                        close()
                        // Wheel well arches
                        addOval(Rect(Offset(21.5f * u, 30.6f * u), 4.6f * u))
                        addOval(Rect(Offset(36.2f * u, 30.6f * u), 4.6f * u))
                    }
                    val carSilhouette = Path.combine(PathOperation.Difference, body, cutouts)
                    drawPath(carSilhouette, color = accent)

                    // Two solid tires with clean hub cutouts
                    for (cx in listOf(21.5f, 36.2f)) {
                        val outer = Path().apply { addOval(Rect(Offset(cx * u, 30.6f * u), 3.3f * u)) }
                        val hub = Path().apply { addOval(Rect(Offset(cx * u, 30.6f * u), 1.3f * u)) }
                        drawPath(Path.combine(PathOperation.Difference, outer, hub), color = accent)
                    }
                }
            }

            VehicleVisualState.CHARGING -> {
                // Car with charging cord and pulsing lightning bolt
                val inf = rememberInfiniteTransition(label = "ev_charge")
                val pulse by inf.animateFloat(
                    initialValue = 0.93f,
                    targetValue = 1.09f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_bolt_pulse",
                )
                val glowAlpha by inf.animateFloat(
                    initialValue = 0.05f,
                    targetValue = 0.16f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_glow",
                )
                Canvas(Modifier.size(48.dp)) {
                    val u = size.width / 48f
                    drawCircle(
                        color = emerald.copy(alpha = glowAlpha),
                        radius = 16f * u,
                        center = Offset(34f * u, 15f * u),
                    )
                    // Charging cable curving from car side port up to bolt
                    val cord = Path().apply {
                        moveTo(27.5f * u, 31.5f * u)
                        cubicTo(34.5f * u, 31.5f * u, 37.5f * u, 28.5f * u, 36.5f * u, 23.5f * u)
                    }
                    drawPath(
                        cord,
                        color = emerald.copy(alpha = 0.65f),
                        style = Stroke(width = 2.4f * u, cap = StrokeCap.Round),
                    )
                }
                MdiIcon("car", emerald, Modifier.size(30.dp).offset(x = (-6).dp, y = 4.dp))
                MdiIcon(
                    "lightning-bolt",
                    emerald,
                    Modifier.size(22.dp).offset(x = 12.dp, y = (-10).dp).scale(pulse),
                )
            }

            VehicleVisualState.AWAY -> {
                // Parked away: car with location pin marker above
                MdiIcon("map-marker", t.accent, Modifier.size(16.dp).offset(y = (-11).dp))
                MdiIcon("car", t.inkMuted, Modifier.size(26.dp).offset(y = 6.dp))
            }
        }
    }
}

@Composable
private fun MiniStat(icon: String, label: String, value: String, rotate: Float, modifier: Modifier) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(t.surface), contentAlignment = Alignment.Center) { MdiIcon(icon, t.ink, Modifier.size(20.dp).rotate(rotate)) }
        Spacer(Modifier.height(6.dp))
        Text(label, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** parking-watch.js: "Watch until free" on or off. */
@Composable
fun ParkingCard(entities: Map<String, Entity>, onToggle: () -> Unit) {
    val t = LocalWc.current
    val id = com.houseconsole.app.core.EntityResolver.parkingWatchId(com.houseconsole.app.core.Endpoints.currentConfig(), entities) ?: return
    val e = entities[id] ?: return
    WcCard(padding = 22.dp) {
        CardLabel("Parking"); Spacer(Modifier.height(14.dp))
        Row(Modifier.clip(RoundedCornerShape(50)).background(if (e.on) t.accent.copy(alpha = 0.14f) else t.sunken).clickable(enabled = e.available, onClick = onToggle).padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon(if (e.on) "car-clock" else "car-off", t.ink, Modifier.size(26.dp)); Spacer(Modifier.width(12.dp))
            Text("Watch until free: ${if (!e.available) "Unavailable" else if (e.on) "Watching" else "Off"}", style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink)
        }
    }
}

private fun resolveAqiSensor(entities: Map<String, Entity>): Entity? {
    val id = com.houseconsole.app.core.Endpoints.currentConfig().entities.aqiEntity.trim()
    if (id.isNotBlank()) entities[id]?.takeIf { it.state.toDoubleOrNull() != null }?.let { return it }
    return entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "aqi" && it.state.toDoubleOrNull() != null }
}

private fun resolvePm25Sensor(entities: Map<String, Entity>): Entity? {
    val id = com.houseconsole.app.core.Endpoints.currentConfig().entities.pm25Entity.trim()
    if (id.isNotBlank()) entities[id]?.takeIf { it.state.toDoubleOrNull() != null }?.let { return it }
    return entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "pm25" && it.state.toDoubleOrNull() != null }
}

fun hasAirQualityData(entities: Map<String, Entity>): Boolean =
    resolveAqiSensor(entities) != null || resolvePm25Sensor(entities) != null

/** Aeros-style Air & home Bento card: squircle badge, status pill, light AQI numeral, PM2.5 & humidity. */
@Composable
fun AirCard(entities: Map<String, Entity>) {
    val t = LocalWc.current
    val aqi = resolveAqiSensor(entities).num()
    val pm25 = resolvePm25Sensor(entities).num()
    val hum = com.houseconsole.app.core.EntityResolver.weather(com.houseconsole.app.core.Endpoints.currentConfig(), entities)?.double("humidity")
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

/** family-card.js "People at home": each auto-discovered person and whether they're home. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FamilyCard(entities: Map<String, Entity>) {
    val t = LocalWc.current
    val people = com.houseconsole.app.core.EntityResolver.people(entities).filter {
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
                val (label, c) = when (s) { "home" -> "Home" to Color(0xFF0E8256); "not_home" -> "Away" to t.inkMuted; else -> s.replaceFirstChar(Char::uppercase) to t.inkMuted }
                Column(Modifier.widthIn(min = 64.dp, max = 96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MdiIcon("account-circle", c, Modifier.size(40.dp))
                    Text(p.name.substringBefore(' ').ifEmpty { p.name }, style = WcType.body, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Tunet-style Security & Cameras Bento card: shield squircle, alarm pill, primary lock bar, and camera grid. */
@Composable
fun SecurityCard(
    entities: Map<String, Entity>,
    onLockToggle: ((Boolean) -> Unit)? = null,
    onAlarmClick: (() -> Unit)? = null,
    onCameraWall: (() -> Unit)? = null,
    liveCameraIds: Set<String> = emptySet(),
    ha: com.houseconsole.app.ha.HaSocket? = null,
    still: (suspend (String) -> ByteArray)? = null,
    onCamera: (String, String) -> Unit,
) {
    val t = LocalWc.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val camEntities = com.houseconsole.app.core.EntityResolver.cameras(entities).take(6)
    val cams = camEntities.map { it.id to it.name }
    val alarmEntity = com.houseconsole.app.core.EntityResolver.primaryAlarm(entities)
    val alarm = alarmEntity?.state
    val alarmLabel = when (alarm) { "disarmed" -> "Disarmed"; "armed_home" -> "Armed Home"; "armed_away" -> "Armed Away"; "armed_night" -> "Armed Night"; "pending" -> "Pending"; "triggered" -> "Triggered"; else -> alarm ?: "Security" }
    val lock = com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)?.takeIf { it.available }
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
                Text(
                    when { !locked -> "Lock"; confirmUnlock -> "Tap to unlock"; else -> "Unlock" },
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                    color = if (!locked || confirmUnlock) Color.White else t.ink,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clip(RoundedCornerShape(50))
                        .background(if (!locked) t.accent else if (confirmUnlock) t.alert else t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable {
                            if (!locked) onLockToggle(true)
                            else if (!confirmUnlock) confirmUnlock = true
                            else { confirmUnlock = false; onLockToggle(false) }
                        }.padding(horizontal = 14.dp, vertical = 8.dp),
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
                                    CameraWallTile(
                                        cam = cam,
                                        ha = ha,
                                        still = still,
                                        startDelayMs = idx * 450L,
                                    ) { onCamera(cam.id, cam.name) }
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
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.accent.copy(alpha = 0.12f))
                    .border(1.dp, t.accent.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onCameraWall)
                    .padding(vertical = 10.dp),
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

/** A camera's live WebRTC (preferred) or HLS stream, falling back seamlessly to 1fps JPEG stills while connecting or if unsupported. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CameraSheet(
    name: String,
    entityId: String,
    still: suspend (String) -> ByteArray,
    streamUrl: (suspend (String) -> String?)? = null,
    ha: com.houseconsole.app.ha.HaSocket? = null,
    isDoorbell: Boolean = false,
    doorbellAlert: Boolean = false,
    doorbellTwoWayEnabled: Boolean = true,
    doorbellAutoUnmuteOnAnswer: Boolean = true,
    doorbellRingSound: Boolean = true,
    doorbellAutoDismissSec: Int = 60,
    doorLocked: Boolean? = null,
    onDoorLockToggle: ((Boolean) -> Unit)? = null,
    porchLight: Entity? = null,
    onPorchLightToggle: (() -> Unit)? = null,
    quickReplies: List<String> = emptyList(),
    replyTargetLabel: String? = null,
    onSendQuickReply: (suspend (String) -> Unit)? = null,
    onSendVoiceReply: (suspend (ByteArray) -> Unit)? = null,
    onEditDoorbellSettings: (() -> Unit)? = null,
    onDescribeWithAi: (suspend () -> Result<String>)? = null,
    onAskWithAi: (suspend (String) -> Result<String>)? = null,
    autoDescribeOnOpen: Boolean = false,
    nvrClips: List<com.houseconsole.app.core.NvrClipEvent> = emptyList(),
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var img by remember { mutableStateOf<ImageBitmap?>(null) }
    var useWebRtc by remember(entityId) { mutableStateOf<Boolean?>(null) }
    var hls by remember(entityId) { mutableStateOf<String?>(null) }
    var live by remember(entityId) { mutableStateOf(false) }
    var muted by remember(entityId) { mutableStateOf(true) }
    var fullscreen by remember(entityId) { mutableStateOf(false) }
    var streamFailed by remember(entityId) { mutableStateOf(false) }
    var exoRef by remember(entityId) { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    var interacted by remember(entityId) { mutableStateOf(false) }
    var callAnswered by remember(entityId) { mutableStateOf(false) }
    var callElapsedSec by remember(entityId) { mutableStateOf(0) }
    var wantTwoWay by remember(entityId) { mutableStateOf(false) }
    var twoWaySupported by remember(entityId) { mutableStateOf<Boolean?>(null) }
    var liveMicActive by remember(entityId) { mutableStateOf(false) }
    var showRepliesPanel by remember(entityId) { mutableStateOf(true) }
    var sentFeedback by remember(entityId) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var sendingReply by remember(entityId) { mutableStateOf(false) }
    var customReply by remember(entityId) { mutableStateOf("") }
    var aiSummary by remember(entityId) { mutableStateOf<String?>(null) }
    var aiBusy by remember(entityId) { mutableStateOf(false) }
    var aiError by remember(entityId) { mutableStateOf<String?>(null) }
    val recorder = remember { VoiceNoteRecorder(ctx) }
    var recordingVoice by remember(entityId) { mutableStateOf(false) }
    var recSecs by remember(entityId) { mutableStateOf(0) }
    var pendingTalkAction by remember(entityId) { mutableStateOf(false) }

    fun hangUpAndClose() {
        recordingVoice = false
        recorder.cancel()
        liveMicActive = false
        wantTwoWay = false
        muted = true
        callAnswered = false
        CameraStreamPool.invalidate(entityId)
        onClose()
    }

    // Gentle in-app chime tone when opened from an incoming doorbell ring (stops as soon as answered or closed)
    LaunchedEffect(entityId, doorbellAlert, doorbellRingSound) {
        if (!doorbellAlert || !doorbellRingSound) return@LaunchedEffect
        val tone = runCatching {
            android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 75)
        }.getOrNull() ?: return@LaunchedEffect
        try {
            repeat(2) { idx ->
                if (callAnswered || interacted) return@LaunchedEffect
                runCatching { tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 260) }
                if (idx == 0) delay(1_600L)
            }
        } finally {
            runCatching { tone.release() }
        }
    }

    // Elapsed call duration ticker while answered
    LaunchedEffect(callAnswered) {
        if (!callAnswered) {
            callElapsedSec = 0
            return@LaunchedEffect
        }
        val startedAt = System.currentTimeMillis()
        while (callAnswered) {
            callElapsedSec = ((System.currentTimeMillis() - startedAt) / 1000L).toInt().coerceAtLeast(0)
            delay(1_000L)
        }
    }

    fun runAiVision(question: String? = null) {
        val q = question?.trim()?.takeIf { it.isNotEmpty() }
        val fn: (suspend () -> Result<String>)? = if (q != null && onAskWithAi != null) {
            { onAskWithAi(q) }
        } else {
            onDescribeWithAi
        }
        if (fn == null || aiBusy) return
        interacted = true
        aiBusy = true
        aiError = null
        scope.launch {
            fn()
                .onSuccess { aiSummary = it }
                .onFailure { aiError = it.message?.take(120) ?: "AI vision failed" }
            aiBusy = false
        }
    }

    LaunchedEffect(entityId, doorbellAlert, autoDescribeOnOpen, onDescribeWithAi != null) {
        if (doorbellAlert && autoDescribeOnOpen && onDescribeWithAi != null && aiSummary == null && !aiBusy) {
            runAiVision()
        }
    }

    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { recorder.cancel() } }

    LaunchedEffect(sentFeedback) {
        if (sentFeedback != null) {
            delay(3000)
            sentFeedback = null
        }
    }

    fun sendTextReply(msg: String) {
        val clean = msg.trim()
        if (clean.isEmpty() || sendingReply || onSendQuickReply == null) return
        interacted = true
        sendingReply = true
        scope.launch {
            runCatching { onSendQuickReply(clean) }
                .onSuccess {
                    customReply = ""
                    sentFeedback = "Sent: \"$clean\"" to false
                }
                .onFailure { err ->
                    sentFeedback = (err.message?.take(85) ?: "Reply failed") to true
                }
            sendingReply = false
        }
    }

    fun startVoiceNote() {
        interacted = true
        recorder.start()
            .onSuccess {
                recordingVoice = true
                recSecs = 0
                sentFeedback = null
            }
            .onFailure { err ->
                recordingVoice = false
                sentFeedback = (err.message?.take(70) ?: "Mic unavailable") to true
            }
    }

    fun stopAndSendVoiceNote() {
        recordingVoice = false
        val bytes = recorder.stop()
        if (bytes == null || onSendVoiceReply == null) {
            sentFeedback = "Speak a little longer to send" to true
            return
        }
        sendingReply = true
        scope.launch {
            runCatching { onSendVoiceReply(bytes) }
                .onSuccess { sentFeedback = "Voice reply sent" to false }
                .onFailure { err -> sentFeedback = (err.message?.take(85) ?: "Voice reply failed") to true }
            sendingReply = false
        }
    }

    LaunchedEffect(recordingVoice) {
        if (!recordingVoice) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (recordingVoice) {
            recSecs = ((System.currentTimeMillis() - t0) / 1000L).toInt()
            if (recSecs >= 12) {
                stopAndSendVoiceNote()
                break
            }
            delay(200L)
        }
    }

    fun engageTalk() {
        interacted = true
        callAnswered = true
        if (doorbellAutoUnmuteOnAnswer) muted = false
        val canTryTwoWay = isDoorbell && doorbellTwoWayEnabled && useWebRtc == true && ha != null && twoWaySupported != false
        if (canTryTwoWay) {
            if (!wantTwoWay) {
                wantTwoWay = true
                liveMicActive = true
                sentFeedback = "Connecting live two-way audio…" to false
            } else {
                liveMicActive = !liveMicActive
                sentFeedback = (if (liveMicActive) "Microphone live" else "Microphone muted") to false
            }
        } else if (recordingVoice) {
            stopAndSendVoiceNote()
        } else if (onSendVoiceReply != null) {
            startVoiceNote()
        } else {
            sentFeedback = "Audio unmuted — use Quick Replies below to respond" to false
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val wasTalk = pendingTalkAction
        pendingTalkAction = false
        if (ok) {
            if (wasTalk) engageTalk() else startVoiceNote()
        } else {
            sentFeedback = "Microphone permission needed to talk" to true
        }
    }

    fun requestTalkWithPermission() {
        interacted = true
        callAnswered = true
        if (doorbellAutoUnmuteOnAnswer) muted = false
        if (wantTwoWay && twoWaySupported == true) {
            liveMicActive = !liveMicActive
            sentFeedback = (if (liveMicActive) "Microphone live" else "Microphone muted") to false
            return
        }
        if (recordingVoice) {
            stopAndSendVoiceNote()
            return
        }
        val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (ok) {
            engageTalk()
        } else {
            pendingTalkAction = true
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(entityId) {
        val caps = ha?.let { runCatching { it.cameraCapabilities(entityId) }.getOrNull() }.orEmpty()
        if ("web_rtc" in caps) {
            useWebRtc = true
        } else {
            useWebRtc = false
            if (streamUrl != null) hls = runCatching { streamUrl(entityId) }.getOrNull()
        }
    }
    LaunchedEffect(entityId, live) {
        while (!live) {
            runCatching {
                val b = still(entityId)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()
                }
            }.getOrNull()?.let { img = it }
            delay(1000)
        }
    }
    LaunchedEffect(muted, exoRef) {
        exoRef?.volume = if (muted) 0f else 1f
    }
    if (doorbellAlert && !interacted && !callAnswered && doorbellAutoDismissSec > 0) {
        LaunchedEffect(entityId, doorbellAlert, interacted, callAnswered, doorbellAutoDismissSec) {
            delay(doorbellAutoDismissSec.coerceIn(10, 600) * 1_000L)
            if (!interacted && !callAnswered) hangUpAndClose()
        }
    }

    // Keep the live video surface in a single movable slot so toggling fullscreen <-> sheet never drops the stream
    val videoContent = remember(entityId) {
        androidx.compose.runtime.movableContentOf {
            Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color(0xFF0B0F17)), contentAlignment = Alignment.Center) {
                if (useWebRtc == true && ha != null && !streamFailed) {
                    CameraWebRtcSurface(
                        entityId = entityId,
                        ha = ha,
                        muted = muted,
                        twoWayAudio = wantTwoWay,
                        micMuted = !liveMicActive,
                        onTwoWayStatus = { supported ->
                            twoWaySupported = supported
                            if (supported) {
                                sentFeedback = "Live two-way talk connected" to false
                            } else if (wantTwoWay) {
                                wantTwoWay = false
                                liveMicActive = false
                                if (onSendVoiceReply != null) {
                                    sentFeedback = "Camera is listen-only — tap Talk to send speaker voice reply" to false
                                } else {
                                    sentFeedback = "Camera is listen-only — use Quick Replies below" to false
                                }
                            }
                        },
                        onLive = { live = it },
                        onFailed = {
                            if (wantTwoWay) {
                                twoWaySupported = false
                                wantTwoWay = false
                                liveMicActive = false
                                live = false
                                sentFeedback = "Live 2-way unsupported — switched to speaker voice reply" to false
                            } else {
                                streamFailed = true
                                live = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                    )
                } else {
                    val url = hls?.takeIf { !streamFailed }
                    if (url != null) {
                        val player = remember(url) {
                            androidx.media3.exoplayer.ExoPlayer.Builder(ctx).build().apply {
                                volume = 0f
                                addListener(object : androidx.media3.common.Player.Listener {
                                    override fun onPlaybackStateChanged(state: Int) { if (state == androidx.media3.common.Player.STATE_READY) live = true }
                                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { live = false; streamFailed = true }
                                })
                                setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
                                prepare()
                                playWhenReady = true
                            }.also { exoRef = it }
                        }
                        androidx.compose.runtime.DisposableEffect(player) { onDispose { exoRef = null; player.release() } }
                        androidx.compose.ui.viewinterop.AndroidView(
                            factory = { c -> androidx.media3.ui.PlayerView(c).apply { this.player = player; useController = false } },
                            update = { it.player = player },
                            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        )
                    }
                }
                if (!live) {
                    // Opaque dark scrim hides Chromium's default empty <video> placeholder until live frames arrive
                    Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color(0xFF0B0F17)), contentAlignment = Alignment.Center) {
                        img?.let { Image(it, name, Modifier.fillMaxWidth().fillMaxHeight(), contentScale = ContentScale.Crop, alpha = 0.5f) }
                        if (!streamFailed) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.Black.copy(alpha = 0.72f))
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text("Connecting live stream…", style = WcType.bodySm, color = Color.White)
                            }
                        } else if (img == null) {
                            Text("Camera unavailable", style = WcType.bodySm, color = Color.White.copy(alpha = 0.7f))
                        }
                    }
                }
            }
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = { if (fullscreen) fullscreen = false else hangUpAndClose() },
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        if (fullscreen) {
            Box(Modifier.fillMaxWidth().fillMaxHeight().background(Color.Black)) {
                videoContent()
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = WcType.headlineSm, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    if (live) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF13A46D).copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF13A46D)))
                            Spacer(Modifier.width(6.dp))
                            Text("LIVE", style = WcType.label, color = Color(0xFF13A46D), maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable { muted = !muted },
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon(if (muted) "volume-off" else "volume-high", Color.White, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable { fullscreen = false },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.FullscreenExit, "Minimize", tint = Color.White, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(if (isDoorbell && (doorbellAlert || callAnswered)) Color(0xFFD93832) else Color.White.copy(alpha = 0.16f)).clickable { hangUpAndClose() },
                        contentAlignment = Alignment.Center,
                    ) { Icon(if (isDoorbell && (doorbellAlert || callAnswered)) Icons.Filled.CallEnd else Icons.Filled.Close, "Hang up", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = { hangUpAndClose() }),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .background(t.surface)
                        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
                ) {
                    Box(Modifier.align(Alignment.CenterHorizontally).width(36.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.inkDim.copy(alpha = 0.4f)))
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (doorbellAlert || (isDoorbell && callAnswered)) {
                            val badgeCol = if (callAnswered) Color(0xFF119B67) else WcTokens.Amber
                            Box(
                                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(badgeCol.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (callAnswered) Icon(Icons.Filled.Call, null, tint = badgeCol, modifier = Modifier.size(19.dp))
                                else MdiIcon("bell-ring", badgeCol, Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            if (isDoorbell && callAnswered) {
                                val mm = callElapsedSec / 60
                                val ss = callElapsedSec % 60
                                val talkTag = when {
                                    wantTwoWay && liveMicActive -> "LIVE TALK · %d:%02d".format(mm, ss)
                                    recordingVoice -> "SPEAKING · 0:%02d".format(recSecs)
                                    else -> "CONNECTED · %d:%02d".format(mm, ss)
                                }
                                Text(talkTag, style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = Color(0xFF119B67), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } else if (doorbellAlert) {
                                Text("DOORBELL RINGING", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = WcTokens.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        if (live) {
                            Row(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF13A46D).copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF13A46D)))
                                Spacer(Modifier.width(5.dp))
                                Text("LIVE", style = WcType.label.copy(fontSize = 10.sp), color = Color(0xFF13A46D), maxLines = 1, softWrap = false)
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable {
                                    interacted = true
                                    muted = !muted
                                },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon(if (muted) "volume-off" else "volume-high", t.ink, Modifier.size(18.dp)) }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { fullscreen = true },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Fullscreen, "Fullscreen", tint = t.ink, modifier = Modifier.size(20.dp)) }
                            Spacer(Modifier.width(6.dp))
                        }
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { hangUpAndClose() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                    }
                    Box(Modifier.padding(top = 14.dp).fillMaxWidth().aspectRatio(16f / 9).clip(RoundedCornerShape(16.dp))) {
                        videoContent()
                    }
                    if (isDoorbell) {
                        val talkActive = (wantTwoWay && liveMicActive) || recordingVoice
                        val talkCol = when {
                            recordingVoice -> t.alert
                            wantTwoWay && liveMicActive -> Color(0xFF119B67)
                            doorbellAlert && !callAnswered -> Color(0xFF119B67)
                            else -> t.accent
                        }
                        val talkLabel = when {
                            recordingVoice -> "Send Voice"
                            wantTwoWay && liveMicActive -> "Mute Mic"
                            wantTwoWay && !liveMicActive -> "Unmute Mic"
                            doorbellAlert && !callAnswered -> "Answer"
                            else -> "Talk"
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(18.dp))
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 1. Answer / Talk / Mute Mic
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(enabled = !sendingReply) { requestTalkWithPermission() }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.size(42.dp).clip(CircleShape).background(talkCol),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        when {
                                            recordingVoice -> Icons.Filled.Send
                                            wantTwoWay && !liveMicActive -> Icons.Filled.MicOff
                                            doorbellAlert && !callAnswered -> Icons.Filled.Call
                                            else -> Icons.Filled.Mic
                                        },
                                        talkLabel,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    talkLabel,
                                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (talkActive) talkCol else t.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // 2. Speaker Listen / Mute
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        interacted = true
                                        muted = !muted
                                    }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier
                                        .size(42.dp)
                                        .clip(CircleShape)
                                        .background(if (!muted) t.accent.copy(alpha = 0.18f) else t.surface)
                                        .border(1.dp, if (!muted) t.accent.copy(alpha = 0.45f) else t.border, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MdiIcon(if (muted) "volume-off" else "volume-high", if (!muted) t.accent else t.ink, Modifier.size(20.dp))
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    if (muted) "Listen" else "Audio On",
                                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (!muted) t.accent else t.inkMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // 3. Respond (Quick Replies / Custom Text)
                            if (onSendQuickReply != null || onSendVoiceReply != null) {
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable {
                                            interacted = true
                                            showRepliesPanel = !showRepliesPanel
                                        }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier
                                            .size(42.dp)
                                            .clip(CircleShape)
                                            .background(if (showRepliesPanel) t.accent.copy(alpha = 0.18f) else t.surface)
                                            .border(1.dp, if (showRepliesPanel) t.accent.copy(alpha = 0.45f) else t.border, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Filled.RecordVoiceOver, "Respond", tint = if (showRepliesPanel) t.accent else t.ink, modifier = Modifier.size(20.dp))
                                    }
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        "Respond",
                                        style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                        color = if (showRepliesPanel) t.accent else t.inkMuted,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            // 4. Hang Up / End Call
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { hangUpAndClose() }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.size(42.dp).clip(CircleShape).background(Color(0xFFD93832)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Filled.CallEnd, "Hang up", tint = Color.White, modifier = Modifier.size(20.dp))
                                }
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    if (doorbellAlert && !callAnswered) "Ignore" else "Hang Up",
                                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = Color(0xFFD93832),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        if (nvrClips.isNotEmpty()) CameraClipReviewStrip(events = nvrClips, isLiveMode = true, selectedEventId = null, onSelectLive = { live = true }, onSelectClip = { interacted = true }, modifier = Modifier.padding(top = 12.dp))
                        if (onDescribeWithAi != null) {
                            val gemmaCol = Color(0xFF7C3AED)
                            Spacer(Modifier.height(12.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(gemmaCol.copy(alpha = if (t.dark) 0.16f else 0.09f))
                                    .border(1.dp, gemmaCol.copy(alpha = 0.32f), RoundedCornerShape(14.dp))
                                    .clickable(enabled = !aiBusy) { runAiVision() }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.AutoAwesome, null, tint = gemmaCol, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        when {
                                            aiBusy -> "Gemma is analyzing this snapshot…"
                                            aiSummary != null -> "On-Device Gemma Vision"
                                            else -> "Describe scene with On-Device Gemma"
                                        },
                                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                        color = gemmaCol,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (aiSummary != null && !aiBusy) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("Re-scan", style = WcType.label.copy(fontSize = 10.5.sp), color = gemmaCol, maxLines = 1, softWrap = false)
                                    }
                                }
                                aiSummary?.let { desc ->
                                    Spacer(Modifier.height(5.dp))
                                    Text(desc, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.ink)
                                }
                                aiError?.let { err ->
                                    Spacer(Modifier.height(4.dp))
                                    Text(err, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
                                }
                                if (onAskWithAi != null && !aiBusy) {
                                    Spacer(Modifier.height(8.dp))
                                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Any parcels?", "Gate/door open?", "Who is there?").forEach { q ->
                                            Text(
                                                q,
                                                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
                                                color = gemmaCol,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(50))
                                                    .background(t.surface)
                                                    .border(1.dp, gemmaCol.copy(alpha = 0.25f), RoundedCornerShape(50))
                                                    .clickable { runAiVision(q) }
                                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val hasLock = doorLocked != null && onDoorLockToggle != null
                        val hasPorch = porchLight != null && onPorchLightToggle != null
                        if (hasLock || hasPorch) {
                            Row(
                                Modifier.padding(top = 14.dp).fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (hasLock) {
                                    val locked = doorLocked!!
                                    val lockCol = if (locked) Color(0xFF119B67) else WcTokens.Amber
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(t.sunken)
                                            .border(1.dp, t.border, RoundedCornerShape(16.dp))
                                            .clickable {
                                                interacted = true
                                                onDoorLockToggle!!(!locked)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(lockCol.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) { MdiIcon(if (locked) "lock" else "lock-open-variant", lockCol, Modifier.size(18.dp)) }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text("Front door", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (locked) "Locked · tap unlock" else "Unlocked · tap lock", style = WcType.label.copy(fontSize = 10.5.sp), color = lockCol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                if (hasPorch) {
                                    val lit = porchLight!!.on
                                    val lightCol = if (lit) WcTokens.Amber else t.inkMuted
                                    Row(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (lit) WcTokens.Amber.copy(alpha = 0.14f) else t.sunken)
                                            .border(1.dp, if (lit) WcTokens.Amber.copy(alpha = 0.35f) else t.border, RoundedCornerShape(16.dp))
                                            .clickable {
                                                interacted = true
                                                onPorchLightToggle!!()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 11.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(lightCol.copy(alpha = 0.16f)),
                                            contentAlignment = Alignment.Center,
                                        ) { Icon(Icons.Filled.Lightbulb, null, tint = lightCol, modifier = Modifier.size(18.dp)) }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(porchLight.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (lit) "On · tap off" else "Off · tap on", style = WcType.label.copy(fontSize = 10.5.sp), color = lightCol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }

                        if (isDoorbell && showRepliesPanel && (onSendQuickReply != null || onSendVoiceReply != null)) {
                            Spacer(Modifier.height(14.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.RecordVoiceOver, null, tint = t.accent, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    replyTargetLabel?.let { "QUICK REPLY · $it" }?.uppercase() ?: "QUICK REPLY",
                                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (onEditDoorbellSettings != null) {
                                    Box(
                                        Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable {
                                            interacted = true
                                            onEditDoorbellSettings()
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Filled.Tune, "Configure replies", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
                                }
                            }
                            if (quickReplies.isNotEmpty() && onSendQuickReply != null) {
                                Spacer(Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    quickReplies.forEach { phrase ->
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(t.sunken)
                                                .border(1.dp, t.border, RoundedCornerShape(50))
                                                .clickable(enabled = !sendingReply && !recordingVoice) { sendTextReply(phrase) }
                                                .padding(horizontal = 13.dp, vertical = 8.dp),
                                        ) {
                                            Text(phrase, style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = t.ink)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            if (recordingVoice) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(t.alert.copy(alpha = 0.14f))
                                        .border(1.dp, t.alert.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.size(30.dp).clip(CircleShape).background(t.surface).clickable {
                                            recordingVoice = false
                                            recorder.cancel()
                                        },
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Filled.Close, "Cancel", tint = t.inkMuted, modifier = Modifier.size(16.dp)) }
                                    Spacer(Modifier.width(10.dp))
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(t.alert))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Recording voice reply 0:%02d".format(recSecs), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Spacer(Modifier.width(8.dp))
                                    Row(
                                        Modifier.clip(RoundedCornerShape(50)).background(t.alert).clickable { stopAndSendVoiceNote() }.padding(horizontal = 12.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Filled.Send, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Send", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                                    }
                                }
                            } else {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(t.sunken)
                                            .border(1.dp, t.border, RoundedCornerShape(14.dp))
                                            .padding(horizontal = 13.dp, vertical = 11.dp),
                                    ) {
                                        if (customReply.isEmpty()) Text("Custom reply…", style = WcType.bodySm, color = t.inkDim)
                                        BasicTextField(
                                            value = customReply,
                                            onValueChange = { interacted = true; customReply = it.take(200) },
                                            textStyle = WcType.bodySm.copy(color = t.ink),
                                            cursorBrush = SolidColor(t.accent),
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                            keyboardActions = KeyboardActions(onSend = { sendTextReply(customReply) }),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (customReply.isNotBlank() && onSendQuickReply != null) {
                                        Box(
                                            Modifier.size(40.dp).clip(CircleShape).background(t.accent).clickable(enabled = !sendingReply) { sendTextReply(customReply) },
                                            contentAlignment = Alignment.Center,
                                        ) { Icon(Icons.Filled.Send, "Send", tint = Color.White, modifier = Modifier.size(18.dp)) }
                                    } else if (onSendVoiceReply != null) {
                                        Box(
                                            Modifier.size(40.dp).clip(CircleShape).background(t.accent).clickable(enabled = !sendingReply) {
                                                val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                                if (ok) startVoiceNote() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            },
                                            contentAlignment = Alignment.Center,
                                        ) { Icon(Icons.Filled.Mic, "Voice reply", tint = Color.White, modifier = Modifier.size(19.dp)) }
                                    }
                                }
                            }
                            if (sentFeedback != null) {
                                val (fbText, isErr) = sentFeedback!!
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (!isErr) {
                                        Icon(Icons.Filled.Check, null, tint = Color(0xFF119B67), modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        fbText,
                                        style = WcType.bodySm.copy(fontSize = 12.sp),
                                        color = if (isErr) t.alert else Color(0xFF119B67),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val BROADCAST_WS_REGEX = Regex("\\s+")

/** broadcast-card.js: a message said on every speaker (script.broadcast_message). */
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
                MdiIcon("bullhorn", if (msg.isEmpty()) t.inkMuted else Color.White, Modifier.size(20.dp)); Spacer(Modifier.width(6.dp)); Text(if (sending) "Sending…" else "Send", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (msg.isEmpty()) t.inkMuted else Color.White, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** Whether it is bedtime hours (9 pm – 5 am home time), driven by minute-aligned live clock. */
@Composable
fun isBedtimeNow(): Boolean = Instant.ofEpochMilli(clockMinute()).atZone(LocalHomeZone.current).hour !in 5..20

/** bedtime.js: at night (9 pm – 5 am), the checklist before bed: door, alarm, lights, what's playing, climate, blinds + 1-tap Lock Up & All Off sweep. */
@Composable
fun BedtimeCard(
    entities: Map<String, Entity>,
    lightIds: List<String>,
    onSweep: (() -> Unit)? = null,
    onTuckIn: (() -> Unit)? = null,
    onGo: (Tab) -> Unit,
) {
    val t = LocalWc.current
    if (!isBedtimeNow()) return
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    data class Item(val status: String, val icon: String, val text: String, val tab: Tab?)
    val bad = setOf("unavailable", "unknown")
    val items = buildList {
        com.houseconsole.app.core.EntityResolver.primaryLock(cfg, entities)?.takeIf { it.state !in bad }?.let { l -> val ok = l.state == "locked"; add(Item(if (ok) "ok" else "warn", if (ok) "lock" else "lock-open-variant", if (ok) "${l.name} locked" else "${l.name} unlocked", null)) }
        com.houseconsole.app.core.EntityResolver.primaryAlarm(entities)?.takeIf { it.state !in bad }?.let { a -> val armed = a.state.startsWith("armed"); val arming = a.state == "arming"
            add(Item(if (armed) "ok" else if (arming) "info" else "warn", "shield-home", if (armed) "Alarm armed" else if (arming) "Alarm arming" else "Alarm not armed", null)) }
        val lit = lightIds.mapNotNull { entities[it] }.filter { it.on }
        if (lightIds.isNotEmpty()) {
            if (lit.isEmpty()) add(Item("ok", "lightbulb-off-outline", "All lights off", Tab.Lights))
            else add(Item("warn", "lightbulb-on", "${lit.size} light${if (lit.size == 1) "" else "s"} on: ${lit.take(3).joinToString(", ") { it.name }}${if (lit.size > 3) " +${lit.size - 3} more" else ""}", Tab.Lights))
        }
        entities.values.filter { it.domain == "media_player" && it.state == "playing" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) }.map { it.name }.distinct().takeIf { it.isNotEmpty() }?.let { add(Item("warn", "television-play", "${it.joinToString(", ")} playing", Tab.Media)) }
        entities.values.count { it.domain == "climate" && it.state !in bad && it.state != "off" }.takeIf { it > 0 }?.let { add(Item("info", "air-conditioner", "$it heating/cooling running", Tab.Climate)) }
        entities.values.count { it.domain == "cover" && it.state in setOf("open", "opening") }.takeIf { it > 0 }?.let { add(Item("info", "blinds-open", "$it blind${if (it == 1) "" else "s"} open", Tab.Covers)) }
    }
    if (items.isEmpty()) return
    val warn = items.count { it.status == "warn" }
    WcCard(padding = 22.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("weather-night", Color(0xFF6366F1), Modifier.size(26.dp)); Spacer(Modifier.width(10.dp)); CardLabel("Bedtime", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(if (warn == 0) "Ready for bed" else "$warn to check", style = WcType.body.copy(fontWeight = FontWeight.Medium), color = if (warn == 0) Color(0xFF0E8256) else Color(0xFFC8740A), maxLines = 1, softWrap = false)
        }
        items.forEach { i ->
            Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).clickable(enabled = i.tab != null) { i.tab?.let(onGo) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon(i.icon, t.ink, Modifier.size(22.dp)); Spacer(Modifier.width(12.dp)); Text(i.text, style = WcType.body, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                MdiIcon(when (i.status) { "ok" -> "check-circle"; "warn" -> "alert-circle"; else -> "information" }, when (i.status) { "ok" -> Color(0xFF13A46D); "warn" -> Color(0xFFDF840C); else -> Color(0xFF1684C4) }, Modifier.size(22.dp))
            }
        }
        if (warn > 0 && (onSweep != null || onTuckIn != null)) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSweep != null) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF6366F1))
                            .clickable(onClick = onSweep)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Lock Up & All Off", style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (onTuckIn != null) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFFDF840C).copy(alpha = 0.16f))
                            .border(1.dp, Color(0xFFDF840C).copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                            .clickable(onClick = onTuckIn)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("House Tuck-In", style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFFC8740A), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}


