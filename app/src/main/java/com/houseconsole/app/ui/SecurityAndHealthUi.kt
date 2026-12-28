package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.houseconsole.app.assistant.EnergyScheduler
import com.houseconsole.app.assistant.HomeHealthScanner
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EnergyAutoJob
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

internal val SEC_EMERALD = Color(0xFF119B67)
internal val SEC_AMBER = Color(0xFFDF840C)
internal val SEC_RED = Color(0xFFD93832)
internal val SEC_INDIGO = Color(0xFF6366F1)

private val SEC_IGNORE_RE = Regex("\\b(?:hob|stove|oven|cooktop|microwave|fridge|freezer|dishwasher|washer|washing|dryer|vacuum|carpet|carbon|faceplate|joinery|cupboard|wardrobe|closet|cabinet|pantry|drawer|battery|tamper|linkquality|rssi|lqi|signal|update|firmware)\\b")
private val SEC_PERSON_RE = Regex("\\b(?:person|human|pedestrian|face\\s*detect\\w*|face\\s*recogn\\w*|known\\s*face)\\b")
private val SEC_VEHICLE_RE = Regex("\\b(?:vehicle|license\\s*plate|number\\s*plate|recognized\\s*plate|lpr|car\\s*detect\\w*|car\\s*motion)\\b")
private val SEC_PACKAGE_RE = Regex("\\b(?:package|parcel|delivery)\\b")
private val SEC_ANIMAL_RE = Regex("\\b(?:animal|wildlife|pet\\s*detect\\w*|dog\\s*detect\\w*|cat\\s*detect\\w*)\\b")
private val SEC_DOORBELL_RE = Regex("\\b(?:doorbell|door\\s*bell|door\\s*chime|visitor|ring\\s*button)\\b")
private val PERIMETER_DEVICE_CLASSES = setOf("door", "window", "garage_door", "opening")

/** True if the entity (or its parent device in HA) carries the Home Assistant `"security"` label. */
internal fun hasSecurityLabel(entityId: String, labelsOf: Map<String, Set<String>>): Boolean =
    labelsOf[entityId]?.any { it == "security" } == true

/**
 * Classifies an HA entity into a Security Timeline category ("Person", "Vehicle", "Package",
 * "Animal", "Doorbell", "Doors", "Locks") while avoiding false positives from appliances/EVs/substrings
 * (e.g. "Hob Plate 1", "Indicator", "Location", "Landing").
 * When [explicitlyLabeled] is true (tagged `"security"` in HA), perimeter doors/windows/motion are
 * also included under `"Doors"` / `"Motion"`.
 */
internal fun classifySecurityEventTag(
    e: Entity,
    config: AppConfig = AppConfig(),
    explicitlyLabeled: Boolean = false,
): String? {
    if (EntityResolver.isEvEntity(config, e.id)) return null
    if (e.domain == "lock") return "Locks"
    val low = "${e.id.substringAfter('.').replace('_', ' ').lowercase()} ${e.name.lowercase()}"
    if (!explicitlyLabeled && SEC_IGNORE_RE.containsMatchIn(low)) return null
    if (e.domain == "sensor") {
        return if (Regex("\\b(?:license\\s*plate|number\\s*plate|recognized\\s*plate|lpr)\\b").containsMatchIn(low)) "Vehicle" else null
    }
    if (e.domain == "cover" && explicitlyLabeled) return "Doors"
    if (e.domain !in setOf("binary_sensor", "event")) return null
    val dc = e.str("device_class")?.lowercase().orEmpty()
    return when {
        SEC_PERSON_RE.containsMatchIn(low) -> "Person"
        SEC_VEHICLE_RE.containsMatchIn(low) -> "Vehicle"
        SEC_PACKAGE_RE.containsMatchIn(low) -> "Package"
        SEC_ANIMAL_RE.containsMatchIn(low) -> "Animal"
        SEC_DOORBELL_RE.containsMatchIn(low) -> "Doorbell"
        explicitlyLabeled && dc in PERIMETER_DEVICE_CLASSES -> "Doors"
        explicitlyLabeled && dc in setOf("motion", "occupancy", "presence", "vibration", "sound") -> "Motion"
        else -> null
    }
}

