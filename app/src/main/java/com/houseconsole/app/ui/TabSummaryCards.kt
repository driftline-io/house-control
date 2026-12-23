package com.houseconsole.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Entity
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/* ========================================================================== */
/* PURE SUMMARY MODELS (100% generic & unit-testable)                         */
/* ========================================================================== */

data class ActiveClimateChip(
    val entityId: String,
    val name: String,
    val mode: String,
    val targetTemp: Double?,
    val currentTemp: Double?,
    val autoOffRemaining: String? = null,
)

data class ClimateTabSummary(
    val totalZones: Int,
    val activeZones: Int,
    val coolingCount: Int,
    val heatingCount: Int,
    val dryCount: Int,
    val fanOnlyCount: Int,
    val autoCount: Int,
    val avgInsideTemp: Double?,
    val minInsideTemp: Double?,
    val maxInsideTemp: Double?,
    val warmestZoneName: String?,
    val coolestZoneName: String?,
    val outsideTemp: Double?,
    val outsideHumidity: Double?,
    val activeTimersCount: Int,
    val activeSleepHoldsCount: Int,
    val activeChips: List<ActiveClimateChip>,
)

fun computeClimateSummary(
    climates: List<Entity>,
    entities: Map<String, Entity>,
    config: AppConfig,
    nowMs: Long = System.currentTimeMillis(),
): ClimateTabSummary {
    val roomClimates = climates.filterNot {
        com.houseconsole.app.core.ClimateIntelligence.isWaterOrPoolClimate(it, config)
    }
    val active = roomClimates.filter { it.available && it.state != "off" }
    var cooling = 0
    var heating = 0
    var dry = 0
    var fanOnly = 0
    var auto = 0
    active.forEach { e ->
        val action = e.str("hvac_action")?.lowercase()
        when (e.state.lowercase()) {
            "cool" -> cooling++
            "heat" -> heating++
            "dry" -> dry++
            "fan_only" -> fanOnly++
            "heat_cool", "auto" -> {
                when (action) {
                    "cooling" -> cooling++
                    "heating" -> heating++
                    "drying" -> dry++
                    else -> auto++
                }
            }
            else -> auto++
        }
    }

    val tempReadings = roomClimates.mapNotNull { e ->
        val temp = e.double("current_temperature")?.takeIf { it in 5.0..45.0 } ?: return@mapNotNull null
        e.name to temp
    }
    val avgInside = if (tempReadings.isNotEmpty()) tempReadings.map { it.second }.average() else null
    val warmest = tempReadings.maxByOrNull { it.second }
    val coolest = tempReadings.minByOrNull { it.second }

    val weather = EntityResolver.weather(config, entities)
    val outsideTemp = weather?.double("temperature")
    val outsideHum = weather?.double("humidity")

    var activeTimers = 0
    var activeHolds = 0
    roomClimates.forEach { e ->
        val timerId = ClimateRules.timerFor(e.id, entities)
        val hasHaTimer = timerId != null && entities[timerId]?.state == "active"
        val hasAutoOffOv = com.houseconsole.app.core.ClimateIntelligence
            .activeOverrideFor(e.id, config.entities.climateOverrides, nowMs)
            ?.kind == com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF
        if (hasHaTimer || hasAutoOffOv) activeTimers++
        val hold = ClimateRules.sleepHoldFor(e.id, entities)
        if (hold != null && entities[hold.active]?.on == true) activeHolds++
    }

    val chips = active.map { e ->
        val haTimer = ClimateRules.autoOffTimerInfo(e.id, entities, nowMs)?.takeIf { !it.paused }
        val autoOffOv = com.houseconsole.app.core.ClimateIntelligence
            .activeOverrideFor(e.id, config.entities.climateOverrides, nowMs)
            ?.takeIf { it.kind == com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF }
        val autoOffRem = when {
            haTimer != null -> ClimateRules.formatAutoOffShort(haTimer.remainingSec)
            autoOffOv != null -> com.houseconsole.app.core.ClimateIntelligence.formatRemaining(autoOffOv.untilMs, nowMs)
            else -> null
        }
        ActiveClimateChip(
            entityId = e.id,
            name = e.name
                .replace(Regex("\\s*(Air Conditioner|Aircon|Climate|AC)$", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { e.name },
            mode = e.state.lowercase(),
            targetTemp = e.double("temperature"),
            currentTemp = e.double("current_temperature"),
            autoOffRemaining = autoOffRem,
        )
    }

    return ClimateTabSummary(
        totalZones = roomClimates.size,
        activeZones = active.size,
        coolingCount = cooling,
        heatingCount = heating,
        dryCount = dry,
        fanOnlyCount = fanOnly,
        autoCount = auto,
        avgInsideTemp = avgInside,
        minInsideTemp = coolest?.second,
        maxInsideTemp = warmest?.second,
        warmestZoneName = warmest?.first,
        coolestZoneName = coolest?.first,
        outsideTemp = outsideTemp,
        outsideHumidity = outsideHum,
        activeTimersCount = activeTimers,
        activeSleepHoldsCount = activeHolds,
        activeChips = chips,
    )
}

data class LightsTabSummary(
    val lightsOn: Int,
    val totalLights: Int,
    val activeRooms: Int,
    val totalRooms: Int,
    val avgBrightnessPct: Int?,
    val busiestRoomName: String?,
    val busiestRoomCount: Int,
    val floorBreakdown: List<Pair<String, Int>>,
    val litRooms: List<AreaSummary>,
)

fun computeLightsSummary(
    summaries: List<AreaSummary>,
    entities: Map<String, Entity>,
): LightsTabSummary {
    val withLights = summaries.filter { it.lights > 0 }
    val litRooms = withLights.filter { it.lightsOn > 0 }
        .sortedWith(compareByDescending<AreaSummary> { it.lightsOn }.thenBy { it.area.name.lowercase() })
    val totalOn = withLights.sumOf { it.lightsOn }
    val totalLights = withLights.sumOf { it.lights }

    val brightnessSamples = withLights
        .flatMap { it.lightIds }
        .distinct()
        .mapNotNull { id -> entities[id]?.takeIf { it.on } }
        .mapNotNull { e ->
            e.int("brightness")?.let { b -> ((b / 255.0) * 100.0).roundToInt().coerceIn(1, 100) }
        }
    val avgBri = if (brightnessSamples.isNotEmpty()) brightnessSamples.average().roundToInt() else null

    val floorCounts = litRooms
        .mapNotNull { s -> s.area.floor?.takeIf { it.isNotBlank() }?.let { it to s.lightsOn } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, counts) -> counts.sum() }
        .entries
        .sortedByDescending { it.value }
        .map { it.key to it.value }

    val busiest = litRooms.firstOrNull()

    return LightsTabSummary(
        lightsOn = totalOn,
        totalLights = totalLights,
        activeRooms = litRooms.size,
        totalRooms = withLights.size,
        avgBrightnessPct = avgBri,
        busiestRoomName = busiest?.area?.name,
        busiestRoomCount = busiest?.lightsOn ?: 0,
        floorBreakdown = floorCounts,
        litRooms = litRooms,
    )
}

data class CoversTabSummary(
    val totalCovers: Int,
    val fullyOpenCount: Int,
    val partialCount: Int,
    val closedCount: Int,
    val movingCount: Int,
    val avgOpenPct: Int?,
    val openOrMoving: List<Entity>,
) {
    val anyOpen: Boolean get() = fullyOpenCount + partialCount + movingCount > 0
    val anyClosedOrPartial: Boolean get() = closedCount + partialCount > 0
}

fun computeCoversSummary(covers: List<Entity>): CoversTabSummary {
    var fullOpen = 0
    var partial = 0
    var closed = 0
    var moving = 0
    val positions = mutableListOf<Int>()
    val openList = mutableListOf<Entity>()

    covers.forEach { e ->
        if (!e.available) return@forEach
        val pos = e.int("current_position")
        if (pos != null) positions += pos.coerceIn(0, 100)
        val st = e.state.lowercase()
        when {
            st == "opening" || st == "closing" -> {
                moving++
                openList += e
            }
            pos != null && pos in 1..99 -> {
                partial++
                openList += e
            }
            st == "open" || (pos != null && pos >= 100) -> {
                fullOpen++
                openList += e
            }
            else -> closed++
        }
    }

    val availableCount = fullOpen + partial + closed + moving
    val avgPct = when {
        positions.isNotEmpty() -> positions.average().roundToInt()
        availableCount > 0 -> (((fullOpen + partial * 0.5) / availableCount.toDouble()) * 100.0).roundToInt()
        else -> null
    }

    return CoversTabSummary(
        totalCovers = covers.size,
        fullyOpenCount = fullOpen,
        partialCount = partial,
        closedCount = closed,
        movingCount = moving,
        avgOpenPct = avgPct,
        openOrMoving = openList,
    )
}

data class DeviceHighlightPill(
    val key: String,
    val icon: String,
    val label: String,
    val accent: Color,
    val alert: Boolean = false,
)

data class DevicesTabSummary(
    val totalDevices: Int,
    val activeDevices: Int,
    val totalPowerWatts: Double,
    val vacuumCount: Int,
    val activeVacuums: Int,
    val minVacuumBattery: Int?,
    val poolTempC: Double?,
    val poolActive: Boolean,
    val hasCoffee: Boolean,
    val coffeeOn: Boolean,
    val coffeeTempC: Double?,
    val highlights: List<DeviceHighlightPill>,
    val alerts: List<DeviceHighlightPill>,
)

fun computeDevicesSummary(config: AppConfig, entities: Map<String, Entity>): DevicesTabSummary {
    val ec = config.entities
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }

    val vacuums = entities.values.filter { it.domain == "vacuum" }
    val hasPool = EntityResolver.hasPool(config, entities)
    val hasCoffee = ent(ec.coffeeSwitch) != null
    val hasWasher = ent(ec.washerSwitch) != null || ent(ec.washerStatus) != null || ent(ec.washerPower) != null
    val hasDryer = ent(ec.dryerStatus) != null || ent(ec.dryerRunning) != null || ent(ec.dryerPower) != null
    val hasDishwasher = ent(ec.dishwasherState) != null || ent(ec.dishwasherStatus) != null || ent(ec.dishwasherPower) != null

    val total = vacuums.size +
        (if (hasPool) 1 else 0) +
        (if (hasCoffee) 1 else 0) +
        (if (hasWasher) 1 else 0) +
        (if (hasDryer) 1 else 0) +
        (if (hasDishwasher) 1 else 0)

    val highlights = mutableListOf<DeviceHighlightPill>()
    val alerts = mutableListOf<DeviceHighlightPill>()
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val crimson = Color(0xFFD93832)

    // Appliances (Washer / Dryer / Dishwasher)
    val cycles = activeApplianceCycles(entities, ec)
    cycles.forEach { c ->
        highlights += DeviceHighlightPill(c.key, c.icon, "${c.name.lowercase().replaceFirstChar(Char::uppercase)} · ${c.status}", c.accent)
    }

    // Power draw across tracked appliances
    val appliancePower = listOf(ec.washerPower, ec.dryerPower, ec.dishwasherPower)
        .mapNotNull { id -> ent(id)?.state?.toDoubleOrNull()?.takeIf { it >= 0.0 } }
        .sum()

    // Vacuums
    var activeVacuums = 0
    val vacBatts = mutableListOf<Int>()
    vacuums.forEach { v ->
        val st = v.state.lowercase()
        val batt = v.int("battery_level") ?: v.int("battery")
        if (batt != null) vacBatts += batt
        when (st) {
            "cleaning", "returning" -> {
                activeVacuums++
                highlights += DeviceHighlightPill(
                    key = v.id,
                    icon = "robot-vacuum",
                    label = "${v.name} · ${st.replaceFirstChar(Char::uppercase)}",
                    accent = emerald,
                )
            }
            "error" -> alerts += DeviceHighlightPill(v.id, "alert-circle", "${v.name} error", crimson, alert = true)
        }
    }

    // Coffee machine
    val coffeeOn = ent(ec.coffeeSwitch)?.on == true
    val coffeeTemp = ent(ec.coffeeSteamBoiler)?.state?.toDoubleOrNull()
    val coffeeBrewing = ent(ec.coffeeBrewing)?.on == true
    if (coffeeOn) {
        val status = when {
            coffeeBrewing -> "Brewing"
            coffeeTemp != null -> "${coffeeTemp.roundToInt()}°"
            else -> "On"
        }
        highlights += DeviceHighlightPill("coffee", "coffee-maker", "Coffee · $status", WcTokens.Amber)
    }
    if (ent(ec.coffeeTankEmpty)?.on == true) {
        alerts += DeviceHighlightPill("coffee_tank", "alert-circle", "Coffee tank empty", WcTokens.Amber, alert = true)
    }

    // Pool
    val poolTemp = ent(ec.poolWaterTemp)?.state?.toDoubleOrNull()
        ?: ent(ec.poolHeater)?.double("current_temperature")
    val poolPumpOn = ent(ec.poolPump)?.on == true
    val poolHeaterOn = ent(ec.poolHeater)?.let { it.available && it.state != "off" } == true
    val poolLightsOn = ent(ec.poolLights)?.on == true
    val poolJetsOn = ent(ec.poolJets)?.on == true || ent(ec.poolBubbles)?.on == true
    val poolActive = poolPumpOn || poolHeaterOn || poolLightsOn || poolJetsOn
    if (poolActive) {
        val parts = buildList {
            if (poolHeaterOn) add("Heater")
            if (poolPumpOn) add("Pump")
            if (poolJetsOn) add("Spa")
            if (poolLightsOn) add("Lights")
        }.joinToString(" + ")
        highlights += DeviceHighlightPill("pool", "pool", "Pool · $parts", blue)
    }

    // Washer problem alert
    if (ent(ec.washerProblem)?.on == true) {
        alerts += DeviceHighlightPill("washer_problem", "alert-circle", "Washer attention", crimson, alert = true)
    }

    val activeCount = cycles.count { !it.finished } +
        activeVacuums +
        (if (coffeeOn) 1 else 0) +
        (if (poolActive) 1 else 0)

    return DevicesTabSummary(
        totalDevices = total,
        activeDevices = activeCount,
        totalPowerWatts = appliancePower,
        vacuumCount = vacuums.size,
        activeVacuums = activeVacuums,
        minVacuumBattery = vacBatts.minOrNull(),
        poolTempC = poolTemp,
        poolActive = poolActive,
        hasCoffee = hasCoffee,
        coffeeOn = coffeeOn,
        coffeeTempC = coffeeTemp,
        highlights = highlights,
        alerts = alerts,
    )
}

