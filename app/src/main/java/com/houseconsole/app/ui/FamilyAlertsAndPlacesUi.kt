package com.houseconsole.app.ui

import android.Manifest; import android.content.Context; import android.content.Intent; import android.content.pm.PackageManager; import android.net.Uri; import android.os.Build; import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult; import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background; import androidx.compose.foundation.border; import androidx.compose.foundation.clickable; import androidx.compose.foundation.horizontalScroll; import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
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
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FamilyAlertRule
import com.houseconsole.app.family.FamilyLocatorCore
import com.houseconsole.app.family.FamilyLocatorManager
import com.houseconsole.app.family.FamilyMemberStatus
import com.houseconsole.app.family.LocalTrackerStatus
import com.houseconsole.app.family.MotionState
import com.houseconsole.app.family.ResolvedPlace
import com.houseconsole.app.family.TrackedTagStatus
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun AlertsAndPlacesPanel(
    alerts: List<FamilyAlertRule>,
    places: List<ResolvedPlace>,
    members: List<FamilyMemberStatus>,
    isAdmin: Boolean,
    onAddAlert: () -> Unit,
    onToggleAlert: (String, Boolean) -> Unit,
    onDeleteAlert: (String) -> Unit,
    onAddPlace: () -> Unit,
    onFocusPlace: (ResolvedPlace) -> Unit,
    onDeleteCustomPlace: (String) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val byId = remember(members) { members.associateBy { it.personId } }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "alerts_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SMART FAMILY ALERTS", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (isAdmin) {
                    ActionPillBtn("plus", "New alert", filled = true, accent = blue, onClick = onAddAlert)
                }
            }
        }
        if (alerts.isEmpty()) {
            item(key = "no_alerts") {
                WcCard(padding = 14.dp) {
                    Text(
                        "No family alerts yet. Add alerts like \"Arrives at Home\", \"Leaves Work\", \"Not at School by 8:00\", or \"Is speeding\".",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(alerts, key = { it.id }) { rule ->
                val who = byId[rule.personEntityId]?.name ?: rule.personEntityId.substringAfter('.')
                val desc = when (rule.kind) {
                    "arrive" -> "$who arrives at ${rule.placeName}"
                    "leave" -> "$who leaves ${rule.placeName}"
                    "not_at_by" -> "$who not at ${rule.placeName} by ${rule.byTimeHhMm}"
                    "speeding" -> "$who is speeding"
                    else -> rule.kind
                }
                WcCard(padding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon(if (rule.kind == "speeding") "speedometer" else "bell-ring", if (rule.enabled) WcTokens.Amber else t.inkDim, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(desc, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                if (rule.weekdays.size == 7 || rule.weekdays.isEmpty()) "Every day" else formatWeekdays(rule.weekdays),
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                            )
                        }
                        if (isAdmin) {
                            Switch(checked = rule.enabled, onCheckedChange = { onToggleAlert(rule.id, it) })
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onDeleteAlert(rule.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }

        item(key = "places_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SAVED PLACES & ZONES", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (isAdmin) {
                    ActionPillBtn("plus", "Add place", filled = false, accent = blue, onClick = onAddPlace)
                }
            }
        }
        if (places.isEmpty()) {
            item(key = "no_places") {
                WcCard(padding = 14.dp) {
                    Text(
                        "No saved places or Home Assistant zones yet. Add frequent places like Work or School for arrival alerts.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(places, key = { it.id }) { pl ->
                WcCard(padding = 12.dp, onClick = { onFocusPlace(pl) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon(pl.icon, if (pl.id == "zone.home") Color(0xFF119B67) else blue, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${pl.radiusMeters.roundToInt()} m radius · ${if (pl.isHaZone) "HA Zone" else "Saved Place"}",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isAdmin && !pl.isHaZone) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onDeleteCustomPlace(pl.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* PANEL 3: TAGS, KEYS & VEHICLES                                             */
/* ========================================================================== */

@Composable
internal fun TagsAndCarsPanel(
    tags: List<TrackedTagStatus>,
    isAdmin: Boolean,
    nowSec: Double,
    onFocusTag: (TrackedTagStatus) -> Unit,
    onAddTag: () -> Unit,
    onRemoveTag: (String) -> Unit,
    onFindNearby: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "tags_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TAGS, KEYS & CARS", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (onFindNearby != null) {
                    ActionPillBtn("access-point-network", "BLE Radar", filled = false, accent = t.accent2) {
                        onFindNearby("")
                    }
                    Spacer(Modifier.width(6.dp))
                }
                if (isAdmin) {
                    ActionPillBtn("plus", "Add tag", filled = true, accent = WcTokens.Amber, onClick = onAddTag)
                }
            }
        }
        if (tags.isEmpty()) {
            item(key = "no_tags") {
                WcCard(padding = 14.dp) {
                    Text(
                        "Pin your family car, AirTags, Tiles, SmartTags, or any Home Assistant GPS tracker onto the same family map.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(tags, key = { it.id }) { tg ->
                WcCard(padding = 13.dp, onClick = { onFocusTag(tg) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background((if (tg.isVehicle) blue else WcTokens.Amber).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon(tg.icon, if (tg.isVehicle) blue else WcTokens.Amber, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tg.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                listOfNotNull(
                                    tg.stateLabel,
                                    tg.batteryPct?.let { "$it%" },
                                    FamilyLocatorCore.formatRelativeAgo(tg.lastUpdatedSec, nowSec).takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        if (onFindNearby != null) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { onFindNearby(tg.name) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("access-point-network", t.accent2, Modifier.size(16.dp)) }
                        }
                        if (isAdmin && !tg.isVehicle) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onRemoveTag(tg.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* PANEL 4: NATIVE ADAPTIVE TRACKER & PHONE DIAGNOSTICS                       */
/* ========================================================================== */

@Composable
internal fun PhonesPanel(
    config: AppConfig, entities: Map<String, Entity>, selfPersonId: String?,
    trackerStatus: LocalTrackerStatus, members: List<FamilyMemberStatus>, nowSec: Double,
    canPauseLocation: Boolean, activePauseUntilMs: Long, onOpenPause: () -> Unit, onResumePause: () -> Unit,
    onStopSharing: () -> Unit, onRingPhone: (suspend (String) -> Result<Unit>)?,
    externalMapLookupsEnabled: Boolean, isAdmin: Boolean,
    onToggleExternalMapLookups: (Boolean) -> Unit, manager: FamilyLocatorManager,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val isWall = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false) }
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val crimson = Color(0xFFD93832)

    val amber = Color(0xFFDF840C)

    var permRefreshTick by remember { mutableIntStateOf(0) }
    val hasFineLocation = remember(ctx, permRefreshTick, trackerStatus.hasFineLocation) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasCoarseLocation = remember(ctx, permRefreshTick) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasBgLocation = remember(ctx, permRefreshTick, trackerStatus.hasBackgroundLocation) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val declaresBgLocation = remember(ctx) {
        com.houseconsole.app.family.FamilyLocatorManager.declaresBackgroundLocation(ctx)
    }

    fun openAppLocationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", ctx.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    val bgPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permRefreshTick++
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openAppLocationSettings()
        }
    }

    val locPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permRefreshTick++
        val fine = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = res[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine) {
            manager.setLocalTrackingEnabled(true)
        } else if (coarse) {
            // User selected Approximate — keep tracking available if desired, but surface Precise GPS prompt
            manager.setLocalTrackingEnabled(true)
        }
    }

    fun requestPreciseLocation() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        locPermLauncher.launch(perms)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        if (!isWall) {
            item(key = "native_tracker_card") {
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background((if (trackerStatus.running) emerald else blue).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("crosshairs-gps", if (trackerStatus.running) emerald else blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Built-in Adaptive GPS Tracker", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Adaptive battery-smart GPS · reuses fixes from other apps at zero extra battery",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        val trackerTurnOffLocked = trackerStatus.enabled && !canPauseLocation
                        if (trackerTurnOffLocked) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(t.sunken)
                                    .border(1.dp, t.border, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                MdiIcon("lock", t.inkMuted, Modifier.size(13.dp))
                                Text("Active", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            }
                        } else {
                            Switch(
                                checked = trackerStatus.enabled,
                                onCheckedChange = { wantOn ->
                                    if (wantOn) {
                                        if (!hasFineLocation) {
                                            requestPreciseLocation()
                                        } else {
                                            manager.setLocalTrackingEnabled(true)
                                        }
                                    } else {
                                        manager.setLocalTrackingEnabled(false)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Status: ${trackerStatus.modeLabel}" +
                            (if (trackerStatus.bufferedCount > 0) " · ${trackerStatus.bufferedCount} queued offline" else "") +
                            (trackerStatus.lastFix?.accuracyM?.let { " · ±${it.roundToInt()} m" } ?: "") +
                            (if (trackerStatus.passiveFixesCount > 0) " · ${trackerStatus.passiveFixesCount} passive" else ""),
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = if (trackerStatus.permissionMissing) crimson else t.inkMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val gpsColor = if (hasFineLocation) emerald else amber
                        val gpsLabel = when {
                            hasFineLocation -> "Precise GPS"
                            hasCoarseLocation -> "Approximate only"
                            else -> "Location off"
                        }
                        Box(
                            Modifier.clip(RoundedCornerShape(999.dp))
                                .background(gpsColor.copy(alpha = 0.14f)).border(1.dp, gpsColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                                .clickable { if (!hasFineLocation) requestPreciseLocation() }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) { Text(gpsLabel, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = gpsColor) }
                        if (declaresBgLocation) {
                            val bgColor = if (hasBgLocation) emerald else blue
                            Box(
                                Modifier.clip(RoundedCornerShape(999.dp))
                                    .background(bgColor.copy(alpha = 0.14f)).border(1.dp, bgColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                                    .clickable { if (!hasBgLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { if (!hasFineLocation) requestPreciseLocation() else bgPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) } }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) { Text(if (hasBgLocation) "Background OK" else "Allow all the time ›", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = bgColor) }
                        }
                        if (!hasFineLocation && hasCoarseLocation) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(amber.copy(alpha = 0.18f))
                                    .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                    .clickable { openAppLocationSettings() }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Text("Enable Precise ›", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = amber)
                            }
                        }
                    }
                    if (trackerStatus.enabled) {
                        Spacer(Modifier.height(10.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionPillBtn("rocket-launch", "15m Live Boost", filled = manager.isLiveBoostActive(), accent = emerald) {
                                manager.triggerLiveBoost(15)
                            }
                            ActionPillBtn("crosshairs-gps", "Send Fix Now", filled = false, accent = blue) {
                                manager.sendFixNow()
                            }
                        }
                    }
                }
            }
        }

        if (canPauseLocation) {
            item(key = "adult_location_pause") {
                val nowMs = (nowSec * 1000.0).toLong()
                val isPaused = activePauseUntilMs > nowMs
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background((if (isPaused) amber else blue).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("eye-off", if (isPaused) amber else blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Pause My Location", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                if (isPaused) "Hidden from map & updates paused ${FamilyLocatorCore.formatPauseUntil(activePauseUntilMs, nowMs)}"
                                else "Temporarily hide your map pin & pause GPS updates (adults only)",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = if (isPaused) amber else t.inkMuted,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isPaused) {
                            ActionPillBtn("play-circle", "Resume Now", filled = true, accent = emerald) {
                                onResumePause()
                            }
                            ActionPillBtn("clock-outline", "Change Duration", filled = false, accent = amber) {
                                onOpenPause()
                            }
                        } else {
                            ActionPillBtn("eye-off", "Pause Updates…", filled = false, accent = blue) {
                                onOpenPause()
                            }
                        }
                    }
                }
            }
        }

        if (isAdmin) {
            item(key = "external_map_lookups_privacy") {
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(blue.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("shield-lock-outline", blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("External Map Lookups", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Query public OSRM & Nominatim for driving ETA, road snapping, and street names (coordinates only)",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = externalMapLookupsEnabled,
                            onCheckedChange = onToggleExternalMapLookups,
                        )
                    }
                }
            }
        }

        item(key = "who_can_see_me") {
            FamilyPrivacyAuditCard(config = config, entities = entities, selfPersonId = selfPersonId, onStopSharing = if (canPauseLocation) onStopSharing else null)
        }
        item(key = "phone_diag_hdr") {
            Text(
                "FAMILY PHONE HEALTH",
                style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = t.inkMuted,
                modifier = Modifier.rise().padding(top = 4.dp, start = 4.dp),
            )
        }
        if (members.isEmpty()) {
            item(key = "no_phone_diag") {
                WcCard(padding = 14.dp) {
                    Text("No family phone trackers linked in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        }
        items(members, key = { "diag_${it.personId}" }) { m ->
            val nowMs = (nowSec * 1000.0).toLong()
            val ok = (m.healthIssue == null && m.lat != null) || m.isPaused
            val col = when {
                m.isPaused -> amber
                m.motionState == MotionState.PHONE_DEAD -> crimson
                m.motionState == MotionState.NO_SIGNAL || m.healthIssue != null -> WcTokens.Amber
                else -> emerald
            }
            val rel = FamilyLocatorCore.formatRelativeAgo(m.lastUpdatedSec, nowSec).takeIf { it.isNotBlank() }
            WcCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon(if (m.isPaused) "eye-off" else if (ok) "cellphone-check" else "alert", col, Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                m.isPaused -> "Paused ${FamilyLocatorCore.formatPauseUntil(m.pausedUntilMs, nowMs)}"
                                else -> m.healthIssue ?: listOfNotNull(
                                    "Healthy",
                                    rel,
                                    m.accuracyM?.let { "±${it.roundToInt()} m" },
                                ).joinToString(" · ")
                            },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (ok && !m.isPaused) t.inkMuted else col,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val notifySvc = if (onRingPhone != null) com.houseconsole.app.core.HouseholdDFeatures.findNotifyServiceForPerson(m.personId, entities) else null
                    if (notifySvc != null) { Spacer(Modifier.width(8.dp)); RingLostPhoneChip(m.name, notifySvc, onRingPhone) }
                    m.batteryPct?.let { pct -> Spacer(Modifier.width(8.dp)); Text("$pct%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = col, maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}
