package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.house
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Semantic energy palette mapped dynamically to A2 Luminous Stone (and A2+ AA in High Contrast mode)
private val COL_SOLAR: Color @Composable get() = LocalWc.current.solar
private val COL_BATTERY: Color @Composable get() = LocalWc.current.battery
private val COL_BAT_OUT: Color @Composable get() = if (LocalWc.current.dark) Color(0xFF2BC4B2) else Color(0xFF0E8E80)
private val COL_BAT_IN: Color @Composable get() = LocalWc.current.ev
private val COL_HOUSE: Color @Composable get() = LocalWc.current.house
private val COL_GRID: Color @Composable get() = LocalWc.current.cool
private val COL_EXPORT: Color @Composable get() = LocalWc.current.export
private val COL_CAR: Color @Composable get() = LocalWc.current.ev

fun hasEnergyData(entities: Map<String, Entity>): Boolean {
    val x = EnergyNow(entities)
    return x.solarKw != null || x.loadKw != null || x.batteryKw != null || x.importKw != null || x.exportKw != null || x.soc != null
}

/** Backward-compatible UI alias referencing the core [com.houseconsole.app.core.EnergyNow] model. */
typealias EnergyNow = com.houseconsole.app.core.EnergyNow

fun powerText(kw: Double?): String = when {
    kw == null -> "—"
    abs(kw) < 1.0 -> "${(abs(kw) * 1000).roundToInt()} W"
    else -> "%.2f kW".format(abs(kw))
}

private fun powerParts(kw: Double?): Pair<String, String> = when {
    kw == null -> "—" to ""
    abs(kw) < 1.0 -> "${(abs(kw) * 1000).roundToInt()}" to "W"
    else -> "%.2f".format(abs(kw)) to "kW"
}

private fun kwh(v: Double?, digits: Int = if (v != null && abs(v) < 10) 1 else 1) =
    v?.let { "%.${digits}f kWh".format(it) } ?: "—"

private fun pos(v: Double?) = if (v != null && v > 0) v else 0.0

data class Headline(val tone: Color, val icon: ImageVector, val title: String, val detail: String)

fun energyHeadline(x: EnergyNow): Headline {
    val on = 0.1
    val solar = pos(x.solarKw); val load = pos(x.loadKw); val imp = pos(x.importKw); val exp = pos(x.exportKw)
    val charge = pos(x.batteryKw); val discharge = pos(x.batteryKw?.let { -it })
    val sunny = solar > on; val house = "House using ${powerText(load)}"
    val purple = Color(0xFF8B5CF6); val green = Color(0xFF13A46D); val blue = Color(0xFF588DFF); val grey = Color(0xFF8A8F98)
    return when {
        charge > on && imp > on && imp > solar -> Headline(blue, Icons.Filled.BatteryChargingFull, "Battery charging from the grid", listOfNotNull("${powerText(imp)} from the grid", "${powerText(charge)} into the battery", if (sunny) "solar ${powerText(solar)}" else null).joinToString(" · "))
        sunny && solar >= load - 0.05 -> Headline(green, Icons.Filled.WbSunny, "Solar is running the house", listOfNotNull(house, if (charge > on) "${powerText(charge)} spare into the battery" else null, if (exp > on) "${powerText(exp)} out to the grid" else null).joinToString(" · "))
        discharge > on && imp <= on -> Headline(purple, Icons.Filled.Home, "The battery is powering the house", if (sunny) "$house · solar helping with ${powerText(solar)}" else house)
        discharge > on && imp > on -> Headline(purple, Icons.Filled.Home, "Battery and grid sharing the load", "Battery ${powerText(discharge)} · grid ${powerText(imp)}")
        sunny && imp > on -> Headline(green, Icons.Filled.SolarPower, "Solar and grid sharing the load", "Solar ${powerText(solar)} · grid ${powerText(imp)}")
        imp > on -> Headline(blue, Icons.Filled.ElectricalServices, "The grid is powering the house", "$house · battery ${if ((x.soc ?: 100.0) <= 7) "is empty" else "is resting"}")
        else -> Headline(grey, Icons.Filled.Bolt, "All quiet", house)
    }
}

fun batteryOutlook(x: EnergyNow, zone: ZoneId = ZoneId.systemDefault(), use12HourClock: Boolean = false): Pair<String, String> {
    val soc = x.soc ?: return "—" to ""
    val cap = x.capacity ?: return "—" to ""
    val kw = x.batteryKw
    val kwhNow = soc / 100.0 * cap
    val homeTag = if (ZoneId.systemDefault() != zone) " · home time" else ""
    fun at(hours: Double): String {
        val now = ZonedDateTime.now(zone)
        val t = now.plusSeconds((hours * 3600).toLong()).let { it.withMinute(it.minute / 5 * 5) }
        val pattern = if (use12HourClock) "h:mm a" else "HH:mm"
        val txt = DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(t)
        return (if (t.toLocalDate() == now.toLocalDate()) txt else "$txt tomorrow") + homeTag
    }
    fun dur(hours: Double): String {
        val mins = (hours * 60).roundToInt().coerceAtLeast(1)
        val h = mins / 60; val m = mins % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }
    return when {
        kw != null && kw < -0.08 -> {
            val usable = kwhNow - 0.05 * cap
            if (usable <= 0) "At reserve level" to "Power comes from the grid now"
            else {
                val h = usable / -kw
                (if (h > 24) "Lasts > 24h" else "${dur(h)} remaining (~${at(h)})") to "Discharging ${powerText(kw)}"
            }
        }
        kw != null && kw > 0.08 -> {
            if (soc >= 99.5) "Full" to "Topping up"
            else {
                val h = (cap - kwhNow) / kw
                (if (h > 24) "Charging slowly" else "${dur(h)} until full (~${at(h)})") to "Charging ${powerText(kw)}"
            }
        }
        else -> if (soc >= 99.0) "Full" to "Holding steady" else "Holding steady" to "Not charging or discharging"
    }
}

private data class EnergyHour(
    val hour: Int,
    val solar: Double = 0.0,
    val load: Double = 0.0,
    val gridIn: Double = 0.0,
    val gridOut: Double = 0.0,
    val batCharge: Double = 0.0,
    val batDischarge: Double = 0.0,
    val soc: Double? = null,
    val forecastKw: Double? = null,
    val hasData: Boolean = false,
)

private data class SolarDayBar(val label: String, val kwh: Double, val isToday: Boolean = false)

private data class EnergySeries(
    val hours: List<EnergyHour> = emptyList(),
    val soc24h: List<Pair<Long, Double>> = emptyList(),
    val recentDays: List<SolarDayBar> = emptyList(),
    val peakKw: Double? = null,
    val peakHour: Int? = null,
)