/* ========================================================================== */
/* SHARED SUMMARY HERO PRIMITIVES                                             */
/* ========================================================================== */

private data class SummaryKpi(
    val label: String,
    val value: String,
    val sub: String,
    val accent: Color? = null,
)

@Composable
private fun SummaryKpiGrid(kpis: List<SummaryKpi>) {
    if (kpis.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wideRow = maxWidth >= 560.dp
        if (wideRow) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                kpis.forEach { k -> SummaryKpiTile(k, Modifier.weight(1f)) }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                kpis.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { k -> SummaryKpiTile(k, Modifier.weight(1f)) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryKpiTile(kpi: SummaryKpi, modifier: Modifier) {
    val t = LocalWc.current
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .padding(horizontal = 13.dp, vertical = 10.dp),
    ) {
        Text(
            kpi.label,
            style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp),
            color = t.inkDim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            kpi.value,
            style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
            color = kpi.accent ?: t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            kpi.sub,
            style = WcType.bodySm.copy(fontSize = 11.sp),
            color = t.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SummaryProgressBar(fraction: Float, startColor: Color, endColor: Color) {
    val t = LocalWc.current
    val animFrac by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "summary_progress",
    )
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(50))
            .background(t.sunken),
    ) {
        if (animFrac > 0.005f) {
            Box(
                Modifier
                    .fillMaxWidth(animFrac)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(startColor, endColor))),
            )
        }
    }
}

