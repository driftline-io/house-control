package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AccessAccountOption
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.core.UserAccessPolicy
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.SpaceMigration

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UserAccessPolicyDialog(
    account: AccessAccountOption,
    existing: UserAccessPolicy?,
    allAreas: List<Area>,
    allEntities: Map<String, Entity>,
    areaOf: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (UserAccessPolicy?) -> Unit,
) {
    val t = LocalWc.current
    var enabled by remember(existing) { mutableStateOf(existing?.enabled ?: true) }
    var selectedTabs by remember(existing) {
        mutableStateOf(
            existing?.allowedTabs?.mapNotNull { SpaceMigration.migrateTabKey(it) }?.toSet()
                ?: setOf(Tab.Areas.name, Tab.Family.name),
        )
    }
    var selectedSubViews by remember(existing) {
        mutableStateOf(
            if (existing == null) {
                setOf(
                    SpaceMigration.SUBVIEW_ROOMS,
                    SpaceMigration.SUBVIEW_LIGHTS,
                    SpaceMigration.SUBVIEW_COVERS,
                    SpaceMigration.SUBVIEW_CLIMATE,
                    SpaceMigration.SUBVIEW_FAMILY,
                    SpaceMigration.SUBVIEW_CALENDAR,
                )
            } else {
                UserAccessControl.allowedSubViews(existing)
            },
        )
    }
    var selectedAreas by remember(existing) { mutableStateOf(existing?.allowedAreaIds?.toSet() ?: emptySet()) }
    var uiMode by remember(existing) { mutableStateOf(existing?.uiMode.orEmpty()) }
    var hideExactGps by remember(existing) { mutableStateOf(existing?.hideExactGps ?: false) }
    val selectedEntitiesByArea = remember(existing) {
        mutableStateMapOf<String, Set<String>>().apply {
            existing?.allowedEntitiesByArea?.forEach { (aid, ids) -> if (ids.isNotEmpty()) put(aid, ids.toSet()) }
        }
    }
    val expandedAreas = remember { mutableStateMapOf<String, Boolean>() }
    val sortedAreas = remember(allAreas) { allAreas.sortedBy { it.name.lowercase() } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Access for ${account.displayName}", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        if (enabled) "Restricted to selected tabs, areas & devices" else "Policy paused — user has full access",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent))
            }

            Spacer(Modifier.height(12.dp))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("QUICK PRESETS", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PresetChip("Room + Calendar + Family") {
                            enabled = true; selectedTabs = setOf(Tab.Areas.name, Tab.Family.name)
                            selectedSubViews = setOf("rooms", "lights", "covers", "climate", "family", "calendar")
                        }
                        PresetChip("Room Only") {
                            enabled = true; selectedTabs = setOf(Tab.Areas.name)
                            selectedSubViews = setOf("rooms", "lights", "covers", "climate")
                        }
                        PresetChip("Share-House Roommate") {
                            enabled = true; hideExactGps = true
                            selectedTabs = setOf(Tab.Overview.name, Tab.Areas.name, Tab.Family.name)
                            selectedSubViews = setOf("overview", "lights", "climate", "family")
                        }
                        PresetChip("Senior Large UI") { enabled = true; uiMode = AppConfig.UI_MODE_SENIOR }
                        PresetChip("All Spaces") { selectedTabs = emptySet(); selectedSubViews = emptySet(); uiMode = ""; hideExactGps = false }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("INTERFACE MODE & LOCATION PRIVACY", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("" to "Device Default", AppConfig.UI_MODE_SIMPLE to "Simple Companion", AppConfig.UI_MODE_SENIOR to "Senior Large").forEach { (modeId, label) ->
                            val sel = uiMode == modeId
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken)
                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable { uiMode = modeId }.padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) t.onAccent else t.ink)
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken)
                            .border(1.dp, if (hideExactGps) t.accent.copy(alpha = 0.4f) else t.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .clickable { hideExactGps = !hideExactGps }.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Hide exact GPS coordinates (Home / Away only)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Ideal for share-houses & granny flats — hides live map pins and street addresses.", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                        }
                        Switch(checked = hideExactGps, onCheckedChange = { hideExactGps = it }, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent))
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("ALLOWED SPACES", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                        Text(if (selectedTabs.isEmpty()) "All spaces" else "${selectedTabs.size} selected", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (selectedTabs.isEmpty()) t.inkDim else t.accent)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tab.entries.forEach { tab ->
                            val active = tab.name in selectedTabs
                            Row(
                                Modifier.clip(RoundedCornerShape(50)).background(if (active) t.accent else t.sunken)
                                    .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable {
                                        val spaceSubs = SpaceMigration.SUBVIEWS_BY_SPACE[tab.name].orEmpty()
                                        if (active) {
                                            selectedTabs = selectedTabs - tab.name
                                            selectedSubViews = selectedSubViews - spaceSubs.toSet()
                                        } else {
                                            selectedTabs = selectedTabs + tab.name
                                            val defaultAdd = spaceSubs.filterNot { it == SpaceMigration.SUBVIEW_NETWORK }.ifEmpty { spaceSubs }
                                            selectedSubViews = selectedSubViews + defaultAdd
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MdiIcon(tab.mdi, if (active) t.onAccent else t.inkMuted, Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(tab.label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (active) t.onAccent else t.ink)
                            }
                        }
                    }
                    val subOptions = selectedTabs
                        .filter { (SpaceMigration.SUBVIEWS_BY_SPACE[it]?.size ?: 0) > 1 }
                        .flatMap { space -> SpaceMigration.SUBVIEWS_BY_SPACE[space].orEmpty().map { space to it } }
                        .filter { it.second != "overview" }
                    if (subOptions.isNotEmpty()) {
                        Text("SUB-VIEW PERMISSIONS", style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            subOptions.forEach { (_, sv) ->
                                val svOn = sv in selectedSubViews
                                Box(
                                    Modifier.clip(RoundedCornerShape(50)).background(if (svOn) t.accent2.copy(alpha = 0.16f) else t.sunken)
                                        .border(1.dp, if (svOn) t.accent2 else t.border, RoundedCornerShape(50))
                                        .clickable { selectedSubViews = if (svOn) selectedSubViews - sv else selectedSubViews + sv }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(sv.replace('_', ' ').replaceFirstChar(Char::uppercase), style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = if (svOn) t.accent2 else t.inkMuted)
                                }
                            }
                        }
                    }
                    Text("Leave none selected to allow all spaces.", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("ALLOWED AREAS & DEVICES", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(if (selectedAreas.isEmpty()) "All areas" else "${selectedAreas.size} ${if (selectedAreas.size == 1) "area" else "areas"}", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (selectedAreas.isEmpty()) t.inkDim else t.accent, maxLines = 1, softWrap = false)
                    }
                    Text("Check only the rooms this user can see. Expand an allowed room to pick specific devices inside it.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
                    if (sortedAreas.isEmpty()) Text("No areas configured in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
                    sortedAreas.forEach { area ->
                        val areaChecked = area.id in selectedAreas
                        val areaDevices = remember(area.id, allEntities, areaOf) { UserAccessControl.controllableEntitiesForArea(area.id, allEntities, areaOf) }
                        val pickedDevices = selectedEntitiesByArea[area.id].orEmpty()
                        val expanded = expandedAreas[area.id] == true
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken)
                                .border(1.dp, if (areaChecked) t.accent.copy(alpha = 0.4f) else t.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (areaChecked) { selectedAreas = selectedAreas - area.id; selectedEntitiesByArea.remove(area.id); expandedAreas[area.id] = false }
                                    else selectedAreas = selectedAreas + area.id
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = areaChecked, onCheckedChange = { ck ->
                                    if (ck) selectedAreas = selectedAreas + area.id
                                    else { selectedAreas = selectedAreas - area.id; selectedEntitiesByArea.remove(area.id); expandedAreas[area.id] = false }
                                }, colors = CheckboxDefaults.colors(checkedColor = t.accent))
                                Column(Modifier.weight(1f)) {
                                    Text(area.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                    val devCountText = when {
                                        areaDevices.isEmpty() -> "No controllable devices"
                                        !areaChecked -> "${areaDevices.size} devices"
                                        pickedDevices.isEmpty() -> "All ${areaDevices.size} devices allowed"
                                        else -> "${pickedDevices.size} of ${areaDevices.size} devices allowed"
                                    }
                                    Text(devCountText, style = WcType.bodySm.copy(fontSize = 11.sp), color = if (areaChecked && pickedDevices.isNotEmpty()) t.accent else t.inkDim)
                                }
                                if (areaChecked && areaDevices.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                                            .clickable { expandedAreas[area.id] = !expanded }.padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(if (expanded) "Hide ▴" else "Devices ▾", style = WcType.label.copy(fontSize = 10.5.sp), color = t.ink, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                            AnimatedVisibility(visible = areaChecked && expanded && areaDevices.isNotEmpty()) {
                                Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { selectedEntitiesByArea.remove(area.id) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = pickedDevices.isEmpty(), onCheckedChange = { ck ->
                                            if (ck) selectedEntitiesByArea.remove(area.id) else selectedEntitiesByArea[area.id] = areaDevices.take(1).map { it.id }.toSet()
                                        }, colors = CheckboxDefaults.colors(checkedColor = t.accent))
                                        Text("All devices in ${area.name}", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
                                    }
                                    areaDevices.forEach { dev ->
                                        val devPicked = pickedDevices.isEmpty() || dev.id in pickedDevices
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                                val cur = if (pickedDevices.isEmpty()) areaDevices.map { it.id }.toSet() else pickedDevices
                                                val next = if (dev.id in cur) cur - dev.id else cur + dev.id
                                                if (next.size >= areaDevices.size) selectedEntitiesByArea.remove(area.id) else if (next.isNotEmpty()) selectedEntitiesByArea[area.id] = next
                                            }.padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(checked = devPicked, onCheckedChange = { _ ->
                                                val cur = if (pickedDevices.isEmpty()) areaDevices.map { it.id }.toSet() else pickedDevices
                                                val next = if (dev.id in cur) cur - dev.id else cur + dev.id
                                                if (next.size >= areaDevices.size) selectedEntitiesByArea.remove(area.id) else if (next.isNotEmpty()) selectedEntitiesByArea[area.id] = next
                                            }, colors = CheckboxDefaults.colors(checkedColor = t.accent))
                                            Column(Modifier.weight(1f)) {
                                                Text(dev.name, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(dev.domain.replace('_', ' '), style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing != null) TextButton(onClick = { onSave(null) }) { Text("Full Access", color = t.alert, maxLines = 1, softWrap = false) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = t.inkMuted, maxLines = 1, softWrap = false) }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable {
                        val cleanEntityMap = selectedEntitiesByArea.filter { (aid, ids) -> aid in selectedAreas && ids.isNotEmpty() }.mapValues { it.value.sorted() }
                        val finalTabs = Tab.entries.filter { it.name in selectedTabs }.map { it.name }
                        val finalSubs = if (finalTabs.isEmpty()) emptyList() else selectedSubViews.sorted()
                        val policy = UserAccessPolicy(
                            userId = account.userId, displayName = account.displayName, enabled = enabled,
                            allowedTabs = finalTabs, allowedAreaIds = sortedAreas.filter { it.id in selectedAreas }.map { it.id },
                            allowedEntitiesByArea = cleanEntityMap, uiMode = uiMode, hideExactGps = hideExactGps,
                            schemaVersion = if (finalTabs.isNotEmpty()) 2 else 1, allowedSubViews = finalSubs,
                        )
                        onSave(if (!policy.enabled || UserAccessControl.hasAnyRestriction(policy)) policy else null)
                    }.padding(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Text("Save & Sync", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun PresetChip(label: String, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 6.dp),
    ) { Text(label, style = WcType.label.copy(fontSize = 11.sp), color = t.ink) }
}
