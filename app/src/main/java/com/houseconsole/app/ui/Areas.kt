package com.houseconsole.app.ui

import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity

/** Per area, as the console counts it (utils.js): lights on of available, blinds, the climate's average temperature. */
data class AreaSummary(val area: Area, val lightsOn: Int, val lights: Int, val lightIds: List<String>, val coversOpen: Int, val covers: Int, val temp: Double?) {
    val coverText get() = when { covers == 0 -> ""; covers == 1 -> if (coversOpen > 0) "Blind open" else "Blind closed"; coversOpen == 0 -> "Blinds closed"; coversOpen == covers -> "Blinds open"; else -> "$coversOpen of $covers blinds open" }
    val tempText get() = temp?.let { if (it % 1.0 == 0.0) "${it.toInt()}°" else "${Math.round(it * 10) / 10.0}°" }
}

fun areaSummaries(
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    haIsFahrenheit: Boolean = false,
): List<AreaSummary> {
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val byArea = HashMap<String, MutableList<String>>(areas.size * 2)
    for ((eid, aid) in areaOf) {
        byArea.getOrPut(aid) { ArrayList() }.add(eid)
    }
    return areas.map { a ->
        val ids = byArea[a.id]
        if (ids.isNullOrEmpty()) {
            AreaSummary(a, 0, 0, emptyList(), 0, 0, null)
        } else {
            val lightIds = ArrayList<String>()
            var lightsOn = 0
            var coversTotal = 0
            var coversOpen = 0
            var tempSum = 0.0
            var tempCount = 0
            for (eid in ids) {
                val e = entities[eid] ?: continue
                when {
                    eid.startsWith("light.") -> if (e.state != "unavailable") {
                        lightIds.add(eid)
                        if (e.on) lightsOn++
                    }
                    eid.startsWith("cover.") -> if (e.state != "unavailable" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, eid)) {
                        coversTotal++
                        if (e.state == "open" || e.state == "opening") coversOpen++
                    }
                    eid.startsWith("climate.") -> {
                        val rawT = e.double("current_temperature")
                        if (rawT != null) {
                            val c = com.houseconsole.app.core.HouseUnits.entityTempToC(rawT, e, haIsFahrenheit)
                            tempSum += c
                            tempCount++
                        }
                    }
                }
            }
            val avgTemp = if (tempCount > 0) Math.round((tempSum / tempCount) * 10.0) / 10.0 else null
            AreaSummary(a, lightsOn, lightIds.size, lightIds, coversOpen, coversTotal, avgTemp)
        }
    }
}

