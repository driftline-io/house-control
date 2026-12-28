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
    var syncError by remember { mutableStateOf<String?>(null) }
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
                            syncError = null
                            try {
                                onRefreshAccounts()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (err: Throwable) {
                                syncError = err.message?.take(100) ?: "Account sync failed"
                            } finally {
                                refreshing = false
                            }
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
        if (!syncError.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(syncError!!, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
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