/** The upgraded Energy tab: Live Sankey Flow, Home Battery, Solar vs Forecast, Energy Usage Today, and EV. */
@Composable
fun EnergyTab(
    entities: Map<String, Entity>,
    online: Boolean = true,
    stats: (suspend (List<String>, Long, Long, String) -> Map<String, List<JsonObject>>)? = null,
    onOpenHistory: ((Entity) -> Unit)? = null,
    onSaveEntityConfig: ((com.houseconsole.app.core.EntityConfig) -> Unit)? = null,
    onTurnOffEntity: ((String) -> Unit)? = null,
    onRunAutopilotCalls: ((List<com.houseconsole.app.core.ServiceCallSpec>, String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val homeZone = LocalHomeZone.current
    val appConfig by ctx.house.config.config.collectAsState()
    val x = EnergyNow(entities)
    var series by remember { mutableStateOf(EnergySeries()) }

    LaunchedEffect(online, stats != null, homeZone) {
        val fetch = stats ?: return@LaunchedEffect
        if (!online) return@LaunchedEffect
        while (true) {
            runCatching {
                val now = ZonedDateTime.now(homeZone)
                val todayStart = now.truncatedTo(ChronoUnit.DAYS)
                val tomorrowStart = todayStart.plusDays(1)
                val nowMs = now.toInstant().toEpochMilli()

                val ec = com.houseconsole.app.core.Endpoints.currentConfig().entities
                val fcNowId = ec.forecastNow.ifBlank { "sensor.power_production_now" }
                val idsToday = listOf(ec.pvPower, ec.loadPower, ec.gridImportPower, ec.gridExportPower, ec.batteryPower, ec.batterySoc, fcNowId).filter { it.isNotBlank() }
                if (idsToday.isEmpty()) return@runCatching
                val rToday = fetch(idsToday, todayStart.toInstant().toEpochMilli(), tomorrowStart.toInstant().toEpochMilli(), "hour")
                fun byHour(id: String): Map<Int, Double> = if (id.isBlank()) emptyMap() else rToday[id].orEmpty().mapNotNull { o ->
                    val ts = (o["start"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
                    val v = (o["mean"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                    Instant.ofEpochMilli(ts).atZone(homeZone).hour to v
                }.toMap()

                val pvH = byHour(ec.pvPower)
                val ldH = byHour(ec.loadPower)
                val imH = byHour(ec.gridImportPower)
                val exH = byHour(ec.gridExportPower)
                val btH = byHour(ec.batteryPower)
                val scH = byHour(ec.batterySoc)
                val fcH = byHour(fcNowId)

                val hours = (0 until 24).map { h ->
                    val pv = pvH[h]
                    val ld = ldH[h]
                    val im = imH[h]
                    val ex = exH[h]
                    val bt = btH[h]
                    val has = pv != null || ld != null || im != null
                    val batChg = if (bt != null && bt > 0) bt else 0.0
                    val batDis = if (bt != null && bt < 0) -bt else 0.0
                    val fcKw = fcH[h]?.let { it / 1000.0 }
                    EnergyHour(
                        hour = h,
                        solar = max(0.0, pv ?: 0.0),
                        load = max(0.0, ld ?: 0.0),
                        gridIn = max(0.0, im ?: 0.0),
                        gridOut = max(0.0, ex ?: 0.0),
                        batCharge = batChg,
                        batDischarge = batDis,
                        soc = scH[h],
                        forecastKw = fcKw,
                        hasData = has,
                    )
                }

                val peak = hours.filter { it.hasData && it.solar > 0.05 }.maxByOrNull { it.solar }

                // 24h rolling SoC sparkline (preserving timestamps for X-axis time markers)
                val socPts = if (ec.batterySoc.isNotBlank()) {
                    val rSoc = fetch(listOf(ec.batterySoc), nowMs - 24 * 3600_000L, nowMs, "hour")
                    rSoc[ec.batterySoc].orEmpty()
                        .mapNotNull { o ->
                            val ts = (o["start"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
                            val v = (o["mean"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                            ts to v
                        }
                        .sortedBy { it.first }
                } else emptyList()

                // Last 4 completed days + today for 5-day solar bars
                val dayMap = if (ec.pvPower.isNotBlank()) {
                    val rDays = fetch(listOf(ec.pvPower), todayStart.minusDays(4).toInstant().toEpochMilli(), todayStart.toInstant().toEpochMilli(), "day")
                    rDays[ec.pvPower].orEmpty().mapNotNull { o ->
                        val ts = (o["start"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
                        val meanKw = (o["mean"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
                        Instant.ofEpochMilli(ts).atZone(homeZone).toLocalDate() to (meanKw * 24.0).coerceAtLeast(0.0)
                    }.toMap()
                } else emptyMap()
                val recent = (4 downTo 0).map { back ->
                    val d = todayStart.minusDays(back.toLong()).toLocalDate()
                    val lbl = if (back == 0) "Today" else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
                    val v = if (back == 0) (x.dSolar ?: 0.0) else (dayMap[d] ?: 0.0)
                    SolarDayBar(lbl, v, isToday = back == 0)
                }

                series = EnergySeries(
                    hours = hours,
                    soc24h = socPts,
                    recentDays = recent,
                    peakKw = peak?.solar,
                    peakHour = peak?.hour,
                )
            }
            delay(5 * 60_000L)
        }
    }

    val currentHour = remember(clockMinute(), homeZone) { ZonedDateTime.now(homeZone).hour }
    val runningPlugCosts = remember(appConfig, entities, currentHour) {
        com.houseconsole.app.core.HousingModesEngine.computeRunningPlugCosts(appConfig, entities, currentHour)
    }
    val subMeterSplits = remember(appConfig, entities, currentHour) {
        com.houseconsole.app.core.HousingModesEngine.computeSubMeterSplits(appConfig, entities, currentHour)
    }
    val stethoscopePrefs = remember(ctx) { ctx.getSharedPreferences("energy_savings_prefs", android.content.Context.MODE_PRIVATE) }
    var stethoscopeLabels by remember { mutableStateOf(com.houseconsole.app.core.WattageStethoscopeEngine.loadLabels(stethoscopePrefs)) }
    val stethoscopeSamples = remember { androidx.compose.runtime.mutableStateListOf<com.houseconsole.app.core.WattageStethoscopeEngine.Sample>() }
    val liveResidualKw = remember(x.loadKw, x.vehicles) { com.houseconsole.app.core.WattageStethoscopeEngine.residualLoadKw(x) }
    LaunchedEffect(liveResidualKw) {
        val kw = liveResidualKw ?: return@LaunchedEffect
        val nowMs = System.currentTimeMillis()
        stethoscopeSamples.add(com.houseconsole.app.core.WattageStethoscopeEngine.Sample(nowMs, kw))
        val cutoff = nowMs - com.houseconsole.app.core.WattageStethoscopeEngine.WINDOW_MS
        stethoscopeSamples.removeAll { it.epochMs < cutoff }
    }
    val stethoscopeSignatures = remember(stethoscopeSamples.size, stethoscopeLabels) {
        com.houseconsole.app.core.WattageStethoscopeEngine.detectSignatures(stethoscopeSamples.toList(), stethoscopeLabels)
    }
    val shortCycleAlert = remember(stethoscopeSamples.size) {
        com.houseconsole.app.core.WattageStethoscopeEngine.detectShortCycling(stethoscopeSamples.toList())
    }

    val saveEc: (com.houseconsole.app.core.EntityConfig) -> Unit = { updated ->
        if (onSaveEntityConfig != null) onSaveEntityConfig(updated)
        else ctx.house.config.update { it.copy(entities = updated) }
    }
    val autoDetected = remember(appConfig.entities, entities) {
        com.houseconsole.app.core.EntityAutoDetector.detect(appConfig.entities, entities)
    }
    var dismissAutoDetectBanner by remember { mutableStateOf(false) }

    if (!hasEnergyData(entities)) {
        val t = LocalWc.current
        TabGrid(480.dp) {
            if (runningPlugCosts.isNotEmpty()) {
                item(key = "energy_running_plugs", span = FullLine) {
                    RunningPlugCostsCard(costs = runningPlugCosts, onTurnOff = { id -> onTurnOffEntity?.invoke(id) })
                }
            }
            if (subMeterSplits.isNotEmpty()) {
                item(key = "energy_sub_meters", span = FullLine) {
                    SubMeterSplitCard(splits = subMeterSplits)
                }
            }
            item(span = FullLine) {
                WcCard(padding = 24.dp) {
                    Text("ENERGY NOT CONFIGURED", style = WcType.label, color = t.inkMuted)
                    Spacer(Modifier.height(8.dp))
                    Text("Connect your solar, battery, or grid sensors", style = WcType.headlineSm, color = t.ink)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (autoDetected.filledCount > 0) {
                            "Found ${autoDetected.filledCount} matching solar, battery, grid, or EV sensors in Home Assistant ready to link automatically."
                        } else {
                            "Open Settings → Rooms, Entities & Network → Configure Entities to pick your solar, battery, or grid sensors visually."
                        },
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    if (autoDetected.filledCount > 0) {
                        Spacer(Modifier.height(14.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent)
                                .clickable { saveEc(autoDetected.config) }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(
                                "Auto-Detect & Link ${autoDetected.filledCount} Sensors",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
        return
    }

    var soilingSamples by remember { mutableStateOf(com.houseconsole.app.core.HouseholdMagic.SolarSoilingAnalyzer.loadSamples(ctx)) }
    LaunchedEffect(x.dSolar, x.forecastToday) {
        val cond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(appConfig, entities)
        soilingSamples = com.houseconsole.app.core.HouseholdMagic.SolarSoilingAnalyzer.recordIfEligible(
            context = ctx,
            actualKwh = x.dSolar,
            forecastKwh = x.forecastToday,
            condition = cond,
        )
    }
    val soilingReport = remember(soilingSamples) {
        com.houseconsole.app.core.HouseholdMagic.SolarSoilingAnalyzer.evaluate(soilingSamples)
    }

    val hasBattery = x.soc != null || x.batteryKw != null || x.capacity != null || x.stored != null
    val hasSolar = x.solarKw != null || x.dSolar != null || x.forecastToday != null || x.pv1Kw != null || x.pv2Kw != null
    val hasAnyEnergy = hasBattery || hasSolar || x.loadKw != null || x.importKw != null || x.exportKw != null || x.dLoad != null || x.dImport != null

    val autopilotPlan = remember(appConfig, entities, homeZone) {
        com.houseconsole.app.core.EnergyAutopilotEngine.buildNightPlan(
            config = appConfig,
            entities = entities,
            now = ZonedDateTime.now(homeZone),
        )
    }
    val savingsPrefs = remember(ctx) { ctx.getSharedPreferences("energy_savings_ticker", android.content.Context.MODE_PRIVATE) }
    var monthlySavings by remember { mutableStateOf(com.houseconsole.app.core.MonthlySavingsTracker.getMonthlyTotal(savingsPrefs, homeZone)) }
    var autopilotOptimizedTonight by remember { mutableStateOf(false) }
    val applianceAnomalies = remember(appConfig, entities, homeZone) {
        com.houseconsole.app.core.ApplianceAnomalyEngine.detect(
            config = appConfig,
            entities = entities,
            zoneId = homeZone,
        )
    }
    var energyDismissRev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val autopilotDismissed = remember(savingsPrefs, energyDismissRev) {
        savingsPrefs.getLong("autopilot_dismissed_until", 0L) > System.currentTimeMillis()
    }
    val visibleAnomalies = remember(applianceAnomalies, savingsPrefs, energyDismissRev) {
        val nowMs = System.currentTimeMillis()
        if (savingsPrefs.getLong("watchdog_dismissed_until", 0L) > nowMs) emptyList()
        else applianceAnomalies.filter { savingsPrefs.getLong("anom_dismissed_${it.entityId}", 0L) <= nowMs }
    }

    TabGrid(480.dp) {
        if (!hasAnyEnergy && x.vehicles.isEmpty()) {
            item(span = FullLine) {
                WcCard(padding = 24.dp) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Bolt, null, tint = LocalWc.current.inkDim, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("No energy sensors configured", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = LocalWc.current.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Link your solar, battery, or grid power sensors in Settings → Entities to see live energy flow, costs, and forecasts.",
                            style = WcType.bodySm,
                            color = LocalWc.current.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
        // 1. Live Energy Flow (Sankey)
        if (hasAnyEnergy) {
            item { EnergyFlowCard(x) }
        }
        // 2. Home Battery (visual battery + ETA + health/temp + 24h SoC sparkline)
        if (hasBattery) {
            item { HomeBatteryCard(x, series.soc24h) }
        }
        // 3. Solar (live kW + forecast comparison + actual vs forecast curve + live split + 5-day bars)
        if (hasSolar) {
            item { SolarCard(x, series) }
        }
        // 3b. Solar Soiling Detector (clear-day actual vs Forecast.Solar trend)
        if (soilingReport != null) {
            item(span = FullLine) {
                SolarSoilingBanner(soilingReport) {
                    com.houseconsole.app.core.HouseholdMagic.SolarSoilingAnalyzer.markCleaned(ctx)
                    soilingSamples = emptyList()
                }
            }
        }
        // 3c. 24H Autopilot & Monthly Savings Tracker (dismissible 24h)
        if (!autopilotDismissed && (autopilotPlan.slots.isNotEmpty() || monthlySavings > 0.01)) {
            item(key = "energy_autopilot_savings", span = FullLine) {
                val t = LocalWc.current
                val savCol = Color(0xFF119B67)
                var whyOpen by remember { mutableStateOf(false) }
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon("lightning-bolt-circle", savCol, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("24H AUTOPILOT & SAVINGS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = savCol)
                            Text(autopilotPlan.headline, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        }
                        if (monthlySavings > 0.01) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(savCol.copy(alpha = 0.14f))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    "${autopilotPlan.currencySymbol}${String.format(Locale.US, "%.2f", monthlySavings)}/mo saved",
                                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                    color = savCol,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(t.sunken)
                                .clickable {
                                    savingsPrefs.edit().putLong("autopilot_dismissed_until", System.currentTimeMillis() + 24L * 3600L * 1000L).apply()
                                    energyDismissRev += 1
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                androidx.compose.material.icons.Icons.Filled.Close,
                                contentDescription = "Dismiss autopilot",
                                tint = t.inkMuted,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        autopilotPlan.slots.forEach { slot ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(t.sunken)
                                    .padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    slot.actionBadge,
                                    style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                    color = savCol,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(savCol.copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                                Spacer(Modifier.width(9.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(slot.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("${slot.windowLabel} · ${slot.detail}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (slot.estSavings > 0.01) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "+${autopilotPlan.currencySymbol}${String.format(Locale.US, "%.2f", slot.estSavings)}",
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                                        color = savCol,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { whyOpen = !whyOpen }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(if (whyOpen) "Hide Why" else "Why?", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable {
                                    savingsPrefs.edit().putLong("autopilot_dismissed_until", System.currentTimeMillis() + 18L * 3600L * 1000L).apply()
                                    energyDismissRev += 1
                                }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text("Skip Tonight", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted)
                        }
                    }
                    if (whyOpen) {
                        Spacer(Modifier.height(8.dp))
                        val socTxt = x.soc?.let { "${it.roundToInt()}%" } ?: "unknown"
                        val remTxt = x.forecastRemaining?.let { "${String.format(Locale.US, "%.1f", it)} kWh solar left" } ?: "no solar forecast"
                        Text(
                            "Built in house time (${homeZone.id}) from current battery ($socTxt), $remTxt, and your configured tariff windows. Skipping tonight leaves automations untouched until tomorrow.",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                        )
                    }
                    if (onRunAutopilotCalls != null && autopilotPlan.applyCalls.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .background(if (autopilotOptimizedTonight) savCol.copy(alpha = 0.16f) else savCol)
                                .border(1.dp, if (autopilotOptimizedTonight) savCol else Color.Transparent, RoundedCornerShape(50))
                                .clickable(enabled = !autopilotOptimizedTonight) {
                                    onRunAutopilotCalls(autopilotPlan.applyCalls, "Optimize Tonight (${autopilotPlan.applyCalls.size} actions)")
                                    monthlySavings = com.houseconsole.app.core.MonthlySavingsTracker.record(
                                        savingsPrefs,
                                        autopilotPlan.projectedSessionSavings,
                                        homeZone,
                                    )
                                    autopilotOptimizedTonight = true
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (autopilotOptimizedTonight) "✓ Tonight's Optimization Applied" else "Let House Optimize Tonight",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = if (autopilotOptimizedTonight) savCol else Color.White,
                            )
                        }
                    }
                }
            }
        }
        // 3d. Silent Appliance & HVAC Watchdog (dismissible 24h)
        if (visibleAnomalies.isNotEmpty()) {
            item(key = "energy_anomalies", span = FullLine) {
                val t = LocalWc.current
                WcCard(padding = 14.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "SILENT APPLIANCE & HVAC WATCHDOG",
                            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                            color = WcTokens.Amber,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(t.sunken)
                                .clickable {
                                    savingsPrefs.edit().putLong("watchdog_dismissed_until", System.currentTimeMillis() + 24L * 3600L * 1000L).apply()
                                    energyDismissRev += 1
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                androidx.compose.material.icons.Icons.Filled.Close,
                                contentDescription = "Dismiss watchdog",
                                tint = t.inkMuted,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        visibleAnomalies.forEach { a ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(t.sunken)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MdiIcon("alert-circle-outline", WcTokens.Amber, Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(a.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                    Text(a.detail, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                                }
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(t.surface)
                                        .clickable {
                                            savingsPrefs.edit().putLong("anom_dismissed_${a.entityId}", System.currentTimeMillis() + 24L * 3600L * 1000L).apply()
                                            energyDismissRev += 1
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        androidx.compose.material.icons.Icons.Filled.Close,
                                        contentDescription = "Dismiss alert",
                                        tint = t.inkMuted,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (stethoscopeSignatures.isNotEmpty() || shortCycleAlert != null) {
            item(key = "energy_wattage_stethoscope", span = FullLine) {
                WattageStethoscopeCard(
                    signatures = stethoscopeSignatures,
                    shortCycleAlert = shortCycleAlert,
                    onNameSignature = { k, lbl ->
                        stethoscopeLabels = com.houseconsole.app.core.WattageStethoscopeEngine.saveLabel(stethoscopePrefs, k, lbl)
                    },
                )
            }
        }
        if (!dismissAutoDetectBanner && autoDetected.filledCount > 0) {
            item(key = "energy_autodetect_banner", span = FullLine) {
                val t = LocalWc.current
                WcCard(padding = 14.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon("auto-fix", t.accent, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${autoDetected.filledCount} additional energy/device sensors detected", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Link solar, battery, EV or appliance sensors in 1 tap", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent)
                                .clickable { saveEc(autoDetected.config) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) { Text("Link", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { dismissAutoDetectBanner = true }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                        ) { Text("Hide", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted) }
                    }
                }
            }
        }
        // 4. Today's Cost & Tariff Tracker
        item {
            CostTariffCard(
                x = x,
                hourlySlices = series.hours.filter { it.hasData }.map {
                    com.houseconsole.app.core.HourlyEnergySlice(it.hour, it.gridIn, it.gridOut, it.solar)
                },
                tariff = appConfig.entities.tariff,
                onSaveTariff = { next -> saveEc(appConfig.entities.copy(tariff = next)) },
            )
        }
        // 5. 12-Hour Peak Survival & Tariff Coach
        item { BatteryCoachCard(entities = entities, config = appConfig) }
        // 6. Auto-Run Energy Scheduler ("Run when power is free or solar surplus")
        item {
            val app = ctx.house
            val jobEvals by app.assistant.energyJobEvals.collectAsState()
            EnergyAutoRunCard(
                entities = entities,
                evals = jobEvals,
                onSaveJob = { app.assistant.saveEnergyJob(it) },
                onToggleJob = { id, armed -> app.assistant.toggleEnergyJob(id, armed) },
                onDeleteJob = { app.assistant.deleteEnergyJob(it) },
                onRunNow = { app.assistant.runEnergyJobNow(it) },
            )
        }
        // 7. Live Power Breakdown (measured sensors + zero-hardware estimates + calibration + untracked)
        item {
            PowerBreakdownCard(
                config = appConfig,
                entities = entities,
                totalHouseKw = x.loadKw,
                onOpenHistory = onOpenHistory,
                onSaveEntityConfig = saveEc,
            )
        }
        // 7b. Live Plug Running Costs (Renter & Apartment Mode #8)
        if (runningPlugCosts.isNotEmpty()) {
            item(key = "energy_running_plugs") {
                RunningPlugCostsCard(costs = runningPlugCosts, onTurnOff = { id -> onTurnOffEntity?.invoke(id) })
            }
        }
        // 7c. Sub-Meter Zone Energy Split (Share-House & Granny-Flat #10)
        if (subMeterSplits.isNotEmpty()) {
            item(key = "energy_sub_meters") {
                SubMeterSplitCard(splits = subMeterSplits)
            }
        }
        // 8. Energy Usage Today (headline + 5 summary tiles + interactive 24h stacked bar chart)
        item(span = FullLine) { EnergyUsageTodayCard(x, series.hours) }
        // 9. EV summary cards when available
        x.vehicles.forEachIndexed { idx, ev ->
            item(key = "ev_summary_$idx") { EvSummaryCard(ev) }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 1. ENERGY FLOW SANKEY CARD                                                 */
/* -------------------------------------------------------------------------- */

@Composable
private fun EnergyFlowCard(x: EnergyNow) {
    val t = LocalWc.current
    val solar = pos(x.solarKw)
    val load = pos(x.loadKw)
    val batChg = pos(x.batteryKw)
    val batDis = pos(x.batteryKw?.let { -it })
    val gridIn = pos(x.importKw)
    val gridOut = pos(x.exportKw)
    val selfPctVal = x.liveSelfPowered ?: x.selfPowered
    val liveSelf = selfPctVal ?: 0
    val badgeColor by animateColorAsState(
        when {
            liveSelf >= 95 -> COL_BATTERY
            liveSelf >= 50 -> COL_SOLAR
            else -> COL_GRID
        },
        tween(550, easing = FastOutSlowInEasing),
        label = "selfBadgeCol",
    )
    val batCol by animateColorAsState(
        if (batDis > 0.03) COL_BAT_OUT else COL_BATTERY,
        tween(550, easing = FastOutSlowInEasing),
        label = "batFlowCol",
    )
    val animSoc by animateFloatAsState(
        ((x.soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f),
        tween(650, easing = FastOutSlowInEasing),
        label = "flowSoc",
    )

    val dashPhase = if (LocalReducedMotion.current) 0f else rememberInfiniteTransition(label = "sankey").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "sankeyDash").value

    WcCard(padding = 20.dp) {
        // Header + pill badge
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = COL_SOLAR, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Energy flow",
                style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selfPctVal != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = if (t.dark) 0.18f else 0.14f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        "$selfPctVal% self-powered",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 3 top stat tiles: Solar, Battery, House
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 380.dp
            val numSize = if (maxWidth < 330.dp) 18.sp else if (narrow) 21.sp else 24.sp
            val padH = if (narrow) 8.dp else 12.dp
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Solar tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.SolarPower, null, tint = COL_SOLAR, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Solar", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    val (sv, su) = powerParts(solar)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(sv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), COL_SOLAR)
                        if (su.isNotEmpty()) Text(" $su", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(if (solar > 0.05) "generating" else "idle", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                // Battery tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.BatteryChargingFull, null, tint = COL_BATTERY, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Battery", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!narrow) x.soc?.let { Text("${it.roundToInt()}%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false) }
                    }
                    Spacer(Modifier.height(6.dp))
                    val batVal = if (batChg > 0.03) batChg else if (batDis > 0.03) batDis else 0.0
                    val (bv, bu) = powerParts(batVal)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(bv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), batCol)
                        if (bu.isNotEmpty()) Text(" $bu", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    val batStatus = when {
                        batChg > 0.05 -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · chg" else "charging"
                        batDis > 0.05 -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · out" else "discharging"
                        else -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · idle" else "idle"
                    }
                    AnimatedContent(
                        targetState = batStatus,
                        transitionSpec = { (fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 3 }) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 3 }) },
                        label = "batStatusAnim",
                    ) { txt ->
                        Text(txt, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.border)) {
                        Box(Modifier.fillMaxWidth(animSoc).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(batCol))
                    }
                }

                // House tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Home, null, tint = COL_HOUSE, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("House", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    val (hv, hu) = powerParts(load)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(hv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), COL_HOUSE)
                        if (hu.isNotEmpty()) Text(" $hu", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    val gridNoteText = when {
                        gridOut > 0.04 -> if (narrow) "↑ ${powerText(gridOut)}" else "exporting ${powerText(gridOut)}"
                        gridIn > 0.04 -> if (narrow) "↓ ${powerText(gridIn)}" else "importing ${powerText(gridIn)}"
                        else -> "balanced"
                    }
                    val gridNoteCol by animateColorAsState(
                        when {
                            gridOut > 0.04 -> COL_EXPORT
                            gridIn > 0.04 -> COL_GRID
                            else -> t.inkDim
                        },
                        tween(500, easing = FastOutSlowInEasing),
                        label = "gridNoteCol",
                    )
                    AnimatedContent(
                        targetState = gridNoteText,
                        transitionSpec = { (fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 3 }) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 3 }) },
                        label = "gridNoteAnim",
                    ) { txt ->
                        Text(txt, style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = gridNoteCol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Sankey flow canvas
        SankeyDiagram(
            solar = solar,
            batDis = batDis,
            gridIn = gridIn,
            house = load,
            batChg = batChg,
            gridOut = gridOut,
            dashPhase = dashPhase,
        )
    }
}

private data class SankeyNode(val label: String, val kw: Double, val color: Color, val presence: Float)

@Composable
private fun SankeyDiagram(
    solar: Double,
    batDis: Double,
    gridIn: Double,
    house: Double,
    batChg: Double,
    gridOut: Double,
    dashPhase: Float,
) {
    val t = LocalWc.current
    val ribbonPath = remember { Path() }
    val animSpec = tween<Float>(650, easing = FastOutSlowInEasing)
    val aSolar by animateFloatAsState(solar.toFloat(), animSpec, label = "sSolar")
    val aBatDis by animateFloatAsState(batDis.toFloat(), animSpec, label = "sBatDis")
    val aGridIn by animateFloatAsState(gridIn.toFloat(), animSpec, label = "sGridIn")
    val aHouse by animateFloatAsState(house.toFloat(), animSpec, label = "sHouse")
    val aBatChg by animateFloatAsState(batChg.toFloat(), animSpec, label = "sBatChg")
    val aGridOut by animateFloatAsState(gridOut.toFloat(), animSpec, label = "sGridOut")

    fun presence(v: Float): Float = (v / 0.06f).coerceIn(0f, 1f)

    val sources = buildList {
        if (aSolar > 0.005f) add(SankeyNode("Solar", aSolar.toDouble(), COL_SOLAR, presence(aSolar)))
        if (aBatDis > 0.005f) add(SankeyNode("Battery", aBatDis.toDouble(), COL_BAT_OUT, presence(aBatDis)))
        if (aGridIn > 0.005f) add(SankeyNode("Grid", aGridIn.toDouble(), COL_GRID, presence(aGridIn)))
    }
    val sinks = buildList {
        if (aHouse > 0.005f) add(SankeyNode("House", aHouse.toDouble(), COL_HOUSE, presence(aHouse)))
        if (aBatChg > 0.005f) add(SankeyNode("Battery", aBatChg.toDouble(), COL_BATTERY, presence(aBatChg)))
        if (aGridOut > 0.005f) add(SankeyNode("Export", aGridOut.toDouble(), COL_EXPORT, presence(aGridOut)))
    }

    if (sources.isEmpty() || sinks.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("No active power flow", style = WcType.bodySm, color = t.inkDim)
        }
        return
    }

    val totalIn = sources.sumOf { it.kw }.coerceAtLeast(0.05)
    val totalOut = sinks.sumOf { it.kw }.coerceAtLeast(0.05)
    val scale = max(totalIn, totalOut)

    Box(Modifier.fillMaxWidth().height(190.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val barW = 8.dp.toPx()
            val gap = 8.dp.toPx()
            val topPad = 4.dp.toPx()
            val usableH = size.height - topPad * 2
            val xL = barW
            val xR = size.width - barW

            // Compute vertical spans smoothly scaled by presence so appearing/disappearing nodes never pop
            val srcGapSum = sources.drop(1).sumOf { (gap * it.presence).toDouble() }.toFloat()
            val snkGapSum = sinks.drop(1).sumOf { (gap * it.presence).toDouble() }.toFloat()
            val srcAvail = (usableH - srcGapSum).coerceAtLeast(24f)
            val snkAvail = (usableH - snkGapSum).coerceAtLeast(24f)

            val srcRects = mutableListOf<Triple<SankeyNode, Float, Float>>()
            var y = topPad
            for ((idx, s) in sources.withIndex()) {
                if (idx > 0) y += gap * s.presence
                val h = max(14.dp.toPx() * s.presence, (s.kw / scale * srcAvail).toFloat())
                srcRects += Triple(s, y, y + h)
                y += h
            }
            val srcEnd = srcRects.last().third
            if (srcEnd > size.height - topPad) {
                val k = (size.height - topPad * 2) / (srcEnd - topPad)
                for (i in srcRects.indices) {
                    val (n, y0, y1) = srcRects[i]
                    srcRects[i] = Triple(n, topPad + (y0 - topPad) * k, topPad + (y1 - topPad) * k)
                }
            }

            val snkRects = mutableListOf<Triple<SankeyNode, Float, Float>>()
            y = topPad
            for ((idx, s) in sinks.withIndex()) {
                if (idx > 0) y += gap * s.presence
                val h = max(14.dp.toPx() * s.presence, (s.kw / scale * snkAvail).toFloat())
                snkRects += Triple(s, y, y + h)
                y += h
            }
            val snkEnd = snkRects.last().third
            if (snkEnd > size.height - topPad) {
                val k = (size.height - topPad * 2) / (snkEnd - topPad)
                for (i in snkRects.indices) {
                    val (n, y0, y1) = snkRects[i]
                    snkRects[i] = Triple(n, topPad + (y0 - topPad) * k, topPad + (y1 - topPad) * k)
                }
            }

            val srcCursor = srcRects.map { it.second }.toMutableList()
            val snkCursor = snkRects.map { it.second }.toMutableList()
            val srcRem = sources.map { it.kw }.toMutableList()
            val snkRem = sinks.map { it.kw }.toMutableList()

            val alpha = if (t.dark) 0.42f else 0.30f
            val dotAlpha = if (t.dark) 0.55f else 0.45f
            val cx1 = xL + (xR - xL) * 0.42f
            val cx2 = xL + (xR - xL) * 0.58f

            for (si in sources.indices) {
                val srcH = srcRects[si].third - srcRects[si].second
                for (ti in sinks.indices) {
                    if (srcRem[si] <= 0.002 || snkRem[ti] <= 0.002) continue
                    val flow = min(srcRem[si], snkRem[ti])
                    srcRem[si] -= flow
                    snkRem[ti] -= flow

                    val dhL = (flow / sources[si].kw * srcH).toFloat()
                    val snkH = snkRects[ti].third - snkRects[ti].second
                    val dhR = (flow / sinks[ti].kw * snkH).toFloat()

                    val ly0 = srcCursor[si]; val ly1 = ly0 + dhL
                    val ry0 = snkCursor[ti]; val ry1 = ry0 + dhR
                    srcCursor[si] = ly1
                    snkCursor[ti] = ry1

                    val pFade = min(sources[si].presence, sinks[ti].presence)
                    ribbonPath.reset()
                    ribbonPath.apply {
                        moveTo(xL, ly0)
                        cubicTo(cx1, ly0, cx2, ry0, xR, ry0)
                        lineTo(xR, ry1)
                        cubicTo(cx2, ry1, cx1, ly1, xL, ly1)
                        close()
                    }
                    drawPath(
                        ribbonPath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(sources[si].color.copy(alpha = alpha * pFade), sinks[ti].color.copy(alpha = alpha * pFade)),
                            startX = xL,
                            endX = xR,
                        ),
                    )

                    val midL = (ly0 + ly1) / 2f
                    val midR = (ry0 + ry1) / 2f
                    val dotCount = 12
                    val dotR = 2.dp.toPx() * pFade
                    if (dotR > 0.5f) {
                        for (d in 0 until dotCount) {
                            val u = ((d.toFloat() + dashPhase) / dotCount).coerceIn(0f, 1f)
                            val inv = 1f - u
                            val px = inv * inv * inv * xL + 3 * inv * inv * u * cx1 + 3 * inv * u * u * cx2 + u * u * u * xR
                            val py = inv * inv * inv * midL + 3 * inv * inv * u * midL + 3 * inv * u * u * midR + u * u * u * midR
                            drawCircle(Color.White.copy(alpha = dotAlpha * pFade), radius = dotR, center = Offset(px, py))
                        }
                    }
                }
            }

            for ((node, y0, y1) in srcRects) {
                val h = y1 - y0
                if (h > 1f) drawRoundRect(
                    color = node.color.copy(alpha = node.presence),
                    topLeft = Offset(0f, y0),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
            for ((node, y0, y1) in snkRects) {
                val h = y1 - y0
                if (h > 1f) drawRoundRect(
                    color = node.color.copy(alpha = node.presence),
                    topLeft = Offset(xR, y0),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }

        // Overlay labels on left (sources) and right (sinks) with smooth fade + size animation
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 10.dp).animateContentSize(tween(420, easing = FastOutSlowInEasing)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in sources) {
                Row(
                    Modifier.graphicsLayer { alpha = s.presence }
                        .clip(RoundedCornerShape(6.dp)).background(t.surface.copy(alpha = 0.82f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp), color = t.ink, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(4.dp))
                    Text(powerText(s.kw), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).animateContentSize(tween(420, easing = FastOutSlowInEasing)),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in sinks) {
                Row(
                    Modifier.graphicsLayer { alpha = s.presence }
                        .clip(RoundedCornerShape(6.dp)).background(t.surface.copy(alpha = 0.82f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp), color = t.ink, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(4.dp))
                    Text(powerText(s.kw), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 2. HOME BATTERY CARD                                                       */
/* -------------------------------------------------------------------------- */

@Composable
private fun HomeBatteryCard(x: EnergyNow, soc24h: List<Pair<Long, Double>>) {
    val t = LocalWc.current
    val soc = (x.soc ?: 0.0).coerceIn(0.0, 100.0)
    val kw = x.batteryKw ?: 0.0
    val charging = kw > 0.08
    val discharging = kw < -0.08
    val statusColor by animateColorAsState(
        when {
            charging -> COL_BATTERY
            discharging -> COL_BAT_OUT
            else -> t.inkMuted
        },
        tween(550, easing = FastOutSlowInEasing),
        label = "batStatusCol",
    )
    val fillCol by animateColorAsState(
        when {
            soc <= 15 -> Color(0xFFD93832)
            discharging -> COL_BAT_OUT
            else -> COL_BATTERY
        },
        tween(550, easing = FastOutSlowInEasing),
        label = "batFillCol",
    )
    val animSoc by animateFloatAsState(
        (soc / 100.0).toFloat().coerceIn(0f, 1f),
        tween(650, easing = FastOutSlowInEasing),
        label = "batGaugeSoc",
    )
    val active = charging || discharging
    val wavePhase: Float
    val flowPhase: Float
    val pulseAlpha: Float
    if (active && !LocalReducedMotion.current) {
        val inf = rememberInfiniteTransition(label = "batLiquidAnim")
        wavePhase = inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * Math.PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
            label = "batWave",
        ).value
        flowPhase = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing), RepeatMode.Restart),
            label = "batFlow",
        ).value
        pulseAlpha = inf.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(tween(1300, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "batCapPulse",
        ).value
    } else {
        wavePhase = 0f
        flowPhase = 0f
        pulseAlpha = 0f
    }
    val statusBadge = when {
        charging -> "↑ Charge"
        discharging -> "↓ Discharge"
        else -> "• Idle"
    }
    val homeZone = LocalHomeZone.current
    val unitPrefs = LocalUnitPrefs.current
    val (etaText, rateText) = batteryOutlook(x, homeZone, use12HourClock = unitPrefs.use12HourClock)
    val innerClipPath = remember { Path() }
    val reusableWavePath = remember { Path() }

    WcCard(padding = 20.dp) {
        // Header + animated pill
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Home battery", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(statusColor.copy(alpha = if (t.dark) 0.18f else 0.14f))
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                AnimatedContent(
                    targetState = statusBadge,
                    transitionSpec = { (fadeIn(tween(300)) + slideInVertically(tween(300)) { it / 2 }) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 2 }) },
                    label = "batBadgeAnim",
                ) { txt ->
                    Text(txt, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = statusColor)
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Visual vertical battery graphic
            Box(Modifier.width(86.dp).height(146.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val capW = size.width * 0.36f
                    val capH = 9.dp.toPx()
                    val bodyTop = capH + 2.dp.toPx()
                    val bodyH = size.height - bodyTop
                    val corner = 14.dp.toPx()
                    val strokeW = 2.dp.toPx()

                    // Battery terminal cap (pulses softly in status color while charging/discharging)
                    val capCol = if (active) {
                        fillCol.copy(alpha = pulseAlpha * if (t.dark) 0.7f else 0.55f)
                    } else {
                        t.border
                    }
                    drawRoundRect(
                        color = capCol,
                        topLeft = Offset((size.width - capW) / 2f, 0f),
                        size = Size(capW, capH + 2f),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )

                    // Background body
                    drawRoundRect(
                        color = t.sunken,
                        topLeft = Offset(0f, bodyTop),
                        size = Size(size.width, bodyH),
                        cornerRadius = CornerRadius(corner, corner),
                    )

                    // Animated liquid charge fill — clipped to the battery's inner rounded casing
                    if (animSoc > 0.01f) {
                        val inset = strokeW + 1.dp.toPx()
                        val innerH = bodyH - inset * 2
                        val innerW = size.width - inset * 2
                        val innerCorner = (corner - inset).coerceAtLeast(2.dp.toPx())
                        val fillH = (innerH * animSoc).coerceAtLeast(8.dp.toPx())
                        val innerBottom = bodyTop + bodyH - inset
                        val fillTop = innerBottom - fillH
                        innerClipPath.reset()
                        innerClipPath.addRoundRect(
                            androidx.compose.ui.geometry.RoundRect(
                                left = inset,
                                top = bodyTop + inset,
                                right = inset + innerW,
                                bottom = innerBottom,
                                cornerRadius = CornerRadius(innerCorner, innerCorner),
                            ),
                        )
                        val innerClip = innerClipPath
                        val waveAmp = if (active && animSoc < 0.99f) {
                            2.6.dp.toPx() * (1f - abs(animSoc - 0.5f) * 1.3f).coerceIn(0.25f, 1f)
                        } else {
                            0f
                        }

                        fun wavePath(phaseOffset: Float, amp: Float, yShift: Float = 0f): Path = reusableWavePath.apply {
                            reset()
                            val steps = 18
                            val baseY = fillTop + yShift
                            moveTo(inset, innerBottom)
                            lineTo(inset, baseY + (sin(phaseOffset.toDouble()) * amp).toFloat())
                            for (s in 1..steps) {
                                val frac = s.toFloat() / steps
                                val x = inset + innerW * frac
                                val angle = frac * 2.0 * Math.PI + phaseOffset
                                val y = baseY + (sin(angle) * amp).toFloat()
                                lineTo(x, y)
                            }
                            lineTo(inset + innerW, innerBottom)
                            close()
                        }

                        clipPath(innerClip) {
                            if (fillTop > bodyTop + inset) {
                                val glowH = min(22.dp.toPx(), fillTop - (bodyTop + inset))
                                val glowBoost = if (active) 0.24f + 0.14f * pulseAlpha else 0.28f
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, fillCol.copy(alpha = glowBoost)),
                                        startY = fillTop - glowH,
                                        endY = fillTop + waveAmp,
                                    ),
                                    topLeft = Offset(inset, fillTop - glowH),
                                    size = Size(innerW, glowH + waveAmp),
                                )
                            }

                            if (active && waveAmp > 0f) {
                                // Secondary back wave drifting out of phase for depth
                                val backDir = if (charging) -wavePhase else wavePhase
                                drawPath(
                                    path = wavePath(backDir + 1.9f, waveAmp * 1.15f, yShift = -1.dp.toPx()),
                                    color = fillCol.copy(alpha = 0.34f),
                                )
                                // Primary liquid wave body
                                val frontDir = if (charging) wavePhase else -wavePhase
                                val mainWave = wavePath(frontDir, waveAmp)
                                drawPath(
                                    path = mainWave,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(fillCol.copy(alpha = 0.94f), fillCol.copy(alpha = 0.66f)),
                                        startY = fillTop - waveAmp,
                                        endY = innerBottom,
                                    ),
                                )

                                // Directional luminous shimmer + rising/falling micro-particles clipped inside the liquid
                                clipPath(mainWave) {
                                    val bandH = max(24.dp.toPx(), fillH * 0.45f)
                                    val travel = fillH + bandH
                                    val bandCenterY = if (charging) {
                                        innerBottom + bandH / 2f - flowPhase * travel
                                    } else {
                                        fillTop - bandH / 2f + flowPhase * travel
                                    }
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.White.copy(alpha = 0.26f),
                                                Color.Transparent,
                                            ),
                                            startY = bandCenterY - bandH / 2f,
                                            endY = bandCenterY + bandH / 2f,
                                        ),
                                        topLeft = Offset(inset, fillTop - waveAmp),
                                        size = Size(innerW, fillH + waveAmp),
                                    )

                                    // Subtle directional energy particles inside the liquid
                                    val particleSeeds = listOf(0.18f to 0.00f, 0.42f to 0.33f, 0.68f to 0.61f, 0.84f to 0.19f, 0.30f to 0.78f)
                                    for ((idx, seed) in particleSeeds.withIndex()) {
                                        val (xFrac, phaseOff) = seed
                                        val p = (flowPhase + phaseOff) % 1f
                                        val py = if (charging) {
                                            innerBottom - p * fillH
                                        } else {
                                            fillTop + p * fillH
                                        }
                                        val driftX = (sin((p * 2.0 * Math.PI) + idx) * 2.5.dp.toPx()).toFloat()
                                        val px = inset + innerW * xFrac + driftX
                                        val fade = sin(p * Math.PI).toFloat().coerceIn(0f, 1f)
                                        val rad = (1.6f + (idx % 2) * 0.7f).dp.toPx()
                                        drawCircle(
                                            color = Color.White.copy(alpha = 0.42f * fade),
                                            radius = rad,
                                            center = Offset(px, py),
                                        )
                                    }
                                }
                            } else {
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(fillCol.copy(alpha = 0.92f), fillCol.copy(alpha = 0.65f)),
                                        startY = fillTop,
                                        endY = innerBottom,
                                    ),
                                    topLeft = Offset(inset, fillTop),
                                    size = Size(innerW, fillH),
                                )
                            }
                        }
                    }

                    // Dashed 10% reserve line
                    val reserveY = bodyTop + bodyH - (bodyH * 0.12f)
                    drawLine(
                        color = Color.White.copy(alpha = 0.55f),
                        start = Offset(6.dp.toPx(), reserveY),
                        end = Offset(size.width - 6.dp.toPx(), reserveY),
                        strokeWidth = 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
                    )

                    // Outer crisp border
                    drawRoundRect(
                        color = t.border,
                        topLeft = Offset(strokeW / 2f, bodyTop + strokeW / 2f),
                        size = Size(size.width - strokeW, bodyH - strokeW),
                        cornerRadius = CornerRadius(corner, corner),
                        style = Stroke(strokeW),
                    )
                }
                Text(
                    x.soc?.let { "${it.roundToInt()}%" } ?: "—",
                    style = WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
                    color = if (soc >= 42) Color.White else t.ink,
                )
            }

            Spacer(Modifier.width(18.dp))

            // Right side metrics
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(
                        x.stored?.let { "%.1f".format(it) } ?: "—",
                        WcType.headlineXl.copy(fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 40.sp),
                        t.ink,
                    )
                    Text(" kWh", style = WcType.body.copy(fontSize = 16.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text(
                    "of ${x.capacity?.let { "%.1f".format(it) } ?: "—"} kWh available",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    rateText,
                    style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp),
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(etaText, style = WcType.bodySm, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)

                // Compact metadata row: health · temp · in · out
                val meta = buildList {
                    x.health?.let { add("${it.roundToInt()}% health") }
                    x.cellTemp?.let { rawT ->
                        val c = com.houseconsole.app.core.HouseUnits.tempToC(rawT, null, LocalUnitPrefs.current.haIsFahrenheit)
                        add(com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(c, LocalUnitPrefs.current, decimals = 1, includeUnit = true))
                    }
                    x.dCharge?.let { add("↑ ${"%.1f".format(it)}") }
                    x.dDischarge?.let { add("↓ ${"%.1f".format(it)}") }
                }.joinToString("  ·  ")
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(meta, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // 24h Battery SoC smooth area sparkline with 0–100% Y-scale and X-axis time markers
        if (soc24h.size >= 2) {
            val vals = soc24h.map { it.second }
            val lo = vals.min().roundToInt().coerceIn(0, 100)
            val hi = vals.max().roundToInt().coerceIn(0, 100)
            val firstTs = soc24h.first().first
            val lastTs = soc24h.last().first
            val spanMs = (lastTs - firstTs).coerceAtLeast(3600_000L)
            val use12hSoc = LocalUnitPrefs.current.use12HourClock
            fun hourLbl(ts: Long): String {
                val h = Instant.ofEpochMilli(ts).atZone(homeZone).hour
                return if (use12hSoc) when { h == 0 -> "12am"; h < 12 -> "${h}am"; h == 12 -> "12pm"; else -> "${h - 12}pm" } else "%02d:00".format(h)
            }
            val timeLabels = listOf(
                hourLbl(firstTs),
                hourLbl(firstTs + spanMs / 4),
                hourLbl(firstTs + spanMs / 2),
                hourLbl(firstTs + (spanMs * 3) / 4),
                "Now",
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("24h charge", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                Spacer(Modifier.weight(1f))
                Text("Low $lo% · High $hi%", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
            Spacer(Modifier.height(6.dp))
            SparklineArea(
                values = vals,
                minVal = 0.0,
                maxVal = 100.0,
                color = if (discharging) COL_BAT_OUT else COL_BATTERY,
                timeLabels = timeLabels,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun SparklineArea(
    values: List<Double>,
    minVal: Double,
    maxVal: Double,
    color: Color,
    timeLabels: List<String> = emptyList(),
    modifier: Modifier,
) {
    val t = LocalWc.current
    val sparkLinePath = remember { Path() }
    val sparkFillPath = remember { Path() }
    val midVal = (minVal + maxVal) / 2.0
    val yAxisW = 34.dp
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.fillMaxHeight().width(yAxisW).padding(end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                val lblStyle = WcType.bodySm.copy(fontSize = 10.sp, lineHeight = 12.sp)
                Text("${maxVal.roundToInt()}%", style = lblStyle, color = t.inkMuted, maxLines = 1)
                Text("${midVal.roundToInt()}%", style = lblStyle, color = t.inkMuted.copy(alpha = 0.8f), maxLines = 1)
                Text("${minVal.roundToInt()}%", style = lblStyle, color = t.inkMuted, maxLines = 1)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                if (values.size < 2) return@Canvas
                val padY = 6.dp.toPx()
                val topY = padY
                val bottomY = (size.height - padY).coerceAtLeast(topY + 1f)
                val midY = (topY + bottomY) / 2f
                val chartH = bottomY - topY
                val rightPad = 3.dp.toPx()
                val usableW = (size.width - rightPad).coerceAtLeast(1f)

                // Horizontal reference lines for 100%, 50%, and 0%
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                val gridColor = t.border.copy(alpha = if (t.dark) 0.55f else 0.75f)
                drawLine(gridColor, Offset(0f, topY), Offset(size.width, topY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                drawLine(gridColor, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                drawLine(t.border, Offset(0f, bottomY), Offset(size.width, bottomY), strokeWidth = 1.dp.toPx())

                // Subtle vertical time guide lines + baseline ticks at 25%, 50%, 75%
                val vGuide = t.border.copy(alpha = if (t.dark) 0.25f else 0.35f)
                val tickH = 3.dp.toPx()
                for (q in 0..4) {
                    val x = usableW * (q / 4f)
                    if (q in 1..3) {
                        drawLine(vGuide, Offset(x, topY), Offset(x, bottomY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    }
                    drawLine(t.border, Offset(x, bottomY), Offset(x, bottomY + tickH), strokeWidth = 1.dp.toPx())
                }

                val span = (maxVal - minVal).coerceAtLeast(1.0)
                val stepX = usableW / (values.size - 1)
                val pts = values.mapIndexed { i, v ->
                    val yFrac = ((v - minVal) / span).toFloat().coerceIn(0f, 1f)
                    Offset(i * stepX, bottomY - yFrac * chartH)
                }
                val line = sparkLinePath.apply {
                    reset()
                    moveTo(pts.first().x, pts.first().y)
                    for (i in 1 until pts.size) {
                        val p0 = pts[i - 1]; val p1 = pts[i]
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }
                }
                val fill = sparkFillPath.apply {
                    reset()
                    addPath(line)
                    lineTo(pts.last().x, bottomY)
                    lineTo(pts.first().x, bottomY)
                    close()
                }
                drawPath(
                    fill,
                    brush = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f)),
                        startY = topY,
                        endY = bottomY,
                    ),
                )
                drawPath(line, color = color, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                // Current value dot on right edge
                drawCircle(color = color, radius = 3.dp.toPx(), center = pts.last())
            }
        }
        if (timeLabels.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Row(
                Modifier.fillMaxWidth().padding(start = yAxisW),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                timeLabels.forEach { lbl ->
                    Text(
                        lbl,
                        style = WcType.bodySm.copy(fontSize = 10.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3. SOLAR CARD                                                              */
/* -------------------------------------------------------------------------- */

@Composable
private fun SolarCard(x: EnergyNow, series: EnergySeries) {
    val t = LocalWc.current
    val solar = pos(x.solarKw)
    val dSolar = x.dSolar ?: 0.0
    val fcToday = x.forecastToday
    val fcRem = x.forecastRemaining
    // Expected generation so far today = total forecast - remaining forecast
    val expectedSoFar = if (fcToday != null && fcRem != null) (fcToday - fcRem).coerceAtLeast(0.5) else null
    val deltaPct = if (expectedSoFar != null && expectedSoFar >= 1.0 && dSolar > 0.1) {
        (((dSolar - expectedSoFar) / expectedSoFar) * 100.0).roundToInt()
    } else null

    WcCard(padding = 20.dp) {
        // Header + forecast delta badge
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.SolarPower, null, tint = COL_SOLAR, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("Solar", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
            if (deltaPct != null) {
                val above = deltaPct >= 0
                val col = if (above) COL_BATTERY else Color(0xFFD93832)
                val label = if (above) "▲ ${abs(deltaPct)}% above" else "▼ ${abs(deltaPct)}% below"
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(col.copy(alpha = if (t.dark) 0.18f else 0.14f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp), color = col, maxLines = 1, softWrap = false)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Top row: Live kW (left) + Today vs Forecast progress (right)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                val (sv, su) = powerParts(solar)
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(sv, WcType.headlineXl.copy(fontWeight = FontWeight.Bold, fontSize = 36.sp, lineHeight = 40.sp), COL_SOLAR)
                    if (su.isNotEmpty()) Text(" $su", style = WcType.body.copy(fontSize = 16.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 5.dp))
                }
                val peakStr = if (series.peakKw != null && series.peakHour != null) {
                    "Peak ${"%.1f".format(series.peakKw)} kW at %02d:00".format(series.peakHour)
                } else {
                    val pv1 = pos(x.pv1Kw); val pv2 = pos(x.pv2Kw)
                    if (pv1 > 0.05 || pv2 > 0.05) "PV1 ${"%.1f".format(pv1)} · PV2 ${"%.1f".format(pv2)} kW" else "Solar array"
                }
                Text(peakStr, style = WcType.bodySm, color = t.inkMuted)
            }

            if (fcToday != null && fcToday > 0.1) {
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("%.1f".format(dSolar), style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = t.ink)
                        Text(" / %.1f kWh".format(fcToday), style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth(0.92f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(t.sunken)) {
                        Box(
                            Modifier
                                .fillMaxWidth((dSolar / fcToday).toFloat().coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(3.dp))
                                .background(COL_SOLAR),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val remText = fcRem?.let { " · %.1f to come".format(it) } ?: ""
                    Text("today vs forecast$remText", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Actual vs Forecast daytime curve (06:00 -> 19:00)
        if (series.hours.size == 24) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(12.dp).height(2.5.dp).background(COL_SOLAR))
                Spacer(Modifier.width(4.dp))
                Text("actual", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.width(12.dp).height(2.dp).background(t.inkDim))
                Spacer(Modifier.width(4.dp))
                Text("forecast", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
            Spacer(Modifier.height(6.dp))
            SolarCurveChart(hours = series.hours, currentKw = solar, forecastNowKw = x.forecastNowKw, forecastNextHour = x.forecastNextHour)
        }

        // Where solar is going right now (segmented bar) + Tomorrow forecast
        Spacer(Modifier.height(14.dp))
        val load = pos(x.loadKw)
        val batChg = pos(x.batteryKw)
        val gridOut = pos(x.exportKw)
        val toHouse = min(solar, load)
        val toBat = min(max(0.0, solar - toHouse), batChg)
        val toExp = min(max(0.0, solar - toHouse - toBat), gridOut)
        val splitSum = (toHouse + toBat + toExp).coerceAtLeast(0.01)

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(t.sunken), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (toHouse > 0.02) Box(Modifier.weight((toHouse / splitSum).toFloat().coerceAtLeast(0.05f)).fillMaxHeight().background(COL_HOUSE))
                    if (toBat > 0.02) Box(Modifier.weight((toBat / splitSum).toFloat().coerceAtLeast(0.05f)).fillMaxHeight().background(COL_BATTERY))
                    if (toExp > 0.02) Box(Modifier.weight((toExp / splitSum).toFloat().coerceAtLeast(0.05f)).fillMaxHeight().background(COL_EXPORT))
                }
                Spacer(Modifier.height(6.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LegendDot(COL_HOUSE, "House ${powerText(toHouse)}")
                    if (toBat > 0.02) LegendDot(COL_BATTERY, "Bat ${powerText(toBat)}")
                    if (toExp > 0.02) LegendDot(COL_EXPORT, "Exp ${powerText(toExp)}")
                }
            }
            if (x.forecastTomorrow != null) {
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text("Tomorrow", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("%.1f".format(x.forecastTomorrow), style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = t.ink)
                        Text(" kWh", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }
            }
        }

        // 5-day solar generation bars
        if (series.recentDays.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            val maxDay = series.recentDays.maxOf { it.kwh }.coerceAtLeast(5.0)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
                for (d in series.recentDays) {
                    val hFrac = (d.kwh / maxDay).toFloat().coerceIn(0.12f, 1f)
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                        Box(Modifier.height(44.dp), contentAlignment = Alignment.BottomCenter) {
                            Box(
                                Modifier
                                    .width(26.dp)
                                    .fillMaxHeight(hFrac)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (d.isToday) COL_SOLAR else COL_SOLAR.copy(alpha = if (t.dark) 0.55f else 0.45f)),
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text("%.1f".format(d.kwh), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 12.sp), color = t.ink)
                        Text(d.label, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                    }
                }
            }
        }
    }
}

@Composable
private fun SolarCurveChart(hours: List<EnergyHour>, currentKw: Double, forecastNowKw: Double?, forecastNextHour: Double?) {
    val t = LocalWc.current
    val nowH = ZonedDateTime.now(LocalHomeZone.current).hour
    val fcPath = remember { Path() }
    val fcFillPath = remember { Path() }
    val actPath = remember { Path() }
    val actFillPath = remember { Path() }
    val startH = 5
    val endH = 20
    val slice = hours.filter { it.hour in startH..endH }
    val actualPts = slice.map { h ->
        when {
            h.hour == nowH -> max(h.solar, currentKw)
            h.hour < nowH && h.hasData -> h.solar
            else -> null
        }
    }
    val fcPts = slice.map { h ->
        when {
            h.forecastKw != null -> h.forecastKw
            h.hour == nowH && forecastNowKw != null -> forecastNowKw
            h.hour == nowH + 1 && forecastNextHour != null -> forecastNextHour
            else -> null
        }
    }
    val maxKw = max(
        actualPts.filterNotNull().maxOrNull() ?: 0.0,
        fcPts.filterNotNull().maxOrNull() ?: 0.0,
    ).coerceAtLeast(3.0) * 1.12

    val solarCurveCol = t.fillSolar
    Column {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val n = slice.size
            if (n < 2) return@Canvas
            val stepX = size.width / (n - 1)
            val baseY = size.height - 2.dp.toPx()

            fun pt(i: Int, kw: Double): Offset = Offset(i * stepX, baseY - (kw / maxKw).toFloat().coerceIn(0f, 1f) * (baseY - 6.dp.toPx()))

            // Baseline
            drawLine(t.border, Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx())

            // Forecast dashed curve
            val fcValid = fcPts.mapIndexedNotNull { i, v -> v?.let { pt(i, it) } }
            if (fcValid.size >= 2) {
                val p = fcPath.apply {
                    reset()
                    moveTo(fcValid.first().x, fcValid.first().y)
                    for (i in 1 until fcValid.size) {
                        val a = fcValid[i - 1]; val b = fcValid[i]; val cx = (a.x + b.x) / 2f
                        cubicTo(cx, a.y, cx, b.y, b.x, b.y)
                    }
                }
                val fcFill = fcFillPath.apply {
                    reset()
                    addPath(p)
                    lineTo(fcValid.last().x, baseY)
                    lineTo(fcValid.first().x, baseY)
                    close()
                }
                drawPath(fcFill, color = t.inkDim.copy(alpha = 0.10f))
                drawPath(
                    p,
                    color = t.inkMuted.copy(alpha = 0.7f),
                    style = Stroke(width = 1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)),
                )
            }

            // Actual amber curve + gradient fill
            val actValid = actualPts.mapIndexedNotNull { i, v -> v?.let { pt(i, it) } }
            if (actValid.size >= 2) {
                val p = actPath.apply {
                    reset()
                    moveTo(actValid.first().x, actValid.first().y)
                    for (i in 1 until actValid.size) {
                        val a = actValid[i - 1]; val b = actValid[i]; val cx = (a.x + b.x) / 2f
                        cubicTo(cx, a.y, cx, b.y, b.x, b.y)
                    }
                }
                val fill = actFillPath.apply {
                    reset()
                    addPath(p)
                    lineTo(actValid.last().x, baseY)
                    lineTo(actValid.first().x, baseY)
                    close()
                }
                drawPath(
                    fill,
                    brush = Brush.verticalGradient(
                        colors = listOf(solarCurveCol.copy(alpha = 0.36f), solarCurveCol.copy(alpha = 0.04f)),
                        startY = 0f,
                        endY = baseY,
                    ),
                )
                drawPath(p, color = solarCurveCol, style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            // Vertical "now" dashed cursor
            val nowIdx = slice.indexOfFirst { it.hour == nowH }
            if (nowIdx >= 0) {
                val nx = nowIdx * stepX
                drawLine(
                    color = t.inkMuted.copy(alpha = 0.55f),
                    start = Offset(nx, 0f),
                    end = Offset(nx, baseY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f), 0f),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        val use12h = LocalUnitPrefs.current.use12HourClock
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth
            listOf(6, 9, 12, 15, 18).forEach { h ->
                val frac = (h - startH).toFloat() / (endH - startH).toFloat()
                val lbl = if (use12h) (if (h < 12) "${h}a" else if (h == 12) "12p" else "${h - 12}p") else "%02d".format(h)
                Text(lbl, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, modifier = Modifier.padding(start = (w * frac - 10.dp).coerceAtLeast(0.dp)))
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 4. ENERGY USAGE TODAY CARD (24h bidirectional stacked bar chart)           */
/* -------------------------------------------------------------------------- */

@Composable
private fun EnergyUsageTodayCard(x: EnergyNow, hours: List<EnergyHour>) {
    val t = LocalWc.current
    val nowH = ZonedDateTime.now(LocalHomeZone.current).hour
    var selectedHour by remember(nowH) { mutableIntStateOf(nowH) }

    val solar = pos(x.solarKw)
    val load = pos(x.loadKw)
    val batChg = pos(x.batteryKw)
    val gridOut = pos(x.exportKw)
    val selfPct = x.selfPowered

    WcCard(padding = 20.dp) {
        Text("Energy usage today", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
        Spacer(Modifier.height(6.dp))

        // Live status ticker
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(COL_BATTERY))
                Spacer(Modifier.width(5.dp))
                Text("Using ${powerText(load)}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
            }
            if (solar > 0.03) Text("☀ ${powerText(solar)}", style = WcType.bodySm, color = COL_SOLAR, maxLines = 1, softWrap = false)
            if (gridOut > 0.03) Text("↑ ${powerText(gridOut)}", style = WcType.bodySm, color = COL_EXPORT, maxLines = 1, softWrap = false)
            if (batChg > 0.03) Text("⚡ ${powerText(batChg)}", style = WcType.bodySm, color = COL_BAT_IN, maxLines = 1, softWrap = false)
        }

        Spacer(Modifier.height(14.dp))

        // 5 summary stat tiles
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 520.dp
            data class UsageStat(val value: String, val unit: String, val label: String, val color: Color)
            val items = listOf(
                UsageStat(x.dLoad?.let { "%.1f".format(it) } ?: "—", if (x.dLoad != null) "kWh" else "", "used", t.ink),
                UsageStat(x.dImport?.let { "%.1f".format(it) } ?: "—", if (x.dImport != null) "kWh" else "", "from grid", COL_GRID),
                UsageStat(x.dSolar?.let { "%.1f".format(it) } ?: "—", if (x.dSolar != null) "kWh" else "", "solar", COL_SOLAR),
                UsageStat(x.dExport?.let { "%.1f".format(it) } ?: "—", if (x.dExport != null) "kWh" else "", "exported", COL_EXPORT),
                UsageStat(selfPct?.let { "$it%" } ?: "—", "", "self-sufficient", COL_BATTERY),
            )
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { it -> UsageMiniTile(it.value, it.unit, it.label, it.color, Modifier.weight(1f)) }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.take(3).forEach { it -> UsageMiniTile(it.value, it.unit, it.label, it.color, Modifier.weight(1f)) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items.drop(3).forEach { it -> UsageMiniTile(it.value, it.unit, it.label, it.color, Modifier.weight(1f)) }
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // 24h Bidirectional stacked bar chart (tap any hour to inspect)
        val data = if (hours.size == 24) hours else (0 until 24).map { EnergyHour(it) }
        val maxPos = data.maxOf { h ->
            val directSolar = max(0.0, h.solar - h.gridOut - h.batCharge)
            h.gridIn + directSolar + h.batDischarge
        }.coerceAtLeast(2.0)
        val maxNeg = data.maxOf { h -> h.gridOut + h.batCharge }.coerceAtLeast(1.0)
        val posWeight = (maxPos / (maxPos + maxNeg)).toFloat().coerceIn(0.45f, 0.72f)

        val colGridBar = t.fillCool
        val colSolarBar = t.fillSolar
        val colBatOutBar = COL_BAT_OUT
        val colExportBar = t.fillExport
        val colBatInBar = COL_BAT_IN
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(175.dp)
                .pointerInput(data) {
                    detectTapGestures { offset ->
                        val idx = ((offset.x / size.width) * 24f).toInt().coerceIn(0, 23)
                        selectedHour = idx
                    }
                },
        ) {
            val topPad = 8.dp.toPx()
            val botPad = 6.dp.toPx()
            val usableH = size.height - topPad - botPad
            val zeroY = topPad + usableH * posWeight
            val posH = zeroY - topPad
            val negH = (size.height - botPad) - zeroY

            // Horizontal subtle gridlines
            drawLine(t.border.copy(alpha = 0.45f), Offset(0f, topPad), Offset(size.width, topPad), strokeWidth = 1f)
            drawLine(t.border.copy(alpha = 0.45f), Offset(0f, topPad + posH * 0.5f), Offset(size.width, topPad + posH * 0.5f), strokeWidth = 1f)
            drawLine(t.inkDim.copy(alpha = 0.5f), Offset(0f, zeroY), Offset(size.width, zeroY), strokeWidth = 1.2.dp.toPx())
            drawLine(t.border.copy(alpha = 0.45f), Offset(0f, zeroY + negH * 0.5f), Offset(size.width, zeroY + negH * 0.5f), strokeWidth = 1f)

            val slotW = size.width / 24f
            val barW = (slotW * 0.74f).coerceAtLeast(3f)
            val gap = (slotW - barW) / 2f
            val rad = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            for (i in 0 until 24) {
                val h = data[i]
                val x0 = i * slotW + gap

                // Highlight selected hour column
                if (i == selectedHour) {
                    drawRoundRect(
                        color = t.ink.copy(alpha = if (t.dark) 0.08f else 0.06f),
                        topLeft = Offset(i * slotW, 0f),
                        size = Size(slotW, size.height),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }

                if (!h.hasData) continue

                // Positive stack (bottom -> top): Grid (blue), Solar direct (amber), From battery (teal)
                var py = zeroY
                val directSolar = max(0.0, h.solar - h.gridOut - h.batCharge)
                fun drawPos(v: Double, col: Color) {
                    if (v <= 0.02) return
                    val bh = (v / maxPos * posH).toFloat().coerceAtLeast(2f)
                    drawRoundRect(col, topLeft = Offset(x0, py - bh), size = Size(barW, bh), cornerRadius = rad)
                    py -= bh
                }
                drawPos(h.gridIn, colGridBar)
                drawPos(directSolar, colSolarBar)
                drawPos(h.batDischarge, colBatOutBar)

                // Negative stack (top -> bottom): Export (purple), To battery (pink)
                var ny = zeroY
                fun drawNeg(v: Double, col: Color) {
                    if (v <= 0.02) return
                    val bh = (v / maxNeg * negH).toFloat().coerceAtLeast(2f)
                    drawRoundRect(col, topLeft = Offset(x0, ny), size = Size(barW, bh), cornerRadius = rad)
                    ny += bh
                }
                drawNeg(h.gridOut, colExportBar)
                drawNeg(h.batCharge, colBatInBar)
            }
        }

        // Hour axis labels (each 3h label aligned to the start of its 3-bar bucket across 24 slots)
        Spacer(Modifier.height(4.dp))
        val use12hUsage = LocalUnitPrefs.current.use12HourClock
        Row(Modifier.fillMaxWidth()) {
            listOf(0, 3, 6, 9, 12, 15, 18, 21).forEach { h ->
                val lbl = if (use12hUsage) when { h == 0 -> "12a"; h < 12 -> "${h}a"; h == 12 -> "12p"; else -> "${h - 12}p" } else "%02d".format(h)
                Text(lbl, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, modifier = Modifier.weight(1f), maxLines = 1)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Unified legend & selected-hour inspector readout (single clean row — no duplicate legend)
        val sel = data[selectedHour.coerceIn(0, 23)]
        val selLabel = "%02d:00".format(sel.hour) + if (sel.hour == nowH) " (now)" else ""
        val selDirect = max(0.0, sel.solar - sel.gridOut - sel.batCharge)
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(selLabel, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            if (sel.hasData) {
                LegendDot(COL_GRID, "Grid %.2f".format(sel.gridIn))
                LegendDot(COL_SOLAR, "Solar %.2f".format(selDirect))
                if (sel.batDischarge > 0.02) LegendDot(COL_BAT_OUT, "From bat %.2f".format(sel.batDischarge))
                if (sel.batCharge > 0.02) LegendDot(COL_BAT_IN, "To bat %.2f".format(sel.batCharge))
                if (sel.gridOut > 0.02) LegendDot(COL_EXPORT, "Export %.2f".format(sel.gridOut))
            } else {
                LegendDot(COL_GRID, "Grid")
                LegendDot(COL_SOLAR, "Solar")
                LegendDot(COL_BAT_OUT, "From bat")
                LegendDot(COL_EXPORT, "Export")
                LegendDot(COL_BAT_IN, "To bat")
            }
        }
    }
}

@Composable
private fun UsageMiniTile(value: String, unit: String, label: String, color: Color, modifier: Modifier) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            TweenText(value, WcType.headlineSm.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp), color)
            if (unit.isNotEmpty()) {
                Text(
                    " $unit",
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
        }
        Text(label, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LegendDot(color: Color, text: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1)
    }
}

/* -------------------------------------------------------------------------- */
/* 5. EV SUMMARY CARD                                                         */
/* -------------------------------------------------------------------------- */

@Composable
private fun EvSummaryCard(ev: com.houseconsole.app.core.EnergyNow.EvLive) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val charging = ev.charging?.lowercase() == "charging" || (ev.kw ?: 0.0) > 0.2
    val driving = ev.speedKmh != null && ev.speedKmh > com.houseconsole.app.core.EntityResolver.EV_DRIVING_SPEED_KMH
    val status = when {
        driving -> "Driving · ${com.houseconsole.app.core.HouseUnits.formatSpeedKmh(ev.speedKmh!!, unitPrefs.isImperialDistance)}"
        charging && ev.atHome -> "Charging at home · ${powerText(ev.kw)}"
        charging && !ev.atHome -> {
            val loc = ev.where?.takeIf { it.isNotBlank() && !it.equals("not_home", ignoreCase = true) }
            if (loc != null) "Charging away ($loc) · ${powerText(ev.kw)}" else "Charging away · ${powerText(ev.kw)}"
        }
        ev.cable == "on" -> if (ev.atHome) "Plugged in at home" else "Plugged in away"
        !ev.atHome && ev.where != null -> if (ev.where.equals("not_home", ignoreCase = true)) "Away" else "Away · ${ev.where}"
        else -> "At home · unplugged"
    }
    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(COL_CAR.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ElectricCar, null, tint = COL_CAR, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(ev.name.ifBlank { "EV" }, style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, style = WcType.bodySm, color = if (charging) COL_BATTERY else t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(ev.battery?.let { "${it.roundToInt()}%" } ?: "—", style = WcType.headlineMd.copy(fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, softWrap = false)
                ev.range?.let {
                    val distKm = com.houseconsole.app.core.HouseUnits.distanceToKm(it, ev.rangeUnit, unitPrefs.isImperialDistance && ev.rangeUnit.isBlank())
                    Text(com.houseconsole.app.core.HouseUnits.formatDistanceKm(distKm, unitPrefs.isImperialDistance), style = WcType.bodySm, color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

