package com.houseconsole.app.ui

import android.content.Context
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterConfig
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterLoadStatus
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterRuntimeState
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterTickInput
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvDailyRatio
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvHealthState
import com.houseconsole.core.ha.CoreEnergyProtection
import com.houseconsole.core.ha.CoreEnergyProtection.LoadSheddingConfig
import com.houseconsole.core.ha.CoreEnergyProtection.ShedHold
import com.houseconsole.core.ha.CoreEnergyProtection.ShedJournalEntry
import com.houseconsole.core.ha.MeasuredBillImpactEngine
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import androidx.core.content.edit

/**
 * Clean-room Energy UI cards for:
 * - #1.1 Priority-ordered Solar Surplus Arbiter (with Home Battery rank & BatteryPlausibility banner)
 * - #1.2 Clear-Sky PV Panel Health Detector (80th-percentile baseline & frozen alert reference)
 * - #3.2 Active Load-Shedding & Open-Window hold journal
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SurplusArbiterCard(
    config: ArbiterConfig,
    runtime: ArbiterRuntimeState,
    batteryRefused: Boolean,
    isAdmin: Boolean,
    isTuning: Boolean = true,
    onUpdateConfig: (ArbiterConfig) -> Unit,
) {
    val t = LocalWc.current
    val order = remember(config.priorityOrder, config.loads) {
        buildList {
            config.priorityOrder.forEach { if (it !in this) add(it) }
            if (CoreEnergyArbiterAndPvHealth.BATTERY_PRIORITY_ID !in this) add(CoreEnergyArbiterAndPvHealth.BATTERY_PRIORITY_ID)
            config.loads.map { it.entityId }.forEach { if (it !in this) add(it) }
        }
    }
    val loadsById = remember(config.loads) { config.loads.associateBy { it.entityId } }

    fun move(idx: Int, delta: Int) {
        val next = order.toMutableList()
        val dst = idx + delta
        if (dst !in next.indices) return
        val tmp = next[idx]; next[idx] = next[dst]; next[dst] = tmp
        onUpdateConfig(config.copy(priorityOrder = next))
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.SolarPower, null, tint = t.solar, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Free Solar Scheduler", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    runtime.statusNote.ifBlank { if (config.enabled) "Waiting for spare solar power" else "Runs appliances automatically when you have spare solar" },
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (runtime.meterStale || batteryRefused) t.alert else t.inkMuted,
                )
            }
            PlainExplainerButton("Free Solar Scheduler", "Turns on listed appliances only when extra rooftop solar would otherwise export to the grid.")
            if (isAdmin) {
                Switch(checked = config.enabled, onCheckedChange = { onUpdateConfig(config.copy(enabled = it)) })
            }
        }

        if (batteryRefused) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.alert.copy(alpha = 0.14f)).border(1.dp, t.alert.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.WarningAmber, null, tint = t.alert, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Battery reading contradicted solar/grid meters — compare with inverter app.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
            }
        }

        if (isTuning) {
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            var loadRank = 0
            order.forEachIndexed { idx, id ->
                val isBat = id == CoreEnergyArbiterAndPvHealth.BATTERY_PRIORITY_ID
                val load = loadsById[id]
                if (!isBat && load == null) return@forEachIndexed
                val displayRank = if (isBat) 0 else ++loadRank
                val rt = runtime.loadStates[id]
                val status = runCatching { ArbiterLoadStatus.valueOf(rt?.status ?: "WAITING") }.getOrDefault(ArbiterLoadStatus.WAITING)
                val badgeCol = when (status) {
                    ArbiterLoadStatus.GRANTED -> Color(0xFF16A34A)
                    ArbiterLoadStatus.GRANTED_IDLE -> Color(0xFF65A30D)
                    ArbiterLoadStatus.MANUAL_OVERRIDE -> if (t.dark) Color(0xFFF59E0B) else Color(0xFFB45309)
                    ArbiterLoadStatus.OFFLINE -> t.alert
                    else -> t.inkMuted
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (isBat) t.accent.copy(alpha = if (t.dark) 0.16f else 0.08f) else t.sunken)
                        .border(1.dp, if (isBat) t.accent.copy(alpha = 0.35f) else t.border, RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isBat) Icon(Icons.Filled.BatteryChargingFull, null, tint = t.accent, modifier = Modifier.size(17.dp))
                    else Text("$displayRank", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.inkDim, modifier = Modifier.width(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (isBat) "Home Battery (priority divider)" else load!!.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (isBat) "Above: share charging solar · Below: export only"
                            else "${(rt?.learnedWatts ?: load!!.nominalWatts).roundToInt()} W${if ((rt?.learnedRuns ?: 0) >= 3) " learned" else " nominal"}",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkMuted,
                        )
                    }
                    if (!isBat) {
                        Text(status.label, style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = badgeCol, modifier = Modifier.clip(RoundedCornerShape(50)).background(badgeCol.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp))
                    }
                    if (isAdmin) {
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable(enabled = idx > 0) { move(idx, -1) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.ArrowUpward, "Move up", tint = if (idx > 0) t.inkMuted else t.inkDim.copy(alpha = 0.3f), modifier = Modifier.size(18.dp))
                        }
                        Box(Modifier.size(40.dp).clip(CircleShape).clickable(enabled = idx < order.lastIndex) { move(idx, 1) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.ArrowDownward, "Move down", tint = if (idx < order.lastIndex) t.inkMuted else t.inkDim.copy(alpha = 0.3f), modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        if (runtime.timeline.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("TIMELINE", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            Canvas(Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(6.dp)).background(t.sunken)) {
                val n = runtime.timeline.size.coerceAtLeast(1)
                val barW = size.width / n
                runtime.timeline.forEachIndexed { idx, slot ->
                    val anyGranted = slot.stateByEntity.values.any { it == "GRANTED" }
                    val anyIdle = slot.stateByEntity.values.any { it == "GRANTED_IDLE" }
                    val anyManual = slot.stateByEntity.values.any { it == "MANUAL_OVERRIDE" }
                    val col = when {
                        anyManual -> Color(0xFFF59E0B)
                        anyGranted -> Color(0xFF16A34A)
                        anyIdle -> Color(0xFF86EFAC)
                        slot.surplusW > 200 -> Color(0xFF38BDF8).copy(alpha = 0.35f)
                        else -> Color.Transparent
                    }
                    if (col != Color.Transparent) drawRect(col, Offset(idx * barW, 0f), Size(barW - 1f, size.height))
                }
            }
        }

        if (runtime.journal.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            runtime.journal.takeLast(3).reversed().forEach { entry ->
                Text("• ${entry.reason}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        }
    }
}

@Composable
fun PvPanelHealthCard(
    health: PvHealthState,
    dailyRatios: List<PvDailyRatio>,
    isAdmin: Boolean,
    isTuning: Boolean = true,
    onResetBaseline: () -> Unit,
) {
    val t = LocalWc.current
    val accent = if (health.alertActive) t.alert else Color(0xFF16A34A)
    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (health.qualifyingDaysCount < 30) t.inkDim else accent))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Solar Panel Health", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(health.summary, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (health.alertActive) t.alert else t.inkMuted)
            }
            PlainExplainerButton("Solar Panel Health", "Checks sunny midday output against your best recent days to flag dirty or failing panels.")
            if (isAdmin && isTuning) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).clickable(onClick = onResetBaseline).padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Refresh, null, tint = t.inkMuted, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                        Text("Reset", style = WcType.label, color = t.inkMuted)
                    }
                }
            }
        }
        if (isTuning && dailyRatios.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            val ref = (health.frozenAlertRatio ?: health.baselineRatio ?: dailyRatios.maxOf { it.ratio }).coerceAtLeast(0.001)
            Canvas(Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(10.dp)).background(t.sunken).padding(6.dp)) {
                val recent = dailyRatios.takeLast(30)
                val step = size.width / recent.size.coerceAtLeast(1)
                val thrY = size.height * (1f - 0.90f / 1.15f).coerceIn(0f, 1f)
                drawLine(t.alert.copy(alpha = 0.55f), Offset(0f, thrY), Offset(size.width, thrY), strokeWidth = 2f)
                recent.forEachIndexed { idx, d ->
                    val frac = (d.ratio / (ref * 1.15)).toFloat().coerceIn(0.05f, 1f)
                    val h = size.height * frac
                    val col = if (d.ratio < ref * 0.90) t.alert else Color(0xFF16A34A)
                    drawRect(col, Offset(idx * step + 1f, size.height - h), Size((step - 2f).coerceAtLeast(2f), h))
                }
            }
        }
        if (isTuning) {
            Spacer(Modifier.height(6.dp))
            Text("Compares clear midday hours against the 80th percentile of trailing 180 qualifying days.", style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LoadSheddingCard(
    config: LoadSheddingConfig,
    gridImportW: Double?,
    holds: Map<String, ShedHold>,
    journal: List<ShedJournalEntry>,
    isAdmin: Boolean,
    isTuning: Boolean = true,
    onUpdateConfig: (LoadSheddingConfig) -> Unit,
) {
    val t = LocalWc.current
    val loadFrac = if (gridImportW != null && config.subscribedPowerW > 0) (gridImportW / config.subscribedPowerW).toFloat().coerceIn(0f, 1f) else 0f
    val barCol = when {
        loadFrac >= config.shedThresholdPct / 100f -> t.alert
        loadFrac >= config.restoreThresholdPct / 100f -> Color(0xFFF59E0B)
        else -> Color(0xFF16A34A)
    }
    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = barCol, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Main Fuse Guard", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    if (gridImportW != null) "${gridImportW.roundToInt()} W / ${config.subscribedPowerW.roundToInt()} W (pauses at ${config.shedThresholdPct}%)"
                    else "Pauses non-essential loads before tripping your main breaker",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
            PlainExplainerButton("Main Fuse Guard", "Temporarily pauses low-priority appliances when total power approaches your main breaker limit.")
            if (isAdmin) Switch(checked = config.enabled, onCheckedChange = { onUpdateConfig(config.copy(enabled = it)) })
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(t.sunken)) {
            Box(Modifier.fillMaxWidth(loadFrac).height(8.dp).clip(RoundedCornerShape(50)).background(barCol))
        }
        if (holds.isNotEmpty()) {
            val amber = if (t.dark) Color(0xFFF59E0B) else Color(0xFFB45309)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                holds.values.forEach { h ->
                    val label = if (h.reason == "window") "Window hold: ${h.entityId.substringAfter('.')}" else "Paused: ${h.entityId.substringAfter('.')}"
                    Text(label, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = amber, modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFF59E0B).copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 4.dp))
                }
            }
        }
        if (isTuning && journal.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            journal.takeLast(3).reversed().forEach { e ->
                Text("• ${e.action.uppercase()}: ${e.reason}", style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Stateful Energy Tab section wiring Surplus Arbiter, Clear-Sky PV Health & Load-Shedding to HA Brain + local fallback. */
