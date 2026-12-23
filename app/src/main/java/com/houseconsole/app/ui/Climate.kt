package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Fireplace
import androidx.compose.material.icons.filled.HeatPump
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Pool
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Auto-discovered climate rules: every climate unit gets a full card, with optional timer & sleep-hold helpers if present in HA. */
object ClimateRules {
    data class Hold(val active: String, val ceiling: String, val end: String)

    private fun candidateSlugs(id: String, name: String? = null): List<String> {
        val out = LinkedHashSet<String>()
        fun addVariants(raw: String) {
            val base = raw.lowercase()
                .replace("'s", "")
                .replace("’s", "")
                .replace("'", "")
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
            if (base.isBlank()) return
            out += base
            val noSuffix = base
                .removeSuffix("_air_conditioner")
                .removeSuffix("_aircon")
                .removeSuffix("_climate")
                .removeSuffix("_ac")
                .trim('_')
            if (noSuffix.isNotBlank()) out += noSuffix
            val noRoom = noSuffix
                .removeSuffix("_bedroom")
                .removeSuffix("_room")
                .trim('_')
            if (noRoom.isNotBlank() && noRoom.length >= 3) out += noRoom
        }
        addVariants(id.removePrefix("climate."))
        if (!name.isNullOrBlank()) addVariants(name)
        return out.toList()
    }

    data class AutoOffTimerInfo(
        val timerId: String,
        val finishesAtMs: Long?,
        val remainingSec: Long,
        val paused: Boolean = false,
    )

    /** Discovers an optional auto-off timer helper (`timer.<slug>_ac_auto_off`, `timer.<slug>_auto_off`, etc.) by entity ID or friendly name. */
    fun timerFor(id: String, entities: Map<String, Entity>): String? {
        val slugs = candidateSlugs(id, entities[id]?.name)
        for (s in slugs) {
            listOf(
                "timer.${s}_ac_auto_off",
                "timer.${s}_auto_off",
                "timer.${s}_ac_timer",
                "timer.${s}_climate_auto_off",
                "timer.${s}_timer",
            ).firstOrNull { entities[it] != null }?.let { return it }
        }
        return null
    }

    /** Parses Home Assistant timer `remaining` / `duration` strings (`H:MM:SS`, `MM:SS`, or seconds). */
    fun parseDurationSec(raw: String?): Long? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("none", ignoreCase = true) || clean.equals("null", ignoreCase = true)) return null
        val parts = clean.split(":").map { it.trim().toLongOrNull() ?: return null }
        return when (parts.size) {
            1 -> parts[0].coerceAtLeast(0L)
            2 -> (parts[0] * 60L + parts[1]).coerceAtLeast(0L)
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).coerceAtLeast(0L)
            else -> null
        }
    }

    /** Resolves live countdown info for a known Home Assistant `timer.*` entity, or `null` when idle/expired. */
    fun autoOffTimerInfoForEntity(
        timerId: String,
        te: Entity?,
        nowMs: Long = System.currentTimeMillis(),
    ): AutoOffTimerInfo? {
        if (te == null || !te.available) return null
        return when (te.state.lowercase()) {
            "active" -> {
                val finishes = te.str("finishes_at")?.let { raw ->
                    runCatching { java.time.ZonedDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
                        ?: runCatching { java.time.Instant.parse(raw).toEpochMilli() }.getOrNull()
                }
                if (finishes != null) {
                    val leftSec = ((finishes - nowMs) / 1000L).coerceAtLeast(0L)
                    if (finishes <= nowMs && leftSec <= 0L) return null
                    AutoOffTimerInfo(timerId = timerId, finishesAtMs = finishes, remainingSec = leftSec, paused = false)
                } else {
                    val baseSec = parseDurationSec(te.str("remaining")) ?: parseDurationSec(te.str("duration")) ?: return null
                    val elapsedSec = if (te.lastChanged > 0.0) {
                        ((nowMs / 1000L) - te.lastChanged.toLong()).coerceAtLeast(0L)
                    } else {
                        0L
                    }
                    val leftSec = (baseSec - elapsedSec).coerceAtLeast(0L)
                    if (leftSec <= 0L) return null
                    AutoOffTimerInfo(
                        timerId = timerId,
                        finishesAtMs = nowMs + leftSec * 1000L,
                        remainingSec = leftSec,
                        paused = false,
                    )
                }
            }
            "paused" -> {
                val remSec = parseDurationSec(te.str("remaining")) ?: return null
                if (remSec <= 0L) return null
                AutoOffTimerInfo(timerId = timerId, finishesAtMs = null, remainingSec = remSec, paused = true)
            }
            else -> null
        }
    }

    /** Resolves active/paused auto-off timer countdown info for a `climate.*` entity, if any. */
    fun autoOffTimerInfo(
        climateId: String,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
    ): AutoOffTimerInfo? {
        val timerId = timerFor(climateId, entities) ?: return null
        return autoOffTimerInfoForEntity(timerId, entities[timerId], nowMs)
    }

    /** Formats a live auto-off countdown (`1h 14m`, `42m 15s`, `38s`). */
    fun formatAutoOffRemaining(remainingSec: Long): String {
        val s = remainingSec.coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return when {
            h > 0L && m > 0L -> "${h}h ${m}m"
            h > 0L -> "${h}h"
            m > 0L -> "${m}m %02ds".format(java.util.Locale.US, sec)
            else -> "${sec}s"
        }
    }

    /** Compact remaining duration for summary chips (`1h 14m`, `42m`, `<1m`). */
    fun formatAutoOffShort(remainingSec: Long): String {
        val s = remainingSec.coerceAtLeast(0L)
        if (s < 60L) return "<1m"
        val totalMin = ((s + 59L) / 60L)
        val h = totalMin / 60L
        val m = totalMin % 60L
        return when {
            h > 0L && m > 0L -> "${h}h ${m}m"
            h > 0L -> "${h}h"
            else -> "${m}m"
        }
    }

    /** Discovers optional sleep-hold helpers (`input_boolean.<slug>_sleep_hold_active`, etc.) by entity ID or friendly name. */
    fun sleepHoldFor(id: String, entities: Map<String, Entity>): Hold? {
        val slugs = candidateSlugs(id, entities[id]?.name)
        for (s in slugs) {
            val active = "input_boolean.${s}_sleep_hold_active"
            if (entities[active] != null) {
                return Hold(active, "input_number.${s}_sleep_hold_ceiling", "input_datetime.${s}_sleep_hold_end")
            }
        }
        return null
    }

    fun isVehicle(id: String): Boolean = com.houseconsole.app.core.EntityResolver.isEvEntity(com.houseconsole.app.core.Endpoints.currentConfig(), id)
    fun rich(id: String) = true
    fun icon(id: String) = run {
        val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
        val low = id.lowercase()
        when {
            low.contains("underfloor") || low.contains("floor") -> Icons.Filled.Fireplace
            low.contains("ducted") || low.contains("heat_pump") -> Icons.Filled.HeatPump
            (cfg.entities.poolHeater.isNotBlank() && id == cfg.entities.poolHeater) || low.contains("pool") -> Icons.Filled.Pool
            isVehicle(id) -> Icons.Filled.DirectionsCar
            else -> Icons.Filled.AcUnit
        }
    }
    fun modeIcon(m: String) = when (m) { "off" -> Icons.Filled.PowerSettingsNew; "cool" -> Icons.Filled.AcUnit; "heat" -> Icons.Filled.LocalFireDepartment; "dry" -> Icons.Filled.WaterDrop
        "fan_only" -> Icons.Filled.Air; "heat_cool" -> Icons.Filled.Autorenew; "auto" -> Icons.Filled.Autorenew; else -> Icons.Filled.Thermostat }
    fun label(m: String) = m.replace('_', ' ').split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    fun modes(id: String, e: Entity) = e.strings("hvac_modes")
    val timerPresets = listOf(15, 30, 45, 60, 90, 120)
}

private val COOL = Color(0xFF5B8DEF)
private fun fmt(v: Double) = if (v % 1.0 == 0.0) "${v.toInt()}°" else "${Math.round(v * 10) / 10.0}°"

interface ClimateActions {
    fun toggle(id: String); fun setTemp(id: String, v: Double); fun setMode(id: String, m: String); fun setFan(id: String, f: String)
    fun startTimer(timer: String, minutes: Int); fun cancelTimer(timer: String); fun toggleHold(boolean: String); fun setHoldCeiling(number: String, v: Double)
    fun setHoldEnd(datetime: String, hhmm: String)
}

