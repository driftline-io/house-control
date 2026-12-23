package com.houseconsole.app.ui

import androidx.compose.foundation.lazy.staggeredgrid.items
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/** What the appliance cards ask of Home Assistant. */
interface ApplianceActions { fun toggle(id: String); fun press(id: String); fun number(id: String, v: Double); fun vacuum(id: String, service: String) }

private fun cap(s: String?) = s?.takeIf { it !in setOf("unknown", "unavailable", "") }?.replace('_', ' ')?.replaceFirstChar(Char::uppercase) ?: "—"

/** Active or recently finished appliance cycle for Overview glance pills & Devices active count. */
data class ApplianceCycle(
    val key: String,
    val icon: String,
    val name: String,
    val status: String,
    val finished: Boolean,
    val accent: Color,
)

private fun fmtRemainingMins(mins: Long): String = when {
    mins <= 0L -> "Almost done"
    mins < 60L -> "${mins}m left"
    else -> "${mins / 60}h ${mins % 60}m"
}

private fun finishTimeRemaining(iso: String?): String? {
    val s = iso?.takeIf { it.isNotBlank() && it !in setOf("unknown", "unavailable") } ?: return null
    val endMs = runCatching { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull() ?: return null
    val mins = ((endMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
    return fmtRemainingMins(mins)
}

private val IDLE_PHASES = setOf("", "unknown", "unavailable", "not_running", "not running", "no_program", "no program", "off", "idle", "ready", "inactive", "finished", "done", "complete", "completed")

fun activeApplianceCycles(
    entities: Map<String, Entity>,
    ec: com.houseconsole.app.core.EntityConfig = com.houseconsole.app.core.Endpoints.currentConfig().entities,
): List<ApplianceCycle> = buildList {
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }

    // 1. Washing machine
    val wPower = ent(ec.washerSwitch)?.on == true
    val wWatts = ent(ec.washerPower)?.state?.toDoubleOrNull() ?: 0.0
    val wPhaseRaw = ent(ec.washerPhase)?.state?.lowercase()?.trim().orEmpty()
    val wPhase = cap(wPhaseRaw).takeIf { it != "—" && wPhaseRaw !in IDLE_PHASES }
    val wRem = ent(ec.washerRemaining)?.state?.toDoubleOrNull()?.toLong()
    val wRunning = (wPower && (wPhase != null || (wRem != null && wRem > 0))) || wWatts >= 15.0
    if (wRunning) {
        val label = when {
            wRem != null && wRem > 0 -> fmtRemainingMins(wRem)
            wPhase != null -> wPhase
            wWatts >= 15.0 -> "${Math.round(wWatts)} W"
            else -> "Running"
        }
        add(ApplianceCycle("appliance_washer", "washing-machine", "WASHER", label, false, Color(0xFF1684C4)))
    }

    // 2. Clothes dryer
    val dBool = ent(ec.dryerRunning)?.on == true
    val dWatts = ent(ec.dryerPower)?.state?.toDoubleOrNull() ?: 0.0
    val dRunning = dBool || dWatts >= 15.0
    if (dRunning) {
        val label = if (dWatts >= 15.0) "${Math.round(dWatts)} W" else "Running"
        add(ApplianceCycle("appliance_dryer", "tumble-dryer", "DRYER", label, false, WcTokens.Amber))
    }

    // 3. Dishwasher
    val dwOp = ent(ec.dishwasherState)?.state?.lowercase()?.trim().orEmpty()
    val dwWatts = ent(ec.dishwasherPower)?.state?.toDoubleOrNull() ?: 0.0
    val dwRem = finishTimeRemaining(ent(ec.dishwasherFinishTime)?.state)
    val dwRunning = dwOp in setOf("run", "running", "delayed_start", "pause", "paused") || dwWatts >= 15.0
    if (dwRunning) {
        val label = when {
            dwOp == "paused" || dwOp == "pause" -> "Paused"
            dwRem != null -> dwRem
            dwWatts >= 15.0 -> "${Math.round(dwWatts)} W"
            else -> "Running"
        }
        add(ApplianceCycle("appliance_dishwasher", "dishwasher", "DISHWASHER", label, false, Color(0xFF1684C4)))
    }
}

private sealed interface DeviceCardItem {
    val key: String
    val displayName: String
    val lastUsedSec: Double

    data class Vacuum(val entity: Entity, override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = entity.id
        override val displayName: String = entity.name
    }
    data class Coffee(override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = "device_coffee"
        override val displayName: String = "Coffee machine"
    }
    data class Pool(override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = "device_pool"
        override val displayName: String = "Pool"
    }
    data class Washer(override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = "device_washer"
        override val displayName: String = "Washing machine"
    }
    data class Dryer(override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = "device_dryer"
        override val displayName: String = "Clothes dryer"
    }
    data class Dishwasher(override val lastUsedSec: Double) : DeviceCardItem {
        override val key: String = "device_dishwasher"
        override val displayName: String = "Dishwasher"
    }
}

/** The Devices tab: Robot Vacuum, Pool, Coffee Machine, and Laundry & Kitchen cards sorted by most recently used (default) or A–Z. */
@Composable
fun DevicesTab(
    entities: Map<String, Entity>,
    act: ApplianceActions,
    onOpenVacuum: (String) -> Unit,
    onTogglePool: (String) -> Unit,
) {
    val t = LocalWc.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val ec = cfg.entities
    val gridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var sortMode by rememberTabSortMode("devices")
    val localTouches by EntityRecencyStore.touches.collectAsState()
    val historyTimes by EntityRecencyStore.historyTimes.collectAsState()
    LaunchedEffect(Unit) { EntityRecencyStore.flush() }

    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }
    val vacuums = entities.values.filter { it.domain == "vacuum" }
    val hasPool = com.houseconsole.app.core.EntityResolver.hasPool(cfg, entities)
    val hasCoffee = ent(ec.coffeeSwitch) != null
    val hasWasher = ent(ec.washerSwitch) != null || ent(ec.washerStatus) != null || ent(ec.washerPower) != null
    val hasDryer = ent(ec.dryerStatus) != null || ent(ec.dryerRunning) != null || ent(ec.dryerPower) != null
    val hasDishwasher = ent(ec.dishwasherState) != null || ent(ec.dishwasherStatus) != null || ent(ec.dishwasherPower) != null
    val summary = remember(cfg, entities) { computeDevicesSummary(cfg, entities) }
    val activeCount = summary.activeDevices

    val deviceItems = rememberDelayedOrder(
        items = sortByMode(
            items = buildList {
                vacuums.forEach { vac ->
                    add(DeviceCardItem.Vacuum(vac, effectiveLastUsedSec(vac, localTouches, historyTimes)))
                }
                if (hasCoffee) {
                    add(
                        DeviceCardItem.Coffee(
                            effectiveGroupLastUsedSec(
                                listOf(
                                    ec.coffeeSwitch,
                                    ec.coffeeBrewing,
                                    ec.coffeeSteamBoiler,
                                    ec.coffeeBackflush,
                                    ec.coffeeStartBackflush,
                                    ec.coffeeTargetTemp,
                                    ec.coffeeTotalCoffees,
                                    ec.coffeeTotalFlushes,
                                ),
                                entities,
                                localTouches,
                                historyTimes = historyTimes,
                            ),
                        ),
                    )
                }
                if (hasPool) {
                    add(
                        DeviceCardItem.Pool(
                            effectiveGroupLastUsedSec(
                                listOf(ec.poolHeater, ec.poolPump, ec.poolLights, ec.poolJets, ec.poolBubbles),
                                entities,
                                localTouches,
                                historyTimes = historyTimes,
                            ),
                        ),
                    )
                }
                if (hasWasher) {
                    add(
                        DeviceCardItem.Washer(
                            effectiveGroupLastUsedSec(
                                listOf(
                                    ec.washerSwitch,
                                    ec.washerStatus,
                                    ec.washerPhase,
                                    ec.washerProgram,
                                    ec.washerStart,
                                    ec.washerPause,
                                    ec.washerStop,
                                    ec.washerDoor,
                                ),
                                entities,
                                localTouches,
                                activePowerIds = listOf(ec.washerPower),
                                historyTimes = historyTimes,
                            ),
                        ),
                    )
                }
                if (hasDryer) {
                    add(
                        DeviceCardItem.Dryer(
                            effectiveGroupLastUsedSec(
                                listOf(ec.dryerRunning, ec.dryerStatus),
                                entities,
                                localTouches,
                                activePowerIds = listOf(ec.dryerPower),
                                historyTimes = historyTimes,
                            ),
                        ),
                    )
                }
                if (hasDishwasher) {
                    add(
                        DeviceCardItem.Dishwasher(
                            effectiveGroupLastUsedSec(
                                listOf(
                                    ec.dishwasherState,
                                    ec.dishwasherStatus,
                                    ec.dishwasherActiveProgram,
                                    ec.dishwasherSelectedProgram,
                                    ec.dishwasherDoor,
                                    ec.dishwasherStop,
                                ),
                                entities,
                                localTouches,
                                activePowerIds = listOf(ec.dishwasherPower),
                                historyTimes = historyTimes,
                            ),
                        ),
                    )
                }
            },
            mode = sortMode,
            nameOf = { it.displayName },
            lastUsedSecOf = { it.lastUsedSec },
        ),
        keyOf = { it.key },
        immediateKey = sortMode,
    )

    TabGrid(360.dp, 14.dp, state = gridState) {
        item(key = "devices_summary", span = FullLine) {
            DevicesSummaryCard(summary = summary, onOpenVacuum = onOpenVacuum)
        }
        if (deviceItems.isEmpty()) {
            item(key = "devices_empty", span = FullLine) {
                WcCard(padding = 24.dp) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        MdiIcon("devices", t.inkDim, Modifier.size(32.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("No home devices configured", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Vacuums, laundry appliances, dishwashers, pool controllers, and coffee machines will appear here once linked in Home Assistant or Settings.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            item(key = "devices_hdr_main", span = FullLine) {
                Row(Modifier.rise().fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "HOME DEVICES",
                        style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (activeCount == 0) "ALL IDLE" else "$activeCount ACTIVE",
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                        color = if (activeCount > 0) WcTokens.Amber else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Spacer(Modifier.width(10.dp))
                    TabSortPill(sortMode, onToggle = {
                        sortMode = sortMode.next()
                        scope.launch { gridState.animateScrollToItem(0) }
                    })
                }
            }
        }
        items(deviceItems, key = { it.key }) { item ->
            Box(
                Modifier.animateItem(
                    placementSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                    ),
                ),
            ) {
                when (item) {
                    is DeviceCardItem.Vacuum -> VacuumCard(item.entity, act) { onOpenVacuum(item.entity.id) }
                    is DeviceCardItem.Coffee -> CoffeeCard(entities, act)
                    is DeviceCardItem.Pool -> PoolCard(entities, onOpenRobot = onOpenVacuum, onToggle = onTogglePool)
                    is DeviceCardItem.Washer -> WasherCard(entities, act)
                    is DeviceCardItem.Dryer -> DryerCard(entities)
                    is DeviceCardItem.Dishwasher -> DishwasherCard(entities, act)
                }
            }
        }
    }
}

@Composable
private fun Head(icon: String, name: String, status: String, on: Boolean, toggle: (() -> Unit)?) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                .background(if (on) WcTokens.Amber.copy(alpha = 0.16f) else t.sunken),
            contentAlignment = Alignment.Center,
        ) {
            MdiIcon(icon, if (on) WcTokens.Amber else t.inkMuted, Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status.uppercase(), style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold), color = if (on) WcTokens.Amber else t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (toggle != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .background(if (on) WcTokens.Amber else t.sunken)
                    .border(1.dp, if (on) Color.Transparent else t.border, CircleShape)
                    .clickable(onClick = toggle),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("power", if (on) Color.White else t.ink, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun Btn(icon: String, label: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val t = LocalWc.current
    Column(
        modifier.clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 6.dp, vertical = 11.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MdiIcon(icon, if (enabled) t.ink else t.inkDim, Modifier.size(20.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
            color = if (enabled) t.ink else t.inkDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Coffee machine card: on/off, brewing, steam boiler, target temperature, backflush, counts. */
@Composable
fun CoffeeCard(e: Map<String, Entity>, act: ApplianceActions) {
    val t = LocalWc.current
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it] }
    val power = ent(ec.coffeeSwitch) ?: return
    val brewing = ent(ec.coffeeBrewing)?.on == true
    val empty = ent(ec.coffeeTankEmpty)?.on == true
    val target = ent(ec.coffeeTargetTemp)
    WcCard(padding = 20.dp) {
        Head("coffee", "Coffee machine", when { empty -> "Water tank empty"; brewing -> "Brewing"; ent(ec.coffeeBackflush)?.on == true -> "Backflushing"; power.on -> "On"; else -> "Off" }, power.on) { act.toggle(power.id) }
        target?.state?.toDoubleOrNull()?.let { v ->
            Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Coffee boiler", style = WcType.body, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(t.sunken).clickable { act.number(target.id, v - 0.5) }, contentAlignment = Alignment.Center) { MdiIcon("minus", t.ink, Modifier.size(22.dp)) }
                TweenText("%.1f°".format(v), WcType.headlineSm, t.ink, Modifier.padding(horizontal = 10.dp))
                Box(Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(t.sunken).clickable { act.number(target.id, v + 0.5) }, contentAlignment = Alignment.Center) { MdiIcon("plus", t.ink, Modifier.size(22.dp)) }
            }
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ent(ec.coffeeSteamBoiler)?.let { s -> Btn("kettle-steam", if (s.on) "Steam on" else "Steam off", Modifier.weight(1f)) { act.toggle(s.id) } }
            ent(ec.coffeeStartBackflush)?.let { b -> Btn("water-sync", "Backflush", Modifier.weight(1f), enabled = power.on) { act.press(b.id) } }
        }
        val stats = listOfNotNull(
            ent(ec.coffeeTotalCoffees)?.state?.toDoubleOrNull()?.let { "${it.toInt()} coffees" },
            ent(ec.coffeeTotalFlushes)?.state?.toDoubleOrNull()?.let { "${it.toInt()} flushes" },
        ).joinToString(" · ")
        if (stats.isNotEmpty()) Text(stats, style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.padding(top = 12.dp))
    }
}

/** Simple status appliance card: a status written into an input_text. */
@Composable
fun StatusApplianceCard(name: String, icon: String, status: Entity?) {
    val s = cap(status?.state)
    WcCard(padding = 20.dp) { Head(icon, name, s, s !in setOf("—", "Off", "Idle", "Done", "Finished"), null) }
}

/** Washer card: power, program and phase, time left, live power draw, start/pause/stop, door and problems. */
@Composable
fun WasherCard(e: Map<String, Entity>, act: ApplianceActions) {
    val t = LocalWc.current
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it] }
    val power = ent(ec.washerSwitch)
    val watts = ent(ec.washerPower)?.state?.toDoubleOrNull() ?: 0.0
    val phaseRaw = ent(ec.washerPhase)?.state?.lowercase()?.trim().orEmpty()
    val phase = cap(phaseRaw).takeIf { it != "—" && phaseRaw !in IDLE_PHASES }
    val progRaw = ent(ec.washerProgram)?.state?.lowercase()?.trim().orEmpty()
    val prog = cap(progRaw).takeIf { it != "—" && progRaw !in IDLE_PHASES }
    val leftMin = ent(ec.washerRemaining)?.state?.toDoubleOrNull()?.toLong()
    val left = leftMin?.takeIf { it > 0 }?.let { fmtRemainingMins(it) }
    val active = (power?.on == true && (phase != null || left != null)) || watts >= 15.0
    val statusStr = if (!active) {
        if (power?.on == true) "Standby" else "Off"
    } else {
        listOfNotNull(
            prog,
            phase,
            left,
            if (watts >= 15.0) "${Math.round(watts)} W" else null,
        ).joinToString(" · ").ifEmpty { "Running" }
    }
    WcCard(padding = 18.dp) {
        Head("washing-machine", "Washing machine", statusStr, active, power?.let { p -> { act.toggle(p.id) } })
        if (!active) {
            ApplianceCostBadge(kwhPerCycle = 1.2, entities = e)
        }
        if (ent(ec.washerProblem)?.on == true) Text("Needs attention", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert, modifier = Modifier.padding(top = 10.dp))
        if (ent(ec.washerDoor)?.on == true) Text("Door open", style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.padding(top = 6.dp))
        if (power?.on == true && (ec.washerStart.isNotBlank() || ec.washerPause.isNotBlank() || ec.washerStop.isNotBlank())) {
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (ec.washerStart.isNotBlank()) Btn("play", "Start", Modifier.weight(1f)) { act.press(ec.washerStart) }
                if (ec.washerPause.isNotBlank()) Btn("pause", "Pause", Modifier.weight(1f)) { act.press(ec.washerPause) }
                if (ec.washerStop.isNotBlank()) Btn("stop", "Stop", Modifier.weight(1f)) { act.press(ec.washerStop) }
            }
        }
    }
}

/** Clothes dryer Bento card: running state and live power draw. */
@Composable
fun DryerCard(e: Map<String, Entity>) {
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it] }
    val running = ent(ec.dryerRunning)?.on == true
    val watts = ent(ec.dryerPower)?.state?.toDoubleOrNull() ?: 0.0
    val active = running || watts >= 15.0
    val statusStr = if (!active) {
        "Off"
    } else {
        listOfNotNull("Running", if (watts >= 15.0) "${Math.round(watts)} W" else null).joinToString(" · ")
    }
    WcCard(padding = 18.dp) {
        Head("tumble-dryer", "Clothes dryer", statusStr, active, null)
        if (!active) {
            ApplianceCostBadge(kwhPerCycle = 2.4, entities = e)
        }
    }
}

@Composable
private fun ApplianceCostBadge(kwhPerCycle: Double, entities: Map<String, Entity>) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val now = java.time.ZonedDateTime.now(homeZone)
    val hint = androidx.compose.runtime.remember(cfg.entities.tariff, entities.size, now.hour, homeZone) {
        com.houseconsole.app.core.HouseIntelligence.applianceCostHint(kwhPerCycle, cfg, entities, now)
    } ?: return
    val (label, isCheap) = hint
    val col = if (isCheap) Color(0xFF119B67) else t.inkMuted
    Spacer(Modifier.height(8.dp))
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (isCheap) col.copy(alpha = 0.14f) else t.sunken)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(label, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = col)
    }
}

