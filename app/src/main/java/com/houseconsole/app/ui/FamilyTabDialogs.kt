package com.houseconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FamilyAlertRule
import com.houseconsole.app.core.FamilyLocatorConfig
import com.houseconsole.app.core.FamilyPlace
import com.houseconsole.app.core.FamilyTagConfig
import com.houseconsole.app.family.DetectedTrip
import com.houseconsole.app.family.DrivingEventKind
import com.houseconsole.app.family.FamilyLocatorCore
import com.houseconsole.app.family.FamilyLocatorManager
import com.houseconsole.app.family.FamilyMemberStatus
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.family.GpsPoint
import com.houseconsole.app.family.LocalTrackerStatus
import com.houseconsole.app.family.MotionState
import com.houseconsole.app.family.PlaceSearchResult
import com.houseconsole.app.family.ResolvedPlace
import com.houseconsole.app.family.RoadEta
import com.houseconsole.app.family.TrackedTagStatus
import com.houseconsole.app.family.WeeklyDrivingReport
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun PauseLocationDialog(
    activePauseUntilMs: Long,
    onDismiss: () -> Unit,
    onSelectUntil: (Long) -> Unit,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val nowMs = System.currentTimeMillis()
    val tomorrow8AmMs = remember(nowMs, homeZone) {
        java.time.Instant.ofEpochMilli(nowMs)
            .atZone(homeZone)
            .toLocalDate()
            .plusDays(1)
            .atTime(8, 0)
            .atZone(homeZone)
            .toInstant()
            .toEpochMilli()
    }
    val options = listOf(
        "30 minutes" to (nowMs + 30 * 60_000L),
        "1 hour" to (nowMs + 60 * 60_000L),
        "2 hours" to (nowMs + 2 * 60 * 60_000L),
        "4 hours" to (nowMs + 4 * 60 * 60_000L),
        "Until tomorrow (8:00 AM)" to tomorrow8AmMs,
    )

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Pause My Location", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(
                "Hides your pin on the family map and pauses GPS updates from this phone until the timer expires.",
                style = WcType.bodySm.copy(fontSize = 12.sp),
                color = t.inkMuted,
            )
            options.forEach { (label, untilMs) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .clickable { onSelectUntil(untilMs) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("clock-outline", Color(0xFFDF840C), Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                    Text(
                        FamilyLocatorCore.formatPauseUntil(untilMs, nowMs),
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = t.inkDim,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (activePauseUntilMs > nowMs) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF119B67).copy(alpha = 0.16f))
                            .clickable { onSelectUntil(0L) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text("Resume Now", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFF119B67))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("Cancel", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        }
    }
}

/* ========================================================================== */
/* DIALOGS: ADD PLACE, ADD ALERT, ADD TAG                                     */
/* ========================================================================== */