@Composable
fun EnergyArbiterPvAndShedSection(
    entities: Map<String, Entity>,
    importKw: Double?,
    exportKw: Double?,
    batteryW: Double?,
    solarW: Double?,
    isAdmin: Boolean,
    ha: HaSocket,
) {
    val gridImportW = if (importKw != null || exportKw != null) ((importKw ?: 0.0) - (exportKw ?: 0.0)) * 1000.0 else null
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(ctx) { ctx.getSharedPreferences("energy_arbiter_prefs", Context.MODE_PRIVATE) }
    val json = remember { Json { ignoreUnknownKeys = true; encodeDefaults = true } }
    var arbiterCfg by remember { mutableStateOf(runCatching { json.decodeFromString<ArbiterConfig>(prefs.getString("arbiter_cfg", null) ?: "") }.getOrDefault(ArbiterConfig())) }
    var shedCfg by remember { mutableStateOf(runCatching { json.decodeFromString<LoadSheddingConfig>(prefs.getString("shed_cfg", null) ?: "") }.getOrDefault(LoadSheddingConfig())) }
    var dailyRatios by remember { mutableStateOf<List<PvDailyRatio>>(emptyList()) }
    var pvResetDate by remember { mutableStateOf<String?>(null) }
    var runtime by remember { mutableStateOf(ArbiterRuntimeState()) }
    var holds by remember { mutableStateOf<Map<String, ShedHold>>(emptyMap()) }
    var journal by remember { mutableStateOf<List<ShedJournalEntry>>(emptyList()) }
    var batPlausState by remember { mutableStateOf(CoreEnergyArbiterAndPvHealth.BatteryPlausibilityState()) }
    var stateVersion by remember { mutableStateOf<Long?>(null) }
    var syncError by remember { mutableStateOf<String?>(null) }

    val brainActive by ha.haBrainActive.collectAsStateWithLifecycle()
    LaunchedEffect(brainActive) {
        if (!brainActive) return@LaunchedEffect
        val raw = runCatching { ha.call(com.houseconsole.core.ha.HouseControlProtocol.CMD_GET_STATE) }.getOrNull() as? kotlinx.serialization.json.JsonObject ?: return@LaunchedEffect
        (raw["version"] as? JsonPrimitive)?.content?.toLongOrNull()?.let { stateVersion = it }
        CoreEnergyProtection.parseArbiterConfigFromHa(raw["surplus_arbiter"])?.let { arbiterCfg = it }
        val (ratios, resetIso) = CoreEnergyProtection.parsePvHealthFromHa(raw["pv_health"])
        if (ratios.isNotEmpty()) dailyRatios = ratios
        if (resetIso != null) pvResetDate = resetIso
        val (sCfg, sHolds, sJournal) = CoreEnergyProtection.parseLoadSheddingFromHa(raw["load_shedding"])
        if (sCfg != null) shedCfg = sCfg
        if (sHolds.isNotEmpty()) holds = sHolds
        if (sJournal.isNotEmpty()) journal = sJournal
    }

    val nowMs = clockMinute()
    LaunchedEffect(nowMs, entities, arbiterCfg, shedCfg, gridImportW, batteryW, solarW) {
        val nextPlaus = CoreEnergyArbiterAndPvHealth.evaluateBatteryPlausibility(
            batteryW ?: 0.0, gridImportW ?: 0.0, solarW, 0.0, null, nowMs, nowMs, nowMs, batPlausState,
        )
        batPlausState = nextPlaus
        val tick = CoreEnergyArbiterAndPvHealth.evaluateSurplusArbiterTick(
            arbiterCfg,
            ArbiterTickInput(nowMs, gridImportW, nowMs, batteryW, hasBattery = batteryW != null, batteryRefused = nextPlaus.refused, batteryMeasuredAtMs = nowMs,
                loadOnByEntity = arbiterCfg.loads.associate { it.entityId to (entities[it.entityId]?.on == true) },
                loadOnlineByEntity = arbiterCfg.loads.associate { it.entityId to (entities[it.entityId]?.available != false) }),
            runtime,
        )
        runtime = tick.state
        val shedRes = CoreEnergyProtection.evaluateLoadShedding(
            shedCfg, gridImportW, nowMs, holds,
            entities.mapValues { it.value.state }, entities.mapValues { it.value.double("temperature") }, entities.mapValues { it.value.on },
        )
        holds = shedRes.first
        if (shedRes.second.second.isNotEmpty()) journal = (journal + shedRes.second.second).takeLast(20)
    }
    val pvHealth = remember(dailyRatios, pvResetDate) { CoreEnergyArbiterAndPvHealth.evaluatePvHealth(dailyRatios, pvResetDate) }
    val appCfg by (ctx.applicationContext as com.houseconsole.app.HouseApp).config.config.collectAsStateWithLifecycle()
    val isTuning = appCfg.densityMode == com.houseconsole.app.core.AppConfig.DENSITY_TUNING
    var recorderBillSamples by remember { mutableStateOf<List<MeasuredBillImpactEngine.DailyMeterSample>>(emptyList()) }
    LaunchedEffect(isTuning, appCfg.entities, brainActive) {
        if (!isTuning) return@LaunchedEffect
        val ec = appCfg.entities
        val importId = ec.dailyGridImport.ifBlank { ec.gridImportPower }
        val exportId = ec.dailyGridExport.ifBlank { ec.gridExportPower }
        val solarId = ec.dailyPv.ifBlank { ec.pvPower }
        val ids = listOf(importId, exportId, solarId).filter { it.isNotBlank() }.distinct()
        if (ids.isEmpty()) {
            recorderBillSamples = emptyList()
            return@LaunchedEffect
        }
        val zone = ZoneId.systemDefault()
        val endMs = System.currentTimeMillis()
        val startMs = endMs - 14L * 86_400_000L
        val stats = runCatching {
            ha.statistics(ids, startMs, endMs, "day", types = listOf("change", "state", "mean"))
        }.getOrNull().orEmpty()
        fun extractDailyKwh(entityId: String, isEnergySensor: Boolean): Map<String, Double> {
            if (entityId.isBlank()) return emptyMap()
            val unit = entities[entityId]?.str("unit_of_measurement")?.lowercase().orEmpty()
            val out = linkedMapOf<String, Double>()
            stats[entityId].orEmpty().forEach { row ->
                val startTs = (row["start"] as? JsonPrimitive)?.longOrNull ?: return@forEach
                val rawChange = (row["change"] as? JsonPrimitive)?.doubleOrNull
                val rawMean = (row["mean"] as? JsonPrimitive)?.doubleOrNull
                val rawState = (row["state"] as? JsonPrimitive)?.doubleOrNull
                val kwh = if (isEnergySensor) {
                    val v = rawChange ?: rawState ?: return@forEach
                    if (unit == "wh") v / 1000.0 else v
                } else {
                    val m = rawMean ?: return@forEach
                    val kw = if (unit == "w") m / 1000.0 else m
                    kw * 24.0
                }
                if (kwh.isFinite() && kwh >= 0.0) {
                    val day = Instant.ofEpochMilli(startTs).atZone(zone).toLocalDate().toString()
                    out[day] = kwh
                }
            }
            return out
        }
        val tariff = ec.tariff
        val peak = if (tariff.useTou) tariff.peakRate else tariff.flatRate
        val offPeak = if (tariff.useTou) tariff.offPeakRate else tariff.flatRate
        recorderBillSamples = MeasuredBillImpactEngine.buildDailySamplesFromRecorder(
            importByDayKwh = extractDailyKwh(importId, isEnergySensor = importId == ec.dailyGridImport && ec.dailyGridImport.isNotBlank()),
            exportByDayKwh = extractDailyKwh(exportId, isEnergySensor = exportId == ec.dailyGridExport && ec.dailyGridExport.isNotBlank()),
            solarByDayKwh = extractDailyKwh(solarId, isEnergySensor = solarId == ec.dailyPv && ec.dailyPv.isNotBlank()),
            peakRate = peak,
            offPeakRate = offPeak,
            exportRate = tariff.feedInRate,
            dailySupply = tariff.dailySupply,
        )
    }
    val hasSolar = remember(solarW, entities) { solarW != null || entities.values.any { it.id.contains("solar", true) || it.id.contains("pv", true) } }
    val hasBattery = batteryW != null
    val hasGridMeter = gridImportW != null
    val showSolarCards = hasSolar || hasBattery || arbiterCfg.enabled || dailyRatios.isNotEmpty() || isTuning
    val showFuseCard = hasGridMeter || shedCfg.enabled || holds.isNotEmpty() || isTuning

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("ENERGY CONTROLS", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.4.sp), color = LocalWc.current.inkMuted)
            GlanceTuningToggleBar(isTuning = isTuning, onToggle = { t -> (ctx.applicationContext as com.houseconsole.app.HouseApp).config.update { it.copy(densityMode = if (t) com.houseconsole.app.core.AppConfig.DENSITY_TUNING else com.houseconsole.app.core.AppConfig.DENSITY_GLANCE) } })
        }
        syncError?.let { msg -> Text(msg, style = WcType.label, color = LocalWc.current.alert) }
        if (showSolarCards) {
        SurplusArbiterCard(arbiterCfg, runtime, batPlausState.refused, isAdmin, isTuning = isTuning) { next ->
            arbiterCfg = next
            prefs.edit { putString("arbiter_cfg", json.encodeToString(next)) }
            syncError = null
            scope.launch {
                val payload = buildJsonObject {
                    put("config", CoreEnergyProtection.arbiterConfigToHaJson(next))
                    stateVersion?.let { put("expected_version", JsonPrimitive(it)) }
                }
                runCatching { ha.call(CoreEnergyArbiterAndPvHealth.CMD_CONFIGURE_SURPLUS_ARBITER, payload) }
                    .onSuccess { res ->
                        ((res as? kotlinx.serialization.json.JsonObject)?.get("version") as? JsonPrimitive)
                            ?.content?.toLongOrNull()?.let { stateVersion = it }
                    }
                    .onFailure { err ->
                        val msg = err.message.orEmpty()
                        syncError = if (com.houseconsole.core.ha.HouseControlProtocol.ERR_VERSION_CONFLICT in msg) {
                            "Changed on another device — reopen Energy to refresh."
                        } else "Arbiter sync failed: $msg"
                    }
            }
        }
        PvPanelHealthCard(pvHealth, dailyRatios, isAdmin, isTuning = isTuning) {
            val today = LocalDate.now().toString()
            pvResetDate = today
            syncError = null
            scope.launch {
                runCatching { ha.call(CoreEnergyArbiterAndPvHealth.CMD_RESET_PV_BASELINE, buildJsonObject { put("reset_date_iso", JsonPrimitive(today)) }) }
                    .onSuccess { res ->
                        ((res as? kotlinx.serialization.json.JsonObject)?.get("version") as? JsonPrimitive)
                            ?.content?.toLongOrNull()?.let { stateVersion = it }
                    }
                    .onFailure { syncError = "PV baseline reset failed: ${it.message}" }
            }
        }
        }
        if (showFuseCard) {
        LoadSheddingCard(shedCfg, gridImportW, holds, journal, isAdmin, isTuning = isTuning) { next ->
            shedCfg = next
            prefs.edit { putString("shed_cfg", json.encodeToString(next)) }
            syncError = null
            scope.launch {
                val payload = buildJsonObject {
                    put("config", CoreEnergyProtection.loadSheddingConfigToHaJson(next))
                    stateVersion?.let { put("expected_version", JsonPrimitive(it)) }
                }
                runCatching { ha.call(CoreEnergyArbiterAndPvHealth.CMD_CONFIGURE_LOAD_SHEDDING, payload) }
                    .onSuccess { res ->
                        ((res as? kotlinx.serialization.json.JsonObject)?.get("version") as? JsonPrimitive)
                            ?.content?.toLongOrNull()?.let { stateVersion = it }
                    }
                    .onFailure { err ->
                        val msg = err.message.orEmpty()
                        syncError = if (com.houseconsole.core.ha.HouseControlProtocol.ERR_VERSION_CONFLICT in msg) {
                            "Changed on another device — reopen Energy to refresh."
                        } else "Load shedding sync failed: $msg"
                    }
            }
        }
        }
        if (isTuning) {
            val residentNames = remember(entities) { entities.values.filter { it.domain == "person" }.map { it.name.substringBefore(' ') }.distinct() }
            val monthlyBillEstimate = remember(entities, appCfg) {
                val now = com.houseconsole.app.core.EnergyNow(entities, appCfg)
                val imp = now.dImport
                val exp = now.dExport
                if (imp == null && exp == null) null
                else {
                    val daily = com.houseconsole.app.core.TariffCalculator.dailyNetCost(imp ?: 0.0, exp ?: 0.0, appCfg.entities.tariff)
                    (daily * 30.0).takeIf { it.isFinite() && it > 0.0 }
                }
            }
            MeasuredProofAndUtilityCard(
                currencySymbol = appCfg.entities.tariff.currencySymbol,
                residentNames = residentNames,
                monthlyBillEstimate = monthlyBillEstimate,
                dailySamples = recorderBillSamples,
                isAdmin = isAdmin,
            )
        }
        val houseApp = remember(ctx) { ctx.applicationContext as? com.houseconsole.app.HouseApp }
        EnergyMpcPlannerCard(
            appConfig = appCfg,
            entities = entities,
            fuseLimitW = if (shedCfg.enabled) shedCfg.subscribedPowerW else 0.0,
            onSaveTariff = if (isAdmin && houseApp != null) ({ nextTariff ->
                houseApp.config.update { c -> c.copy(entities = c.entities.copy(tariff = nextTariff)) }
                scope.launch {
                    runCatching {
                        val shared = houseApp.config.current.toSharedHomeConfig()
                        ha.saveSharedConfig(shared)
                        houseApp.config.markConfigSynced(shared.updatedAt)
                    }
                }
            }) else null,
        )
    }
}