/** The Areas tab: Tunet/Aeros Bento room grid grouped by floor, with #9 Live Data Lenses. */
@Composable
fun AreasGrid(
    summaries: List<AreaSummary>,
    wide: Boolean,
    entities: Map<String, Entity> = emptyMap(),
    areaOf: Map<String, String> = emptyMap(),
    calibration: com.houseconsole.app.positioning.CalibrationProfile = com.houseconsole.app.positioning.CalibrationProfile(),
    detectedAreaId: String? = null,
    onThrowAudio: ((sourceSpeakerId: String, targetSpeakerId: String, targetAreaName: String) -> Unit)? = null,
    loadHistory: (suspend (List<String>, Long, Long) -> Map<String, List<kotlinx.serialization.json.JsonObject>>)? = null,
    onApplyHorizonHour: ((Double) -> Unit)? = null,
    fusedPresence: com.houseconsole.core.ha.HouseControlLatterProtocol.PresenceStateSnapshot? = null,
    onPaintRoomLights: ((areaId: String, lightIds: List<String>, turnOn: Boolean, brightnessPct: Int, kelvin: Int) -> Unit)? = null,
    highlightedAreaId: String? = null,
    onArea: (String) -> Unit,
) {
    val t = LocalWc.current
    val cols = if (wide) 3 else 2
    var show2dFloorplan by remember { mutableStateOf(false) }
    val activeLensState = remember { androidx.compose.runtime.mutableStateOf(com.houseconsole.app.core.SpatialLens.STANDARD) }
    val activeLens = activeLensState.value
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val lensSnapshots = remember(activeLens, summaries, entities, areaOf, cfg, fusedPresence) {
        if (activeLens == com.houseconsole.app.core.SpatialLens.STANDARD || entities.isEmpty()) {
            emptyMap()
        } else {
            com.houseconsole.app.core.SpatialLensEngine.evaluateAreas(
                lens = activeLens,
                config = cfg,
                entities = entities,
                areas = summaries.map { it.area },
                areaOf = areaOf,
                fusedPresence = fusedPresence,
            )
        }
    }
    val visibleSummaries = remember(summaries, activeLens, lensSnapshots) {
        if (activeLens == com.houseconsole.app.core.SpatialLens.STANDARD) {
            summaries.filter { it.lights > 0 || it.covers > 0 || it.temp != null }
        } else {
            summaries.filter { s ->
                val snap = lensSnapshots[s.area.id]
                s.lights > 0 || s.covers > 0 || s.temp != null || (snap != null && snap.tone != 0)
            }
        }
    }
    val floors = remember(visibleSummaries) {
        visibleSummaries.groupBy { it.area.floor ?: "Other" }.toList().sortedBy { (_, l) -> l.first().area.floorLevel }
    }
    val navBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottom = LocalBottomDockClearance.current
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + navBottom + dockBottom),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (summaries.isNotEmpty()) {
            item(key = "areas_view_mode") {
                Row(
                    Modifier
                        .rise()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(false to "Room Grid", true to "2D Floorplan").forEach { (isMap, label) ->
                        val sel = show2dFloorplan == isMap
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (sel) t.surface else Color.Transparent)
                                .clickable { show2dFloorplan = isMap }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            Text(
                                label,
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (sel) t.ink else t.inkMuted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        if (show2dFloorplan) {
            item(key = "areas_2d_floorplan") {
                SpatialFloorplanView(
                    summaries = summaries,
                    config = cfg,
                    entities = entities,
                    areas = summaries.map { it.area },
                    areaOf = areaOf,
                    calibration = calibration,
                    detectedAreaId = detectedAreaId,
                    loadHistory = loadHistory,
                    onApplyHorizonHour = onApplyHorizonHour,
                    onPaintRoomLights = onPaintRoomLights,
                    onThrowAudio = onThrowAudio,
                    highlightedAreaId = highlightedAreaId,
                    onSelectArea = onArea,
                )
            }
        } else {
        if (entities.isNotEmpty()) {
            item(key = "spatial_lens_bar") {
                androidx.compose.foundation.lazy.LazyRow(
                    modifier = Modifier.rise().fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(com.houseconsole.app.core.SpatialLens.entries, key = { it.id }) { lens ->
                        val selected = lens == activeLens
                        val chipColor = when (lens) {
                            com.houseconsole.app.core.SpatialLens.STANDARD -> t.accent
                            com.houseconsole.app.core.SpatialLens.THERMAL_MOULD -> Color(0xFF1684C4)
                            com.houseconsole.app.core.SpatialLens.POWER -> WcTokens.Amber
                            com.houseconsole.app.core.SpatialLens.PRESENCE -> t.accent2
                            com.houseconsole.app.core.SpatialLens.AUDIO -> Color(0xFF8B5CF6)
                        }
                        val selectedFg = when {
                            !selected -> t.inkMuted
                            lens == com.houseconsole.app.core.SpatialLens.STANDARD -> t.onAccent
                            lens == com.houseconsole.app.core.SpatialLens.POWER -> t.onLights
                            lens == com.houseconsole.app.core.SpatialLens.PRESENCE -> t.onBattery
                            else -> Color.White
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) chipColor else t.surface)
                                .border(1.dp, if (selected) chipColor else t.border, RoundedCornerShape(50))
                                .clickable { activeLensState.value = lens }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(
                                lens.label,
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = selectedFg,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        if (floors.isEmpty()) {
            item(key = "areas_empty") {
                WcCard(padding = 22.dp) {
                    Text(
                        if (activeLens == com.houseconsole.app.core.SpatialLens.STANDARD) "No rooms discovered yet"
                        else "No rooms have data for ${activeLens.label}",
                        style = WcType.headlineSm,
                        color = t.ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (activeLens == com.houseconsole.app.core.SpatialLens.STANDARD) {
                            "Assign lights, blinds, or climate sensors to areas in Home Assistant and they will appear here automatically."
                        } else {
                            "Switch back to Standard view to see all rooms."
                        },
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    if (activeLens != com.houseconsole.app.core.SpatialLens.STANDARD) {
                        Spacer(Modifier.height(12.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent)
                                .clickable { activeLensState.value = com.houseconsole.app.core.SpatialLens.STANDARD }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text("Reset lens", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
        floors.forEach { (floor, list) ->
            val floorLightsOn = list.sumOf { it.lightsOn }
            val floorWatts = if (activeLens == com.houseconsole.app.core.SpatialLens.POWER) {
                list.sumOf { lensSnapshots[it.area.id]?.watts ?: 0.0 }
            } else 0.0
            item(key = "f-$floor") {
                Row(Modifier.rise().fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        floor.uppercase(),
                        style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        activeLens == com.houseconsole.app.core.SpatialLens.POWER && floorWatts >= 5.0 -> {
                            Spacer(Modifier.width(8.dp))
                            val wTxt = if (floorWatts >= 1000.0) "${"%.1f".format(java.util.Locale.US, floorWatts / 1000.0)} kW" else "${floorWatts.toInt()} W"
                            Text(
                                wTxt,
                                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                                color = WcTokens.Amber,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        floorLightsOn > 0 -> {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "$floorLightsOn ON",
                                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                                color = WcTokens.Amber,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            items(list.sortedBy { it.area.name.lowercase() }.chunked(cols), key = { row -> row.first().area.id }) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { s ->
                        val snap = lensSnapshots[s.area.id]
                        val isStandard = activeLens == com.houseconsole.app.core.SpatialLens.STANDARD || snap == null
                        val active = if (isStandard) s.lightsOn > 0 else snap!!.tone != 0
                        val accentColor = if (isStandard) {
                            if (active) WcTokens.Amber else t.inkMuted
                        } else {
                            when (snap!!.tone) {
                                1 -> Color(0xFF1684C4)
                                2 -> WcTokens.Amber
                                3 -> t.alert
                                4 -> Color(0xFF8B5CF6)
                                5 -> t.accent2
                                else -> t.inkMuted
                            }
                        }
                        val canThrowAudio = !isStandard &&
                            activeLens == com.houseconsole.app.core.SpatialLens.AUDIO &&
                            snap!!.canReceiveAudioHandoff &&
                            snap.activeSourceSpeakerId != null &&
                            snap.roomSpeakerId != null &&
                            onThrowAudio != null
                        WcCard(
                            Modifier.weight(1f).heightIn(min = 136.dp).then(
                                if (highlightedAreaId == s.area.id) Modifier.border(2.dp, t.accent, RoundedCornerShape(24.dp)) else Modifier,
                            ),
                            padding = 16.dp,
                            onClick = {
                                if (canThrowAudio) {
                                    onThrowAudio!!(snap!!.activeSourceSpeakerId!!, snap.roomSpeakerId!!, s.area.name)
                                } else {
                                    onArea(s.area.id)
                                }
                            },
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                                        .background(if (active) accentColor.copy(alpha = 0.16f) else t.sunken),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Mdi.of(s.area.icon), null, tint = accentColor, modifier = Modifier.size(19.dp))
                                }
                                Spacer(Modifier.width(6.dp))
                                Spacer(Modifier.weight(1f))
                                val unitPrefs = LocalUnitPrefs.current
                                val pill = if (isStandard) {
                                    s.temp?.let {
                                        com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(
                                            it,
                                            unitPrefs,
                                            decimals = if (unitPrefs.isFahrenheit) 0 else 1,
                                            includeUnit = false,
                                        )
                                    } ?: if (s.lights > 0) "${s.lightsOn}/${s.lights}" else null
                                } else {
                                    snap!!.badgeText.takeIf { it.isNotBlank() }
                                }
                                if (pill != null) {
                                    Box(
                                        Modifier.clip(RoundedCornerShape(50))
                                            .background(if (active) accentColor.copy(alpha = 0.15f) else t.sunken)
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            pill,
                                            style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                            color = if (active) accentColor else t.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                s.area.name,
                                style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(2.dp))
                            val sub = if (isStandard) {
                                buildList {
                                    if (s.lights > 0) add(if (s.lightsOn == 0) "Lights off" else "${s.lightsOn} of ${s.lights} on")
                                    if (s.coverText.isNotEmpty()) add(s.coverText)
                                }.joinToString(" · ").ifEmpty { "Ready" }
                            } else {
                                snap!!.subText
                            }
                            Text(
                                sub,
                                style = WcType.bodySm.copy(fontSize = 12.sp),
                                color = if (active) t.ink.copy(alpha = 0.78f) else t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val barFrac = if (isStandard) {
                                if (s.lights > 0) (s.lightsOn.toFloat() / s.lights.toFloat()).coerceIn(0f, 1f) else -1f
                            } else {
                                snap!!.intensity.coerceIn(0f, 1f)
                            }
                            if (barFrac >= 0f) {
                                Spacer(Modifier.height(10.dp))
                                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(t.sunken)) {
                                    if (barFrac > 0f) Box(Modifier.fillMaxWidth(barFrac).fillMaxHeight().clip(RoundedCornerShape(50)).background(accentColor))
                                }
                            }
                        }
                    }
                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        }
    }
}

/** The Lights tab: Tunet Bento lighting cards with section summary hero and room progress bars. */
@Composable
fun LightsTab(
    summaries: List<AreaSummary>,
    entities: Map<String, Entity> = emptyMap(),
    onAllOff: () -> Unit,
    onArea: (AreaSummary) -> Unit,
    onToggleArea: (AreaSummary) -> Unit,
) {
    val t = LocalWc.current
    val desiredRows = remember(summaries) {
        summaries.filter { it.lights > 0 }.sortedWith(compareByDescending<AreaSummary> { it.lightsOn > 0 }.thenBy { it.area.name.lowercase() })
    }
    val rows = rememberDelayedOrder(desiredRows, keyOf = { it.area.id })
    val summary = remember(summaries, entities) { computeLightsSummary(summaries, entities) }
    TabGrid(340.dp, 14.dp) {
        item(key = "lights_summary", span = FullLine) {
            LightsSummaryCard(
                summary = summary,
                onAllOff = onAllOff,
                onSelectRoom = onArea,
            )
        }
        items(rows, key = { it.area.id }) { s ->
            val on = s.lightsOn > 0
            val targetFrac = (s.lightsOn.toFloat() / s.lights.toFloat()).coerceIn(0f, 1f)
            val animFrac = androidx.compose.animation.core.animateFloatAsState(
                targetValue = targetFrac,
                animationSpec = androidx.compose.animation.core.tween(260),
                label = "light_room_frac",
            ).value
            val btnBg = androidx.compose.animation.animateColorAsState(
                targetValue = if (on) WcTokens.Amber else t.sunken,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "light_room_btn_bg",
            ).value
            val iconBg = androidx.compose.animation.animateColorAsState(
                targetValue = if (on) WcTokens.Amber.copy(alpha = 0.16f) else t.sunken,
                animationSpec = androidx.compose.animation.core.tween(220),
                label = "light_room_icon_bg",
            ).value
            WcCard(
                modifier = Modifier.animateItem(
                    placementSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                    ),
                ),
                padding = 18.dp,
                onClick = { onArea(s) },
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                            .background(iconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Mdi.of(s.area.icon), null, tint = if (on) WcTokens.Amber else t.inkMuted, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            s.area.name,
                            style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (on) "${s.lightsOn} of ${s.lights} on" else "All off · ${s.lights}",
                            style = WcType.bodySm.copy(fontSize = 12.5.sp),
                            color = if (on) WcTokens.Amber else t.inkMuted,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.size(42.dp).clip(CircleShape)
                            .background(btnBg)
                            .border(1.dp, if (on) Color.Transparent else t.border, CircleShape)
                            .clickable { onToggleArea(s) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            MdiIcons.of(if (on) "lightbulb-off-outline" else "lightbulb-on-outline"),
                            if (on) "Turn off" else "Turn on",
                            tint = if (on) Color.White else t.ink,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)).background(t.sunken)) {
                    if (animFrac > 0.005f) Box(Modifier.fillMaxWidth(animFrac).fillMaxHeight().clip(RoundedCornerShape(50)).background(WcTokens.Amber))
                }
            }
        }
    }
}