@Composable
internal fun SummaryActionPill(
    icon: String,
    label: String,
    enabled: Boolean,
    accent: Color,
    filled: Boolean = true,
    contentColor: Color = Color.White,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val bg = when {
        !enabled -> t.sunken
        filled -> accent
        else -> accent.copy(alpha = if (t.dark) 0.18f else 0.12f)
    }
    val fg = when {
        !enabled -> t.inkMuted
        filled -> contentColor
        else -> accent
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(
                width = if (filled && enabled) 0.dp else 1.dp,
                color = if (enabled && !filled) accent.copy(alpha = 0.45f) else if (!enabled) t.border else Color.Transparent,
                shape = RoundedCornerShape(50),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, fg, Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun SummaryChipPill(
    label: String,
    dotColor: Color,
    icon: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val mod = Modifier
        .clip(RoundedCornerShape(50))
        .background(t.sunken)
        .border(1.dp, dotColor.copy(alpha = 0.35f), RoundedCornerShape(50))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }
        .padding(horizontal = 10.dp, vertical = 5.dp)
    Row(mod, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            MdiIcon(icon, dotColor, Modifier.size(13.dp))
        } else {
            Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
        }
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
            color = t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun fmtDeg(v: Double): String = "${"%.1f".format(Locale.US, v)}°"

private fun climateModeColor(mode: String): Color = when (mode) {
    "cool" -> Color(0xFF1684C4)
    "heat" -> Color(0xFFDF840C)
    "dry" -> Color(0xFF14B8A6)
    "fan_only" -> Color(0xFF8B5CF6)
    else -> Color(0xFF119B67)
}

/* ========================================================================== */
/* 1. CLIMATE SUMMARY CARD                                                    */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClimateSummaryCard(
    summary: ClimateTabSummary,
    onAllOff: () -> Unit,
    onSelectZone: (String) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val amber = Color(0xFFDF840C)
    val teal = Color(0xFF14B8A6)
    val emerald = Color(0xFF119B67)

    val heroAccent = when {
        summary.heatingCount > 0 && summary.coolingCount == 0 -> amber
        summary.coolingCount > 0 -> blue
        summary.dryCount > 0 -> teal
        summary.activeZones > 0 -> blue
        else -> emerald
    }

    val headline = when {
        summary.totalZones == 0 -> "No climate zones configured"
        summary.activeZones == 0 && summary.avgInsideTemp != null -> "All climate off · ${fmtDeg(summary.avgInsideTemp)} inside"
        summary.activeZones == 0 -> "All ${summary.totalZones} climate zones off"
        summary.coolingCount == summary.activeZones -> "${summary.activeZones} zone${if (summary.activeZones == 1) "" else "s"} cooling"
        summary.heatingCount == summary.activeZones -> "${summary.activeZones} zone${if (summary.activeZones == 1) "" else "s"} heating"
        summary.dryCount == summary.activeZones -> "${summary.activeZones} zone${if (summary.activeZones == 1) "" else "s"} drying"
        else -> "${summary.activeZones} of ${summary.totalZones} zones active"
    }

    val subtitle = buildList {
        if (summary.coolingCount > 0) add("${summary.coolingCount} Cool")
        if (summary.heatingCount > 0) add("${summary.heatingCount} Heat")
        if (summary.dryCount > 0) add("${summary.dryCount} Dry")
        if (summary.fanOnlyCount > 0) add("${summary.fanOnlyCount} Fan")
        if (summary.autoCount > 0) add("${summary.autoCount} Auto")
        if (summary.avgInsideTemp != null && summary.outsideTemp != null) {
            val delta = summary.outsideTemp - summary.avgInsideTemp
            if (abs(delta) >= 1.0) {
                add("${"%.0f".format(Locale.US, abs(delta))}° ${if (delta > 0) "cooler" else "warmer"} than outside")
            }
        }
        if (summary.activeTimersCount > 0) add("${summary.activeTimersCount} auto-off timer${if (summary.activeTimersCount == 1) "" else "s"}")
        if (summary.activeSleepHoldsCount > 0) add("${summary.activeSleepHoldsCount} sleep hold${if (summary.activeSleepHoldsCount == 1) "" else "s"}")
    }.joinToString(" · ").ifBlank {
        when {
            summary.outsideTemp != null -> "Outside ${fmtDeg(summary.outsideTemp)}"
            summary.totalZones == 0 -> "Add climate entities in Home Assistant to control AC & heating"
            else -> "Standby across ${summary.totalZones} zone${if (summary.totalZones == 1) "" else "s"}"
        }
    }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(heroAccent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("home-thermometer", heroAccent, Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (summary.activeZones > 0) {
                Spacer(Modifier.width(8.dp))
                SummaryActionPill(
                    icon = "power-off",
                    label = "All Off",
                    enabled = true,
                    accent = heroAccent,
                    onClick = onAllOff,
                )
            }
        }

        if (summary.totalZones > 0) {
        Spacer(Modifier.height(14.dp))

        val kpis = buildList {
            add(
                SummaryKpi(
                    label = "INSIDE AVG",
                    value = summary.avgInsideTemp?.let(::fmtDeg) ?: "—",
                    sub = if (summary.minInsideTemp != null && summary.maxInsideTemp != null && summary.maxInsideTemp - summary.minInsideTemp >= 0.5) {
                        "${fmtDeg(summary.minInsideTemp)} – ${fmtDeg(summary.maxInsideTemp)}"
                    } else {
                        "${summary.totalZones} zone${if (summary.totalZones == 1) "" else "s"}"
                    },
                ),
            )
            add(
                SummaryKpi(
                    label = "ACTIVE ZONES",
                    value = "${summary.activeZones}/${summary.totalZones}",
                    sub = if (summary.activeZones == 0) "All standby" else "Running now",
                    accent = if (summary.activeZones > 0) heroAccent else null,
                ),
            )
            if (summary.warmestZoneName != null && summary.maxInsideTemp != null) {
                val shortWarm = summary.warmestZoneName.replace(Regex("\\s*(Air Conditioner|Aircon|Climate|AC)$", RegexOption.IGNORE_CASE), "").trim()
                add(
                    SummaryKpi(
                        label = "WARMEST",
                        value = fmtDeg(summary.maxInsideTemp),
                        sub = shortWarm.ifBlank { summary.warmestZoneName },
                    ),
                )
            }
            if (summary.outsideTemp != null) {
                add(
                    SummaryKpi(
                        label = "OUTSIDE",
                        value = fmtDeg(summary.outsideTemp),
                        sub = summary.outsideHumidity?.let { "${it.roundToInt()}% humidity" } ?: "Current weather",
                    ),
                )
            } else if (summary.coolestZoneName != null && summary.minInsideTemp != null) {
                val shortCool = summary.coolestZoneName.replace(Regex("\\s*(Air Conditioner|Aircon|Climate|AC)$", RegexOption.IGNORE_CASE), "").trim()
                add(
                    SummaryKpi(
                        label = "COOLEST",
                        value = fmtDeg(summary.minInsideTemp),
                        sub = shortCool.ifBlank { summary.coolestZoneName },
                    ),
                )
            }
        }
        SummaryKpiGrid(kpis)
        }

        if (summary.activeChips.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.activeChips.forEach { chip ->
                    val target = chip.targetTemp?.let { "${it.roundToInt()}°" }
                    val modeLabel = ClimateRules.label(chip.mode).takeIf { it.isNotBlank() }
                    val statePart = listOfNotNull(modeLabel, target).joinToString(" ").takeIf { it.isNotBlank() }
                    val timerPart = chip.autoOffRemaining?.let { "Off in $it" }
                    val label = listOfNotNull(chip.name.takeIf { it.isNotBlank() }, statePart, timerPart).joinToString(" · ")
                    SummaryChipPill(
                        label = label,
                        dotColor = climateModeColor(chip.mode),
                        onClick = { onSelectZone(chip.entityId) },
                    )
                }
            }
        }
    }
}

/* ========================================================================== */
/* 2. LIGHTS SUMMARY CARD                                                     */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LightsSummaryCard(
    summary: LightsTabSummary,
    onAllOff: () -> Unit,
    onSelectRoom: (AreaSummary) -> Unit,
) {
    val t = LocalWc.current
    val amber = WcTokens.Amber
    val emerald = Color(0xFF119B67)
    val anyOn = summary.lightsOn > 0
    val accent = if (anyOn) amber else emerald
    val pctOn = if (summary.totalLights > 0) ((summary.lightsOn * 100f) / summary.totalLights).roundToInt() else 0

    val headline = when {
        summary.totalLights == 0 -> "No lights configured"
        !anyOn -> "All ${summary.totalLights} lights off"
        else -> "${summary.lightsOn} of ${summary.totalLights} lights on"
    }
    val subtitle = buildList {
        if (summary.totalLights == 0) {
            add("Lights assigned to Home Assistant areas appear here automatically")
        } else if (anyOn) {
            add("${summary.activeRooms} of ${summary.totalRooms} room${if (summary.totalRooms == 1) "" else "s"} lit")
            summary.avgBrightnessPct?.let { add("Avg $it% brightness") }
        } else {
            add("${summary.totalRooms} room${if (summary.totalRooms == 1) "" else "s"} ready · 0% lit")
        }
    }.joinToString(" · ")

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("lightbulb-group", accent, Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (summary.totalLights > 0) {
                Spacer(Modifier.width(8.dp))
                SummaryActionPill(
                    icon = "lightbulb-off-outline",
                    label = "All Off",
                    enabled = anyOn,
                    accent = amber,
                    onClick = onAllOff,
                )
            }
        }

        if (summary.totalLights > 0) {
        Spacer(Modifier.height(12.dp))
        SummaryProgressBar(
            fraction = summary.lightsOn.toFloat() / summary.totalLights.toFloat(),
            startColor = amber,
            endColor = Color(0xFFFDE047),
        )
        Spacer(Modifier.height(12.dp))

        val kpis = buildList {
            add(SummaryKpi("LIGHTS ON", "${summary.lightsOn}/${summary.totalLights}", "$pctOn% of home", if (anyOn) amber else null))
            add(
                SummaryKpi(
                    "ACTIVE ROOMS",
                    "${summary.activeRooms}/${summary.totalRooms}",
                    summary.floorBreakdown.take(2).joinToString(" · ") { "${it.first} ${it.second}" }.ifBlank { if (anyOn) "Lit rooms" else "All dark" },
                ),
            )
            add(
                SummaryKpi(
                    "AVG BRIGHTNESS",
                    if (!anyOn) "Off" else summary.avgBrightnessPct?.let { "$it%" } ?: "On",
                    if (!anyOn) "Standby" else "Across dimmable",
                ),
            )
            add(
                SummaryKpi(
                    "MOST LIT",
                    summary.busiestRoomName ?: "None",
                    if (summary.busiestRoomCount > 0) "${summary.busiestRoomCount} light${if (summary.busiestRoomCount == 1) "" else "s"} on" else "All clear",
                ),
            )
        }
        SummaryKpiGrid(kpis)
        }

        if (summary.litRooms.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.litRooms.take(8).forEach { room ->
                    SummaryChipPill(
                        label = "${room.area.name} · ${room.lightsOn}",
                        dotColor = amber,
                        onClick = { onSelectRoom(room) },
                    )
                }
                if (summary.litRooms.size > 8) {
                    SummaryChipPill(label = "+${summary.litRooms.size - 8} more", dotColor = amber.copy(alpha = 0.6f))
                }
            }
        }
    }
}