/** Filters perimeter door/window sensors, honoring HA `"security"` labels when any are tagged. */
internal fun selectSecurityPerimeterSensors(
    entities: Map<String, Entity>,
    labelsOf: Map<String, Set<String>>,
    config: AppConfig = AppConfig(),
): Pair<List<Entity>, Boolean> {
    val hasAnySecurityTag = labelsOf.values.any { "security" in it }
    val candidates = entities.values.filter { e ->
        e.available && !EntityResolver.isEvEntity(config, e.id) &&
            (
                (e.domain == "binary_sensor" && e.str("device_class")?.lowercase() in PERIMETER_DEVICE_CLASSES) ||
                    (e.domain == "cover" && hasSecurityLabel(e.id, labelsOf))
                )
    }
    if (hasAnySecurityTag) {
        val tagged = candidates.filter { hasSecurityLabel(it.id, labelsOf) || EntityResolver.isGarageOrGateCover(it) }
        return tagged.distinctBy { it.id }.sortedBy { it.name.lowercase() } to true
    }
    val fallback = candidates.filter { e ->
        val low = "${e.id.substringAfter('.').replace('_', ' ').lowercase()} ${e.name.lowercase()}"
        !SEC_IGNORE_RE.containsMatchIn(low)
    }
    return fallback.sortedBy { it.name.lowercase() } to false
}

