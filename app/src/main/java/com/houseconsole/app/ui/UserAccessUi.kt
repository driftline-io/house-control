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
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.rememberCoroutineScope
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
import com.houseconsole.app.core.PersonRole
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.core.UserAccessPolicy
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.launch

/**
 * Admin-only Settings section for assigning per-user tab, area, and per-area device permissions.
 * Policies are persisted inside Home Assistant's admin-only Lovelace config store so non-admin
 * users automatically receive their restrictions on login and cannot modify them.
 */
@Composable
fun UserAccessSettingsCard(
    haAccounts: List<HaSocket.HaAccount>,
    allEntities: Map<String, Entity>,
    allAreas: List<Area>,
    areaOf: Map<String, String>,
    labelsOf: Map<String, Set<String>> = emptyMap(),
    policies: List<UserAccessPolicy>,
    onRefreshAccounts: suspend () -> Unit,
    onSavePolicies: (List<UserAccessPolicy>) -> Unit,
    onTogglePersonRole: ((String, PersonRole) -> Unit)? = null,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AccessAccountOption?>(null) }

    val accounts = remember(haAccounts, allEntities, policies, labelsOf) {
        UserAccessControl.discoverAccounts(haAccounts, allEntities, policies, labelsOf)
    }
    val policyById = remember(policies) { policies.associateBy { it.userId } }
    val nonAdminCount = remember(accounts) { accounts.count { !it.isAdmin } }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("USER ACCESS CONTROL", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Limit non-admin Home Assistant users to specific navigation tabs, areas, and devices inside each area.",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkDim,
                )
            }
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .clickable(enabled = !refreshing) {
                        scope.launch {
                            refreshing = true
                            runCatching { onRefreshAccounts() }
                            refreshing = false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("refresh", t.inkMuted, Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(if (refreshing) "…" else "Sync", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
            }
        }

        Spacer(Modifier.height(14.dp))

        if (accounts.isEmpty()) {
            Text(
                "No Home Assistant users loaded yet. Tap Sync once connected.",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                accounts.forEach { acc ->
                    val pol = policyById[acc.userId]
                    val restricted = !acc.isAdmin && pol != null && pol.enabled && UserAccessControl.hasAnyRestriction(pol)
                    val summary = if (acc.isAdmin) "Admin · Full access" else UserAccessControl.summarize(pol)
                    val initials = acc.displayName.trim().split(Regex("\\s+")).take(2)
                        .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "?" }

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(
                                1.dp,
                                if (restricted) t.accent.copy(alpha = 0.35f) else t.border.copy(alpha = 0.5f),
                                RoundedCornerShape(14.dp),
                            )
                            .then(
                                if (!acc.isAdmin) Modifier.clickable { editingAccount = acc } else Modifier,
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(if (restricted) t.accent.copy(alpha = 0.16f) else t.surface)
                                .border(1.dp, if (restricted) t.accent.copy(alpha = 0.45f) else t.border, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                initials,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                                color = if (restricted) t.accent else t.ink,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    acc.displayName,
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                    color = t.ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                        val nextRole = when (acc.personRole) {
                            PersonRole.UNSPECIFIED -> PersonRole.ADULT
                            PersonRole.ADULT -> PersonRole.CHILD
                            PersonRole.CHILD -> PersonRole.UNSPECIFIED
                        }
                        val roleClick = if (!acc.isAdmin && acc.personId != null && onTogglePersonRole != null) Modifier.clickable { onTogglePersonRole(acc.personId, nextRole) } else Modifier
                        when (acc.personRole) {
                            PersonRole.ADULT -> Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF119B67).copy(alpha = 0.14f)).then(roleClick).padding(horizontal = 7.dp, vertical = 2.dp)) { Text("Adult", style = WcType.label.copy(fontSize = 9.5.sp), color = Color(0xFF119B67), maxLines = 1, softWrap = false) }
                            PersonRole.CHILD -> Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFDF840C).copy(alpha = 0.16f)).then(roleClick).padding(horizontal = 7.dp, vertical = 2.dp)) { Text("Child", style = WcType.label.copy(fontSize = 9.5.sp), color = Color(0xFFDF840C), maxLines = 1, softWrap = false) }
                            PersonRole.UNSPECIFIED -> if (!acc.isAdmin && acc.personId != null && onTogglePersonRole != null) {
                                Box(Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50)).then(roleClick).padding(horizontal = 7.dp, vertical = 2.dp)) { Text("+ Role", style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkDim, maxLines = 1, softWrap = false) }
                            }
                        }
                            }
                            Text(
                                summary,
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = if (restricted) t.accent else t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (acc.isAdmin) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(t.surface)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text("Admin", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkDim, maxLines = 1, softWrap = false)
                            }
                        } else {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (restricted) t.accent else t.surface)
                                    .border(1.dp, if (restricted) t.accent else t.border, RoundedCornerShape(50))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    if (restricted) "Edit" else "Restrict",
                                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (restricted) t.onAccent else t.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (nonAdminCount == 0) {
                    "Tip: Create a non-admin user in Home Assistant (Settings → People → Users) for kids, and tag each person with an 'adult' or 'child' label in Home Assistant to control Family location pause."
                } else {
                    "Home Assistant Labels: tag a person with 'adult' (allows pausing their own Family location) or 'child' (enforces Kid Mode and locks GPS tracking)."
                },
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkDim,
            )
        }
    }

    editingAccount?.let { acc ->
        UserAccessPolicyDialog(
            account = acc,
            existing = policyById[acc.userId],
            allAreas = allAreas,
            allEntities = allEntities,
            areaOf = areaOf,
            onDismiss = { editingAccount = null },
            onSave = { updated ->
                val others = policies.filterNot { it.userId == acc.userId }
                val next = if (updated == null) others else others + updated
                onSavePolicies(next)
                editingAccount = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserAccessPolicyDialog(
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
            existing?.allowedTabs?.toSet() ?: setOf(Tab.Areas.name, Tab.Calendar.name, Tab.Family.name),
        )
    }
    var selectedAreas by remember(existing) {
        mutableStateOf(existing?.allowedAreaIds?.toSet() ?: emptySet())
    }
    var uiMode by remember(existing) { mutableStateOf(existing?.uiMode.orEmpty()) }
    var hideExactGps by remember(existing) { mutableStateOf(existing?.hideExactGps ?: false) }
    val selectedEntitiesByArea = remember(existing) {
        mutableStateMapOf<String, Set<String>>().apply {
            existing?.allowedEntitiesByArea?.forEach { (aid, ids) ->
                if (ids.isNotEmpty()) put(aid, ids.toSet())
            }
        }
    }
    val expandedAreas = remember { mutableStateMapOf<String, Boolean>() }
    val sortedAreas = remember(allAreas) { allAreas.sortedBy { it.name.lowercase() } }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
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
                    Text(
                        "Access for ${account.displayName}",
                        style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    Text(
                        if (enabled) "Restricted to selected tabs, areas & devices" else "Policy paused — user has full access",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { enabled = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                )
            }

            Spacer(Modifier.height(12.dp))

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Quick Presets
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("QUICK PRESETS", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PresetChip("Room + Calendar + Family") {
                            enabled = true
                            selectedTabs = setOf(Tab.Areas.name, Tab.Calendar.name, Tab.Family.name)
                        }
                        PresetChip("Room Only") {
                            enabled = true
                            selectedTabs = setOf(Tab.Areas.name)
                        }
                        PresetChip("Share-House Roommate") {
                            enabled = true
                            hideExactGps = true
                            selectedTabs = setOf(Tab.Overview.name, Tab.Areas.name, Tab.Lights.name, Tab.Climate.name, Tab.Family.name)
                        }
                        PresetChip("Senior Large UI") {
                            enabled = true
                            uiMode = com.houseconsole.app.core.AppConfig.UI_MODE_SENIOR
                        }
                        PresetChip("All Tabs") {
                            selectedTabs = emptySet()
                            uiMode = ""
                            hideExactGps = false
                        }
                    }
                }

                // 0b. Adaptive Interface Mode & Share-House GPS Privacy (#5 & #10)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("INTERFACE MODE & LOCATION PRIVACY", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "" to "Device Default",
                            com.houseconsole.app.core.AppConfig.UI_MODE_SIMPLE to "Simple Companion",
                            com.houseconsole.app.core.AppConfig.UI_MODE_SENIOR to "Senior Large",
                        ).forEach { (modeId, label) ->
                            val sel = uiMode == modeId
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) t.accent else t.sunken)
                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable { uiMode = modeId }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) {
                                Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) t.onAccent else t.ink)
                            }
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, if (hideExactGps) t.accent.copy(alpha = 0.4f) else t.border.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                            .clickable { hideExactGps = !hideExactGps }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Hide exact GPS coordinates (Home / Away only)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Ideal for share-houses & granny flats — hides live map pins and street addresses.", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                        }
                        Switch(
                            checked = hideExactGps,
                            onCheckedChange = { hideExactGps = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                }

                // 1. Allowed Navigation Tabs
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("ALLOWED NAVIGATION TABS", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                        Text(
                            if (selectedTabs.isEmpty()) "All tabs" else "${selectedTabs.size} selected",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (selectedTabs.isEmpty()) t.inkDim else t.accent,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tab.entries.forEach { tab ->
                            val active = tab.name in selectedTabs
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) t.accent else t.sunken)
                                    .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable {
                                        selectedTabs = if (active) selectedTabs - tab.name else selectedTabs + tab.name
                                    }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MdiIcon(tab.mdi, if (active) t.onAccent else t.inkMuted, Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    tab.label,
                                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                    color = if (active) t.onAccent else t.ink,
                                )
                            }
                        }
                    }
                    Text(
                        "Leave none selected to allow all tabs.",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkDim,
                    )
                }

                // 2. Allowed Areas & Per-Area Devices
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("ALLOWED AREAS & DEVICES", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (selectedAreas.isEmpty()) "All areas" else "${selectedAreas.size} ${if (selectedAreas.size == 1) "area" else "areas"}",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (selectedAreas.isEmpty()) t.inkDim else t.accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        "Check only the rooms this user can see. Expand an allowed room to pick specific devices inside it.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkDim,
                    )

                    if (sortedAreas.isEmpty()) {
                        Text("No areas configured in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
                    }
                    sortedAreas.forEach { area ->
                        val areaChecked = area.id in selectedAreas
                        val areaDevices = remember(area.id, allEntities, areaOf) {
                            UserAccessControl.controllableEntitiesForArea(area.id, allEntities, areaOf)
                        }
                        val pickedDevices = selectedEntitiesByArea[area.id].orEmpty()
                        val expanded = expandedAreas[area.id] == true

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .border(
                                    1.dp,
                                    if (areaChecked) t.accent.copy(alpha = 0.4f) else t.border.copy(alpha = 0.5f),
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (areaChecked) {
                                            selectedAreas = selectedAreas - area.id
                                            selectedEntitiesByArea.remove(area.id)
                                            expandedAreas[area.id] = false
                                        } else {
                                            selectedAreas = selectedAreas + area.id
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = areaChecked,
                                    onCheckedChange = { ck ->
                                        if (ck) {
                                            selectedAreas = selectedAreas + area.id
                                        } else {
                                            selectedAreas = selectedAreas - area.id
                                            selectedEntitiesByArea.remove(area.id)
                                            expandedAreas[area.id] = false
                                        }
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = t.accent),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        area.name,
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                        color = t.ink,
                                    )
                                    val devCountText = when {
                                        areaDevices.isEmpty() -> "No controllable devices"
                                        !areaChecked -> "${areaDevices.size} devices"
                                        pickedDevices.isEmpty() -> "All ${areaDevices.size} devices allowed"
                                        else -> "${pickedDevices.size} of ${areaDevices.size} devices allowed"
                                    }
                                    Text(
                                        devCountText,
                                        style = WcType.bodySm.copy(fontSize = 11.sp),
                                        color = if (areaChecked && pickedDevices.isNotEmpty()) t.accent else t.inkDim,
                                    )
                                }
                                if (areaChecked && areaDevices.isNotEmpty()) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(t.surface)
                                            .border(1.dp, t.border, RoundedCornerShape(50))
                                            .clickable { expandedAreas[area.id] = !expanded }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            if (expanded) "Hide ▴" else "Devices ▾",
                                            style = WcType.label.copy(fontSize = 10.5.sp),
                                            color = t.ink,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }

                            AnimatedVisibility(visible = areaChecked && expanded && areaDevices.isNotEmpty()) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    // Option: All devices vs specific allowlist
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { selectedEntitiesByArea.remove(area.id) }
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = pickedDevices.isEmpty(),
                                            onCheckedChange = { ck ->
                                                if (ck) selectedEntitiesByArea.remove(area.id)
                                                else selectedEntitiesByArea[area.id] = areaDevices.take(1).map { it.id }.toSet()
                                            },
                                            colors = CheckboxDefaults.colors(checkedColor = t.accent),
                                        )
                                        Text(
                                            "All devices in ${area.name}",
                                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                                            color = t.ink,
                                        )
                                    }
                                    areaDevices.forEach { dev ->
                                        val devPicked = pickedDevices.isEmpty() || dev.id in pickedDevices
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable {
                                                    val cur = if (pickedDevices.isEmpty()) areaDevices.map { it.id }.toSet() else pickedDevices
                                                    val next = if (dev.id in cur) cur - dev.id else cur + dev.id
                                                    if (next.size >= areaDevices.size) {
                                                        selectedEntitiesByArea.remove(area.id)
                                                    } else if (next.isNotEmpty()) {
                                                        selectedEntitiesByArea[area.id] = next
                                                    }
                                                }
                                                .padding(vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(
                                                checked = devPicked,
                                                onCheckedChange = { _ ->
                                                    val cur = if (pickedDevices.isEmpty()) areaDevices.map { it.id }.toSet() else pickedDevices
                                                    val next = if (dev.id in cur) cur - dev.id else cur + dev.id
                                                    if (next.size >= areaDevices.size) {
                                                        selectedEntitiesByArea.remove(area.id)
                                                    } else if (next.isNotEmpty()) {
                                                        selectedEntitiesByArea[area.id] = next
                                                    }
                                                },
                                                colors = CheckboxDefaults.colors(checkedColor = t.accent),
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    dev.name,
                                                    style = WcType.bodySm.copy(fontSize = 12.sp),
                                                    color = t.ink,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    dev.domain.replace('_', ' '),
                                                    style = WcType.label.copy(fontSize = 10.sp),
                                                    color = t.inkDim,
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

            Spacer(Modifier.height(14.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (existing != null) {
                    TextButton(onClick = { onSave(null) }) {
                        Text("Full Access", color = t.alert, maxLines = 1, softWrap = false)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = t.inkMuted, maxLines = 1, softWrap = false)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent)
                        .clickable {
                            val cleanEntityMap = selectedEntitiesByArea
                                .filter { (aid, ids) -> aid in selectedAreas && ids.isNotEmpty() }
                                .mapValues { it.value.sorted() }
                            val policy = UserAccessPolicy(
                                userId = account.userId,
                                displayName = account.displayName,
                                enabled = enabled,
                                allowedTabs = Tab.entries.filter { it.name in selectedTabs }.map { it.name },
                                allowedAreaIds = sortedAreas.filter { it.id in selectedAreas }.map { it.id },
                                allowedEntitiesByArea = cleanEntityMap,
                                uiMode = uiMode,
                                hideExactGps = hideExactGps,
                            )
                            onSave(if (!policy.enabled || UserAccessControl.hasAnyRestriction(policy)) policy else null)
                        }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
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
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(label, style = WcType.label.copy(fontSize = 11.sp), color = t.ink)
    }
}