@Composable
internal fun AddFamilyPlaceDialog(
    homeLat: Double?,
    homeLon: Double?,
    externalMapLookupsEnabled: Boolean,
    network: com.houseconsole.app.family.FamilyMapNetwork,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Double, String) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var latInput by remember(homeLat) { mutableStateOf(homeLat?.let { "%.5f".format(it) }.orEmpty()) }
    var lonInput by remember(homeLon) { mutableStateOf(homeLon?.let { "%.5f".format(it) }.orEmpty()) }
    var results by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var picked by remember { mutableStateOf<PlaceSearchResult?>(null) }
    var radius by remember { androidx.compose.runtime.mutableFloatStateOf(150f) }
    var icon by remember { mutableStateOf("map-marker") }
    var searching by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("Add Saved Place", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Place name (e.g. School, Office)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (externalMapLookupsEnabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search address") }, singleLine = true, modifier = Modifier.weight(1f))
                    ActionPillBtn("magnify", if (searching) "…" else "Find", filled = true, accent = t.accent) {
                        scope.launch { searching = true; results = network.searchPlaces(query, homeLat, homeLon); searching = false }
                    }
                }
                if (results.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.heightIn(max = 150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        results.take(4).forEach { r ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (picked == r) t.accent.copy(alpha = 0.16f) else t.sunken).clickable { picked = r; if (name.isBlank()) name = r.name }.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text(r.displayName, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                Text("Public address search is off in Privacy settings. Enter coordinates:", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = latInput, onValueChange = { latInput = it }, label = { Text("Lat") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = lonInput, onValueChange = { lonInput = it }, label = { Text("Lon") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Geofence radius: ${radius.roundToInt()} m", style = WcType.bodySm, color = t.inkMuted)
            Slider(value = radius, onValueChange = { radius = it }, valueRange = 75f..1000f)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("map-marker" to "Pin", "school" to "School", "briefcase" to "Work", "home" to "Home").forEach { (ic, lbl) -> MapOverlayPill(lbl, icon == ic, t.accent) { icon = ic } }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                val latVal = picked?.lat ?: if (!externalMapLookupsEnabled) latInput.trim().toDoubleOrNull() else null
                val lonVal = picked?.lon ?: if (!externalMapLookupsEnabled) lonInput.trim().toDoubleOrNull() else null
                val canSave = latVal != null && lonVal != null && name.isNotBlank()
                ActionPillBtn("check", "Save Place", filled = canSave, accent = Color(0xFF119B67)) { if (canSave) onSave(name.trim(), latVal!!, lonVal!!, radius.toDouble(), icon) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddFamilyAlertDialog(
    members: List<FamilyMemberStatus>,
    places: List<ResolvedPlace>,
    preselectedPersonId: String?,
    speedingThresholdKmh: Int,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (FamilyAlertRule) -> Unit,
) {
    val t = LocalWc.current
    var personId by remember { mutableStateOf(preselectedPersonId ?: members.firstOrNull()?.personId.orEmpty()) }
    var kind by remember { mutableStateOf("arrive") }
    var placeId by remember { mutableStateOf(places.firstOrNull()?.id.orEmpty()) }
    var byTime by remember { mutableStateOf("08:00") }
    var weekdays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5, 6, 7)) }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("New Family Alert", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            Text("WHO", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                members.forEach { m ->
                    MapOverlayPill(m.name.substringBefore(' '), personId == m.personId, t.accent) { personId = m.personId }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("TRIGGER", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "arrive" to "Arrives at",
                    "leave" to "Leaves",
                    "not_at_by" to "Not there by…",
                    "speeding" to "Speeding (${FamilyLocatorCore.formatSpeed(speedingThresholdKmh.toDouble(), imperial)})",
                ).forEach { (k, lbl) ->
                    MapOverlayPill(lbl, kind == k, t.accent) { kind = k }
                }
            }
            if (kind != "speeding" && places.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("PLACE", style = WcType.label, color = t.inkDim)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    places.forEach { pl ->
                        MapOverlayPill(pl.name, placeId == pl.id, Color(0xFF119B67)) { placeId = pl.id }
                    }
                }
            }
            if (kind == "not_at_by") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = byTime,
                    onValueChange = { byTime = it },
                    label = { Text("Deadline (24h HH:MM)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("DAYS", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S").forEach { (d, lbl) ->
                    val on = d in weekdays
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (on) t.accent else t.sunken)
                            .clickable { weekdays = if (on) weekdays - d else weekdays + d },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(lbl, style = WcType.label.copy(fontSize = 11.sp), color = if (on) Color.White else t.inkMuted)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                val chosenPlace = places.firstOrNull { it.id == placeId }
                val ready = personId.isNotBlank() && (kind == "speeding" || chosenPlace != null)
                ActionPillBtn("check", "Save Alert", filled = ready, accent = Color(0xFF119B67)) {
                    if (ready) {
                        onSave(
                            FamilyAlertRule(
                                id = "alert_${System.currentTimeMillis()}",
                                personEntityId = personId,
                                kind = kind,
                                placeId = chosenPlace?.id.orEmpty(),
                                placeName = chosenPlace?.name.orEmpty(),
                                byTimeHhMm = byTime.trim().ifBlank { "08:00" },
                                weekdays = weekdays.sorted(),
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AddFamilyTagDialog(
    trackers: List<Entity>,
    onDismiss: () -> Unit,
    onSave: (FamilyTagConfig) -> Unit,
) {
    val t = LocalWc.current
    var selected by remember { mutableStateOf(trackers.firstOrNull()) }
    var label by remember { mutableStateOf(trackers.firstOrNull()?.name.orEmpty()) }
    var icon by remember { mutableStateOf("tag-outline") }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("Add Tag or Tracker", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            if (trackers.isEmpty()) {
                Text("No additional GPS device_tracker entities available in Home Assistant.", style = WcType.bodySm, color = t.inkMuted)
            } else {
                Column(Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    trackers.take(8).forEach { tr ->
                        val sel = selected?.id == tr.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.16f) else t.sunken)
                                .clickable { selected = tr; label = tr.name }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(tr.name, style = WcType.bodySm, color = t.ink)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("tag-outline" to "Tag", "key-variant" to "Keys", "car-electric" to "Car", "briefcase" to "Bag").forEach { (ic, lbl) ->
                        MapOverlayPill(lbl, icon == ic, WcTokens.Amber) { icon = ic }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                if (selected != null) {
                    Spacer(Modifier.width(8.dp))
                    ActionPillBtn("check", "Add", filled = true, accent = Color(0xFF119B67)) {
                        val tr = selected ?: return@ActionPillBtn
                        onSave(FamilyTagConfig("tag_${System.currentTimeMillis()}", tr.id, label.trim().ifBlank { tr.name }, icon))
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* COMPACT SHARED UI HELPERS                                                  */
/* ========================================================================== */

@Composable
internal fun MapOverlayPill(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    val bg by animateColorAsState(if (active) accent else Color(0xD80B1220), label = "pill_bg")
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (active) Color.Transparent else Color(0x38FFFFFF), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun MapIconOverlayBtn(icon: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0xD80B1220))
            .border(1.dp, Color(0x38FFFFFF), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        MdiIcon(icon, Color.White, Modifier.size(16.dp))
    }
}

@Composable
internal fun ActionPillBtn(icon: String, label: String, filled: Boolean, accent: Color, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) accent else t.sunken)
            .border(1.dp, if (filled) Color.Transparent else accent.copy(alpha = 0.4f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = if (label.isBlank()) 9.dp else 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, if (filled) Color.White else accent, Modifier.size(14.dp))
        if (label.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = if (filled) Color.White else accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun MiniMetaChip(icon: String, label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MdiIcon(icon, color, Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun MiniStatTag(label: String, color: Color) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.sunken)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal fun formatWeekdays(days: List<Int>): String {
    if (days.sorted() == listOf(1, 2, 3, 4, 5)) return "Weekdays"
    if (days.sorted() == listOf(6, 7)) return "Weekends"
    val names = mapOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun")
    return days.sorted().mapNotNull { names[it] }.joinToString(", ")
}