/* ========================================================================== */
/* 3. COVERS SUMMARY CARD                                                     */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoversSummaryCard(
    summary: CoversTabSummary,
    onOpenAll: () -> Unit,
    onCloseAll: () -> Unit,
    onSelectCover: (String) -> Unit,
) {
    val t = LocalWc.current
    val blue = t.accent
    val emerald = Color(0xFF119B67)
    val amber = WcTokens.Amber
    val openTotal = summary.fullyOpenCount + summary.partialCount + summary.movingCount
    val accent = when {
        summary.movingCount > 0 -> amber
        openTotal > 0 -> blue
        else -> emerald
    }

    val headline = when {
        summary.totalCovers == 0 -> "No covers configured"
        openTotal == 0 && summary.closedCount == 0 -> "${summary.totalCovers} cover${if (summary.totalCovers == 1) "" else "s"} unavailable"
        openTotal == 0 -> "All ${summary.totalCovers} covers closed"
        summary.fullyOpenCount == summary.totalCovers -> "All ${summary.totalCovers} covers open"
        else -> "$openTotal of ${summary.totalCovers} covers open"
    }
    val subtitle = buildList {
        if (summary.fullyOpenCount > 0) add("${summary.fullyOpenCount} fully open")
        if (summary.partialCount > 0) add("${summary.partialCount} partial")
        if (summary.movingCount > 0) add("${summary.movingCount} moving")
        if (summary.closedCount > 0) add("${summary.closedCount} closed")
    }.joinToString(" · ").ifBlank { "Blinds, curtains & skylights" }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (openTotal > 0) "blinds-open" else "blinds", accent, Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }

        if (summary.totalCovers > 0) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryActionPill(
                    icon = "arrow-down",
                    label = "Close All",
                    enabled = summary.anyOpen,
                    accent = blue,
                    filled = summary.anyOpen,
                    onClick = onCloseAll,
                )
                SummaryActionPill(
                    icon = "arrow-up",
                    label = "Open All",
                    enabled = summary.anyClosedOrPartial,
                    accent = blue,
                    filled = false,
                    onClick = onOpenAll,
                )
            }

            Spacer(Modifier.height(12.dp))
            SummaryProgressBar(
                fraction = (summary.avgOpenPct ?: 0) / 100f,
                startColor = blue,
                endColor = Color(0xFF1684C4),
            )
            Spacer(Modifier.height(12.dp))

            val kpis = listOf(
                SummaryKpi("OPEN", "${summary.fullyOpenCount}", if (summary.movingCount > 0) "+${summary.movingCount} moving" else "At 100%", if (summary.fullyOpenCount > 0) blue else null),
                SummaryKpi("PARTIAL", "${summary.partialCount}", "Mid-position", if (summary.partialCount > 0) amber else null),
                SummaryKpi("CLOSED", "${summary.closedCount}", "At 0%"),
                SummaryKpi("AVG OPEN", summary.avgOpenPct?.let { "$it%" } ?: "—", "Across ${summary.totalCovers}"),
            )
            SummaryKpiGrid(kpis)
        }

        if (summary.openOrMoving.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.openOrMoving.take(8).forEach { e ->
                    val status = coverStatus(e)
                    val isMoving = e.state == "opening" || e.state == "closing"
                    SummaryChipPill(
                        label = "${e.name} · $status",
                        dotColor = if (isMoving) amber else blue,
                        onClick = { onSelectCover(e.id) },
                    )
                }
                if (summary.openOrMoving.size > 8) {
                    SummaryChipPill(label = "+${summary.openOrMoving.size - 8} more", dotColor = blue.copy(alpha = 0.6f))
                }
            }
        }
    }
}

