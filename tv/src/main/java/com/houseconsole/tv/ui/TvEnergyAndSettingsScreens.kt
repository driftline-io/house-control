package com.houseconsole.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.houseconsole.tv.core.TvSensitiveActionPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.TvHouseApp
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLinkState
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.surfaces.HouseTvDreamService
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/**
 * 10-foot Energy & EV Dashboard with live animated Solar/Battery/Grid/Home/EV flow conduits,
 * daily kWh breakdown pills, and interactive EV charging/climate controls.
 */
@Composable
fun TvEnergyEvScreen(
    live: TvLiveState,
    ha: TvHaClient,
) {
    val scope = rememberCoroutineScope()
    var hour by remember(live.homeZone) { mutableIntStateOf(ZonedDateTime.now(live.homeZone).hour) }
    LaunchedEffect(live.homeZone) {
        while (true) {
            hour = ZonedDateTime.now(live.homeZone).hour
            kotlinx.coroutines.delay(30_000L)
        }
    }
    val evs = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveEvs(live.visibleEntities, live.sharedConfig.entities)
    }
    val energy = remember(live.visibleEntities, live.sharedConfig, evs, hour) {
        TvDomainResolver.resolveEnergy(live.visibleEntities, live.sharedConfig.entities, evs, hour)
    }
    var selectedEvIdx by remember { mutableIntStateOf(0) }
    val primaryEv = evs.getOrNull(selectedEvIdx.coerceIn(0, (evs.size - 1).coerceAtLeast(0)))

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 18.dp, bottom = 24.dp, start = 22.dp, end = 34.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Live Energy Flow Hero Card
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(TvColors.Surface)
                    .border(1.dp, TvColors.Border, RoundedCornerShape(22.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("LIVE HOME ENERGY", style = TvType.eyebrow, color = TvColors.Emerald)
                        Text(energy.headline, style = TvType.h1, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (energy.subline.isNotBlank()) {
                            Text(energy.subline, style = TvType.bodySm, color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    energy.tariffLabel?.let { lbl ->
                        val col = if (energy.isFreePower) TvColors.Emerald else TvColors.Sky
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(col.copy(alpha = 0.16f))
                                .border(1.dp, col.copy(alpha = 0.5f), RoundedCornerShape(50))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Text(
                                if (energy.isFreePower) "FREE POWER" else "$lbl · ${energy.currencySymbol}${"%.2f".format(energy.tariffRate ?: 0.0)}/kWh",
                                style = TvType.eyebrow,
                                color = col,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                TvEnergyFlowDiagram(
                    energy = energy,
                    chargingEv = evs.firstOrNull { it.atHome && it.isCharging },
                    modifier = Modifier.fillMaxWidth().height(206.dp),
                )

                // Daily totals strip
                val hasDailyStats = energy.dailySolarKwh != null || energy.dailyHomeKwh != null ||
                    energy.selfPoweredPct != null || energy.dailyGridExportKwh != null ||
                    energy.dailyGridImportKwh != null || energy.storedKwh != null
                if (hasDailyStats) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        energy.dailySolarKwh?.let { v ->
                            val rem = energy.dailySolarRemainingKwh?.let { "+%.0f kWh left".format(it) }
                            EnergyStatChip("Solar", "%.1f kWh".format(v), TvColors.Amber, Modifier.weight(1f), detail = rem)
                        }
                        energy.dailyHomeKwh?.let { v ->
                            EnergyStatChip("Home", "%.1f kWh".format(v), TvColors.Blue, Modifier.weight(1f))
                        }
                        energy.selfPoweredPct?.let { pct ->
                            EnergyStatChip("Self-Powered", "$pct%", TvColors.Emerald, Modifier.weight(1f))
                        }
                        if (energy.dailyGridExportKwh != null || energy.dailyGridImportKwh != null) {
                            EnergyStatChip(
                                "Grid",
                                "↑ %.1f kWh".format(energy.dailyGridExportKwh ?: 0.0),
                                TvColors.Violet,
                                Modifier.weight(1f),
                                detail = "↓ %.1f kWh in".format(energy.dailyGridImportKwh ?: 0.0),
                            )
                        }
                        energy.storedKwh?.let { v ->
                            EnergyStatChip("Stored", "%.1f kWh".format(v), TvColors.Teal, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // EV Status & Living Room Controls
        if (primaryEv != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("ELECTRIC VEHICLE  ·  ${primaryEv.name.uppercase()}", style = TvType.eyebrow, color = TvColors.Pink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (evs.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                evs.forEachIndexed { idx, ev ->
                                    TvFocusCard(
                                        onClick = { selectedEvIdx = idx },
                                        accent = TvColors.Pink,
                                        active = idx == selectedEvIdx,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(ev.name, style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        // EV Telemetry Card
                        Row(
                            Modifier
                                .weight(1.4f)
                                .height(94.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(TvColors.Surface)
                                .border(1.dp, TvColors.Pink.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(Icons.Filled.ElectricCar, null, tint = TvColors.Pink, modifier = Modifier.size(38.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${primaryEv.socPct ?: "--"}%  ·  ${primaryEv.rangeKm ?: "--"} ${primaryEv.rangeUnit}",
                                    style = TvType.h1,
                                    color = TvColors.Ink,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    buildString {
                                        append(primaryEv.chargingState)
                                        if (primaryEv.isCharging && primaryEv.chargerKw != null) append(" · +%.1f kW".format(primaryEv.chargerKw))
                                        primaryEv.insideTempC?.let { append(" · Cabin ${it.roundToInt()}°") }
                                    },
                                    style = TvType.bodySm,
                                    color = if (primaryEv.isCharging) TvColors.Emerald else TvColors.InkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        // Climate Toggle
                        primaryEv.climateEntityId?.let { cid ->
                            TvFocusCard(
                                onClick = {
                                    scope.launch {
                                        ha.callService(
                                            "climate",
                                            "set_hvac_mode",
                                            cid,
                                            mapOf("hvac_mode" to JsonPrimitive(if (primaryEv.climateOn) "off" else "heat_cool")),
                                        )
                                    }
                                },
                                accent = TvColors.Sky,
                                active = primaryEv.climateOn,
                                modifier = Modifier.weight(0.8f).height(94.dp),
                            ) {
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Icon(Icons.Filled.AcUnit, null, tint = TvColors.Sky, modifier = Modifier.size(24.dp))
                                    Column {
                                        Text("Cabin AC", style = TvType.h3, color = TvColors.Ink)
                                        Text(if (primaryEv.climateOn) "Running" else "Off", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                        }

                        // Charge Port
                        primaryEv.chargePortEntityId?.let { pid ->
                            val portDomain = pid.substringBefore('.')
                            val needsHold = TvSensitiveActionPolicy.requiresHoldToConfirm(portDomain, if (primaryEv.chargePortOpen) "close_cover" else "open_cover", pid, "")
                            if (needsHold) {
                                TvHoldToConfirmCard(
                                    onConfirmed = {
                                        scope.launch {
                                            when (portDomain) {
                                                "lock" -> ha.callService("lock", if (primaryEv.chargePortOpen) "lock" else "unlock", pid)
                                                "cover" -> ha.callService("cover", if (primaryEv.chargePortOpen) "close_cover" else "open_cover", pid)
                                                else -> ha.callService(portDomain, "toggle", pid)
                                            }
                                        }
                                    },
                                    accent = TvColors.Emerald,
                                    modifier = Modifier.weight(0.8f).height(94.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Bolt, null, tint = TvColors.Emerald, modifier = Modifier.size(24.dp))
                                        Column {
                                            Text("Charge Port", style = TvType.h3, color = TvColors.Ink)
                                            Text(if (holding) "Hold…" else if (primaryEv.chargePortOpen) "Hold Close" else "Hold Open", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.InkMuted)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("cover", if (primaryEv.chargePortOpen) "close_cover" else "open_cover", pid) } },
                                    accent = TvColors.Emerald,
                                    active = primaryEv.chargePortOpen,
                                    modifier = Modifier.weight(0.8f).height(94.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Bolt, null, tint = TvColors.Emerald, modifier = Modifier.size(24.dp))
                                        Column {
                                            Text("Charge Port", style = TvType.h3, color = TvColors.Ink)
                                            Text(if (primaryEv.chargePortOpen) "Open" else "Closed", style = TvType.bodySm, color = TvColors.InkMuted)
                                        }
                                    }
                                }
                            }
                        }

                        // Lock / Unlock (Hold-to-Confirm when unlocking)
                        primaryEv.lockEntityId?.let { lid ->
                            val isLocked = primaryEv.locked == true
                            if (isLocked) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("lock", "unlock", lid) } },
                                    accent = TvColors.Amber,
                                    modifier = Modifier.weight(0.8f).height(94.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Amber, modifier = Modifier.size(24.dp))
                                        Column {
                                            Text("Doors", style = TvType.h3, color = TvColors.Ink)
                                            Text(if (holding) "Hold…" else "Hold Unlock", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.InkMuted)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("lock", "lock", lid) } },
                                    accent = TvColors.Emerald,
                                    modifier = Modifier.weight(0.8f).height(94.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Lock, null, tint = TvColors.Emerald, modifier = Modifier.size(24.dp))
                                        Column {
                                            Text("Doors", style = TvType.h3, color = TvColors.Ink)
                                            Text("Lock now", style = TvType.bodySm, color = TvColors.InkMuted)
                                        }
                                    }
                                }
                            }
                        }

                        // Wake Vehicle
                        primaryEv.wakeEntityId?.let { wid ->
                            TvFocusCard(
                                onClick = { scope.launch { ha.callService("button", "press", wid) } },
                                accent = TvColors.Amber,
                                modifier = Modifier.weight(0.75f).height(94.dp),
                            ) {
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                    Icon(Icons.Filled.PowerSettingsNew, null, tint = TvColors.Amber, modifier = Modifier.size(24.dp))
                                    Column {
                                        Text("Wake", style = TvType.h3, color = TvColors.Ink)
                                        Text("Ping car", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                        }
                    }

                    // Secondary access row (Frunk / Trunk behind Hold-to-Confirm safety ring)
                    if (!live.isRestricted && (primaryEv.frunkEntityId != null || primaryEv.trunkEntityId != null)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            primaryEv.frunkEntityId?.let { fid ->
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService(fid.substringBefore('.'), if (fid.startsWith("cover.")) "open_cover" else "press", fid) } },
                                    accent = TvColors.Pink,
                                    modifier = Modifier.weight(1f).height(64.dp),
                                ) { _, holding, _ ->
                                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Frunk", style = TvType.h3, color = TvColors.Ink)
                                        Text(if (holding) "Hold…" else "Hold to Open", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.InkMuted)
                                    }
                                }
                            }
                            primaryEv.trunkEntityId?.let { tid ->
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService(tid.substringBefore('.'), if (tid.startsWith("cover.")) "open_cover" else "press", tid) } },
                                    accent = TvColors.Pink,
                                    modifier = Modifier.weight(1f).height(64.dp),
                                ) { _, holding, _ ->
                                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Trunk", style = TvType.h3, color = TvColors.Ink)
                                        Text(if (holding) "Hold…" else "Hold to Open", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.InkMuted)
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
private fun EnergyStatChip(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier,
    detail: String? = null,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(TvColors.BgElevated)
            .border(1.dp, color.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label.uppercase(), style = TvType.eyebrow.copy(fontSize = 10.sp), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(value, style = TvType.h3.copy(fontSize = 15.sp), color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!detail.isNullOrBlank()) {
            Text(detail, style = TvType.bodySm.copy(fontSize = 11.sp), color = TvColors.InkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 10-foot Google TV / Android TV Settings screen.
 */
@Composable
fun TvSettingsScreen(
    app: TvHouseApp,
    live: TvLiveState,
    onLaunchAmbient: () -> Unit,
    onSignedOut: () -> Unit,
) {
    val ctx = LocalContext.current
    val cfg by app.store.config.collectAsState()
    val prefs by app.store.ambientPrefs.collectAsState()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 28.dp, end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item {
            Column {
                Text("TV SETTINGS", style = TvType.eyebrow, color = TvColors.Sky)
                Spacer(Modifier.height(4.dp))
                Text("Connection & Ambient Preferences", style = TvType.h1, color = TvColors.Ink)
            }
        }

        // Connection Status + Reconnect
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    Modifier
                        .weight(1.4f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(TvColors.Surface)
                        .border(1.dp, TvColors.Border, RoundedCornerShape(20.dp))
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("HOME ASSISTANT", style = TvType.eyebrow, color = TvColors.Emerald)
                    Text(live.homeName.ifBlank { "House Control" }, style = TvType.h2, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val connDetail = if (live.isRestricted) {
                        "Status: ${live.link.name} · Managed access"
                    } else {
                        "Status: ${live.link.name} · ${live.activeUrl.ifBlank { cfg.haLocalUrl.ifBlank { cfg.haRemoteUrl } }.ifBlank { "Not configured" }}"
                    }
                    Text(
                        connDetail,
                        style = TvType.bodySm,
                        color = TvColors.InkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("Entities discovered: ${live.visibleEntities.size} · Areas: ${live.visibleAreas.size}", style = TvType.bodySm, color = TvColors.InkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!live.isRestricted) {
                    TvFocusCard(
                        onClick = { app.ha.reconnectNow() },
                        accent = TvColors.Sky,
                        modifier = Modifier.weight(0.7f).height(124.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(Icons.Filled.Refresh, null, tint = TvColors.Sky, modifier = Modifier.size(26.dp))
                            Column {
                                Text("Reconnect", style = TvType.h3, color = TvColors.Ink)
                                Text("Refresh HA session", style = TvType.bodySm, color = TvColors.InkMuted)
                            }
                        }
                    }
                }
            }
        }

        // Ambient Mode & Google TV Screen Saver Settings
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AMBIENT SCREENSAVER", style = TvType.eyebrow, color = TvColors.Violet)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    val modes = listOf("energy" to "Energy Flow", "clock" to "Classic Clock", "night_sky" to "Night Sky", "weather" to "Weather Mood", "photo_frame" to "Home Cameras")
                    val curModeLabel = modes.firstOrNull { it.first == prefs.defaultMode }?.second ?: "Energy Flow"
                    TvFocusCard(
                        onClick = {
                            val idx = modes.indexOfFirst { it.first == prefs.defaultMode }.coerceAtLeast(0)
                            app.store.updateAmbientPrefs(prefs.copy(defaultMode = modes[(idx + 1) % modes.size].first))
                        },
                        accent = TvColors.Violet,
                        modifier = Modifier.weight(1f).height(112.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(Icons.Filled.Nightlight, null, tint = TvColors.Violet, modifier = Modifier.size(24.dp))
                            Column {
                                Text("Default Mode: $curModeLabel", style = TvType.h3, color = TvColors.Ink)
                                Text("Press OK to cycle", style = TvType.bodySm, color = TvColors.InkMuted)
                            }
                        }
                    }

                    val timeouts = listOf(0 to "Off", 120 to "2 min", 300 to "5 min", 600 to "10 min")
                    val curToLabel = timeouts.firstOrNull { it.first == prefs.autoAmbientIdleSec }?.second ?: "5 min"
                    TvFocusCard(
                        onClick = {
                            val idx = timeouts.indexOfFirst { it.first == prefs.autoAmbientIdleSec }.coerceAtLeast(0)
                            app.store.updateAmbientPrefs(prefs.copy(autoAmbientIdleSec = timeouts[(idx + 1) % timeouts.size].first))
                        },
                        accent = TvColors.Sky,
                        modifier = Modifier.weight(1f).height(112.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(Icons.Filled.Tv, null, tint = TvColors.Sky, modifier = Modifier.size(24.dp))
                            Column {
                                Text("Auto-Ambient: $curToLabel", style = TvType.h3, color = TvColors.Ink)
                                Text("In-app idle screensaver", style = TvType.bodySm, color = TvColors.InkMuted)
                            }
                        }
                    }

                    TvFocusCard(
                        onClick = onLaunchAmbient,
                        accent = TvColors.Emerald,
                        active = true,
                        modifier = Modifier.weight(0.9f).height(112.dp),
                    ) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                            Icon(Icons.Filled.Nightlight, null, tint = TvColors.Emerald, modifier = Modifier.size(24.dp))
                            Column {
                                Text("Preview Ambient", style = TvType.h3, color = TvColors.Ink)
                                Text("Launch full screen now", style = TvType.bodySm, color = TvColors.Emerald)
                            }
                        }
                    }
                }

                if (!live.isRestricted) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvFocusCard(
                            onClick = { HouseTvDreamService.openSystemScreenSaverSettings(ctx) },
                            accent = TvColors.Sky,
                            modifier = Modifier.weight(1f).height(106.dp),
                        ) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(Icons.Filled.Tv, null, tint = TvColors.Sky, modifier = Modifier.size(24.dp))
                                Column {
                                    Text("Google TV System Screen Saver", style = TvType.h3, color = TvColors.Ink)
                                    Text("Select 'House Ambient' in Android TV Settings", style = TvType.bodySm, color = TvColors.InkMuted)
                                }
                            }
                        }

                        TvFocusCard(
                            onClick = { app.store.updateAmbientPrefs(prefs.copy(enableHlsStreams = !prefs.enableHlsStreams)) },
                            accent = TvColors.Teal,
                            active = prefs.enableHlsStreams,
                            modifier = Modifier.weight(1f).height(106.dp),
                        ) {
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(Icons.Filled.Videocam, null, tint = TvColors.Teal, modifier = Modifier.size(24.dp))
                                Column {
                                    Text("Live HLS Camera Streams", style = TvType.h3, color = TvColors.Ink)
                                    Text(if (prefs.enableHlsStreams) "Enabled (auto snapshot fallback)" else "Snapshot refresh only", style = TvType.bodySm, color = TvColors.InkMuted)
                                }
                            }
                        }

                        TvHoldToConfirmCard(
                            onConfirmed = {
                                app.ha.stopAndClear()
                                app.store.clearCredentials()
                                onSignedOut()
                            },
                            accent = TvColors.Rose,
                            modifier = Modifier.weight(0.9f).height(106.dp),
                        ) { _, holding, _ ->
                            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Icon(Icons.AutoMirrored.Filled.Logout, null, tint = TvColors.Rose, modifier = Modifier.size(24.dp))
                                Column {
                                    Text("Sign Out & Wipe TV", style = TvType.h3, color = TvColors.Ink)
                                    Text(if (holding) "Keep holding OK…" else "Hold OK to unlink", style = TvType.bodySm, color = TvColors.Rose)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