/** Dishwasher Bento card: operation state, program, finish countdown, door state, live wattage, and stop control. */
@Composable
fun DishwasherCard(e: Map<String, Entity>, act: ApplianceActions) {
    val t = LocalWc.current
    val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it] }
    val op = ent(ec.dishwasherState)?.state?.lowercase()?.trim().orEmpty()
    val txt = cap(ent(ec.dishwasherStatus)?.state).takeIf { it != "—" }
    val watts = ent(ec.dishwasherPower)?.state?.toDoubleOrNull() ?: 0.0
    val rem = finishTimeRemaining(ent(ec.dishwasherFinishTime)?.state)
    val progRaw = (ent(ec.dishwasherActiveProgram)?.state?.takeIf { it !in setOf("unknown", "unavailable", "") }
        ?: ent(ec.dishwasherSelectedProgram)?.state?.takeIf { it !in setOf("unknown", "unavailable", "") })
    val prog = progRaw?.substringAfterLast("program_")
        ?.replace('_', ' ')
        ?.split(' ')
        ?.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    val doorOpen = ent(ec.dishwasherDoor)?.state?.equals("open", true) == true
    val active = op in setOf("run", "running", "delayed_start", "pause", "paused") || watts >= 15.0 || txt?.lowercase() in setOf("running", "started")
    val statusStr = listOfNotNull(
        when {
            op in setOf("run", "running") -> "Running"
            op == "finished" -> "Finished"
            op == "ready" -> "Ready"
            op.isNotBlank() && op !in setOf("unknown", "unavailable") -> cap(op)
            else -> txt ?: "Idle"
        },
        rem,
        if (watts >= 15.0) "${Math.round(watts)} W" else null,
    ).joinToString(" · ")
    WcCard(padding = 18.dp) {
        Head("dishwasher", "Dishwasher", statusStr, active, null)
        if (!active) {
            ApplianceCostBadge(kwhPerCycle = 1.5, entities = e)
        }
        val meta = listOfNotNull(
            prog?.let { "Program: $it" },
            if (doorOpen) "Door open" else null,
        ).joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(meta, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted, modifier = Modifier.padding(top = 10.dp))
        }
        if (active && ent(ec.dishwasherStop) != null) {
            Row(Modifier.padding(top = 12.dp)) {
                Btn("stop", "Stop program", Modifier.fillMaxWidth()) { act.press(ec.dishwasherStop) }
            }
        }
    }
}