/* ========================================================================== */
/* 4. DEVICES SUMMARY CARD                                                    */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesSummaryCard(
    summary: DevicesTabSummary,
    onOpenVacuum: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val amber = WcTokens.Amber
    val crimson = Color(0xFFD93832)

    val hasAlert = summary.alerts.isNotEmpty()
    val accent = when {
        hasAlert -> crimson
        summary.activeDevices > 0 -> amber
        else -> emerald
    }

    val headline = when {
        summary.totalDevices == 0 -> "No home devices configured"
        summary.activeDevices == 0 -> "All ${summary.totalDevices} home devices idle"
        else -> "${summary.activeDevices} of ${summary.totalDevices} device${if (summary.totalDevices == 1) "" else "s"} active"
    }
    val subtitle = buildList {
        if (hasAlert) add("${summary.alerts.size} needs attention")
        if (summary.highlights.isNotEmpty()) {
            addAll(summary.highlights.take(2).map { it.label })
        } else {
            if (summary.vacuumCount > 0) add("Vacuums docked")
            if (summary.poolTempC != null) add("Pool ${fmtDeg(summary.poolTempC)}")
            if (summary.coffeeOn) add("Coffee on")
        }
    }.joinToString(" · ").ifBlank { "Appliances, vacuums & pool standing by" }

    val badgeText = when {
        hasAlert -> "${summary.alerts.size} ALERT"
        summary.activeDevices > 0 -> "${summary.activeDevices} ACTIVE"
        else -> "ALL IDLE"
    }

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("devices", accent, Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(headline, style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (summary.totalDevices > 0) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f))
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
                    Spacer(Modifier.width(5.dp))
                    Text(badgeText, style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Bold), color = accent, maxLines = 1, softWrap = false)
                }
            }
        }

        if (summary.totalDevices > 0) {
            Spacer(Modifier.height(14.dp))
            val kpis = buildList {
                add(
                    SummaryKpi(
                        "ACTIVE NOW",
                        "${summary.activeDevices}/${summary.totalDevices}",
                        if (summary.activeDevices > 0) "Running" else "Standby",
                        if (summary.activeDevices > 0) amber else null,
                    ),
                )
                val powerLabel = when {
                    summary.totalPowerWatts >= 1000.0 -> "${"%.2f".format(Locale.US, summary.totalPowerWatts / 1000.0)} kW"
                    summary.totalPowerWatts >= 1.0 -> "${summary.totalPowerWatts.roundToInt()} W"
                    else -> "0 W"
                }
                add(
                    SummaryKpi(
                        "APPLIANCE LOAD",
                        powerLabel,
                        if (summary.totalPowerWatts >= 15.0) "Drawing power" else "Idle",
                        if (summary.totalPowerWatts >= 15.0) blue else null,
                    ),
                )
                if (summary.vacuumCount > 0) {
                    add(
                        SummaryKpi(
                            if (summary.vacuumCount == 1) "VACUUM" else "VACUUMS",
                            if (summary.activeVacuums > 0) "${summary.activeVacuums} cleaning" else "Docked",
                            summary.minVacuumBattery?.let { "Battery $it%" } ?: "${summary.vacuumCount} ready",
                            if (summary.activeVacuums > 0) emerald else null,
                        ),
                    )
                }
                if (summary.poolTempC != null || summary.poolActive) {
                    add(
                        SummaryKpi(
                            "POOL",
                            summary.poolTempC?.let(::fmtDeg) ?: if (summary.poolActive) "Active" else "Idle",
                            if (summary.poolActive) "Equipment running" else "Standby",
                            if (summary.poolActive) blue else null,
                        ),
                    )
                } else if (summary.hasCoffee) {
                    add(
                        SummaryKpi(
                            "COFFEE",
                            if (summary.coffeeOn) summary.coffeeTempC?.let { "${it.roundToInt()}°" } ?: "On" else "Off",
                            if (summary.coffeeOn) "Warmed up" else "Standby",
                            if (summary.coffeeOn) amber else null,
                        ),
                    )
                } else {
                    add(
                        SummaryKpi(
                            "ALERTS",
                            if (summary.alerts.isEmpty()) "None" else "${summary.alerts.size}",
                            if (summary.alerts.isEmpty()) "All clear" else "Needs attention",
                            if (summary.alerts.isNotEmpty()) crimson else emerald,
                        ),
                    )
                }
            }
            SummaryKpiGrid(kpis)
        }

        val pills = summary.alerts + summary.highlights
        if (pills.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                pills.forEach { pill ->
                    val clickHandler: (() -> Unit)? = if (onOpenVacuum != null && pill.key.startsWith("vacuum.")) {
                        { onOpenVacuum(pill.key) }
                    } else {
                        null
                    }
                    SummaryChipPill(
                        label = pill.label,
                        dotColor = pill.accent,
                        icon = pill.icon,
                        onClick = clickHandler,
                    )
                }
            }
        }
    }
}
