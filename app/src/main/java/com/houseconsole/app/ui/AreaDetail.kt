package com.houseconsole.app.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.houseconsole.app.house
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** The room temperature card (room-climate.js): comfort status, live takeaway, 24 h history with merged AC bands, and scannable Bento stats. */
/** An area's page (area-detail.js): back, its automations, then lights, climate, blinds, what's playing and its speakers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AreaDetail(
    s: AreaSummary, ids: List<String>, entities: Map<String, Entity>, deviceOf: Map<String, HaSocket.Device>,
    onBack: () -> Unit, onToggle: (Entity) -> Unit, onBrightness: (Entity, Int) -> Unit, onTrigger: (String) -> Unit,
    climate: ClimateActions, onOpenClimate: (String) -> Unit, covers: CoverActions, onOpenCover: (String) -> Unit, media: MediaActions, appliances: ApplianceActions,
    history: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>, local: suspend (String) -> JsonElement,
    onLightData: ((Entity, JsonObject) -> Unit)? = null, image: (suspend (String) -> ByteArray)? = null,
    onOpenVacuum: ((String) -> Unit)? = null, onOpenMedia: ((String) -> Unit)? = null,
    roomMoods: List<com.houseconsole.app.core.SavedScene> = emptyList(),
    onApplyMood: ((com.houseconsole.app.core.SavedScene) -> Unit)? = null,
    onCaptureRoomMood: ((List<Entity>) -> Unit)? = null,
    onManageMood: ((com.houseconsole.app.core.SavedScene) -> Unit)? = null,
    activeRoomHold: com.houseconsole.app.core.RoomHold? = null,
    onToggleRoomHold: ((List<String>) -> Unit)? = null,
    onWindDown: ((com.houseconsole.app.core.HouseholdMagic.WindDownPlan) -> Unit)? = null,
    onToggleRoomLights: ((List<Entity>, Boolean) -> Unit)? = null,
    onRoomBrightness: ((List<Entity>, Int) -> Unit)? = null,
    onApplyRoomPreset: ((List<Entity>, LightScenePreset) -> Unit)? = null,
    onRoomKelvin: ((List<Entity>, Int) -> Unit)? = null,
    onRoomRgb: ((List<Entity>, Triple<Int, Int, Int>) -> Unit)? = null,
    onActivateScene: ((Entity) -> Unit)? = null,
    activeClimateOverrides: List<com.houseconsole.app.core.ClimateOverride> = emptyList(),
    onCancelClimateOverride: ((String) -> Unit)? = null,
    roomMouldRisk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk? = null,
    onMitigateMould: ((com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, Boolean) -> Unit)? = null,
    onOpenMoodPainter: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    var thermal by remember { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(Unit) { thermal = runCatching { local("wall-console/thermal.json") as JsonObject }.getOrNull() }
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val areaDevices = remember(ids, entities, cfg) {
        fun ofDomain(domain: String) = ids.filter { it.startsWith("$domain.") }.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() }
        val ec = cfg.entities
        val applianceSwitches = setOf(ec.coffeeSwitch, ec.coffeeSteamBoiler, ec.washerSwitch).filter { it.isNotBlank() }.toSet()
        listOf(
            ofDomain("automation"),
            ofDomain("light"),
            ofDomain("scene").filter { it.available },
            ofDomain("climate").filter { !ClimateRules.isVehicle(it.id) },
            ofDomain("cover").filter { !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) },
            ofDomain("switch").filter { it.id !in applianceSwitches },
            ofDomain("fan"),
        )
    }
    val autos = areaDevices[0]
    val lights = areaDevices[1]
    val roomScenes = areaDevices[2]
    val climates = areaDevices[3]
    val blinds = areaDevices[4]
    val switches = areaDevices[5]
    val fans = areaDevices[6]
    val ec = cfg.entities
    val moodCandidates = remember(lights, blinds, switches, fans) { lights + blinds + switches + fans }
    val players = remember(entities, ids, deviceOf) { mediaDevices(entities.filterKeys { it in ids }, deviceOf) }
    val outside = remember(cfg, entities) { com.houseconsole.app.core.EntityResolver.weather(cfg, entities)?.double("temperature") }
    val windDownPlan = remember(s.area.name, lights, blinds, climates, players, entities) {
        if (com.houseconsole.app.core.HouseholdMagic.isBedroomArea(s.area.name)) {
            val playerEntities = players.mapNotNull { entities[it.id] }
            com.houseconsole.app.core.HouseholdMagic.buildBedroomWindDown(s.area.name, lights, blinds, climates, playerEntities)
        } else null
    }
    var lightsExpanded by remember(s.area.id) { mutableStateOf(false) }
    var showLightsSheet by remember(s.area.id) { mutableStateOf(false) }
    var inspectingPlug by remember { mutableStateOf<Entity?>(null) }
    var timingEntity by remember { mutableStateOf<Entity?>(null) }
    val areaCtx = androidx.compose.ui.platform.LocalContext.current
    val isPhone = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
    val areaScope = androidx.compose.runtime.rememberCoroutineScope()
    val overlay = areaCtx.house.optimisticOverlay
    val activeOutcomes by overlay.activeOutcomes.collectAsState()
    LaunchedEffect(activeOutcomes.isNotEmpty()) {
        while (activeOutcomes.isNotEmpty()) { kotlinx.coroutines.delay(2_000L); overlay.sweepTimeouts() }
    }
    val climateNowMs = clockMinute()

    val toggleRoomLights: () -> Unit = {
        val anyOn = lights.any { it.on }
        if (onToggleRoomLights != null) {
            onToggleRoomLights(lights, !anyOn)
        } else {
            val targets = if (anyOn) lights.filter { it.on } else lights
            targets.forEach(onToggle)
        }
    }
    val setRoomBrightness: (Int) -> Unit = { pct ->
        if (onRoomBrightness != null) {
            onRoomBrightness(lights, pct)
        } else {
            LightsModel.groupBrightnessTargets(lights).forEach { onBrightness(it, pct) }
        }
    }
    val applyRoomPreset: (LightScenePreset) -> Unit = { preset ->
        if (onApplyRoomPreset != null) {
            onApplyRoomPreset(lights, preset)
        } else if (onLightData != null) {
            lights.forEach { l -> LightsModel.buildPresetPayload(l, preset)?.let { onLightData(l, it) } }
        }
    }
    val setRoomKelvin: ((Int) -> Unit)? = when {
        onRoomKelvin != null -> ({ k -> onRoomKelvin(lights, k) })
        onLightData != null -> ({ k ->
            val targets = LightsModel.groupPresetTargets(lights, preferLitOnly = true).filter { LightsModel.hasKelvin(it) }
            targets.forEach { l ->
                val minK = l.int("min_color_temp_kelvin") ?: 2200
                val maxK = (l.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
                onLightData(l, JsonObject(mapOf("color_temp_kelvin" to JsonPrimitive(k.coerceIn(minK, maxK)))))
            }
        })
        else -> null
    }
    val setRoomRgb: ((Triple<Int, Int, Int>) -> Unit)? = when {
        onRoomRgb != null -> ({ rgb -> onRoomRgb(lights, rgb) })
        onLightData != null -> ({ rgb ->
            val targets = LightsModel.groupPresetTargets(lights, preferLitOnly = true).filter { LightsModel.hasColor(it) }
            val arr = JsonArray(listOf(JsonPrimitive(rgb.first), JsonPrimitive(rgb.second), JsonPrimitive(rgb.third)))
            targets.forEach { l -> onLightData(l, JsonObject(mapOf("rgb_color" to arr))) }
        })
        else -> null
    }

    if (showLightsSheet && lights.isNotEmpty()) {
        RoomLightsSheet(
            title = "Lights",
            lights = lights,
            haScenes = roomScenes,
            onToggleAll = toggleRoomLights,
            onGroupBrightness = setRoomBrightness,
            onApplyPreset = applyRoomPreset,
            onActivateHaScene = onActivateScene,
            onGroupKelvin = setRoomKelvin,
            onGroupRgb = setRoomRgb,
            onToggleLight = onToggle,
            onLightBrightness = onBrightness,
            onLightData = onLightData,
            onDismiss = { showLightsSheet = false },
        )
    }
    if (inspectingPlug != null) {
        val sw = inspectingPlug!!
        val pw = entities.values.firstOrNull { it.domain == "sensor" && it.str("device_class") == "power" && sw.id.substringAfter('.') in it.id }
        val wattsTxt = pw?.let { e -> "${e.state} ${e.str("unit_of_measurement") ?: "W"}" }
        val stale = pw != null && pw.lastChanged > 1_000_000_000.0 && com.houseconsole.core.ha.CoreEnergyProtection.isReadingStale((pw.lastChanged * 1000.0).toLong(), System.currentTimeMillis(), com.houseconsole.core.ha.CoreEnergyProtection.resolveFreshnessBudgetMs(isDedicatedMeter = true))
        MeteredPlugDetailSheet(sw, wattsTxt, stale, onToggle = { if (sw.available) appliances.toggle(sw.id) }, onTimedAction = { timingEntity = sw }, onDismiss = { inspectingPlug = null })
    }
    if (timingEntity != null) {
        val te = timingEntity!!
        TimedCommandDialog(te, onArm = { durSec ->
            appliances.toggle(te.id)
            areaScope.launch {
                runCatching {
                    areaCtx.house.ha.call(com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.CMD_ARM_TIMED_COMMAND, kotlinx.serialization.json.buildJsonObject {
                        put("id", kotlinx.serialization.json.JsonPrimitive("tc_${System.currentTimeMillis()}"))
                        put("entity_id", kotlinx.serialization.json.JsonPrimitive(te.id))
                        put("domain", kotlinx.serialization.json.JsonPrimitive(te.domain))
                        put("service", kotlinx.serialization.json.JsonPrimitive("turn_off"))
                        put("due_at_ms", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis() + durSec * 1000L))
                    })
                }
            }
        }, onDismiss = { timingEntity = null })
    }
    val areaHomeZone = LocalHomeZone.current
    val mouldDismissed = roomMouldRisk != null && isMouldRiskDismissed(roomMouldRisk.areaId)
    val vacuums = remember(ids, entities) { ids.filter { it.startsWith("vacuum.") }.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() } }
    TabGrid(400.dp) {
        if (activeOutcomes.isNotEmpty()) item(key = "order_outcomes", span = FullLine) { OrderOutcomeBanner(activeOutcomes) { overlay.dismissOutcome(it) } }
        if (moodCandidates.isNotEmpty() && onCaptureRoomMood != null && onApplyMood != null) {
            item(span = FullLine) {
                RoomMoodsSection(
                    areaId = s.area.id,
                    areaName = s.area.name,
                    roomMoods = roomMoods,
                    onApply = onApplyMood,
                    onCaptureNew = { onCaptureRoomMood(moodCandidates) },
                    onManage = { m -> onManageMood?.invoke(m) },
                )
            }
        }
        if (autos.isNotEmpty() || (windDownPlan != null && onWindDown != null)) item(span = FullLine) {
            var windDownBusy by remember(s.area.id) { mutableStateOf(false) }
            var holdBusy by remember(s.area.id, activeRoomHold?.untilMs) { mutableStateOf(false) }
            LaunchedEffect(windDownBusy) { if (windDownBusy) { kotlinx.coroutines.delay(900); windDownBusy = false } }
            LaunchedEffect(holdBusy) { if (holdBusy) { kotlinx.coroutines.delay(900); holdBusy = false } }
            FlowRow(Modifier.rise(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (windDownPlan != null && onWindDown != null) {
                    val indigo = Color(0xFF6366F1)
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(indigo.copy(alpha = 0.16f))
                            .border(1.dp, indigo.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .clickable(enabled = !windDownBusy) {
                                windDownBusy = true
                                onWindDown(windDownPlan)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("weather-night", indigo, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (windDownBusy) "Winding down…" else "Wind down · ${windDownPlan.summary}",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                    }
                }
                if (autos.isNotEmpty() && onToggleRoomHold != null) {
                    val holdUntil = activeRoomHold?.untilMs
                    val held = holdUntil != null && holdUntil > System.currentTimeMillis()
                    val remMin = if (holdUntil != null && held) ((holdUntil - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L) else 0L
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (held) WcTokens.Amber.copy(alpha = 0.18f) else t.sunken)
                            .border(1.dp, if (held) WcTokens.Amber.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                            .clickable(enabled = !holdBusy) {
                                holdBusy = true
                                onToggleRoomHold(autos.map { it.id })
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(if (held) "play-circle-outline" else "pause-circle-outline", if (held) WcTokens.Amber else t.accent, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                holdBusy -> "Updating…"
                                held -> "Resume automations (${remMin}m)"
                                else -> "Hold automations 2h"
                            },
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = if (held) WcTokens.Amber else t.ink,
                        )
                    }
                }
                autos.forEach { a ->
                    val off = a.state == "off"
                    Row(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { onTrigger(a.id) }.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon("play-circle-outline", if (off) t.inkMuted else t.ink, Modifier.size(24.dp)); Spacer(Modifier.width(10.dp))
                        Text(a.name, style = WcType.body.copy(fontSize = 16.sp), color = if (off) t.inkMuted else t.ink)
                    }
                }
            }
        }
        fun head(text: String) = item(span = FullLine) { Text(text, style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted, modifier = Modifier.rise().padding(start = 4.dp, top = 20.dp)) }
        if (roomMouldRisk != null && !mouldDismissed) {
            head("HUMIDITY & CONDENSATION")
            item(key = "area_mould_risk", span = FullLine) {
                RoomMouldRiskCard(risk = roomMouldRisk, onMitigate = onMitigateMould)
            }
        }
        if (lights.isNotEmpty()) {
            val lightsOnCount = lights.count { it.on }
            val since = LightsModel.formatSince(lights, zone = areaHomeZone)
            item(key = "lights_header", span = FullLine) {
                Row(
                    modifier = Modifier
                        .rise()
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 4.dp, top = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LIGHTS",
                        style = WcType.label.copy(fontSize = 13.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (onOpenMoodPainter != null) {
                        val painterPurple = Color(0xFF8B5CF6)
                        Row(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(painterPurple.copy(alpha = if (t.dark) 0.18f else 0.11f))
                                .border(1.dp, painterPurple.copy(alpha = 0.35f), RoundedCornerShape(50))
                                .clickable(onClick = onOpenMoodPainter)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("palette", painterPurple, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Mood",
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = painterPurple,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    val pillAccent = if (lightsOnCount > 0) WcTokens.Amber else t.inkMuted
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (lightsOnCount > 0) WcTokens.Amber.copy(alpha = if (t.dark) 0.18f else 0.12f) else t.sunken)
                            .border(1.dp, if (lightsOnCount > 0) WcTokens.Amber.copy(alpha = 0.35f) else t.border, RoundedCornerShape(50))
                            .clickable { showLightsSheet = true }
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (lightsOnCount > 0) "$lightsOnCount of ${lights.size} on" else "Scenes",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = pillAccent,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.width(2.dp))
                        MdiIcon("chevron-right", pillAccent, Modifier.size(15.dp))
                    }
                }
            }
            if (lights.size == 1) {
                item(key = lights.first().id, span = FullLine) {
                    LightCard(lights.first(), onToggle, onBrightness, onLightData)
                }
            } else {
                item(key = "room_lights_master", span = FullLine) {
                    RoomLightsControlCard(
                        title = "All",
                        subtitle = when {
                            lightsOnCount > 0 && since != null -> "On · $since"
                            lightsOnCount > 0 -> "On"
                            else -> "Off"
                        },
                        lights = lights,
                        iconName = null,
                        expanded = lightsExpanded,
                        onToggleExpanded = { lightsExpanded = !lightsExpanded },
                        onToggleAll = toggleRoomLights,
                        onGroupBrightness = setRoomBrightness,
                        onGroupKelvin = setRoomKelvin,
                        onGroupRgb = setRoomRgb,
                        onToggleLight = onToggle,
                        onLightBrightness = onBrightness,
                        onLightData = onLightData,
                    )
                }
            }
        }
        if (climates.isNotEmpty()) {
            head("CLIMATE")
            if (climates.size == 1) item(span = FullLine) {
                // (one unit: it and the room's temperature side by side, each its own height, when there is room for both, else one above the other)
                androidx.compose.foundation.layout.BoxWithConstraints {
                    val c = climates.first()
                    val ov = com.houseconsole.app.core.ClimateIntelligence.activeOverrideFor(c.id, activeClimateOverrides, climateNowMs)
                    val cancelOv = if (ov != null && onCancelClimateOverride != null) ({ onCancelClimateOverride(c.id) }) else null
                    val timerId = ClimateRules.timerFor(c.id, entities)
                    val timerEnt = timerId?.let { entities[it] }
                    if (maxWidth >= 720.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ClimateCard(c, outside, climate, Modifier.weight(1f), activeOverride = ov, autoOffTimerId = timerId, autoOffTimerEntity = timerEnt, nowMs = climateNowMs, onCancelOverride = cancelOv) { onOpenClimate(c.id) }
                        RoomTemperatureCard(s.area.id, entities, history, thermal, Modifier.weight(1f))
                    } else Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        ClimateCard(c, outside, climate, activeOverride = ov, autoOffTimerId = timerId, autoOffTimerEntity = timerEnt, nowMs = climateNowMs, onCancelOverride = cancelOv) { onOpenClimate(c.id) }
                        RoomTemperatureCard(s.area.id, entities, history, thermal)
                    }
                }
            } else if (climates.size > 1) {
                items(climates, key = { it.id }) { c ->
                    val ov = com.houseconsole.app.core.ClimateIntelligence.activeOverrideFor(c.id, activeClimateOverrides, climateNowMs)
                    val cancelOv = if (ov != null && onCancelClimateOverride != null) ({ onCancelClimateOverride(c.id) }) else null
                    val timerId = ClimateRules.timerFor(c.id, entities)
                    val timerEnt = timerId?.let { entities[it] }
                    ClimateCard(c, outside, climate, activeOverride = ov, autoOffTimerId = timerId, autoOffTimerEntity = timerEnt, nowMs = climateNowMs, onCancelOverride = cancelOv) { onOpenClimate(c.id) }
                }
                item(key = "area_room_temp") { RoomTemperatureCard(s.area.id, entities, history, thermal) }
            }
        }
        if (switches.isNotEmpty()) {
            head("SWITCHES")
            items(switches, key = { it.id }) { sw ->
                val hasPw = entities.values.any { it.domain == "sensor" && it.str("device_class") == "power" && sw.id.substringAfter('.') in it.id }
                val metered = com.houseconsole.core.ha.CoreEnergyProtection.isMeteredPowerPlug(sw.domain, sw.str("device_class"), hasPw, sw.name)
                when {
                    !sw.available -> WcCard(padding = 20.dp) { Head("toggle-switch-off-outline", sw.name, "Disconnected", false) {} }
                    isPhone && metered -> WcCard(padding = 20.dp) { Head("power-plug-outline", sw.name, "${cap(sw.state)} · Tap to review", sw.on) { inspectingPlug = sw } }
                    else -> SwitchCard(sw, appliances)
                }
            }
        }
        if (vacuums.isNotEmpty()) { head("CLEANING"); items(vacuums, key = { it.id }) { VacuumCard(it, appliances, onOpenVacuum?.let { fn -> { fn(it.id) } }) } }
        val hasKitchenApps = (ec.coffeeSwitch.isNotBlank() && entities[ec.coffeeSwitch] != null) || (ec.dishwasherStatus.isNotBlank() && entities[ec.dishwasherStatus] != null)
        val hasLaundryApps = (ec.washerSwitch.isNotBlank() && entities[ec.washerSwitch] != null) || (ec.dryerStatus.isNotBlank() && entities[ec.dryerStatus] != null)
        val kitchenAssignedHere = (ec.coffeeSwitch.isNotBlank() && ec.coffeeSwitch in ids) ||
            (ec.dishwasherStatus.isNotBlank() && ec.dishwasherStatus in ids)
        val laundryAssignedHere = (ec.washerSwitch.isNotBlank() && ec.washerSwitch in ids) ||
            (ec.dryerStatus.isNotBlank() && ec.dryerStatus in ids)
        val areaSlugLower = "${s.area.id} ${s.area.name}".lowercase()
        val showKitchenAppsHere = hasKitchenApps && (kitchenAssignedHere || "kitchen" in areaSlugLower)
        val showLaundryAppsHere = hasLaundryApps && (laundryAssignedHere || "laundry" in areaSlugLower || "utility" in areaSlugLower)
        if (showKitchenAppsHere) {
            head("APPLIANCES")
            if (ec.coffeeSwitch.isNotBlank() && entities[ec.coffeeSwitch] != null) item(key = "area_coffee") { CoffeeCard(entities, appliances) }
            if (ec.dishwasherStatus.isNotBlank() && entities[ec.dishwasherStatus] != null) item(key = "area_dishwasher") { StatusApplianceCard("Dishwasher", "dishwasher", entities[ec.dishwasherStatus]) }
        }
        if (showLaundryAppsHere) {
            head("APPLIANCES")
            if (ec.washerSwitch.isNotBlank() && entities[ec.washerSwitch] != null) item(key = "area_washer") { WasherCard(entities, appliances) }
            if (ec.dryerStatus.isNotBlank() && entities[ec.dryerStatus] != null) item(key = "area_dryer") { StatusApplianceCard("Dryer", "tumble-dryer", entities[ec.dryerStatus]) }
        }
        if (blinds.isNotEmpty()) { head("BLINDS"); items(blinds, key = { it.id }) { CoverCard(it, covers) { onOpenCover(it.id) } } }
        if (players.isNotEmpty()) {
            val playing = players.mapNotNull { entities[it.id] }.firstOrNull { it.state == "playing" }
            if (playing != null) {
                head("NOW PLAYING")
                item(key = "area_now_playing_${playing.id}") { NowPlaying(mapOf(playing.id to playing), image) { onOpenMedia?.invoke(playing.id) } }
            }
            head(if (players.any { it.kind == "tv" }) "MEDIA & TV" else "MUSIC")
            items(players, key = { it.id }) { d -> entities[d.id]?.let { MediaCard(it, d, media, image, onOpenMedia?.let { fn -> { fn(d.id) } }) } }
        }
        val hasAnySection = lights.isNotEmpty() || climates.isNotEmpty() || roomMouldRisk != null ||
            switches.isNotEmpty() || vacuums.isNotEmpty() || blinds.isNotEmpty() || players.isNotEmpty() ||
            showKitchenAppsHere || showLaundryAppsHere
        if (!hasAnySection) {
            item(key = "area_empty", span = FullLine) {
                WcCard(padding = 24.dp) {
                    Text("No devices in ${s.area.name}", style = WcType.headlineSm, color = t.ink)
                    Spacer(Modifier.height(6.dp))
                    Text("Assign lights, climate, blinds, switches, or media players to this area in Home Assistant to control them here.", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        }
    }
}