/* -------------------------------------------------------------------------- */
/* 3.1 — DEDICATED SECURITY & MULTI-CAMERA WALL TAB                           */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SecurityTab(
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    labelsOf: Map<String, Set<String>> = emptyMap(),
    config: AppConfig,
    ha: HaSocket,
    still: suspend (String) -> ByteArray,
    snapshots: List<ScrapbookEntry>,
    snapshotFile: (ScrapbookEntry) -> File,
    healthReport: HomeHealthScanner.HealthReport,
    vacationConfig: VacationConfig,
    vacationActive: Boolean,
    has3d: Boolean,
    onAlarmAction: (entityId: String, service: String, code: String?) -> Unit,
    onToggleLock: (Entity) -> Unit,
    onOpenCamera: (Entity) -> Unit,
    onToggleVacation: (Boolean) -> Unit,
    onOpenVacationSchedule: (() -> Unit)? = null,
    onOpenHealth: () -> Unit,
    onShowIn3d: (String, String?) -> Unit,
    onExplainEntity: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val areaNameById = remember(areas) { areas.associate { it.id to it.name } }
    val hasSecurityLabelInHa = remember(labelsOf) { labelsOf.values.any { "security" in it } }
    val alarm = remember(entities) { EntityResolver.primaryAlarm(entities) }
    val locks = remember(entities, config, labelsOf) {
        val allHouseLocks = EntityResolver.houseLocks(config, entities)
        val taggedLocks = allHouseLocks.filter { hasSecurityLabel(it.id, labelsOf) }
        (if (taggedLocks.isNotEmpty()) taggedLocks else allHouseLocks).sortedBy { it.name.lowercase() }
    }
    val (perimeterPool, perimeterFilteredByLabel) = remember(entities, labelsOf, config) {
        selectSecurityPerimeterSensors(entities, labelsOf, config)
    }
    val openPerimeter = remember(perimeterPool) {
        perimeterPool.filter { e ->
            if (e.domain == "cover") e.state in setOf("open", "opening") else e.on
        }
    }
    val cameras = remember(entities, labelsOf) {
        val allCams = entities.values.filter { it.domain == "camera" && it.available }
        val taggedCams = allCams.filter { hasSecurityLabel(it.id, labelsOf) }
        (if (taggedCams.isNotEmpty()) taggedCams else allCams).sortedBy { it.name.lowercase() }
    }
    var liveGrid by remember { mutableStateOf(false) }
    var alarmPin by remember { mutableStateOf("") }
    var eventFilter by remember { mutableStateOf("All") }

    // Detect AI camera detection sensors & HA "security"-labeled devices
    data class SecurityEvent(
        val id: String,
        val tsMs: Long,
        val tag: String, // "Person", "Vehicle", "Package", "Animal", "Doorbell", "Doors", "Motion", "Locks"
        val title: String,
        val detail: String,
        val areaId: String?,
        val filePath: String? = null,
    )

    val secEvents = remember(entities, snapshots, areaOf, areaNameById, config, labelsOf, hasSecurityLabelInHa) {
        val out = mutableListOf<SecurityEvent>()
        val nowSec = System.currentTimeMillis() / 1000.0
        for (e in entities.values) {
            if (!e.available || e.lastChanged <= 1_000_000_000.0) continue
            val ageH = (nowSec - e.lastChanged) / 3600.0
            if (ageH > 24.0) continue
            val labeled = hasSecurityLabel(e.id, labelsOf)
            // When user has tagged devices with "security" in Home Assistant, show only those tagged devices (plus house locks if none tagged)
            if (hasSecurityLabelInHa && !labeled) continue
            val tag = classifySecurityEventTag(e, config, explicitlyLabeled = labeled) ?: continue
            // Avoid clutter from quiet off sensors older than 6h (except doors/locks which always show last change)
            if (e.domain == "binary_sensor" && !e.on && tag !in setOf("Doors", "Locks") && ageH > 6.0) continue
            val aId = areaOf[e.id]
            val aName = aId?.let { areaNameById[it] }
            val stateDesc = when {
                e.domain == "lock" -> e.state.replaceFirstChar(Char::uppercase)
                e.domain == "cover" -> e.state.replaceFirstChar(Char::uppercase)
                tag == "Doors" -> if (e.on) "Open" else "Closed"
                e.domain == "event" -> e.str("event_type")?.replace('_', ' ')?.replaceFirstChar(Char::uppercase) ?: "Triggered"
                e.domain == "sensor" -> e.state
                e.on -> "Active now"
                else -> "Last triggered"
            }
            out += SecurityEvent(
                id = "ent:${e.id}",
                tsMs = (e.lastChanged * 1000.0).toLong(),
                tag = tag,
                title = e.name,
                detail = listOfNotNull(stateDesc, aName).joinToString(" · "),
                areaId = aId,
            )
        }
        snapshots.forEach { s ->
            val low = "${s.cameraName.lowercase()} ${s.label.lowercase()}"
            val tag = when {
                "doorbell" in low || "ring" in low -> "Doorbell"
                "person" in low -> "Person"
                "vehicle" in low || "car" in low -> "Vehicle"
                "package" in low -> "Package"
                else -> "Person"
            }
            out += SecurityEvent(
                id = "snap:${s.id}",
                tsMs = s.timestampMs,
                tag = tag,
                title = s.cameraName,
                detail = s.label.ifBlank { "Snapshot captured" },
                areaId = areaOf[s.cameraId],
                filePath = snapshotFile(s).absolutePath,
            )
        }
        out.sortedByDescending { it.tsMs }.take(40)
    }

    TabGrid(520.dp) {
        // Perimeter + Alarm + Health summary card
        item(span = FullLine) {
            WcCard(padding = 18.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val hasSecurityEntities = alarm != null || locks.isNotEmpty() || perimeterPool.isNotEmpty()
                    val unverifiedLocks = locks.count { !it.available || it.state in setOf("unavailable", "unknown") }
                    val unlockedLocks = locks.count { it.available && it.state != "locked" && it.state !in setOf("unavailable", "unknown") }
                    val allSecure = hasSecurityEntities && unverifiedLocks == 0 && unlockedLocks == 0 && openPerimeter.isEmpty()
                    val statusCol = if (alarm?.state == "triggered") SEC_RED else if (!hasSecurityEntities) t.inkMuted else if (allSecure) SEC_EMERALD else SEC_AMBER
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(statusCol.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Security, null, tint = statusCol, modifier = Modifier.size(21.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("SECURITY & PERIMETER", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = statusCol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val headline = when {
                            alarm?.state == "triggered" -> "Alarm triggered!"
                            !hasSecurityEntities -> "No security sensors configured"
                            allSecure -> "Perimeter secure"
                            else -> listOfNotNull(if (unlockedLocks > 0) "$unlockedLocks unlocked" else null, if (unverifiedLocks > 0) "$unverifiedLocks offline" else null, if (openPerimeter.isNotEmpty()) "${openPerimeter.size} open" else null).joinToString(" · ").ifBlank { "Check perimeter" }
                        }
                        Text(headline, style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    // Home Health quick badge (5.1)
                    val hCol = when { healthReport.score >= 85 -> SEC_EMERALD; healthReport.score >= 65 -> SEC_AMBER; else -> SEC_RED }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(hCol.copy(alpha = 0.14f))
                            .clickable(onClick = onOpenHealth)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.HealthAndSafety, null, tint = hCol, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Health ${healthReport.score}%", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = hCol, maxLines = 1, softWrap = false)
                    }
                }

                // Alarm controls if an alarm_control_panel exists
                if (alarm != null) {
                    Spacer(Modifier.height(12.dp))
                    val needsCode = alarm.str("code_format") != null
                    if (needsCode) {
                        OutlinedTextField(
                            value = alarmPin,
                            onValueChange = { alarmPin = it.filter(Char::isDigit).take(8) },
                            label = { Text("Alarm PIN (if required)") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val st = alarm.state.lowercase()
                        SecChip("Disarm", if (st == "disarmed") SEC_EMERALD else t.sunken, if (st == "disarmed") t.onAccent else t.ink, t.border) {
                            onAlarmAction(alarm.id, "alarm_disarm", alarmPin.takeIf { it.isNotBlank() }); alarmPin = ""
                        }
                        SecChip("Arm Home", if (st == "armed_home") SEC_INDIGO else t.sunken, if (st == "armed_home") t.onAccent else t.ink, t.border) {
                            onAlarmAction(alarm.id, "alarm_arm_home", alarmPin.takeIf { it.isNotBlank() }); alarmPin = ""
                        }
                        SecChip("Arm Away", if (st == "armed_away") SEC_AMBER else t.sunken, if (st == "armed_away") t.onAccent else t.ink, t.border) {
                            onAlarmAction(alarm.id, "alarm_arm_away", alarmPin.takeIf { it.isNotBlank() }); alarmPin = ""
                        }
                    }
                }

                // Locks + open perimeter sensors with 3D swoop
                if (locks.isNotEmpty() || openPerimeter.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        locks.forEach { l ->
                            val unverified = !l.available || l.state in setOf("unavailable", "unknown")
                            val locked = l.state == "locked" && !unverified
                            val chipBg = if (unverified) SEC_RED.copy(alpha = 0.14f) else if (locked) SEC_EMERALD.copy(alpha = 0.12f) else SEC_AMBER.copy(alpha = 0.16f)
                            val chipTint = if (unverified) SEC_RED else if (locked) SEC_EMERALD else SEC_AMBER
                            val stateText = if (unverified) "Offline" else if (locked) "Locked (hold to unlock)" else "Unlocked"
                            Row(
                                Modifier.clip(RoundedCornerShape(12.dp)).background(chipBg)
                                    .combinedClickable(onClick = { if (!locked && !unverified) onToggleLock(l) }, onLongClick = { if (locked) onToggleLock(l) })
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen, null, tint = chipTint, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("${l.name}: $stateText", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
                                if (onExplainEntity != null) {
                                    Spacer(Modifier.width(6.dp))
                                    Text("?", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = chipTint,
                                        modifier = Modifier.clip(CircleShape).background(chipTint.copy(alpha = 0.16f)).clickable { onExplainEntity(l.id) }.padding(horizontal = 6.dp, vertical = 2.dp))
                                }
                            }
                        }
                        openPerimeter.forEach { d ->
                            val aId = areaOf[d.id]
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(SEC_AMBER.copy(alpha = 0.14f))
                                    .then(if (has3d && aId != null) Modifier.clickable { onShowIn3d(aId, "${d.name} is open") } else Modifier)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${d.name} open${if (has3d && aId != null) " · 3D" else ""}", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = SEC_AMBER)
                            }
                        }
                    }
                }

                // HA "security" label filter status / tip
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (perimeterFilteredByLabel) SEC_EMERALD.copy(alpha = 0.10f) else t.sunken)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (perimeterFilteredByLabel) "✓ Filtered by Home Assistant label \"security\" (${perimeterPool.size} sensors)"
                        else "Tip: Tag devices with the \"security\" label in Home Assistant to show only those here.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = if (perimeterFilteredByLabel) SEC_EMERALD else t.inkMuted,
                    )
                }

                // Vacation Presence Simulator quick toggle (2.2)
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .let { mod -> if (onOpenVacationSchedule != null) mod.clickable(onClick = onOpenVacationSchedule) else mod }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Vacation presence simulator", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(
                            when {
                                vacationActive -> "Active — replaying natural evening lighting while away"
                                vacationConfig.enabled -> "Armed — will replay evening lights when everyone is away"
                                else -> "Auto-arms after ${vacationConfig.autoAfterHours}h away · tap to view schedule"
                            },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (vacationActive) SEC_EMERALD else t.inkMuted,
                        )
                    }
                    if (onOpenVacationSchedule != null) {
                        SecChip("Schedule", t.surface, t.ink, t.border, onOpenVacationSchedule)
                        Spacer(Modifier.width(8.dp))
                    }
                    Switch(checked = vacationConfig.enabled, onCheckedChange = onToggleVacation)
                }
            }
        }

        // Live 2x2 Camera Wall
        if (cameras.isNotEmpty()) {
            item(span = FullLine) {
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Videocam, null, tint = t.accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Camera wall (${cameras.size})", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Tap any camera for full-screen live view & controls", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        SecChip(if (liveGrid) "Live streams" else "Snapshots",
                            if (liveGrid) SEC_EMERALD.copy(alpha = 0.16f) else t.sunken,
                            if (liveGrid) SEC_EMERALD else t.ink,
                            t.border,
                        ) { liveGrid = !liveGrid }
                    }
                    Spacer(Modifier.height(12.dp))
                    val gridCams = cameras.take(4)
                    val rows = gridCams.chunked(2)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEachIndexed { rIdx, pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEachIndexed { cIdx, cam ->
                                    Box(Modifier.weight(1f)) {
                                        if (liveGrid) {
                                            CameraWallTile(
                                                cam = cam,
                                                ha = ha,
                                                still = still,
                                                startDelayMs = (rIdx * 2 + cIdx) * 600L,
                                                onClick = { onOpenCamera(cam) },
                                            )
                                        } else {
                                            CameraStillGridTile(cam, still) { onOpenCamera(cam) }
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }

        // Smart Event Timeline (Person / Vehicle / Package / Animal / Doorbell / Locks)
        item(span = FullLine) {
            val filtered = remember(secEvents, eventFilter) {
                if (eventFilter == "All") secEvents else secEvents.filter { it.tag == eventFilter }
            }
            WcCard(padding = 16.dp) {
                Text("Smart security events", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("All", "Doors", "Motion", "Person", "Vehicle", "Package", "Animal", "Doorbell", "Locks").forEach { tag ->
                        val sel = eventFilter == tag
                        SecChip(tag, if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) {
                            eventFilter = tag
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    Text("No recent ${eventFilter.lowercase()} detections in the last 24h.", style = WcType.bodySm, color = t.inkMuted)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        filtered.take(20).forEach { ev ->
                            val thumb = remember(ev.filePath) {
                                ev.filePath?.let { p ->
                                    runCatching { File(p).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }.getOrNull()
                                }
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(t.sunken)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (thumb != null) {
                                    Image(thumb, null, Modifier.size(52.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
                                    Spacer(Modifier.width(10.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(ev.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                        Spacer(Modifier.width(6.dp))
                                        Box(Modifier.clip(RoundedCornerShape(50)).background(SEC_INDIGO.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                            Text(ev.tag, style = WcType.label.copy(fontSize = 9.5.sp), color = SEC_INDIGO, maxLines = 1, softWrap = false)
                                        }
                                    }
                                    val homeZone = LocalHomeZone.current
                                    val secMeta = listOfNotNull(
                                        ev.detail.takeIf { it.isNotBlank() },
                                        formatSecClock(ev.tsMs, homeZone).takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (secMeta.isNotBlank()) {
                                        Text(secMeta, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (has3d && ev.areaId != null) {
                                    Spacer(Modifier.width(6.dp))
                                    SecChip("3D", t.accent.copy(alpha = 0.14f), t.accent, null) {
                                        onShowIn3d(ev.areaId, "${ev.tag}: ${ev.title}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SecChip(text: String, bg: Color, fg: Color, border: Color?, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

internal fun formatSecClock(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs <= 0L) return ""
    val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
    return DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).format(zdt).lowercase()
}