/** The Climate tab: Tunet Bento climate cards sorted by most recently used (default) or A–Z. */
@Composable
fun ClimateTab(
    entities: Map<String, Entity>,
    act: ClimateActions,
    onAllOff: (() -> Unit)? = null,
    onOpen: (String) -> Unit,
    activeOverrides: List<com.houseconsole.app.core.ClimateOverride> = emptyList(),
    mouldRisks: List<com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk> = emptyList(),
    tariffAdvice: com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice? = null,
    tariffClimateConfig: com.houseconsole.app.core.TariffClimateConfig = com.houseconsole.app.core.TariffClimateConfig(),
    onCancelOverride: ((String) -> Unit)? = null,
    onApplyTariffAdvice: ((com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice) -> Unit)? = null,
    onRevertTariffAdvice: ((com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice) -> Unit)? = null,
    onUpdateTariffClimateConfig: ((com.houseconsole.app.core.TariffClimateConfig) -> Unit)? = null,
    onMitigateMould: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
    onOpenArea: ((String) -> Unit)? = null,
    virtualThermostats: List<com.houseconsole.app.core.HousingModesEngine.VirtualThermostatState> = emptyList(),
    onToggleVirtualThermostat: ((String) -> Unit)? = null,
    onSetVirtualThermostatTarget: ((String, Double) -> Unit)? = null,
) {
    val t = LocalWc.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val nowMs = clockMinute()
    val gridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var sortMode by rememberTabSortMode("climate")
    val localTouches by EntityRecencyStore.touches.collectAsState()
    val historyTimes by EntityRecencyStore.historyTimes.collectAsState()
    LaunchedEffect(Unit) { EntityRecencyStore.flush() }

    val all = sortByMode(
        items = entities.values.filter { it.domain == "climate" && !ClimateRules.isVehicle(it.id) },
        mode = sortMode,
        nameOf = { it.name },
        lastUsedSecOf = { effectiveLastUsedSec(it, localTouches, historyTimes) },
    )
    val rich = rememberDelayedOrder(
        items = all.filter { ClimateRules.rich(it.id) },
        keyOf = { it.id },
        immediateKey = sortMode,
    )
    val plain = rememberDelayedOrder(
        items = all.filter { !ClimateRules.rich(it.id) },
        keyOf = { it.id },
        immediateKey = sortMode,
    )
    val summary = remember(all, entities, cfg, nowMs) { computeClimateSummary(all, entities, cfg, nowMs) }
    val outside = summary.outsideTemp
    val activeCount = summary.activeZones
    val liveOverridesById = remember(activeOverrides, nowMs) {
        com.houseconsole.app.core.ClimateIntelligence.activeOverrides(activeOverrides, nowMs).associateBy { it.entityId }
    }
    val mouldRev = MouldDismissStore.revision
    val mouldCtx = androidx.compose.ui.platform.LocalContext.current
    val visibleMouldRisks = remember(mouldRisks, mouldRev) {
        mouldRisks.filterNot { MouldDismissStore.isDismissed(it.areaId, mouldCtx) }
    }
    val hasIntelRow = tariffAdvice != null || visibleMouldRisks.isNotEmpty()
    // Preserve stable spatial card positions under the user's finger; never jump scroll on toggle.
    val trackingAct = act

    TabGrid(360.dp, 14.dp, state = gridState) {
        item(key = "climate_summary", span = FullLine) {
            ClimateSummaryCard(
                summary = summary,
                onAllOff = {
                    if (onAllOff != null) {
                        onAllOff()
                    } else {
                        all.filter { it.available && it.state != "off" }.forEach { act.setMode(it.id, "off") }
                    }
                },
                onSelectZone = onOpen,
            )
        }
        if (hasIntelRow) {
            item(key = "climate_intel_row", span = FullLine) {
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    if (tariffAdvice != null && visibleMouldRisks.isNotEmpty() && maxWidth >= 720.dp) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            TariffClimateAdvisorCard(
                                advice = tariffAdvice,
                                config = tariffClimateConfig,
                                onApply = { onApplyTariffAdvice?.invoke(tariffAdvice) },
                                onRevert = { onRevertTariffAdvice?.invoke(tariffAdvice) },
                                onUpdateConfig = onUpdateTariffClimateConfig,
                                modifier = Modifier.weight(1f),
                            )
                            MouldRiskStripCard(
                                risks = visibleMouldRisks,
                                onMitigate = onMitigateMould,
                                onOpenArea = onOpenArea,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            if (tariffAdvice != null) {
                                TariffClimateAdvisorCard(
                                    advice = tariffAdvice,
                                    config = tariffClimateConfig,
                                    onApply = { onApplyTariffAdvice?.invoke(tariffAdvice) },
                                    onRevert = { onRevertTariffAdvice?.invoke(tariffAdvice) },
                                    onUpdateConfig = onUpdateTariffClimateConfig,
                                )
                            }
                            if (visibleMouldRisks.isNotEmpty()) {
                                MouldRiskStripCard(
                                    risks = visibleMouldRisks,
                                    onMitigate = onMitigateMould,
                                    onOpenArea = onOpenArea,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (rich.isEmpty() && plain.isEmpty() && virtualThermostats.isEmpty()) {
            item(key = "climate_empty", span = FullLine) {
                WcCard(padding = 24.dp) {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Filled.Thermostat, null, tint = t.inkDim, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "No climate zones configured",
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Add a climate entity in Home Assistant or pair a smart plug and temperature sensor as a virtual thermostat.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }
        if (rich.isNotEmpty()) {
            item(key = "climate_hdr_main", span = FullLine) {
                Row(Modifier.rise().fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "HEATING & COOLING",
                        style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (activeCount == 0) "ALL OFF" else "$activeCount ACTIVE",
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                        color = if (activeCount > 0) COOL else t.inkMuted,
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
        items(rich, key = { it.id }) { e ->
            val ov = liveOverridesById[e.id]
            val timerId = ClimateRules.timerFor(e.id, entities)
            ClimateCard(
                e = e,
                outside = outside,
                act = trackingAct,
                modifier = Modifier.animateItem(
                    placementSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                    ),
                ),
                activeOverride = ov,
                autoOffTimerId = timerId,
                autoOffTimerEntity = timerId?.let { entities[it] },
                nowMs = nowMs,
                onCancelOverride = if (ov != null && onCancelOverride != null) ({ onCancelOverride(e.id) }) else null,
            ) { onOpen(e.id) }
        }
        if (plain.isNotEmpty()) {
            item(key = "climate_hdr_other", span = FullLine) {
                Text(
                    "OTHER HEATING",
                    style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkMuted,
                    modifier = Modifier.rise().padding(top = 10.dp, start = 4.dp),
                )
            }
            items(plain, key = { it.id }) { e ->
                val ov = liveOverridesById[e.id]
                val timerId = ClimateRules.timerFor(e.id, entities)
                ClimateCard(
                    e = e,
                    outside = outside,
                    act = trackingAct,
                    modifier = Modifier.animateItem(
                        placementSpec = androidx.compose.animation.core.spring(
                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                        ),
                    ),
                    activeOverride = ov,
                    autoOffTimerId = timerId,
                    autoOffTimerEntity = timerId?.let { entities[it] },
                    nowMs = nowMs,
                    onCancelOverride = if (ov != null && onCancelOverride != null) ({ onCancelOverride(e.id) }) else null,
                ) { onOpen(e.id) }
            }
        }
        if (virtualThermostats.isNotEmpty()) {
            item(key = "climate_hdr_virtual", span = FullLine) {
                Text(
                    "VIRTUAL THERMOSTATS (SMART PLUG + SENSOR)",
                    style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkMuted,
                    modifier = Modifier.rise().padding(top = 10.dp, start = 4.dp),
                )
            }
            items(virtualThermostats, key = { "vt_${it.config.id}" }) { vt ->
                VirtualThermostatCard(
                    state = vt,
                    onToggleEnabled = { onToggleVirtualThermostat?.invoke(vt.config.id) },
                    onSetTarget = { next -> onSetVirtualThermostatTarget?.invoke(vt.config.id, next) },
                )
            }
        }
    }
}

private fun overrideAccentColor(kind: String, modeColor: Color): Color = when (kind) {
    com.houseconsole.app.core.ClimateIntelligence.KIND_PEAK_SHIFT -> WcTokens.Amber
    com.houseconsole.app.core.ClimateIntelligence.KIND_PRECONDITION -> Color(0xFF119B67)
    com.houseconsole.app.core.ClimateIntelligence.KIND_DRY -> Color(0xFF14B8A6)
    com.houseconsole.app.core.ClimateIntelligence.KIND_ECO -> Color(0xFF119B67)
    else -> modeColor
}

@Composable
internal fun ClimateCard(
    e: Entity,
    outside: Double?,
    act: ClimateActions,
    modifier: Modifier = Modifier,
    activeOverride: com.houseconsole.app.core.ClimateOverride? = null,
    autoOffTimerId: String? = null,
    autoOffTimerEntity: Entity? = null,
    nowMs: Long = clockMinute(),
    onCancelOverride: (() -> Unit)? = null,
    onOpen: () -> Unit,
) {
    val t = LocalWc.current
    val on = e.state != "off" && e.available
    val modeColor = when (e.state) {
        "heat" -> WcTokens.Amber
        "cool" -> COOL
        "dry", "fan_only" -> Color(0xFF14B8A6)
        "heat_cool", "auto" -> Color(0xFF119B67)
        else -> t.inkMuted
    }
    val unitPrefs = LocalUnitPrefs.current
    val (min, max, step) = com.houseconsole.app.core.HouseUnits.climateMinMaxStep(e, unitPrefs.haIsFahrenheit)
    val target = e.double("temperature")
    val roomTemp = e.double("current_temperature")
    val fan = e.str("fan_mode")?.takeIf { it.isNotBlank() && e.strings("fan_modes").isNotEmpty() }
    val liveOv = activeOverride?.takeIf { it.untilMs > nowMs }
    val activeHaTimer = if (
        autoOffTimerId != null &&
        autoOffTimerEntity != null &&
        autoOffTimerEntity.available &&
        (autoOffTimerEntity.state == "active" || autoOffTimerEntity.state == "paused")
    ) {
        autoOffTimerId to autoOffTimerEntity
    } else {
        null
    }

    WcCard(modifier, padding = 18.dp, onClick = onOpen) {
        // Top Bento row: tinted icon squircle + uppercase mode pill + power toggle
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (on) modeColor.copy(alpha = 0.16f) else t.sunken),
                contentAlignment = Alignment.Center,
            ) {
                Icon(ClimateRules.icon(e.id), null, tint = modeColor, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    e.name,
                    style = WcType.body.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    ClimateRules.label(e.state).uppercase(),
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                    color = modeColor,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            if ("off" in e.strings("hvac_modes")) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(38.dp).clip(CircleShape)
                        .background(if (on) modeColor else t.sunken)
                        .border(1.dp, if (on) Color.Transparent else t.border, CircleShape)
                        .clickable { act.toggle(e.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.PowerSettingsNew, if (on) "Turn off" else "Turn on", tint = if (on) Color.White else t.ink, modifier = Modifier.size(18.dp))
                }
            }
        }

        if (liveOv != null) {
            val use12 = LocalUnitPrefs.current.use12HourClock
            val ovColor = overrideAccentColor(liveOv.kind, modeColor)
            val remText = com.houseconsole.app.core.ClimateIntelligence.formatRemaining(liveOv.untilMs, nowMs)
            val untilClock = twelve(com.houseconsole.app.core.ClimateIntelligence.formatClockHm(liveOv.untilMs), use12)
            val isAutoOff = liveOv.kind == com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF
            val badgeLabel = if (isAutoOff) {
                "Turns off in $remText · $untilClock"
            } else {
                "${liveOv.label.ifBlank { liveOv.kind.replace('_', ' ') }.uppercase()} · $remText"
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(ovColor.copy(alpha = if (t.dark) 0.15f else 0.10f))
                    .border(1.dp, ovColor.copy(alpha = if (t.dark) 0.34f else 0.25f), RoundedCornerShape(11.dp))
                    .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("clock-outline", ovColor, Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    badgeLabel,
                    style = if (isAutoOff) {
                        WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
                    } else {
                        WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.7.sp, fontWeight = FontWeight.SemiBold)
                    },
                    color = ovColor,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onCancelOverride != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onCancelOverride)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isAutoOff) "Cancel" else "Revert",
                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = ovColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        if (activeHaTimer != null) {
            ClimateAutoOffTimerBanner(
                timerId = activeHaTimer.first,
                timerEntity = activeHaTimer.second,
                accentColor = if (on) modeColor else WcTokens.Amber,
                onCancel = { act.cancelTimer(activeHaTimer.first) },
            )
        }

        Spacer(Modifier.height(if (liveOv != null || activeHaTimer != null) 12.dp else 16.dp))

        // Main readout row: large light-weight current/target temperature + room/outside meta
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            TweenText(
                (roomTemp ?: target)?.let { fmt(it) } ?: "—",
                WcType.headlineLg.copy(fontWeight = FontWeight.Light, fontSize = 38.sp),
                t.ink,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.padding(bottom = 6.dp)) {
                if (roomTemp != null && target != null) {
                    Text(
                        "Target ${fmt(target)}",
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = if (on) modeColor else t.inkMuted,
                    )
                }
                outside?.let {
                    Text("Outside ${fmt(it)}", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Tunet-style sunken pill stepper + fan/mode chip
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (target != null) {
                Row(
                    Modifier.weight(1.4f).height(44.dp).clip(RoundedCornerShape(13.dp))
                        .background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                            .clickable { act.setTemp(e.id, (target - step).coerceAtLeast(min)) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Remove, "Decrease", tint = t.ink, modifier = Modifier.size(18.dp)) }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        TweenText(fmt(target), WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), t.ink)
                    }
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                            .clickable { act.setTemp(e.id, (target + step).coerceAtMost(max)) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Add, "Increase", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
            }
            Row(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(13.dp))
                    .background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                    .clickable(onClick = onOpen).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(ClimateRules.modeIcon(e.state), null, tint = modeColor, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    fan?.let { ClimateRules.label(it) } ?: ClimateRules.label(e.state),
                    style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = t.ink,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ClimateAutoOffTimerBanner(
    timerId: String,
    timerEntity: Entity,
    accentColor: Color,
    onCancel: () -> Unit,
) {
    val t = LocalWc.current
    // Only subscribe to 1Hz ticking while the timer is actively counting down.
    val nowMs = if (timerEntity.state == "active") clockNow() else clockMinute()
    val info = ClimateRules.autoOffTimerInfoForEntity(timerId, timerEntity, nowMs) ?: return
    val tint = if (info.paused) t.inkMuted else accentColor
    val remText = ClimateRules.formatAutoOffRemaining(info.remainingSec)
    val use12 = LocalUnitPrefs.current.use12HourClock
    val label = if (info.paused) {
        "Auto-off paused · $remText left"
    } else {
        val endClock = info.finishesAtMs?.let { twelve(com.houseconsole.app.core.ClimateIntelligence.formatClockHm(it, LocalHomeZone.current), use12) }
        if (endClock != null) "Turns off in $remText · $endClock" else "Turns off in $remText"
    }

    Spacer(Modifier.height(10.dp))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(tint.copy(alpha = if (t.dark) 0.15f else 0.10f))
            .border(1.dp, tint.copy(alpha = if (t.dark) 0.34f else 0.25f), RoundedCornerShape(11.dp))
            .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon("clock-outline", tint, Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = tint,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onCancel)
                .padding(horizontal = 6.dp, vertical = 2.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Cancel",
                style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = tint,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun RoundBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Icon(icon, null, tint = t.ink) }
}

@Composable
private fun InfoBox(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(t.sunken).clickable(onClick = onClick).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = WcType.bodySm, color = t.inkMuted)
        Text(value, style = WcType.body.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = t.ink)
    }
}

/** A unit's sheet (acControlHTML): the dial, modes, fan, quick boost/auto-off overrides, history, sleep hold. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ClimateSheet(
    e: Entity,
    entities: Map<String, Entity>,
    act: ClimateActions,
    error: String? = null,
    history: (suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>)? = null,
    activeOverride: com.houseconsole.app.core.ClimateOverride? = null,
    onStartOverride: ((kind: String, durationMinutes: Int) -> Unit)? = null,
    onExtendOverride: ((addMinutes: Int) -> Unit)? = null,
    onCancelOverride: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pendingMode by remember(e.id) { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(e.state, error) {
        if (pendingMode != null && (e.state == pendingMode || error != null)) pendingMode = null
    }
    androidx.compose.runtime.LaunchedEffect(pendingMode) {
        if (pendingMode != null) {
            kotlinx.coroutines.delay(6_000)
            pendingMode = null
        }
    }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        modifier = Modifier.statusBarsPadding().padding(top = 16.dp),
        containerColor = t.surface,
        dragHandle = null,
        contentWindowInsets = { androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0) },
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            Row(Modifier.padding(start = 24.dp, end = 12.dp, top = 20.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(ClimateRules.icon(e.id), null, tint = t.ink, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                RisingText(e.name, WcType.headlineMd.copy(fontWeight = FontWeight.SemiBold), t.ink, Modifier.weight(1f), delayMs = 120)
                Box(Modifier.size(44.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Close, "Close", tint = t.ink) }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))
            if (!error.isNullOrBlank()) {
                Text(
                    error,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = t.alert,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                )
            }
            Dial(e, act)
            val modes = ClimateRules.modes(e.id, e)
            if (modes.isNotEmpty()) {
                Section("MODE")
                Segmented(modes, pendingMode ?: e.state, {
                    when (it) {
                        "heat_cool" -> "Auto"
                        "fan_only" -> "Fan"
                        else -> ClimateRules.label(it)
                    }
                }, { ClimateRules.modeIcon(it) }) {
                    pendingMode = it
                    act.setMode(e.id, it)
                }
            }
            val fans = e.strings("fan_modes")
            if (fans.isNotEmpty()) {
                Section("FAN")
                Segmented(fans, e.str("fan_mode").orEmpty(), { ClimateRules.label(it) }, null) { act.setFan(e.id, it) }
            }
            if (onStartOverride != null) {
                QuickOverrideSection(
                    e = e,
                    activeOverride = activeOverride,
                    onStartOverride = onStartOverride,
                    onExtendOverride = onExtendOverride,
                    onCancelOverride = onCancelOverride,
                )
            }
            ClimateRules.timerFor(e.id, entities)?.let { timer ->
                val te = entities[timer]
                val finishes = te?.str("finishes_at")?.let { runCatching { java.time.ZonedDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
                if (te?.state == "active" && finishes != null) {
                    Section("HA AUTO-OFF TIMER")
                    val now = clockNow()
                    val left = ((finishes - now) / 1000).coerceAtLeast(0)
                    Row(Modifier.padding(horizontal = 24.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(16.dp)).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Turning off in ${if (left >= 3600) "${left / 3600}:%02d:%02d".format(left / 60 % 60, left % 60) else "%d:%02d".format(left / 60, left % 60)}", style = WcType.body.copy(fontSize = 18.sp), color = t.ink, modifier = Modifier.weight(1f))
                        Text("Cancel", style = WcType.body.copy(fontWeight = FontWeight.Medium), color = t.accent, maxLines = 1, softWrap = false, modifier = Modifier.clickable { act.cancelTimer(timer) }.padding(6.dp))
                    }
                } else {
                    Section("HA AUTO-OFF TIMER")
                    Picker("Turn off after…", ClimateRules.timerPresets.map { m -> "$m" to durationLabel(m) }, null) { act.startTimer(timer, it.toInt()) }
                }
            }
            ClimateRules.sleepHoldFor(e.id, entities)?.let { h ->
                val active = entities[h.active]?.on == true
                val ceilE = entities[h.ceiling]
                val ceiling = ceilE?.state?.toDoubleOrNull()
                val end = entities[h.end]?.state?.take(5)?.takeIf { parseHhmm(it) != null }
                var sleepExpanded by remember(e.id, active) { mutableStateOf(active) }
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (active) Color(0xFF6366F1).copy(alpha = 0.14f) else t.sunken)
                        .border(1.dp, if (active) Color(0xFF6366F1).copy(alpha = 0.4f) else t.border, RoundedCornerShape(16.dp))
                        .clickable { sleepExpanded = !sleepExpanded }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("weather-night", if (active) Color(0xFF6366F1) else t.inkMuted, Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (active) "Sleep hold active" else "Sleep hold & schedule",
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        val use12 = LocalUnitPrefs.current.use12HourClock
                        val holdSummary = buildString {
                            ceiling?.let { append("Ceiling ${fmt(it)}") }
                            end?.let {
                                if (isNotEmpty()) append(" · ")
                                append("Off ${twelve(it, use12)}")
                            }
                        }.ifBlank { "Tap to configure sleep hold ceiling" }
                        Text(holdSummary, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    MdiIcon(if (sleepExpanded) "chevron-up" else "chevron-down", t.inkMuted, Modifier.size(20.dp))
                }
                AnimatedVisibility(visible = sleepExpanded) {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(8.dp))
                        if (ceiling != null) GenericDial(ceiling, ceilE.double("min") ?: 16.0, ceilE.double("max") ?: 30.0, ceilE.double("step") ?: 0.5, Color(0xFF6366F1), "CEILING", e.double("current_temperature"), small = true) { act.setHoldCeiling(h.ceiling, it) }
                        Row(Modifier.padding(horizontal = 24.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (active) "Sleep hold: ${when (e.str("fan_mode")) { "low" -> "low fan"; "medium" -> "medium fan"; "high" -> "high fan"; else -> if (e.state == "off") "idle" else ClimateRules.label(e.state) }}" else "Enable sleep hold",
                                style = WcType.body.copy(fontSize = 16.sp),
                                color = t.ink,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(active, { act.toggleHold(h.active) }, colors = SwitchDefaults.colors(checkedTrackColor = Color(0xFF6366F1), checkedThumbColor = Color.White, uncheckedTrackColor = t.sunken, uncheckedBorderColor = t.border, uncheckedThumbColor = Color.White))
                        }
                        val use12 = LocalUnitPrefs.current.use12HourClock
                        Text("Auto-off by", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.inkMuted, modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 8.dp))
                        val times = (17 * 60..34 * 60 step 15).map { m -> "%02d:%02d".format(m % 1440 / 60, m % 60) }.let { if (end != null && end !in it) it + end else it }
                        Picker(end?.let { twelve(it, use12) } ?: "—", times.map { it to twelve(it, use12) }, end) { act.setHoldEnd(h.end, it) }
                    }
                }
            }
            if (history != null) {
                var historyExpanded by remember(e.id) { mutableStateOf(false) }
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .padding(horizontal = 24.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(16.dp))
                        .clickable { historyExpanded = !historyExpanded }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("chart-line", t.accent, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("24h History & Performance", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(if (historyExpanded) "Room vs outside temperature & runtime" else "Tap to expand 24h room chart & thermal stats", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    MdiIcon(if (historyExpanded) "chevron-up" else "chevron-down", t.inkMuted, Modifier.size(20.dp))
                }
                AnimatedVisibility(visible = historyExpanded) {
                    Column(Modifier.fillMaxWidth()) {
                        ClimateHistorySection(e = e, entities = entities, history = history)
                    }
                }
            }
            if ("off" in e.strings("hvac_modes")) Box(Modifier.fillMaxWidth().padding(top = 28.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(84.dp).clip(CircleShape).background(if (e.state != "off") Color(0xFF1272AC) else t.sunken).clickable { act.toggle(e.id) }, contentAlignment = Alignment.Center) {
                    MdiIcon("power", if (e.state != "off") Color.White else t.ink, Modifier.size(36.dp))
                }
            }
        }
    }
}

internal fun parseHhmm(hhmm: String): Pair<Int, Int>? {
    val parts = hhmm.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].take(2).toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h to m
}

internal fun twelve(hhmm: String, use12Hour: Boolean = true): String {
    val (h, m) = parseHhmm(hhmm) ?: return hhmm.ifBlank { "—" }
    return if (use12Hour) {
        "${if (h % 12 == 0) 12 else h % 12}:%02d${if (h < 12) "am" else "pm"}".format(m)
    } else {
        "%02d:%02d".format(h, m)
    }
}
private fun durationLabel(min: Int): String { val h = min / 60; val m = min % 60; if (h == 0) return "$m min"; val hours = "$h ${if (m > 0) "hr" else if (h == 1) "hour" else "hours"}"; return if (m > 0) "$hours $m min" else hours }

/** A drop-down like the console's select: the chosen option (or a prompt), opening a list. */
@Composable
private fun Picker(prompt: String, options: List<Pair<String, String>>, selected: String?, onPick: (String) -> Unit) {
    val t = LocalWc.current
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(16.dp)).clickable { open = true }.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(options.firstOrNull { it.first == selected }?.second ?: prompt, style = WcType.body.copy(fontSize = 18.sp), color = t.ink, modifier = Modifier.weight(1f))
            MdiIcon("chevron-down", t.inkMuted, Modifier.size(24.dp))
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            options.forEach { (v, label) -> androidx.compose.material3.DropdownMenuItem({ Text(label) }, { open = false; onPick(v) }) }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(text, style = WcType.label.copy(fontSize = 13.sp), color = LocalWc.current.inkMuted, modifier = Modifier.padding(start = 24.dp, top = 24.dp, bottom = 10.dp))
}

@Composable
private fun Segmented(options: List<String>, selected: String, label: (String) -> String, icon: ((String) -> androidx.compose.ui.graphics.vector.ImageVector)?, onPick: (String) -> Unit) {
    val t = LocalWc.current
    val perRow = if (options.size > 4) 3 else options.size.coerceAtLeast(1)
    val rows = options.chunked(perRow)
    Column(
        Modifier
            .padding(horizontal = 24.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(16.dp))
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { o ->
                    val on = o == selected
                    val bg = if (on) (if (icon != null) Color(0xFF3B82C4) else t.surface) else Color.Transparent
                    val c = if (on && icon != null) Color.White else t.ink
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(bg)
                            .clickable { onPick(o) }
                            .padding(horizontal = 6.dp, vertical = if (icon != null) 10.dp else 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (icon != null) {
                            Icon(icon(o), null, tint = if (on) Color.White else t.inkMuted, modifier = Modifier.size(19.dp))
                            Spacer(Modifier.height(4.dp))
                        }
                        Text(
                            label(o),
                            style = WcType.bodySm.copy(fontSize = if (icon != null) 12.sp else 13.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                            color = c,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 24H CLIMATE HISTORY, TARGET, FAN, OUTSIDE TEMP & COOL/HEAT RATE GRAPH      */
/* -------------------------------------------------------------------------- */

private data class ClimateHistPt(
    val ms: Long,
    val roomTemp: Double?,
    val outsideTemp: Double?,
    val targetTemp: Double?,
    val mode: String,
    val action: String?,
    val fan: String?,
) {
    val active: Boolean
        get() = when {
            action != null -> action !in setOf("off", "idle")
            else -> mode !in setOf("off", "unavailable", "unknown")
        }
    val isCooling: Boolean get() = action == "cooling" || (action == null && mode == "cool")
    val isHeating: Boolean get() = action == "heating" || (action == null && mode == "heat")
}

private data class ClimatePerfStats(
    val points: List<ClimateHistPt>,
    val coolRatePerHr: Double?,
    val heatRatePerHr: Double?,
    val runtimeHours: Double,
)

internal fun selectBestOutsideTimeline(
    candidateIds: List<String>,
    rawHistory: Map<String, List<JsonObject>>,
    tsMs: (JsonObject) -> Long,
): Pair<String, List<Pair<Long, Double>>>? {
    val parsed = candidateIds.mapNotNull { id ->
        val pts = rawHistory[id].orEmpty().mapNotNull { o ->
            val ms = tsMs(o)
            val attrs = o["a"] as? JsonObject ?: o["attributes"] as? JsonObject
            val v = (o["s"] as? JsonPrimitive)?.content?.toDoubleOrNull()
                ?: (o["state"] as? JsonPrimitive)?.content?.toDoubleOrNull()
                ?: (attrs?.get("temperature") as? JsonPrimitive)?.doubleOrNull
            if (ms > 0L && v != null) ms to v else null
        }.sortedBy { it.first }
        if (pts.isEmpty()) null else id to pts
    }

    if (parsed.isEmpty()) return null
    // Prefer candidates with genuinely varying readings (>= 2 distinct temperatures) over stale/flat ones,
    // and among varying series pick the highest resolution (most samples).
    val varying = parsed.filter { (_, series) -> series.map { (it.second * 10.0).roundToInt() }.distinct().size >= 2 }
    return (if (varying.isNotEmpty()) varying else parsed).maxByOrNull { it.second.size }
}

@Composable
private fun ClimateHistorySection(
    e: Entity,
    entities: Map<String, Entity>,
    history: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>,
) {
    val t = LocalWc.current
    var perf by remember(e.id) { mutableStateOf<ClimatePerfStats?>(null) }
    var loading by remember(e.id) { mutableStateOf(true) }
    var scrubIdx by remember(e.id) { mutableStateOf<Int?>(null) }

    androidx.compose.runtime.LaunchedEffect(e.id) {
        loading = true
        val now = System.currentTimeMillis()
        val start = now - 24 * 3_600_000L
        val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
        val outsideCandidates = com.houseconsole.app.core.EntityResolver.outdoorTemperatureHistoryIds(cfg, entities)
        val ids = (listOf(e.id) + outsideCandidates).distinct()
        val raw = runCatching { history(ids, start, now) }.getOrNull().orEmpty()
        val climRaw = raw[e.id].orEmpty()

        fun tsMs(o: JsonObject): Long {
            val lu = (o["lu"] as? JsonPrimitive)?.doubleOrNull ?: (o["lc"] as? JsonPrimitive)?.doubleOrNull
            if (lu != null) return (lu * 1000.0).toLong()
            val s = (o["last_updated"] as? JsonPrimitive)?.content ?: (o["last_changed"] as? JsonPrimitive)?.content ?: return 0L
            return runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrDefault(0L)
        }

        // Build best varying outside temperature timeline across live outdoor candidates
        val bestOutside = selectBestOutsideTimeline(outsideCandidates, raw, ::tsMs)
        val outTimeline = bestOutside?.second.orEmpty().toMutableList()
        val chosenEnt = bestOutside?.first?.let { entities[it] }
        val liveOutside = chosenEnt?.takeIf { it.available }?.let { ce ->
            ce.state.toDoubleOrNull() ?: ce.double("temperature")
        } ?: com.houseconsole.app.core.EntityResolver.currentWeatherTemp(cfg, entities)
        if (liveOutside != null && (outTimeline.isEmpty() || outTimeline.last().first < now - 60_000L)) {
            outTimeline += now to liveOutside
        }

        fun outsideAt(ms: Long): Double? {
            if (outTimeline.isEmpty()) return null
            var best: Double? = null
            for ((tms, tv) in outTimeline) {
                if (tms <= ms) best = tv else break
            }
            return best ?: outTimeline.first().second
        }

        // Build climate state timeline (carry forward attributes across HA compressed entries)
        var curRoom: Double? = null
        var curTarget: Double? = null
        var curMode = "off"
        var curAction: String? = null
        var curFan: String? = null
        val rawPts = mutableListOf<ClimateHistPt>()
        for (o in climRaw.sortedBy { tsMs(it) }) {
            val ms = tsMs(o)
            if (ms <= 0L) continue
            val st = (o["s"] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
                ?: (o["state"] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
            if (st != null) curMode = st
            val attrs = o["a"] as? JsonObject ?: o["attributes"] as? JsonObject
            if (attrs != null) {
                (attrs["current_temperature"] as? JsonPrimitive)?.doubleOrNull?.let { curRoom = it }
                (attrs["temperature"] as? JsonPrimitive)?.doubleOrNull?.let { curTarget = it }
                (attrs["hvac_action"] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.let { curAction = it }
                (attrs["fan_mode"] as? JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.let { curFan = it }
            }
            rawPts += ClimateHistPt(ms, curRoom, outsideAt(ms), curTarget, curMode, curAction, curFan)
        }
        // Append current live reading at `now`
        rawPts += ClimateHistPt(
            ms = now,
            roomTemp = e.double("current_temperature") ?: curRoom,
            outsideTemp = liveOutside ?: outsideAt(now),
            targetTemp = e.double("temperature") ?: curTarget,
            mode = e.state,
            action = e.str("hvac_action") ?: curAction,
            fan = e.str("fan_mode") ?: curFan,
        )

        // Resample to 15-minute buckets (96 points over 24h) for smooth rendering & clean rate calculation
        val buckets = mutableListOf<ClimateHistPt>()
        val stepMs = 15 * 60_000L
        var cursor = 0
        var lastKnown: ClimateHistPt? = null
        var tMs = start
        while (tMs <= now) {
            while (cursor < rawPts.size && rawPts[cursor].ms <= tMs) {
                lastKnown = rawPts[cursor]
                cursor++
            }
            val pt = lastKnown
            if (pt != null && pt.roomTemp != null) {
                buckets += pt.copy(ms = tMs, outsideTemp = outsideAt(tMs) ?: pt.outsideTemp)
            }
            tMs += stepMs
        }

        // Compute active runtime + cooling/heating rate (°C/hr) across contiguous active runs >= 15 min
        var activeBuckets = 0
        val coolRates = mutableListOf<Double>()
        val heatRates = mutableListOf<Double>()
        var runStart: ClimateHistPt? = null
        var runCooling = false
        var runHeating = false

        fun closeRun(endPt: ClimateHistPt) {
            val s = runStart ?: return
            val hrs = (endPt.ms - s.ms) / 3_600_000.0
            val sTemp = s.roomTemp
            val eTemp = endPt.roomTemp
            if (hrs >= 0.25 && sTemp != null && eTemp != null) {
                val rate = (eTemp - sTemp) / hrs
                if (runCooling && rate < -0.15) coolRates += rate
                if (runHeating && rate > 0.15) heatRates += rate
            }
            runStart = null
            runCooling = false
            runHeating = false
        }

        for (pt in buckets) {
            if (pt.active) activeBuckets++
            when {
                pt.isCooling -> {
                    if (!runCooling) {
                        if (runStart != null) closeRun(pt)
                        runStart = pt; runCooling = true
                    }
                }
                pt.isHeating -> {
                    if (!runHeating) {
                        if (runStart != null) closeRun(pt)
                        runStart = pt; runHeating = true
                    }
                }
                else -> if (runStart != null) closeRun(pt)
            }
        }
        buckets.lastOrNull()?.let { if (runStart != null) closeRun(it) }

        perf = if (buckets.size >= 4) {
            ClimatePerfStats(
                points = buckets,
                coolRatePerHr = coolRates.takeIf { it.isNotEmpty() }?.average(),
                heatRatePerHr = heatRates.takeIf { it.isNotEmpty() }?.average(),
                runtimeHours = activeBuckets * 0.25,
            )
        } else null
        loading = false
    }

    if (!loading && perf == null) return

    Section("24H PERFORMANCE & HISTORY")
    Column(
        Modifier
            .padding(horizontal = 24.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        if (loading) {
            Text("Loading 24h temperature history…", style = WcType.bodySm, color = t.inkMuted)
            return@Column
        }
        val data = perf ?: return@Column
        val pts = data.points

        // Performance stat pills (cooling/heating speed + runtime)
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val coolCol = Color(0xFF1684C4)
            val heatCol = WcTokens.Amber
            val rtText = if (data.runtimeHours < 0.1) "0m" else if (data.runtimeHours < 1.0) "${(data.runtimeHours * 60).roundToInt()}m" else "${"%.1f".format(data.runtimeHours)}h"
            Box(Modifier.clip(RoundedCornerShape(50)).background(t.surface).padding(horizontal = 10.dp, vertical = 4.dp)) {
                Text("AC on $rtText", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
            }
            data.coolRatePerHr?.let { r ->
                Box(Modifier.clip(RoundedCornerShape(50)).background(coolCol.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("Cools ${"%.1f".format(abs(r))}°/hr", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = coolCol, maxLines = 1, softWrap = false)
                }
            }
            data.heatRatePerHr?.let { r ->
                Box(Modifier.clip(RoundedCornerShape(50)).background(heatCol.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("Heats ${"%.1f".format(abs(r))}°/hr", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = heatCol, maxLines = 1, softWrap = false)
                }
            }
        }

        // Interactive scrubbed readout (or latest summary)
        val homeZone = LocalHomeZone.current
        val sel = scrubIdx?.let { pts.getOrNull(it) } ?: pts.last()
        val timeFmt = remember { java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.ENGLISH) }
        val axisFmt = remember { java.time.format.DateTimeFormatter.ofPattern("ha", java.util.Locale.ENGLISH) }
        val timeStr = java.time.Instant.ofEpochMilli(sel.ms).atZone(homeZone).format(timeFmt)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildString {
                    append(if (scrubIdx == null) "Now" else timeStr)
                    sel.roomTemp?.let { append(" · Room ${"%.1f".format(it)}°") }
                    sel.outsideTemp?.let { append(" · Out ${"%.0f".format(it)}°") }
                },
                style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (scrubIdx != null) {
                Text(
                    "Now",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    modifier = Modifier.clickable { scrubIdx = null }.padding(start = 8.dp),
                )
            }
        }
        Text(
            if (sel.active) {
                buildList {
                    add(ClimateRules.label(sel.action ?: sel.mode))
                    sel.targetTemp?.let { add("Target ${fmt(it)}") }
                    sel.fan?.takeIf { it.isNotBlank() }?.let { add("Fan: ${ClimateRules.label(it)}") }
                }.joinToString(" · ")
            } else {
                "AC off · tap or drag graph to inspect"
            },
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = if (sel.isCooling) Color(0xFF1684C4) else if (sel.isHeating) WcTokens.Amber else t.inkMuted,
        )

        Spacer(Modifier.height(12.dp))

        val allTemps = pts.flatMap { listOfNotNull(it.roomTemp, it.outsideTemp, if (it.active) it.targetTemp else null) }
        val rawMin = allTemps.minOrNull() ?: 18.0
        val rawMax = allTemps.maxOrNull() ?: 28.0
        val minT = (kotlin.math.floor((rawMin - 1.0) / 5.0) * 5.0).coerceAtMost(20.0)
        val maxT = (kotlin.math.ceil((rawMax + 1.0) / 5.0) * 5.0).coerceAtLeast(minT + 10.0)
        val spanT = (maxT - minT).coerceAtLeast(5.0)
        val midT = (minT + maxT) / 2.0

        val coolBand = Color(0xFF1684C4)
        val heatBand = Color(0xFFF97316)
        val dryBand = Color(0xFF14B8A6)
        val roomCol = Color(0xFF2C6CE0)
        val outCol = Color(0xFFDF840C)
        val tgtCol = Color(0xFF13A46D)

        Row(Modifier.fillMaxWidth().height(168.dp)) {
            // Left Y-axis temperature labels
            Column(
                Modifier.width(34.dp).fillMaxHeight().padding(top = 2.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text("${maxT.roundToInt()}°", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkDim)
                Text("${midT.roundToInt()}°", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkDim)
                Text("${minT.roundToInt()}°", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkDim)
            }
            Spacer(Modifier.width(6.dp))
            Canvas(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .pointerInput(pts.size) {
                        detectTapGestures { offset ->
                            val idx = ((offset.x / size.width.coerceAtLeast(1)) * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            scrubIdx = if (scrubIdx == idx) null else idx
                        }
                    }
                    .pointerInput(pts.size) {
                        detectHorizontalDragGestures { change, _ ->
                            val idx = ((change.position.x / size.width.coerceAtLeast(1)) * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            scrubIdx = idx
                        }
                    },
            ) {
                val w = size.width
                val h = size.height
                val topPad = 8f
                val botPad = 12f
                val plotH = (h - topPad - botPad).coerceAtLeast(10f)
                fun xOf(i: Int) = if (pts.size <= 1) 0f else w * i / (pts.size - 1).toFloat()
                fun yOf(temp: Double) = topPad + (1f - ((temp - minT) / spanT).toFloat().coerceIn(0f, 1f)) * plotH

                // 1. Merge contiguous AC-active runs into single clean rectangles (no stripes!)
                var runIdx = 0
                while (runIdx < pts.size) {
                    val p = pts[runIdx]
                    if (!p.active) { runIdx++; continue }
                    val kind = when {
                        p.isCooling -> 1
                        p.isHeating -> 2
                        else -> 3
                    }
                    var endIdx = runIdx
                    while (endIdx + 1 < pts.size) {
                        val nxt = pts[endIdx + 1]
                        val nk = when {
                            !nxt.active -> 0
                            nxt.isCooling -> 1
                            nxt.isHeating -> 2
                            else -> 3
                        }
                        if (nk == kind) endIdx++ else break
                    }
                    val bandCol = when (kind) { 1 -> coolBand; 2 -> heatBand; else -> dryBand }
                    val x0 = xOf(runIdx)
                    val x1 = xOf((endIdx + 1).coerceAtMost(pts.lastIndex)).coerceAtLeast(x0 + 3f)
                    drawRect(bandCol.copy(alpha = 0.13f), Offset(x0, 0f), Size(x1 - x0, h - 4f))
                    // Crisp solid status strip along bottom edge
                    drawRect(bandCol.copy(alpha = 0.85f), Offset(x0, h - 4f), Size(x1 - x0, 4f))
                    runIdx = endIdx + 1
                }

                // 2. Subtle horizontal dashed gridlines (top, mid, bottom)
                val gridEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 6f))
                listOf(maxT, midT, minT).forEach { gy ->
                    val y = yOf(gy)
                    drawLine(t.border.copy(alpha = 0.55f), Offset(0f, y), Offset(w, y), strokeWidth = 1f, pathEffect = gridEffect)
                }

                // Helper for smooth cubic Bezier curve
                fun drawSmoothCurve(points: List<Pair<Float, Float>>, color: Color, strokeWidth: Float, dashed: Boolean = false) {
                    if (points.size < 2) return
                    val path = Path().apply {
                        moveTo(points[0].first, points[0].second)
                        for (i in 0 until points.lastIndex) {
                            val (x0, y0) = points[i]
                            val (x1, y1) = points[i + 1]
                            val cx = (x0 + x1) * 0.5f
                            cubicTo(cx, y0, cx, y1, x1, y1)
                        }
                    }
                    drawPath(
                        path,
                        color,
                        style = Stroke(
                            width = strokeWidth,
                            cap = StrokeCap.Round,
                            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null,
                        ),
                    )
                }

                // 3. Outside temperature (warm amber dashed smooth curve)
                val outPts = pts.mapIndexedNotNull { i, p -> p.outsideTemp?.let { xOf(i) to yOf(it) } }
                drawSmoothCurve(outPts, outCol.copy(alpha = 0.78f), strokeWidth = 3f, dashed = true)

                // 4. Target temperature (crisp green step line only while AC is active)
                var prevTgtX: Float? = null
                var prevTgtY: Float? = null
                pts.forEachIndexed { i, p ->
                    val tgt = if (p.active) p.targetTemp else null
                    if (tgt != null) {
                        val x = xOf(i); val y = yOf(tgt)
                        val px = prevTgtX; val py = prevTgtY
                        if (px != null && py != null) {
                            drawLine(tgtCol.copy(alpha = 0.9f), Offset(px, py), Offset(x, y), strokeWidth = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
                        }
                        prevTgtX = x; prevTgtY = y
                    } else {
                        prevTgtX = null; prevTgtY = null
                    }
                }

                // 5. Room temperature (bright bold smooth curve)
                val roomPts = pts.mapIndexedNotNull { i, p -> p.roomTemp?.let { xOf(i) to yOf(it) } }
                drawSmoothCurve(roomPts, if (t.dark) Color.White else roomCol, strokeWidth = 5f, dashed = false)

                // 6. Scrub cursor with dots on all active series
                scrubIdx?.let { si ->
                    val sx = xOf(si)
                    drawLine(t.accent, Offset(sx, 0f), Offset(sx, h), strokeWidth = 2.2f)
                    pts[si].outsideTemp?.let { ot -> drawCircle(outCol, 5.5f, Offset(sx, yOf(ot))) }
                    pts[si].roomTemp?.let { rt -> drawCircle(if (t.dark) Color.White else roomCol, 7f, Offset(sx, yOf(rt))) }
                }
            }
        }

        // X-axis time ticks aligned under the chart
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val tickIndices = listOf(0, pts.lastIndex / 4, pts.lastIndex / 2, (pts.lastIndex * 3) / 4, pts.lastIndex)
            tickIndices.forEachIndexed { idx, pi ->
                val lbl = if (idx == tickIndices.lastIndex) "Now"
                else java.time.Instant.ofEpochMilli(pts[pi].ms).atZone(homeZone).format(axisFmt).lowercase()
                Text(lbl, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkDim)
            }
        }

        // Crisp color-dot legend
        Spacer(Modifier.height(8.dp))
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (t.dark) Color.White else roomCol))
                Spacer(Modifier.width(4.dp))
                Text("Room", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(outCol))
                Spacer(Modifier.width(4.dp))
                Text("Outside", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(tgtCol))
                Spacer(Modifier.width(4.dp))
                Text("Target", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(coolBand.copy(alpha = 0.7f)))
                Spacer(Modifier.width(4.dp))
                Text("AC on", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** The thermostat dial (thermo-dial.js): the unit's target, worded as the console does ("Cooling to" only while it still has to cool). */
@Composable
private fun Dial(e: Entity, act: ClimateActions) {
    val unitPrefs = LocalUnitPrefs.current
    val (min, max, step) = com.houseconsole.app.core.HouseUnits.climateMinMaxStep(e, unitPrefs.haIsFahrenheit)
    val target = e.double("temperature") ?: return
    val now = e.double("current_temperature")
    val word = when {
        e.state in setOf("off", "unavailable", "unknown") -> "OFF"
        e.state == "heat" && now != null && target > now + 0.2 -> "HEATING TO"
        e.state == "cool" && now != null && target < now - 0.2 -> "COOLING TO"
        else -> "HOLDING AT"
    }
    val color = when (e.state) { "heat" -> WcTokens.Amber; "off" -> Color(0xFF8A8F98); "dry", "fan_only" -> Color(0xFF14B8A6); else -> Color(0xFF3B82C4) }
    GenericDial(target, min, max, step, color, word, now) { act.setTemp(e.id, it) }
}

/** A 270° dial: the arc filled to the value, ticks round it, the label, the value and the room's now inside, − and + beneath. */
@Composable
private fun GenericDial(value: Double, min: Double, max: Double, step: Double, color: Color, label: String, now: Double?, small: Boolean = false, onSet: (Double) -> Unit) {
    val t = LocalWc.current
    val lo = minOf(min, max)
    val hi = maxOf(min, max)
    val span = hi - lo
    val safeVal = if (value.isFinite()) value else lo
    val safeStep = if (step.isFinite() && step > 0.0) step else 0.5
    val targetFrac = if (span > 1e-6) ((safeVal - lo) / span).toFloat().coerceIn(0f, 1f) else 0f
    val frac by androidx.compose.animation.core.animateFloatAsState(
        targetValue = targetFrac,
        animationSpec = Motion.SpringSettle,
        label = "dial_frac",
    )
    val d = if (small) 230.dp else 280.dp
    Box(Modifier.fillMaxWidth().padding(top = if (small) 8.dp else 24.dp).height(d + 20.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(d)) {
            val r = size.minDimension / 2 - 30f
            val c = Offset(size.width / 2, size.height / 2)
            for (i in 0..40) {
                val a = Math.toRadians(135.0 + 270.0 * i / 40)
                val r0 = r + 26f; val r1 = r + (if (i % 5 == 0) 44f else 36f)
                drawLine(if (i / 40f <= frac) color.copy(alpha = 0.5f) else t.border.copy(alpha = 0.6f), Offset(c.x + r0 * cos(a).toFloat(), c.y + r0 * sin(a).toFloat()), Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()), strokeWidth = 4f, cap = StrokeCap.Round)
            }
            drawArc(t.sunken, 135f, 270f, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = Stroke(if (small) 26f else 36f, cap = StrokeCap.Round))
            drawArc(color, 135f, 270f * frac, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = Stroke(if (small) 26f else 36f, cap = StrokeCap.Round))
            val a = Math.toRadians(135.0 + 270.0 * frac)
            val k = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
            drawCircle(Color.Black.copy(alpha = 0.08f), 34f, k.copy(y = k.y + 3f)); drawCircle(Color.White, 30f, k); drawCircle(color, 12f, k)
            drawCircle(Color.Black.copy(alpha = 0.05f), r - 52f, c.copy(y = c.y + 8f)); drawCircle(t.surface, r - 60f, c)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = WcType.label.copy(fontSize = 13.sp), color = color)
            TweenText(fmt(safeVal), WcType.headlineXl.copy(fontWeight = FontWeight.SemiBold, fontSize = if (small) 48.sp else 60.sp), t.ink)
            now?.let { Text("Now ${fmt(it)}", style = WcType.body, color = t.inkMuted) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = if (small) 80.dp else 64.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        RoundBtn(Icons.Filled.Remove) { onSet((safeVal - safeStep).coerceAtLeast(lo)) }
        RoundBtn(Icons.Filled.Add) { onSet((safeVal + safeStep).coerceAtMost(hi)) }
    }
}

/* -------------------------------------------------------------------------- */
/* CLIMATE INTELLIGENCE UI: QUICK OVERRIDES, TARIFF ADVISOR, MOULD RISK       */
/* -------------------------------------------------------------------------- */

@Composable
private fun QuickOverrideSection(
    e: Entity,
    activeOverride: com.houseconsole.app.core.ClimateOverride?,
    onStartOverride: (kind: String, durationMinutes: Int) -> Unit,
    onExtendOverride: ((addMinutes: Int) -> Unit)?,
    onCancelOverride: (() -> Unit)?,
) {
    val t = LocalWc.current
    val nowMs = clockNow()
    val liveOv = activeOverride?.takeIf { it.untilMs > nowMs }
    val supportsDry = com.houseconsole.app.core.ClimateIntelligence.supportsMode(e, "dry")
    val modeAccent = when (e.state) {
        "heat" -> WcTokens.Amber
        "dry", "fan_only" -> Color(0xFF14B8A6)
        "auto", "heat_cool" -> Color(0xFF119B67)
        else -> COOL
    }

    Section("QUICK BOOST & AUTO-OFF")

    if (liveOv != null) {
        val ovColor = overrideAccentColor(liveOv.kind, modeAccent)
        val rem = com.houseconsole.app.core.ClimateIntelligence.formatRemaining(liveOv.untilMs, nowMs)
        val revClock = com.houseconsole.app.core.ClimateIntelligence.formatClockHm(liveOv.untilMs)
        val restoreDesc = if (liveOv.restoreMode == "off") {
            "Turns off at $revClock"
        } else {
            val rTemp = liveOv.restoreTemp?.let { " ${fmt(it)}" }.orEmpty()
            "Reverts to ${ClimateRules.label(liveOv.restoreMode)}$rTemp at $revClock"
        }
        val titleLine = buildString {
            append(liveOv.label.ifBlank { ClimateRules.label(liveOv.kind) })
            liveOv.targetTemp?.let { append(" · ${fmt(it)}") }
            append(" · $rem left")
        }
        Column(
            Modifier
                .padding(horizontal = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(ovColor.copy(alpha = if (t.dark) 0.16f else 0.10f))
                .border(1.dp, ovColor.copy(alpha = if (t.dark) 0.36f else 0.28f), RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 13.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("clock-outline", ovColor, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        titleLine,
                        style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        restoreDesc,
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
            if (onExtendOverride != null || onCancelOverride != null) {
                Spacer(Modifier.height(10.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (onExtendOverride != null) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface.copy(alpha = if (t.dark) 0.80f else 0.95f))
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { onExtendOverride(30) }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("+30m", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                    if (onCancelOverride != null) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(ovColor)
                                .clickable(onClick = onCancelOverride)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (liveOv.kind == com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF) "Cancel" else "Revert",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }

    data class OverrideChip(val label: String, val sub: String, val kind: String, val mins: Int, val tint: Color)
    val row1 = listOf(
        OverrideChip("Boost", "1h", com.houseconsole.app.core.ClimateIntelligence.KIND_BOOST, 60, modeAccent),
        OverrideChip("Auto-Off", "1h", com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF, 60, t.ink),
        OverrideChip("Auto-Off", "2h", com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF, 120, t.ink),
        OverrideChip("Auto-Off", "4h", com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF, 240, t.ink),
    )
    val row2 = buildList {
        add(OverrideChip("Boost", "2h", com.houseconsole.app.core.ClimateIntelligence.KIND_BOOST, 120, modeAccent))
        add(OverrideChip("Eco", "2h", com.houseconsole.app.core.ClimateIntelligence.KIND_ECO, 120, Color(0xFF119B67)))
        if (supportsDry) {
            add(OverrideChip("Dry", "1h", com.houseconsole.app.core.ClimateIntelligence.KIND_DRY, 60, Color(0xFF14B8A6)))
        }
    }

    @Composable
    fun chipRow(chips: List<OverrideChip>) {
        Row(
            Modifier.padding(horizontal = 24.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            chips.forEach { chip ->
                val isSelected = liveOv?.kind == chip.kind &&
                    abs(((liveOv.untilMs - liveOv.startedAtMs) / 60_000L) - chip.mins) <= 2L
                val bg = if (isSelected) chip.tint.copy(alpha = if (t.dark) 0.22f else 0.14f) else t.sunken
                val bd = if (isSelected) chip.tint.copy(alpha = 0.45f) else t.border
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(13.dp))
                        .background(bg)
                        .border(1.dp, bd, RoundedCornerShape(13.dp))
                        .clickable { onStartOverride(chip.kind, chip.mins) }
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        chip.label,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (isSelected) chip.tint else t.ink,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        chip.sub,
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.6.sp),
                        color = if (isSelected) chip.tint else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }

    chipRow(row1)
    Spacer(Modifier.height(8.dp))
    chipRow(row2)
}

/** Native Tunet Bento card for Tariff- & Solar-Aware Peak Shift and Pre-Cool / Pre-Heat advice. */
@Composable
internal fun TariffClimateAdvisorCard(
    advice: com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice,
    config: com.houseconsole.app.core.TariffClimateConfig,
    onApply: () -> Unit,
    onRevert: () -> Unit,
    onUpdateConfig: ((com.houseconsole.app.core.TariffClimateConfig) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val accent = when (advice.kind) {
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.PEAK_SHIFT -> WcTokens.Amber
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PRECOOL,
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PREHEAT,
        -> Color(0xFF119B67)
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.FREE_PRECOOL -> COOL
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.FREE_PREHEAT -> WcTokens.Amber
    }
    val icon = when (advice.kind) {
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.PEAK_SHIFT -> "lightning-bolt"
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PRECOOL,
        com.houseconsole.app.core.ClimateIntelligence.TariffClimateKind.SOLAR_PREHEAT,
        -> "solar-power-variant"
        else -> "clock-outline"
    }
    val autoEnabled = if (advice.isPeakShift) config.autoPeakShift else config.autoPrecondition
    val autoLabel = if (advice.isPeakShift) "Auto-shift on Peak" else "Auto pre-condition"

    WcCard(modifier = modifier, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(icon, accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    advice.badge,
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    advice.title,
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    advice.detail,
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (advice.alreadyApplied) t.sunken else accent)
                    .border(1.dp, if (advice.alreadyApplied) accent.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(50))
                    .clickable(onClick = if (advice.alreadyApplied) onRevert else onApply)
                    .padding(horizontal = 13.dp, vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    advice.actionLabel,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = if (advice.alreadyApplied) accent else Color.White,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (onUpdateConfig != null) {
            var showConfigDialog by remember { mutableStateOf(false) }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border.copy(alpha = 0.6f)))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("auto-fix", t.inkMuted, Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    autoLabel,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = t.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable { showConfigDialog = true }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                ) {
                    Text("Rules", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = autoEnabled,
                    onCheckedChange = { checked ->
                        val next = if (advice.isPeakShift) {
                            config.copy(autoPeakShift = checked)
                        } else {
                            config.copy(autoPrecondition = checked)
                        }
                        onUpdateConfig(next)
                    },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = accent,
                        checkedThumbColor = Color.White,
                        uncheckedTrackColor = t.sunken,
                        uncheckedBorderColor = t.border,
                        uncheckedThumbColor = Color.White,
                    ),
                )
            }
            if (showConfigDialog) {
                TariffClimateConfigDialog(
                    initial = config,
                    onSave = onUpdateConfig,
                    onClose = { showConfigDialog = false },
                )
            }
        }
    }
}

/** Persistent 24h dismissal store for mould/condensation alerts, synced across Overview, Climate & Area detail. */
object MouldDismissStore {
    private const val PREFS = "mould_dismissed"
    private const val TTL_MS = 24L * 3600L * 1000L
    var revision by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    fun isDismissed(areaId: String, context: android.content.Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        @Suppress("UNUSED_VARIABLE")
        val rev = revision
        val until = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getLong(areaId, 0L)
        return until > nowMs
    }

    fun dismiss(areaId: String, context: android.content.Context, nowMs: Long = System.currentTimeMillis()) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit()
            .putLong(areaId, nowMs + TTL_MS)
            .apply()
        revision += 1
    }
}

@Composable
internal fun isMouldRiskDismissed(areaId: String): Boolean {
    val rev = MouldDismissStore.revision
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember(areaId, rev) { MouldDismissStore.isDismissed(areaId, ctx) }
}

/** Native Tunet Bento strip listing indoor rooms with elevated mould or condensation risk. */
@Composable
internal fun MouldRiskStripCard(
    risks: List<com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk>,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
    onOpenArea: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (risks.isEmpty()) return
    val t = LocalWc.current
    val highCount = risks.count { it.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH }
    val headerTint = if (highCount > 0) Color(0xFFD93832) else WcTokens.Amber
    val badge = if (highCount > 0) "$highCount HIGH RISK" else "${risks.size} WATCH"

    WcCard(modifier = modifier, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(headerTint.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("water-alert", headerTint, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val unitPrefs = LocalUnitPrefs.current
                Text(
                    if (unitPrefs.isUsEnglish) "MOLD & CONDENSATION WATCH" else "MOULD & CONDENSATION WATCH",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = headerTint,
                )
                Text(
                    "${risks.size} indoor ${if (risks.size == 1) "room" else "rooms"} with high humidity or low dew-point margin",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(headerTint.copy(alpha = if (t.dark) 0.18f else 0.12f))
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    badge,
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                    color = headerTint,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            risks.take(4).forEach { risk ->
                MouldRiskRow(risk = risk, onMitigate = onMitigate, onOpenArea = onOpenArea)
            }
        }
    }
}

/** Single-room mould/condensation risk card for Room Detail (`AreaDetail`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoomMouldRiskCard(
    risk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isHigh = risk.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH
    val accent = if (isHigh) Color(0xFFD93832) else WcTokens.Amber
    val sources = listOfNotNull(
        risk.humiditySourceName.takeIf { it.isNotBlank() }?.let { "Humidity: $it" },
        risk.tempSourceName.takeIf { it.isNotBlank() && it != risk.humiditySourceName }?.let { "Temp: $it" },
    )
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("water-alert", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val unitPrefs = LocalUnitPrefs.current
                val riskWord = if (unitPrefs.isUsEnglish) "MOLD" else "MOULD"
                val dpText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.dewPointC, unitPrefs, 1, includeUnit = false)
                val rmText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.tempC, unitPrefs, 1, includeUnit = false)
                Text(
                    if (isHigh) "$riskWord & CONDENSATION RISK · HIGH" else "HUMIDITY WATCH",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${risk.humidityPct.roundToInt()}% RH · Dew point $dpText ($rmText room)",
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                if (sources.isNotEmpty()) {
                    Text(
                        "Sensor: ${sources.joinToString(" · ")}",
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = t.ink,
                    )
                }
                Text(
                    risk.reason,
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    risk.guidanceText,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = accent,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(t.sunken)
                    .clickable { MouldDismissStore.dismiss(risk.areaId, ctx) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Close, contentDescription = "Dismiss alert", tint = t.inkMuted, modifier = Modifier.size(15.dp))
            }
        }
        val hasActions = risk.alreadyMitigating || (onMitigate != null && ((risk.exhaustEntityId != null && !risk.exhaustIsOn) || risk.dryClimateId != null))
        if (hasActions) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (risk.alreadyMitigating) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF14B8A6).copy(alpha = if (t.dark) 0.18f else 0.12f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (risk.exhaustIsOn) "Exhaust On" else "Drying",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = Color(0xFF14B8A6),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else if (onMitigate != null) {
                    if (risk.exhaustEntityId != null && !risk.exhaustIsOn) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(accent)
                                .clickable { onMitigate(risk, false) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text("Exhaust On", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                    if (risk.dryClimateId != null) {
                        val primary = risk.exhaustEntityId == null || risk.exhaustIsOn
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (primary) Color(0xFF14B8A6) else t.sunken)
                                .border(1.dp, if (primary) Color.Transparent else Color(0xFF14B8A6).copy(alpha = 0.45f), RoundedCornerShape(50))
                                .clickable { onMitigate(risk, true) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                "Dry 1h",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = if (primary) Color.White else Color(0xFF14B8A6),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MouldRiskRow(
    risk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk,
    onMitigate: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)?,
    onOpenArea: ((String) -> Unit)?,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isHigh = risk.severity == com.houseconsole.app.core.ClimateIntelligence.MouldSeverity.HIGH
    val accent = if (isHigh) Color(0xFFD93832) else WcTokens.Amber
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(13.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(13.dp))
            .let { mod -> if (onOpenArea != null) mod.clickable { onOpenArea(risk.areaId) } else mod }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val unitPrefs = LocalUnitPrefs.current
            val dpText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.dewPointC, unitPrefs, 1, includeUnit = false)
            val rmText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(risk.tempC, unitPrefs, 1, includeUnit = false)
            Text(
                "${risk.areaName} · ${risk.humidityPct.roundToInt()}% RH",
                style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("Dew $dpText · $rmText room")
                    if (risk.humiditySourceName.isNotBlank()) append(" · ${risk.humiditySourceName}")
                },
                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text(
                risk.guidanceText,
                style = WcType.bodySm.copy(fontSize = 11.sp),
                color = accent,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (risk.alreadyMitigating) {
            Text(
                if (risk.exhaustIsOn) "Exhaust On" else "Drying",
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = Color(0xFF14B8A6),
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        } else if (onMitigate != null) {
            val actLabel = risk.primaryActionLabel
            if (actLabel != null) {
                val preferDry = risk.exhaustEntityId == null || risk.exhaustIsOn
                val btnTint = if (preferDry) Color(0xFF14B8A6) else accent
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(btnTint.copy(alpha = if (t.dark) 0.20f else 0.14f))
                        .border(1.dp, btnTint.copy(alpha = 0.42f), RoundedCornerShape(50))
                        .clickable { onMitigate(risk, preferDry) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text(
                        actLabel,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                        color = btnTint,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(t.surface)
                .clickable { MouldDismissStore.dismiss(risk.areaId, ctx) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = "Dismiss", tint = t.inkMuted, modifier = Modifier.size(14.dp))
        }
    }
}
