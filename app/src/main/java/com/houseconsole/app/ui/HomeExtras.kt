package com.houseconsole.app.ui

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.EventNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalLaundryService
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* -------------------------------------------------------------------------- */
/* 1.1 SCENES & QUICK ROUTINES CARD                                           */
/* -------------------------------------------------------------------------- */

fun discoverScenesAndScripts(entities: Map<String, Entity>): List<Entity> {
    val cfg = Endpoints.currentConfig()
    val excluded = cfg.entities.excludedEntities.toSet()
    val broadcast = cfg.entities.broadcastScript
    return entities.values
        .filter { e ->
            (e.domain == "scene" || e.domain == "script") &&
                e.available &&
                e.id !in excluded &&
                e.id != broadcast &&
                !e.id.startsWith("script.wall_console_") &&
                !e.id.endsWith("_restore") &&
                !e.id.endsWith("_snapshot")
        }
        .sortedWith(compareBy<Entity> { if (it.domain == "scene") 0 else 1 }.thenBy { it.name.lowercase() })
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun ScenesCard(
    entities: Map<String, Entity>,
    savedScenes: List<com.houseconsole.app.core.SavedScene> = emptyList(),
    onRunSavedScene: ((com.houseconsole.app.core.SavedScene) -> Unit)? = null,
    onManageSavedScene: ((com.houseconsole.app.core.SavedScene) -> Unit)? = null,
    onCaptureMood: (() -> Unit)? = null,
    onTrigger: (Entity) -> Unit,
) {
    val t = LocalWc.current
    val items = remember(entities) { discoverScenesAndScripts(entities) }
    if (items.isEmpty() && savedScenes.isEmpty() && onCaptureMood == null) return
    var triggeredId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(triggeredId) {
        if (triggeredId != null) {
            delay(1800)
            triggeredId = null
        }
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Text(
                "SCENES & MOODS",
                style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.2.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            if (onCaptureMood != null) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent.copy(alpha = 0.14f))
                        .border(1.dp, t.accent.copy(alpha = 0.30f), RoundedCornerShape(50))
                        .clickable(onClick = onCaptureMood)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("Save Mood", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                }
            } else {
                Text("${items.size + savedScenes.size}", style = WcType.label, color = t.inkDim, maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (savedScenes.isEmpty() && items.isEmpty()) {
            Text(
                "No scenes yet. Tap Save Mood to snapshot your current lights and blinds.",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
        } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            savedScenes.forEach { mood ->
                val key = "mood:${mood.id}"
                val justRan = triggeredId == key
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (justRan) Color(0xFF119B67).copy(alpha = 0.18f) else t.accent.copy(alpha = 0.10f))
                        .border(1.dp, if (justRan) Color(0xFF119B67).copy(alpha = 0.5f) else t.accent.copy(alpha = 0.28f), RoundedCornerShape(50))
                        .combinedClickable(
                            onClick = {
                                triggeredId = key
                                onRunSavedScene?.invoke(mood)
                            },
                            onLongClick = { onManageSavedScene?.invoke(mood) },
                        )
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (justRan) Icons.Filled.Check else moodIconVector(mood.icon),
                        null,
                        tint = if (justRan) Color(0xFF119B67) else t.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        mood.areaName?.let { "${mood.name} · $it" } ?: mood.name,
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            items.take(12).forEach { e ->
                val justRan = triggeredId == e.id
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (justRan) Color(0xFF119B67).copy(alpha = 0.18f) else t.sunken)
                        .border(1.dp, if (justRan) Color(0xFF119B67).copy(alpha = 0.5f) else t.border, RoundedCornerShape(50))
                        .clickable {
                            triggeredId = e.id
                            onTrigger(e)
                        }
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (justRan) Icons.Filled.Check else if (e.domain == "scene") Icons.Filled.AutoAwesome else Icons.Filled.PlayArrow,
                        null,
                        tint = if (justRan) Color(0xFF119B67) else t.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 1.2 ALARM CONTROL PANEL SHEET (WITH OPTIONAL PIN PAD)                      */
/* -------------------------------------------------------------------------- */

@Composable
fun AlarmPanelDialog(
    alarm: Entity,
    onAction: (service: String, code: String?) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val features = alarm.double("supported_features")?.toInt() ?: 0
    val codeFormat = alarm.str("code_format") // "number", "text", or null
    val needsNumericPin = codeFormat == "number"
    val needsTextCode = codeFormat == "text"
    var pin by remember(alarm.id) { mutableStateOf("") }

    val unavailable = !alarm.available
    val armed = alarm.state.startsWith("armed") || alarm.state == "triggered" || alarm.state == "arming"
    val statusColor = when {
        unavailable -> t.inkMuted
        alarm.state == "triggered" -> t.alert
        alarm.state == "arming" || alarm.state == "pending" -> WcTokens.Amber
        armed -> Color(0xFF2155DB)
        else -> Color(0xFF119B67)
    }

    val actions = buildList {
        add("alarm_disarm" to "Disarm")
        if (features == 0 || (features and 1) != 0) add("alarm_arm_home" to "Arm Home")
        if (features == 0 || (features and 2) != 0) add("alarm_arm_away" to "Arm Away")
        if ((features and 4) != 0) add("alarm_arm_night" to "Arm Night")
        if ((features and 32) != 0) add("alarm_arm_vacation" to "Vacation")
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClose).padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(statusColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Shield, null, tint = statusColor, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(alarm.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(alarm.state.replace('_', ' ').uppercase(), style = WcType.label.copy(fontWeight = FontWeight.Bold), color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                if (needsNumericPin) {
                    Spacer(Modifier.height(16.dp))
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp)).padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (pin.isEmpty()) "Enter PIN" else "•".repeat(pin.length),
                            style = WcType.headlineSm.copy(letterSpacing = if (pin.isEmpty()) 0.sp else 6.sp),
                            color = if (pin.isEmpty()) t.inkDim else t.ink,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("C", "0", "⌫"))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { key ->
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(t.sunken)
                                            .clickable {
                                                when (key) {
                                                    "C" -> pin = ""
                                                    "⌫" -> if (pin.isNotEmpty()) pin = pin.dropLast(1)
                                                    else -> if (pin.length < 8) pin += key
                                                }
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (key == "⌫") {
                                            Icon(Icons.Filled.Backspace, "Delete", tint = t.ink, modifier = Modifier.size(19.dp))
                                        } else {
                                            Text(key, style = WcType.body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (needsTextCode) {
                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it },
                        label = { Text("Alarm code") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                            autoCorrectEnabled = false,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.chunked(2).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEach { (service, label) ->
                                val isDisarm = service == "alarm_disarm"
                                val bg = if (isDisarm) Color(0xFF119B67) else t.accent
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (unavailable) t.sunken else bg)
                                        .clickable(enabled = !unavailable) {
                                            onAction(service, pin.takeIf { it.isNotBlank() })
                                            pin = ""
                                            onClose()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 13.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        label,
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (unavailable) t.inkMuted else Color.White,
                                        maxLines = 1,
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

/* -------------------------------------------------------------------------- */
/* 2.2 CUSTOMIZABLE OVERVIEW LAYOUT (PER-DEVICE)                              */
/* -------------------------------------------------------------------------- */

enum class OverviewCardCategory(val title: String) {
    CORE("Core Home"),
    INTEL("Intelligence"),
    LIVING("Family & Living"),
    MODES("Living Modes"),
}

data class OverviewCardDef(
    val key: String,
    val label: String,
    val icon: ImageVector = Icons.Filled.Dashboard,
    val conditional: Boolean = false,
    val category: OverviewCardCategory = OverviewCardCategory.CORE,
    val defaultWide: Boolean = false,
)

val DEFAULT_OVERVIEW_CARDS = listOf(
    OverviewCardDef("agenda", "Calendar Agenda", Icons.Filled.CalendarMonth, conditional = true, category = OverviewCardCategory.LIVING),
    OverviewCardDef("kid_routines", "Kids' Routines", Icons.Filled.School, conditional = true, category = OverviewCardCategory.MODES, defaultWide = true),
    OverviewCardDef("fridge_board", "Kitchen Fridge Board", Icons.Filled.StickyNote2, conditional = false, category = OverviewCardCategory.LIVING, defaultWide = true),
    OverviewCardDef("notes", "Family Notes", Icons.Filled.StickyNote2, conditional = false, category = OverviewCardCategory.LIVING),
    OverviewCardDef("bedtime", "Bedtime Checklist", Icons.Filled.Bedtime, conditional = true, category = OverviewCardCategory.INTEL),
    OverviewCardDef("predictive_actions", "Right Now Actions", Icons.Filled.AutoAwesome, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("life_modes", "Life-Event Modes", Icons.Filled.Tune, conditional = false, category = OverviewCardCategory.MODES, defaultWide = true),
    OverviewCardDef("care_home", "Care-Home Peace of Mind", Icons.Filled.Favorite, conditional = true, category = OverviewCardCategory.MODES, defaultWide = true),
    OverviewCardDef("pet_guardian", "Pet Thermal Guardian", Icons.Filled.Pets, conditional = true, category = OverviewCardCategory.MODES, defaultWide = true),
    OverviewCardDef("pass_baton", "Pass the Baton", Icons.Filled.Checklist, conditional = true, category = OverviewCardCategory.LIVING, defaultWide = true),
    OverviewCardDef("shared_appliances", "Shared Appliance Queue", Icons.Filled.LocalLaundryService, conditional = true, category = OverviewCardCategory.MODES, defaultWide = true),
    OverviewCardDef("day_plan", "Today's Plan", Icons.Filled.EventNote, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("one_button", "Quick Suggestion", Icons.Filled.AutoAwesome, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("now_feed", "Assistant Feed", Icons.Filled.AutoAwesome, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("promises", "Active Promises & Holds", Icons.Filled.Schedule, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("notifications", "HA Notifications", Icons.Filled.Notifications, conditional = true, category = OverviewCardCategory.INTEL, defaultWide = true),
    OverviewCardDef("favorites", "Pinned Favorites", Icons.Filled.Star, conditional = false, category = OverviewCardCategory.CORE, defaultWide = true),
    OverviewCardDef("now_playing", "Now Playing", Icons.Filled.MusicNote, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("presence", "Who's Home", Icons.Filled.Group, conditional = true, category = OverviewCardCategory.LIVING),
    OverviewCardDef("scenes", "Scenes & Moods", Icons.Filled.Palette, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("thermal_advice", "Solar Thermal Advice", Icons.Filled.WbSunny, conditional = true, category = OverviewCardCategory.INTEL),
    OverviewCardDef("suggested", "Suggested Actions", Icons.Filled.Lightbulb, conditional = true, category = OverviewCardCategory.INTEL),
    OverviewCardDef("right_now", "Right Now Summary", Icons.Filled.Dashboard, conditional = false, category = OverviewCardCategory.CORE),
    OverviewCardDef("power", "Energy & Solar", Icons.Filled.Bolt, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("payback_receipt", "Weekly Solar Payback", Icons.Filled.Bolt, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("while_you_were_out", "While You Were Out", Icons.Filled.Schedule, conditional = true, category = OverviewCardCategory.INTEL),
    OverviewCardDef("care_heirloom", "Care Circle & Hearth", Icons.Filled.Favorite, conditional = true, category = OverviewCardCategory.LIVING),
    OverviewCardDef("vehicle", "EV / Vehicle", Icons.Filled.ElectricCar, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("parking", "Parking Watch", Icons.Filled.DirectionsCar, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("air", "Air Quality", Icons.Filled.Air, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("security", "Security & Cameras", Icons.Filled.Shield, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("snapshots", "Doorbell Snapshots", Icons.Filled.PhotoCamera, conditional = true, category = OverviewCardCategory.CORE),
    OverviewCardDef("broadcast", "Intercom & Broadcast", Icons.Filled.Campaign, conditional = false, category = OverviewCardCategory.LIVING),
)

val DEFAULT_WIDE_OVERVIEW_CARDS: Set<String> = DEFAULT_OVERVIEW_CARDS
    .filter { it.defaultWide }
    .map { it.key }
    .toSet()

/**
 * Cards tucked away by default on brand-new installs so first load stays calm (~12 focused cards).
 * Existing installs with a saved `hidden` set keep their exact customized layout unchanged.
 */
val DEFAULT_HIDDEN_OVERVIEW_CARDS: Set<String> = setOf(
    "presence",
    "care_home",
    "pet_guardian",
    "pass_baton",
    "day_plan",
    "one_button",
    "now_feed",
    "promises",
    "notifications",
    "thermal_advice",
    "suggested",
    "parking",
    "air",
    "snapshots",
    "broadcast",
    "while_you_were_out",
    "care_heirloom",
)

/** Reorders [keys] by moving the item at [fromIndex] to [toIndex], returning an unchanged list if out of bounds. */
fun reorderOverviewKeys(keys: List<String>, fromIndex: Int, toIndex: Int): List<String> {
    if (fromIndex == toIndex || fromIndex !in keys.indices || toIndex !in keys.indices) return keys
    val mutable = keys.toMutableList()
    val moved = mutable.removeAt(fromIndex)
    mutable.add(toIndex, moved)
    return mutable
}

data class OverviewLayout(
    val order: List<String> = DEFAULT_OVERVIEW_CARDS.map { it.key },
    val hidden: Set<String> = emptySet(),
    val autoReorderWhenAway: Boolean = true,
    val wideCards: Set<String> = DEFAULT_WIDE_OVERVIEW_CARDS,
) {
    fun orderedKeys(): List<String> {
        val known = DEFAULT_OVERVIEW_CARDS.map { it.key }
        val knownSet = known.toSet()
        val seen = LinkedHashSet<String>(known.size)
        order.forEach { if (it in knownSet) seen += it }
        known.forEach { seen += it }
        return seen.toList()
    }

    fun visibleKeys(): List<String> = orderedKeys().filterNot { it in hidden }

    fun isWide(key: String): Boolean = key in wideCards
}

class OverviewLayoutStore(context: Context) {
    private val prefs = context.getSharedPreferences("overview_layout", Context.MODE_PRIVATE)

    fun load(): OverviewLayout {
        val order = prefs.getString("order", null)?.split(',')?.map { it.trim() }?.filter { it.isNotBlank() }
            ?: DEFAULT_OVERVIEW_CARDS.map { it.key }
        val hidden = if (prefs.contains("hidden")) {
            prefs.getStringSet("hidden", emptySet()).orEmpty()
        } else {
            DEFAULT_HIDDEN_OVERVIEW_CARDS
        }
        val autoAway = prefs.getBoolean("auto_away", true)
        val wide = if (prefs.contains("wide_cards")) {
            prefs.getStringSet("wide_cards", emptySet()).orEmpty()
        } else {
            DEFAULT_WIDE_OVERVIEW_CARDS
        }
        return OverviewLayout(order = order, hidden = hidden, autoReorderWhenAway = autoAway, wideCards = wide)
    }

    fun save(layout: OverviewLayout) {
        prefs.edit {
            putString("order", layout.orderedKeys().joinToString(","))
            putStringSet("hidden", layout.hidden)
            putBoolean("auto_away", layout.autoReorderWhenAway)
            putStringSet("wide_cards", layout.wideCards)
        }
    }
}

@Composable
fun OverviewCustomizeDialog(
    initial: OverviewLayout,
    activeKeys: Set<String> = emptySet(),
    showAwayToggle: Boolean = true,
    onSave: (OverviewLayout) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rowStepPx = with(density) { 60.dp.toPx() }
    val listState = rememberLazyListState()

    var order by remember(initial) { mutableStateOf(initial.orderedKeys()) }
    var hidden by remember(initial) { mutableStateOf(initial.hidden) }
    var wideCards by remember(initial) { mutableStateOf(initial.wideCards) }
    var autoAway by remember(initial) { mutableStateOf(initial.autoReorderWhenAway) }
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    val defsByKey = remember { DEFAULT_OVERVIEW_CARDS.associateBy { it.key } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Customize Overview", style = WcType.headlineSm, color = t.ink)
                        val shownCount = order.count { it !in hidden }
                        Text(
                            "Drag handles or use arrows to reorder cards on this device ($shownCount/${order.size} enabled)",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                        )
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                if (showAwayToggle) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Auto-prioritize by context & time of day",
                                style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                                color = t.ink,
                            )
                            Text(
                                "Float morning, solar, bedtime & away cards automatically",
                                style = WcType.label.copy(fontSize = 10.sp),
                                color = t.inkMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = autoAway,
                            onCheckedChange = { autoAway = it },
                            modifier = Modifier.scale(0.82f),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(order, key = { _, k -> k }) { idx, key ->
                        val def = defsByKey[key]
                        val visible = key !in hidden
                        val isActiveNow = key in activeKeys
                        val isDragging = draggingKey == key
                        val canUp = idx > 0
                        val canDown = idx < order.lastIndex

                        Row(
                            Modifier
                                .zIndex(if (isDragging) 2f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else 0f
                                    scaleX = if (isDragging) 1.02f else 1f
                                    scaleY = if (isDragging) 1.02f else 1f
                                }
                                .fillMaxWidth()
                                .then(if (isDragging) Modifier.shadow(10.dp, RoundedCornerShape(14.dp)) else Modifier)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isDragging) t.surface else t.sunken)
                                .border(
                                    width = if (isDragging) 1.5.dp else 1.dp,
                                    color = if (isDragging) t.accent else Color.Transparent,
                                    shape = RoundedCornerShape(14.dp),
                                )
                                .alpha(if (visible || isDragging) 1f else 0.52f)
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .pointerInput(key) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                draggingKey = key
                                                dragOffsetY = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragEnd = {
                                                draggingKey = null
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                draggingKey = null
                                                dragOffsetY = 0f
                                            },
                                            onVerticalDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount
                                                val curIdx = order.indexOf(key)
                                                if (curIdx >= 0) {
                                                    if (dragOffsetY > rowStepPx * 0.6f && curIdx < order.lastIndex) {
                                                        order = reorderOverviewKeys(order, curIdx, curIdx + 1)
                                                        dragOffsetY -= rowStepPx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    } else if (dragOffsetY < -rowStepPx * 0.6f && curIdx > 0) {
                                                        order = reorderOverviewKeys(order, curIdx, curIdx - 1)
                                                        dragOffsetY += rowStepPx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.DragHandle,
                                    contentDescription = "Drag ${def?.label ?: key}",
                                    tint = if (isDragging) t.accent else t.inkMuted,
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isDragging) t.accent.copy(alpha = 0.14f) else t.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    def?.icon ?: Icons.Filled.Dashboard,
                                    contentDescription = null,
                                    tint = if (isDragging) t.accent else if (visible) t.ink else t.inkMuted,
                                    modifier = Modifier.size(17.dp),
                                )
                            }

                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    def?.label ?: key,
                                    style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                                    color = if (visible) t.ink else t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val hint = when {
                                    !visible -> "Hidden on this device"
                                    isActiveNow -> "Visible now"
                                    def?.conditional == true -> "Shows when active"
                                    else -> "Always shown"
                                }
                                Text(
                                    hint,
                                    style = WcType.label.copy(fontSize = 9.5.sp),
                                    color = if (visible && isActiveNow) t.accent2 else t.inkDim,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(Modifier.width(6.dp))
                            val cardIsWide = key in wideCards
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (cardIsWide) t.accent.copy(alpha = 0.14f) else t.surface)
                                    .border(1.dp, if (cardIsWide) t.accent.copy(alpha = 0.35f) else t.border, RoundedCornerShape(8.dp))
                                    .clickable { wideCards = if (cardIsWide) wideCards - key else wideCards + key }
                                    .padding(horizontal = 7.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    if (cardIsWide) "Wide" else "1x",
                                    style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (cardIsWide) t.accent else t.inkMuted,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .width(38.dp)
                                    .height(22.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (visible) t.accent else t.border)
                                    .clickable { hidden = if (visible) hidden + key else hidden - key }
                                    .padding(2.dp),
                                contentAlignment = if (visible) Alignment.CenterEnd else Alignment.CenterStart,
                            ) {
                                Box(Modifier.size(18.dp).clip(CircleShape).background(Color.White))
                            }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (canUp) t.surface else Color.Transparent)
                                    .border(1.dp, if (canUp) t.border else Color.Transparent, RoundedCornerShape(8.dp))
                                    .clickable(enabled = canUp) {
                                        order = reorderOverviewKeys(order, idx, idx - 1)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.ArrowUpward,
                                    "Move ${def?.label ?: key} up",
                                    tint = if (canUp) t.ink else t.inkDim.copy(alpha = 0.3f),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (canDown) t.surface else Color.Transparent)
                                    .border(1.dp, if (canDown) t.border else Color.Transparent, RoundedCornerShape(8.dp))
                                    .clickable(enabled = canDown) {
                                        order = reorderOverviewKeys(order, idx, idx + 1)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.ArrowDownward,
                                    "Move ${def?.label ?: key} down",
                                    tint = if (canDown) t.ink else t.inkDim.copy(alpha = 0.3f),
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { order = DEFAULT_OVERVIEW_CARDS.map { it.key }; hidden = DEFAULT_HIDDEN_OVERVIEW_CARDS; wideCards = DEFAULT_WIDE_OVERVIEW_CARDS; autoAway = true }) { Text("Reset") }
                    Row {
                        TextButton(onClick = onClose) { Text("Cancel") }
                            TextButton(onClick = { onSave(OverviewLayout(order = order, hidden = hidden, autoReorderWhenAway = autoAway, wideCards = wideCards)); onClose() }) { Text("Save", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 2.1 PINNED FAVORITES STRIP ON OVERVIEW                                     */
/* -------------------------------------------------------------------------- */

private val FAVORITE_DOMAINS = setOf("light", "switch", "lock", "cover", "scene", "script", "climate", "fan", "camera", "input_boolean")

@Composable
fun PinnedFavoritesStrip(
    pinnedIds: List<String>,
    entities: Map<String, Entity>,
    onToggle: (Entity) -> Unit,
    onRunSceneOrScript: (Entity) -> Unit,
    onToggleLock: (Entity) -> Unit,
    onOpenClimate: (String) -> Unit,
    onOpenCover: (String) -> Unit,
    onOpenCamera: (String, String) -> Unit,
    onSavePinned: (List<String>) -> Unit,
) {
    val t = LocalWc.current
    var editing by remember { mutableStateOf(false) }
    val pinned = remember(pinnedIds, entities) { pinnedIds.mapNotNull { entities[it] } }

    Row(
        Modifier.rise().fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        pinned.forEach { e ->
            val active = when (e.domain) {
                "lock" -> e.state == "locked"
                "cover" -> e.state in setOf("open", "opening")
                "climate" -> e.state != "off" && e.available
                else -> e.on
            }
            val accent = when (e.domain) {
                "lock" -> if (active) Color(0xFF119B67) else WcTokens.Amber
                "scene", "script" -> t.accent
                "climate" -> if (active) Color(0xFF1684C4) else t.inkMuted
                else -> if (active) WcTokens.Amber else t.inkMuted
            }
            val mdi = when (e.domain) {
                "light" -> if (active) "lightbulb-on" else "lightbulb-outline"
                "lock" -> if (active) "lock" else "lock-open-variant"
                "cover" -> if (active) "blinds-open" else "blinds"
                "scene" -> "auto-fix"
                "script" -> "play"
                "climate" -> "thermostat"
                "fan" -> "fan"
                "camera" -> "cctv"
                else -> "power"
            }
            val sub = when (e.domain) {
                "lock" -> if (active) "Hold · Locked" else "Unlocked"
                "cover" -> e.state.replaceFirstChar { it.uppercase() }
                "scene", "script" -> "Run"
                "climate" -> e.double("current_temperature")?.let { "${it.toInt()}°" } ?: e.state
                "camera" -> "Live"
                else -> if (active) "On" else "Off"
            }

            val lockedDoor = e.domain == "lock" && active
            Row(
                Modifier
                    .widthIn(max = 220.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (active && e.domain !in setOf("scene", "script", "camera")) accent.copy(alpha = if (t.dark) 0.22f else 0.14f) else t.surface)
                    .border(
                        1.dp,
                        if (active && e.domain !in setOf("scene", "script", "camera")) accent.copy(alpha = 0.45f) else t.border,
                        RoundedCornerShape(50),
                    )
                    .combinedClickable(
                        onClick = {
                            when (e.domain) {
                                "scene", "script" -> onRunSceneOrScript(e)
                                "lock" -> if (!lockedDoor) onToggleLock(e)
                                "climate" -> onOpenClimate(e.id)
                                "cover" -> onOpenCover(e.id)
                                "camera" -> onOpenCamera(e.name, e.id)
                                else -> onToggle(e)
                            }
                        },
                        onLongClick = if (lockedDoor) { { onToggleLock(e) } } else null,
                    )
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(mdi, accent, Modifier.size(16.dp))
                Spacer(Modifier.width(7.dp))
                Text(
                    e.name,
                    style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Text(sub, style = WcType.bodySm.copy(fontSize = 11.sp), color = if (active) accent else t.inkDim, maxLines = 1, softWrap = false)
            }
        }

        // Compact Pin / Edit chip
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(t.sunken)
                .border(1.dp, t.border, RoundedCornerShape(50))
                .clickable { editing = true }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, "Pin controls", tint = t.inkMuted, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                if (pinned.isEmpty()) "Pin quick controls" else "Edit",
                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                color = t.inkMuted,
                maxLines = 1,
                softWrap = false,
            )
        }
    }

    if (editing) {
        PinnedFavoritesDialog(
            initialIds = pinnedIds,
            entities = entities,
            onSave = { onSavePinned(it); editing = false },
            onClose = { editing = false },
        )
    }
}

@Composable
private fun PinnedFavoritesDialog(
    initialIds: List<String>,
    entities: Map<String, Entity>,
    onSave: (List<String>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var selected by remember(initialIds) { mutableStateOf(initialIds) }
    var query by remember { mutableStateOf("") }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(query) { listState.scrollToItem(0) }

    val candidates = remember(entities, query, selected) {
        val q = query.trim().lowercase()
        entities.values
            .asSequence()
            .filter { it.domain in FAVORITE_DOMAINS && !it.id.endsWith("_restore") && !it.id.endsWith("_snapshot") }
            .filter { q.isEmpty() || q in it.name.lowercase() || q in it.id.lowercase() }
            .sortedWith(compareByDescending<Entity> { it.id in selected }.thenBy { it.name.lowercase() })
            .take(120)
            .toList()
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pin quick controls", style = WcType.headlineSm, color = t.ink)
                        Text("${selected.size} pinned · synced across devices", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search lights, locks, blinds, scenes…", style = WcType.bodySm, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    singleLine = true,
                    textStyle = WcType.bodySm,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                if (candidates.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            if (query.isBlank()) "No controllable entities available to pin." else "No matching entities for \"$query\".",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                } else {
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(candidates, key = { it.id }) { e ->
                        val isSel = e.id in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isSel) t.accent.copy(alpha = 0.14f) else t.sunken)
                                .border(1.dp, if (isSel) t.accent else Color.Transparent, RoundedCornerShape(14.dp))
                                .clickable {
                                    selected = if (isSel) selected - e.id else (selected + e.id).take(12)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${e.domain} · ${e.id}", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (isSel) {
                                Spacer(Modifier.width(8.dp))
                                Icon(Icons.Filled.CheckCircle, "Pinned", tint = t.accent, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = { selected = emptyList() }) { Text("Clear") }
                    Row {
                        TextButton(onClick = onClose) { Text("Cancel") }
                        TextButton(onClick = { onSave(selected) }) { Text("Save (${selected.size})") }
                    }
                }
            }
        }
    }
}