/** vacuum-control.js: state and battery, start/pause, dock, and its fan speeds. Tap the header to open the full slide-up sheet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VacuumCard(v: Entity, act: ApplianceActions, onOpen: (() -> Unit)? = null) {
    val t = LocalWc.current
    val isPool = v.id.contains("pool", ignoreCase = true) || v.name.contains("pool", ignoreCase = true)
    val offline = v.str("status") == "disconnected" || v.state == "unavailable"
    val active = !offline && v.state in setOf("cleaning", "returning")
    val batt = v.double("battery_level")?.toInt()?.coerceIn(0, 100)
    val statusText = if (offline) "Offline" else listOfNotNull(cap(v.state), batt?.let { "$it%" }).joinToString(" · ")
    WcCard(padding = 20.dp, onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (active) (if (isPool) Color(0xFF1272AC) else WcTokens.Amber).copy(alpha = 0.16f) else t.sunken),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (isPool) "pool" else "robot-vacuum", if (active) (if (isPool) Color(0xFF1272AC) else WcTokens.Amber) else t.ink, Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(v.name, style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusText, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (onOpen != null) MdiIcon("chevron-right", t.inkMuted, Modifier.size(22.dp))
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Btn(if (active) "pause" else "play", if (active) "Pause" else "Clean", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, if (active) "pause" else "start") }
            Btn("home-import-outline", if (isPool) "Lift" else "Dock", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "return_to_base") }
        }
        val speeds = v.strings("fan_speed_list")
        if (speeds.isNotEmpty()) {
            val cur = v.str("fan_speed")
            if (speeds.size <= 4) {
                Row(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(4.dp)) {
                    speeds.forEach { sp ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (sp == cur) t.surface else Color.Transparent).clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }.padding(horizontal = 4.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                            Text(cap(sp), style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            } else {
                FlowRow(
                    Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    speeds.forEach { sp ->
                        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(if (sp == cur) t.surface else Color.Transparent).clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }.padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(cap(sp), style = WcType.bodySm, color = t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/** Slide-up control sheet for both the robot vacuum cleaner and the robot pool cleaner. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VacuumSheet(v: Entity, act: ApplianceActions, onClose: () -> Unit) {
    val t = LocalWc.current
    val isPool = v.id.contains("pool", ignoreCase = true) || v.name.contains("pool", ignoreCase = true)
    val accent = if (isPool) Color(0xFF1272AC) else WcTokens.Amber
    val offline = v.str("status") == "disconnected" || v.state == "unavailable"
    val active = !offline && v.state in setOf("cleaning", "returning")
    val batt = v.double("battery_level")?.toInt()?.coerceIn(0, 100)
    val statusAttr = v.str("status")?.takeIf { it.isNotBlank() && !it.equals(v.state, ignoreCase = true) }
    val speeds = v.strings("fan_speed_list")
    val curSpeed = v.str("fan_speed")?.takeIf { it.isNotBlank() }

    ModalBottomSheet(onDismissRequest = onClose, containerColor = t.surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 20.dp),
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) accent.copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon(if (isPool) "pool" else "robot-vacuum", if (active) accent else t.ink, Modifier.size(28.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (isPool) "POOL CLEANER" else "ROBOT VACUUM", style = WcType.label, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(v.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (batt != null) {
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("battery-outline", if (batt <= 20) t.alert else t.inkMuted, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("$batt%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                    }
                }
            }

            // Live state hero pill
            Row(
                Modifier
                    .padding(top = 18.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) accent.copy(alpha = 0.12f) else t.sunken)
                    .then(if (active) Modifier.border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(16.dp)) else Modifier)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (offline) t.inkDim else if (active) accent else t.accent2))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (offline) "Offline" else cap(v.state), style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!offline && statusAttr != null) {
                        Text(cap(statusAttr), style = WcType.bodySm, color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (curSpeed != null && !offline) {
                    Spacer(Modifier.width(8.dp))
                    Text(cap(curSpeed), style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = accent, maxLines = 1, softWrap = false)
                }
            }

            // Primary controls
            Row(Modifier.padding(top = 16.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (offline) t.sunken else accent)
                        .clickable(enabled = !offline) { act.vacuum(v.id, if (active) "pause" else "start") }
                        .padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MdiIcon(if (active) "pause" else "play", if (offline) t.inkDim else Color.White, Modifier.size(24.dp))
                    Spacer(Modifier.height(4.dp))
                    Text(if (active) "Pause" else "Start", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (offline) t.inkDim else Color.White)
                }
                Btn("stop", "Stop", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "stop") }
                Btn("home-import-outline", if (isPool) "Lift" else "Dock", Modifier.weight(1f), enabled = !offline) { act.vacuum(v.id, "return_to_base") }
            }

            // Mode / Suction speed chips
            if (speeds.isNotEmpty()) {
                Text(
                    if (isPool) "CLEANING MODE" else "SUCTION POWER",
                    style = WcType.label,
                    color = t.inkMuted,
                    modifier = Modifier.padding(top = 20.dp, bottom = 10.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    speeds.forEach { sp ->
                        val sel = sp == curSpeed
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) accent else t.sunken)
                                .clickable(enabled = !offline) { act.vacuum("${v.id}|$sp", "set_fan_speed") }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(cap(sp), style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                        }
                    }
                }
            }
        }
    }
}

/** switch-control.js, plainly: a switch's name, state and toggle. */
@Composable
fun SwitchCard(s: Entity, act: ApplianceActions) { WcCard(padding = 20.dp) { Head("toggle-switch-outline", s.name, cap(s.state), s.on) { act.toggle(s.id) } } }

