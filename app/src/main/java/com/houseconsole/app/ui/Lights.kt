package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/** Lights by room (rooms ordered by floor, then name). */
data class Room(val id: String, val name: String, val floor: String?, val lights: List<Entity>)

fun roomsOf(entities: Map<String, Entity>, areas: List<Area>, areaOf: Map<String, String>): List<Room> {
    val lights = entities.values.filter { it.domain == "light" && !it.attrs.containsKey("entity_id") } // (not light groups)
    val byArea = lights.groupBy { areaOf[it.id] }
    val known = areas.associateBy { it.id }
    return byArea.map { (id, ls) ->
        val a = id?.let { known[it] }
        Room(id ?: "", a?.name ?: "Other", a?.floor, ls.sortedBy { it.name.lowercase() })
    }.sortedWith(compareBy<Room>({ it.id.isEmpty() }, { it.floor ?: "~" }, { it.name.lowercase() }))
}

/* ========================================================================== */
/* PURE COHESIVE LIGHTING MODEL & PRESETS                                     */
/* ========================================================================== */

data class LightScenePreset(
    val id: String,
    val label: String,
    val brightnessPct: Int,
    val kelvin: Int,
    val rgb: Triple<Int, Int, Int>,
    val gradientColors: List<Color>,
    val dotColor: Color,
)

object LightScenePresets {
    val Morning = LightScenePreset(
        id = "morning",
        label = "Morning",
        brightnessPct = 80,
        kelvin = 4200,
        rgb = Triple(245, 232, 198),
        gradientColors = listOf(Color(0xFFF6E7BD), Color(0xFFDDC18C), Color(0xFFA0B6C0)),
        dotColor = Color(0xFFE2C384),
    )
    val Dinner = LightScenePreset(
        id = "dinner",
        label = "Dinner",
        brightnessPct = 60,
        kelvin = 2700,
        rgb = Triple(236, 180, 110),
        gradientColors = listOf(Color(0xFFE0AF6E), Color(0xFFBA834B), Color(0xFF8C5B35)),
        dotColor = Color(0xFFD69F5E),
    )
    val Evening = LightScenePreset(
        id = "evening",
        label = "Evening",
        brightnessPct = 45,
        kelvin = 2500,
        rgb = Triple(226, 154, 108),
        gradientColors = listOf(Color(0xFFD89F76), Color(0xFFAC7168), Color(0xFF885B6B)),
        dotColor = Color(0xFFC98B74),
    )
    val Movie = LightScenePreset(
        id = "movie",
        label = "Movie",
        brightnessPct = 20,
        kelvin = 2300,
        rgb = Triple(196, 130, 128),
        gradientColors = listOf(Color(0xFF3E3856), Color(0xFF6B566C), Color(0xFFA07C84)),
        dotColor = Color(0xFF9F7E8B),
    )
    val Late = LightScenePreset(
        id = "late",
        label = "Late",
        brightnessPct = 30,
        kelvin = 2400,
        rgb = Triple(214, 140, 118),
        gradientColors = listOf(Color(0xFFBE8275), Color(0xFF8C6371), Color(0xFF5D4D64)),
        dotColor = Color(0xFFC49279),
    )
    val Night = LightScenePreset(
        id = "night",
        label = "Night",
        brightnessPct = 10,
        kelvin = 2200,
        rgb = Triple(182, 116, 80),
        gradientColors = listOf(Color(0xFF344460), Color(0xFF5C637B), Color(0xFF8E7466)),
        dotColor = Color(0xFF8795B0),
    )

    val all: List<LightScenePreset> = listOf(Morning, Dinner, Evening, Movie, Late, Night)

    /** Curated architectural colour swatches for RGB lights and rooms. */
    val colourSwatches: List<Triple<Int, Int, Int>> = listOf(
        Triple(255, 228, 186), // Warm linen
        Triple(255, 184, 102), // Candle amber
        Triple(245, 138, 106), // Sunset peach
        Triple(226, 104, 126), // Soft rose
        Triple(168, 120, 214), // Twilight lavender
        Triple(102, 156, 232), // Sky indigo
        Triple(82, 194, 198),  // Soft seafoam
        Triple(132, 206, 152), // Sage glow
    )
}

object LightsModel {
    private val hhmmFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dayHhmmFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm")
    val defaultWarmTint: Color = Color(0xFFD9A95E)

    fun isDimmable(e: Entity): Boolean {
        val modes = e.strings("supported_color_modes")
        return (modes.isNotEmpty() && modes.any { it != "onoff" }) || e.int("brightness") != null
    }

    fun hasKelvin(e: Entity): Boolean = "color_temp" in e.strings("supported_color_modes")

    fun hasColor(e: Entity): Boolean = e.strings("supported_color_modes").any {
        it in setOf("hs", "rgb", "xy", "rgbw", "rgbww")
    }

    fun hasTuneOptions(e: Entity): Boolean = hasKelvin(e) || hasColor(e) || e.strings("effect_list").isNotEmpty()

    fun brightnessPct(e: Entity): Int {
        if (!e.on) return 0
        val b = e.int("brightness") ?: return 100
        return ((b * 100 + 127) / 255).coerceIn(1, 100)
    }

    fun averageBrightnessPct(lights: List<Entity>): Int {
        val onLights = lights.filter { it.on }
        if (onLights.isEmpty()) return 0
        val dimmableOn = onLights.filter { isDimmable(it) }
        if (dimmableOn.isEmpty()) return 100
        return dimmableOn.map { brightnessPct(it) }.average().roundToInt().coerceIn(1, 100)
    }

    /** Formats when the active lighting state started, e.g. "since 07:05" or "since 18:12". */
    fun formatSince(
        lights: List<Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): String? {
        val latestOnSec = lights
            .asSequence()
            .filter { it.on && it.lastChanged > 1_000_000_000.0 }
            .maxOfOrNull { it.lastChanged }
            ?: return null
        val changedMs = (latestOnSec * 1000.0).toLong()
        val changedZdt = Instant.ofEpochMilli(changedMs).atZone(zone)
        val nowZdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val ageHours = (nowMs - changedMs).coerceAtLeast(0L) / 3_600_000.0
        return when {
            changedZdt.toLocalDate() == nowZdt.toLocalDate() || ageHours < 18.0 ->
                "since ${changedZdt.format(hhmmFmt)}"
            changedZdt.toLocalDate() == nowZdt.toLocalDate().minusDays(1) ->
                "since yesterday ${changedZdt.format(hhmmFmt)}"
            else ->
                "since ${changedZdt.format(dayHhmmFmt)}"
        }
    }

    /** Smooth physical-inspired color preview for Kelvin colour temperatures (2000K..6500K). */
    fun kelvinToColor(kelvin: Int): Color {
        val k = kelvin.coerceIn(2000, 6500)
        return when {
            k <= 2700 -> lerp(Color(0xFFFFB252), Color(0xFFF3CA8C), (k - 2000) / 700f)
            k <= 4000 -> lerp(Color(0xFFF3CA8C), Color(0xFFF2E6D2), (k - 2700) / 1300f)
            else -> lerp(Color(0xFFF2E6D2), Color(0xFFCDE3FA), (k - 4000) / 2500f)
        }
    }

    fun rgbOf(e: Entity): Triple<Int, Int, Int>? {
        val arr = e.attrs["rgb_color"] as? JsonArray ?: return null
        if (arr.size < 3) return null
        val r = (arr[0] as? JsonPrimitive)?.intOrNull ?: return null
        val g = (arr[1] as? JsonPrimitive)?.intOrNull ?: return null
        val b = (arr[2] as? JsonPrimitive)?.intOrNull ?: return null
        return Triple(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
    }

    fun displayTint(e: Entity): Color? {
        if (!e.on) return null
        val rgb = rgbOf(e)
        if (rgb != null) return Color(rgb.first, rgb.second, rgb.third)
        val k = e.int("color_temp_kelvin")
        if (k != null) return kelvinToColor(k)
        return defaultWarmTint
    }

    fun averageDisplayTint(lights: List<Entity>): Color? {
        val tints = lights.mapNotNull { displayTint(it) }
        if (tints.isEmpty()) return null
        var r = 0f
        var g = 0f
        var b = 0f
        for (c in tints) {
            r += c.red
            g += c.green
            b += c.blue
        }
        val n = tints.size.toFloat()
        return Color(r / n, g / n, b / n)
    }

    /** Matches currently lit lights to the closest curated atmospheric scene preset, if any. */
    fun matchActivePreset(
        lights: List<Entity>,
        presets: List<LightScenePreset> = LightScenePresets.all,
    ): String? {
        val onLights = lights.filter { it.on }
        if (onLights.isEmpty()) return null
        val dimmableOn = onLights.filter { isDimmable(it) }
        if (dimmableOn.isEmpty()) return null
        val avgBri = dimmableOn.map { brightnessPct(it) }.average()
        val kelvinSamples = onLights.mapNotNull { it.int("color_temp_kelvin") }
        val avgKelvin = if (kelvinSamples.isNotEmpty()) kelvinSamples.average() else null

        var bestId: String? = null
        var bestScore = Double.MAX_VALUE
        for (p in presets) {
            val briDiff = abs(avgBri - p.brightnessPct)
            if (briDiff > 12.0) continue
            val kDiff = avgKelvin?.let { abs(it - p.kelvin) }
            if (kDiff != null && kDiff > 750.0) continue
            val score = briDiff + (kDiff ?: 0.0) / 180.0
            if (score < bestScore) {
                bestScore = score
                bestId = p.id
            }
        }
        return bestId
    }

    /** Picks which lights a group brightness drag should adjust (lit dimmables first, else all dimmables). */
    fun groupBrightnessTargets(lights: List<Entity>): List<Entity> {
        val available = lights.filter { it.available }
        val onDimmable = available.filter { it.on && isDimmable(it) }
        if (onDimmable.isNotEmpty()) return onDimmable
        val allDimmable = available.filter { isDimmable(it) }
        if (allDimmable.isNotEmpty()) return allDimmable
        return available.filter { it.on }.ifEmpty { available }
    }

    /** Picks which lights a group preset tap should target (in global scope prefers lit lights; in room scope targets room lights). */
    fun groupPresetTargets(lights: List<Entity>, preferLitOnly: Boolean): List<Entity> {
        val available = lights.filter { it.available }
        if (preferLitOnly) {
            val lit = available.filter { it.on }
            if (lit.isNotEmpty()) return lit
        }
        return available
    }

    /** Builds the capability-safe `light.turn_on` payload for a single light under a scene preset. */
    fun buildPresetPayload(light: Entity, preset: LightScenePreset): JsonObject? {
        if (!light.available) return null
        val hasK = hasKelvin(light)
        val hasC = hasColor(light)
        val dim = isDimmable(light)
        if (!dim && !hasK && !hasC) {
            // Non-dimmable relay/bulb: only switch on for brighter scenes so Movie/Night stay calm.
            return if (preset.brightnessPct >= 50) JsonObject(emptyMap()) else null
        }
        val map = linkedMapOf<String, JsonElement>()
        if (dim || hasK || hasC) {
            map["brightness_pct"] = JsonPrimitive(preset.brightnessPct)
        }
        if (hasK) {
            val minK = light.int("min_color_temp_kelvin") ?: 2200
            val maxK = (light.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
            map["color_temp_kelvin"] = JsonPrimitive(preset.kelvin.coerceIn(minK, maxK))
        } else if (hasC) {
            map["rgb_color"] = JsonArray(
                listOf(
                    JsonPrimitive(preset.rgb.first),
                    JsonPrimitive(preset.rgb.second),
                    JsonPrimitive(preset.rgb.third),
                ),
            )
        }
        return JsonObject(map)
    }

    /** Groups lights with identical payloads into batched service call specs. */
    fun batchPresetCalls(lights: List<Entity>, preset: LightScenePreset): List<Pair<List<String>, JsonObject>> {
        val grouped = linkedMapOf<String, Pair<MutableList<String>, JsonObject>>()
        for (l in lights) {
            val payload = buildPresetPayload(l, preset) ?: continue
            val key = payload.toString()
            val entry = grouped.getOrPut(key) { mutableListOf<String>() to payload }
            entry.first.add(l.id)
        }
        return grouped.values.map { it.first.toList() to it.second }
    }

    /** Generates a tasteful deterministic gradient for a Home Assistant `scene.*` entity. */
    fun gradientForHaScene(scene: Entity): List<Color> {
        val n = scene.name.lowercase()
        return when {
            "morning" in n || "wake" in n || "day" in n || "bright" in n -> LightScenePresets.Morning.gradientColors
            "dinner" in n || "dining" in n || "cook" in n || "warm" in n -> LightScenePresets.Dinner.gradientColors
            "evening" in n || "sunset" in n || "relax" in n || "cozy" in n -> LightScenePresets.Evening.gradientColors
            "movie" in n || "cinema" in n || "tv" in n || "film" in n -> LightScenePresets.Movie.gradientColors
            "night" in n || "sleep" in n || "bed" in n || "dim" in n -> LightScenePresets.Night.gradientColors
            else -> {
                val palettes = listOf(
                    listOf(Color(0xFFDFC18D), Color(0xFFB38E6A), Color(0xFF7D6E76)),
                    listOf(Color(0xFF93B3C4), Color(0xFF6B859D), Color(0xFF4C5B74)),
                    listOf(Color(0xFFC8A692), Color(0xFF9E7B74), Color(0xFF6C5968)),
                    listOf(Color(0xFFA9C0A6), Color(0xFF789682), Color(0xFF4F6B66)),
                )
                palettes[abs(scene.id.hashCode()) % palettes.size]
            }
        }
    }
}

/* ========================================================================== */
/* COHESIVE VISUAL PRIMITIVES (LIGHT / DARK / DIM)                            */
/* ========================================================================== */

@OptIn(ExperimentalLayoutApi::class) @Composable
fun LightTunePanel(
    hasKelvin: Boolean,
    hasColor: Boolean,
    onKelvin: (Int) -> Unit,
    onRgb: (Triple<Int, Int, Int>) -> Unit,
    modifier: Modifier = Modifier,
    currentKelvin: Int = 3000,
    minKelvin: Int = 2200,
    maxKelvin: Int = 6500,
    currentRgb: Triple<Int, Int, Int>? = null,
    effects: List<String> = emptyList(),
    currentEffect: String? = null,
    onEffect: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    Column(modifier = modifier.fillMaxWidth().padding(top = 14.dp)) {
        HorizontalDivider(color = t.border, thickness = 1.dp)
        if (hasKelvin) {
            Spacer(Modifier.height(12.dp))
            CohesiveWarmthSlider(
                kelvin = currentKelvin,
                minK = minKelvin,
                maxK = maxKelvin,
                onCommit = onKelvin,
            )
        }
        if (hasColor) {
            Spacer(Modifier.height(14.dp))
            Text("COLOUR", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LightScenePresets.colourSwatches.forEach { rgb ->
                    val isSelected = currentRgb != null &&
                        abs(currentRgb.first - rgb.first) < 28 &&
                        abs(currentRgb.second - rgb.second) < 28 &&
                        abs(currentRgb.third - rgb.third) < 28
                    val swatchColor = Color(rgb.first, rgb.second, rgb.third)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = if (isSelected) t.ink else Color.White.copy(alpha = if (t.dark) 0.22f else 0.45f),
                                shape = CircleShape,
                            )
                            .clickable { onRgb(rgb) },
                    )
                }
            }
        }
        if (effects.isNotEmpty() && onEffect != null) {
            var showFxSheet by remember { mutableStateOf(false) }
            val gentleEffects = remember(effects) {
                com.houseconsole.core.ha.CoreWledAndAudioDsp.groupGentleEffects(effects).values.flatten()
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("EFFECT", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                Text("All FX", style = WcType.label.copy(fontSize = 10.5.sp), color = t.lights, modifier = Modifier.clickable { showFxSheet = true }.padding(4.dp))
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                gentleEffects.take(10).forEach { eff ->
                    val active = eff == currentEffect
                    val chipBg = if (active) (if (t.dark) Color(0xFFE7E9EF) else Color(0xFF434750)) else t.sunken
                    val chipFg = if (active) t.onLights else t.ink
                    Text(
                        text = eff,
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = chipFg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(chipBg)
                            .border(1.dp, if (active) Color.Transparent else t.border, RoundedCornerShape(50))
                            .clickable { onEffect(eff) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (showFxSheet) {
                CategorizedWledEffectsSheet(effects = effects, currentEffect = currentEffect, onSelect = onEffect) { showFxSheet = false }
            }
        }
    }
}

/* ========================================================================== */
/* COMPACT EXPANDED LIGHT ROW (INSIDE ROOM CARD OR SHEET)                     */
/* ========================================================================== */

@Composable
fun CompactLightRow(
    e: Entity,
    onToggle: (Entity) -> Unit,
    onBrightness: (Entity, Int) -> Unit,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
) {
    val t = LocalWc.current
    val dimmable = LightsModel.isDimmable(e)
    val hasKelvin = LightsModel.hasKelvin(e)
    val hasColor = LightsModel.hasColor(e)
    val effects = e.strings("effect_list")
    val hasTune = onLightData != null && (hasKelvin || hasColor || effects.isNotEmpty())
    val pct = LightsModel.brightnessPct(e)
    val tint = LightsModel.displayTint(e)
    val iconFg = cohesiveIconTint(t, tint)
    val homeZone = LocalHomeZone.current
    val since = remember(e.on, e.lastChanged, homeZone) { LightsModel.formatSince(listOf(e), zone = homeZone) }
    var tuneOpen by remember(e.id) { mutableStateOf(false) }

    val badgeBg by animateColorAsState(
        if (e.on) (tint ?: LightsModel.defaultWarmTint).copy(alpha = if (t.dark) 0.16f else 0.16f) else t.sunken,
        tween(200),
        label = "row_badge",
    )

    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (e.on) "lightbulb" else "lightbulb-outline", iconFg, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = e.name,
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = when {
                    !e.available -> "Unavailable"
                    !e.on -> "Off"
                    since != null && dimmable -> "$pct % · $since"
                    since != null -> "On · $since"
                    dimmable -> "$pct %"
                    else -> "On"
                }
                Text(
                    text = sub,
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasTune) {
                LightPaletteButton(active = tuneOpen, lampTint = tint, size = 34.dp) {
                    tuneOpen = !tuneOpen
                }
                Spacer(Modifier.width(8.dp))
            }
            LightPowerButton(on = e.on, enabled = e.available, size = 36.dp, cornerRadius = 11.dp) {
                onToggle(e)
            }
        }
        if (dimmable) {
            Spacer(Modifier.height(10.dp))
            CohesiveBrightnessSlider(
                percent = pct,
                isOn = e.on,
                enabled = e.available,
                lampTint = tint,
                height = 36.dp,
                cornerRadius = 11.dp,
                onCommit = { onBrightness(e, it) },
            )
        }
        AnimatedVisibility(
            visible = tuneOpen && hasTune,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            val minK = e.int("min_color_temp_kelvin") ?: 2200
            val maxK = e.int("max_color_temp_kelvin") ?: 6500
            val curK = e.int("color_temp_kelvin") ?: 3000
            LightTunePanel(
                hasKelvin = hasKelvin,
                hasColor = hasColor,
                currentKelvin = curK,
                minKelvin = minK,
                maxKelvin = maxK,
                currentRgb = LightsModel.rgbOf(e),
                effects = effects,
                currentEffect = e.str("effect"),
                onKelvin = { k -> onLightData?.invoke(e, JsonObject(mapOf("color_temp_kelvin" to JsonPrimitive(k)))) },
                onRgb = { (r, g, b) ->
                    onLightData?.invoke(
                        e,
                        JsonObject(mapOf("rgb_color" to JsonArray(listOf(JsonPrimitive(r), JsonPrimitive(g), JsonPrimitive(b))))),
                    )
                },
                onEffect = { eff -> onLightData?.invoke(e, JsonObject(mapOf("effect" to JsonPrimitive(eff)))) },
            )
        }
    }
}

/* ========================================================================== */
/* UPGRADED STANDALONE LIGHT CARD (COHESIVE DESIGN)                           */
/* ========================================================================== */

/**
 * Cohesive individual light card: soft live-tinted lightbulb badge, status + "since HH:mm",
 * circular palette toggle, architectural power squircle, tactile pill brightness bar,
 * and an expandable tune drawer with atmospheric scene swatches, warmth bar, colour & effects.
 */
@Composable
fun LightCard(
    e: Entity,
    onToggle: (Entity) -> Unit,
    onBrightness: (Entity, Int) -> Unit,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
) {
    val t = LocalWc.current
    val dimmable = LightsModel.isDimmable(e)
    val hasKelvin = LightsModel.hasKelvin(e)
    val hasColor = LightsModel.hasColor(e)
    val effects = e.strings("effect_list")
    val hasExtras = onLightData != null && (hasKelvin || hasColor || effects.isNotEmpty())
    val pct = LightsModel.brightnessPct(e)
    val tint = LightsModel.displayTint(e)
    val iconFg = cohesiveIconTint(t, tint)
    val homeZone = LocalHomeZone.current
    val since = remember(e.on, e.lastChanged, homeZone) { LightsModel.formatSince(listOf(e), zone = homeZone) }
    var expanded by remember(e.id) { mutableStateOf(false) }
    var optimisticPresetId by remember(e.id) { mutableStateOf<String?>(null) }
    val matchedPreset = remember(e.on, pct, e.int("color_temp_kelvin")) {
        LightsModel.matchActivePreset(listOf(e))
    }
    LaunchedEffect(matchedPreset, e.on) {
        if (!e.on || matchedPreset != null) optimisticPresetId = null
    }
    val activePreset = matchedPreset ?: optimisticPresetId

    val badgeBg by animateColorAsState(
        if (e.on) (tint ?: LightsModel.defaultWarmTint).copy(alpha = if (t.dark) 0.16f else 0.16f) else t.sunken,
        tween(200),
        label = "lc_badge",
    )

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (e.on) "lightbulb" else "lightbulb-outline", iconFg, Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = e.name,
                    style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = when {
                    !e.available -> "Unavailable"
                    !e.on -> "Off"
                    since != null -> "On · $since"
                    else -> "On"
                }
                Text(
                    text = sub,
                    style = WcType.bodySm.copy(fontSize = 12.5.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasExtras) {
                LightPaletteButton(active = expanded, lampTint = tint, size = 40.dp) {
                    expanded = !expanded
                }
                Spacer(Modifier.width(8.dp))
            }
            LightPowerButton(on = e.on, enabled = e.available, size = 42.dp, cornerRadius = 13.dp) {
                onToggle(e)
            }
        }

        if (dimmable) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CohesiveBrightnessSlider(
                    percent = pct,
                    isOn = e.on,
                    enabled = e.available,
                    lampTint = tint,
                    height = 40.dp,
                    cornerRadius = 12.dp,
                    modifier = Modifier.weight(1f),
                    onCommit = { onBrightness(e, it) },
                )
                if (hasExtras) {
                    Spacer(Modifier.width(8.dp))
                    LightExpandButton(expanded = expanded, size = 40.dp, cornerRadius = 12.dp) {
                        expanded = !expanded
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = expanded && hasExtras,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            Column {
                if (hasKelvin || hasColor) {
                    Spacer(Modifier.height(14.dp))
                    LightSceneStrip(
                        activePresetId = activePreset,
                        onSelectPreset = { preset ->
                            optimisticPresetId = preset.id
                            LightsModel.buildPresetPayload(e, preset)?.let { payload ->
                                onLightData?.invoke(e, payload)
                            }
                        },
                        onCanvas = false,
                    )
                }
                val minK = e.int("min_color_temp_kelvin") ?: 2200
                val maxK = e.int("max_color_temp_kelvin") ?: 6500
                val curK = e.int("color_temp_kelvin") ?: 3000
                LightTunePanel(
                    hasKelvin = hasKelvin,
                    hasColor = hasColor,
                    currentKelvin = curK,
                    minKelvin = minK,
                    maxKelvin = maxK,
                    currentRgb = LightsModel.rgbOf(e),
                    effects = effects,
                    currentEffect = e.str("effect"),
                    onKelvin = { k -> onLightData?.invoke(e, JsonObject(mapOf("color_temp_kelvin" to JsonPrimitive(k)))) },
                    onRgb = { (r, g, b) ->
                        onLightData?.invoke(
                            e,
                            JsonObject(mapOf("rgb_color" to JsonArray(listOf(JsonPrimitive(r), JsonPrimitive(g), JsonPrimitive(b))))),
                        )
                    },
                    onEffect = { eff -> onLightData?.invoke(e, JsonObject(mapOf("effect" to JsonPrimitive(eff)))) },
                )
            }
        }
    }
}

/* ========================================================================== */
/* COHESIVE ROOM LIGHTS CONTROL CARD (IMAGE 2 STYLE)                          */
/* ========================================================================== */

/**
 * Unified room light control card (used both inside `AreaDetail` and on the `Lights` tab):
 * live lamp-tinted badge, title & "X of Y on · since HH:mm" status, circular palette button,
 * architectural power squircle, tactile pill brightness slider, and inline `v` expand chevron
 * revealing individual room lights without leaving the screen.
 */
@Composable
fun RoomLightsControlCard(
    title: String,
    subtitle: String,
    lights: List<Entity>,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleAll: () -> Unit,
    onGroupBrightness: (Int) -> Unit,
    onToggleLight: (Entity) -> Unit,
    onLightBrightness: (Entity, Int) -> Unit,
    modifier: Modifier = Modifier,
    iconName: String? = null,
    onGroupKelvin: ((Int) -> Unit)? = null,
    onGroupRgb: ((Triple<Int, Int, Int>) -> Unit)? = null,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
    onOpenRoom: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val anyOn = lights.any { it.on }
    val anyAvailable = lights.any { it.available }
    val anyDimmable = lights.any { LightsModel.isDimmable(it) }
    val anyKelvin = lights.any { LightsModel.hasKelvin(it) }
    val anyColor = lights.any { LightsModel.hasColor(it) }
    val canTuneGroup = (anyKelvin && onGroupKelvin != null) || (anyColor && onGroupRgb != null)
    val avgPct = remember(lights) { LightsModel.averageBrightnessPct(lights) }
    val avgTint = remember(lights) { LightsModel.averageDisplayTint(lights) }
    val iconFg = cohesiveIconTint(t, avgTint)

    var tuneOpen by remember(title) { mutableStateOf(false) }

    val badgeBg by animateColorAsState(
        if (anyOn) (avgTint ?: LightsModel.defaultWarmTint).copy(alpha = if (t.dark) 0.16f else 0.16f) else t.sunken,
        tween(200),
        label = "room_badge",
    )

    WcCard(modifier = modifier, padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(badgeBg)
                    .then(if (onOpenRoom != null) Modifier.clickable(onClick = onOpenRoom) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                if (iconName != null) {
                    Icon(Mdi.of(iconName), null, tint = iconFg, modifier = Modifier.size(21.dp))
                } else {
                    MdiIcon(if (anyOn) "lightbulb" else "lightbulb-outline", iconFg, Modifier.size(21.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                Modifier
                    .weight(1f)
                    .then(
                        if (onOpenRoom != null) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onOpenRoom,
                            )
                        } else {
                            Modifier
                        },
                    ),
            ) {
                Text(
                    text = title,
                    style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = WcType.bodySm.copy(fontSize = 12.5.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canTuneGroup) {
                LightPaletteButton(active = tuneOpen, lampTint = avgTint, size = 40.dp) {
                    tuneOpen = !tuneOpen
                }
                Spacer(Modifier.width(8.dp))
            }
            LightPowerButton(on = anyOn, enabled = anyAvailable, size = 42.dp, cornerRadius = 13.dp) {
                onToggleAll()
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (anyDimmable) {
                CohesiveBrightnessSlider(
                    percent = avgPct,
                    isOn = anyOn,
                    enabled = anyAvailable,
                    lampTint = avgTint,
                    height = 40.dp,
                    cornerRadius = 12.dp,
                    modifier = Modifier.weight(1f),
                    onCommit = onGroupBrightness,
                )
            } else {
                // Non-dimmable room: clean status pill bar paired with expand chevron
                val onCount = lights.count { it.on }
                val fillFrac = if (lights.isNotEmpty()) onCount.toFloat() / lights.size.toFloat() else 0f
                val fillColor = cohesiveSliderFillColor(t, avgTint)
                val shape = RoundedCornerShape(12.dp)
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(shape)
                        .background(t.sunken)
                        .border(1.dp, t.border, shape)
                        .clickable(enabled = anyAvailable, onClick = onToggleAll),
                ) {
                    if (fillFrac > 0f) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(fillFrac)
                                .clip(shape)
                                .background(fillColor),
                        )
                    }
                    Text(
                        text = if (onCount > 0) "$onCount of ${lights.size} on" else "Off",
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                        color = t.inkMuted,
                        modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    )
                }
            }
            if (lights.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                LightExpandButton(expanded = expanded, size = 40.dp, cornerRadius = 12.dp, onClick = onToggleExpanded)
            }
        }

        // Optional inline room-wide warmth & colour tuner
        AnimatedVisibility(
            visible = tuneOpen && canTuneGroup,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
        ) {
            val kLights = lights.filter { LightsModel.hasKelvin(it) }
            val minK = kLights.mapNotNull { it.int("min_color_temp_kelvin") }.maxOrNull() ?: 2200
            val maxK = kLights.mapNotNull { it.int("max_color_temp_kelvin") }.minOrNull()?.coerceAtLeast(minK + 100) ?: 6500
            val curK = kLights.filter { it.on }.mapNotNull { it.int("color_temp_kelvin") }
                .takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 3000
            val curRgb = lights.firstOrNull { it.on }?.let { LightsModel.rgbOf(it) }
            LightTunePanel(
                hasKelvin = anyKelvin && onGroupKelvin != null,
                hasColor = anyColor && onGroupRgb != null,
                currentKelvin = curK,
                minKelvin = minK,
                maxKelvin = maxK,
                currentRgb = curRgb,
                onKelvin = { k -> onGroupKelvin?.invoke(k) },
                onRgb = { rgb -> onGroupRgb?.invoke(rgb) },
            )
        }

        // Smooth inline expansion of individual lights in this room
        AnimatedVisibility(
            visible = expanded && lights.isNotEmpty(),
            enter = expandVertically(tween(240)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
        ) {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                lights.forEachIndexed { idx, light ->
                    HorizontalDivider(color = t.border, thickness = 1.dp)
                    CompactLightRow(
                        e = light,
                        onToggle = onToggleLight,
                        onBrightness = onLightBrightness,
                        onLightData = onLightData,
                    )
                    if (idx == lights.lastIndex && onOpenRoom != null) {
                        HorizontalDivider(color = t.border, thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenRoom)
                                .padding(top = 10.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Open room",
                                style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.inkMuted,
                            )
                            Spacer(Modifier.width(2.dp))
                            MdiIcon("chevron-right", t.inkMuted, Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* COHESIVE ROOM LIGHTS MODAL SHEET (EXACT IMAGE 1 EXPERIENCE)                */
/* ========================================================================== */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomLightsSheet(
    title: String = "Lights",
    lights: List<Entity>,
    haScenes: List<Entity> = emptyList(),
    onToggleAll: () -> Unit,
    onGroupBrightness: (Int) -> Unit,
    onApplyPreset: (LightScenePreset) -> Unit,
    onActivateHaScene: ((Entity) -> Unit)? = null,
    onGroupKelvin: ((Int) -> Unit)? = null,
    onGroupRgb: ((Triple<Int, Int, Int>) -> Unit)? = null,
    onToggleLight: (Entity) -> Unit,
    onLightBrightness: (Entity, Int) -> Unit,
    onLightData: ((Entity, JsonObject) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val onCount = lights.count { it.on }
    val totalCount = lights.size
    val anyOn = onCount > 0
    val anyAvailable = lights.any { it.available }
    val anyDimmable = lights.any { LightsModel.isDimmable(it) }
    val anyKelvin = lights.any { LightsModel.hasKelvin(it) }
    val anyColor = lights.any { LightsModel.hasColor(it) }
    val canTune = (anyKelvin && onGroupKelvin != null) || (anyColor && onGroupRgb != null)
    val avgPct = remember(lights) { LightsModel.averageBrightnessPct(lights) }
    val avgTint = remember(lights) { LightsModel.averageDisplayTint(lights) }
    val homeZone = LocalHomeZone.current
    val since = remember(lights, homeZone) { LightsModel.formatSince(lights, zone = homeZone) }

    val showScenes = anyKelvin || anyColor || (haScenes.isNotEmpty() && onActivateHaScene != null)
    var expandedLights by remember(lights.size, showScenes) { mutableStateOf(!showScenes) }
    var tuneOpen by remember { mutableStateOf(false) }
    var optimisticPresetId by remember { mutableStateOf<String?>(null) }
    val matchedPreset = remember(lights) { LightsModel.matchActivePreset(lights) }
    LaunchedEffect(matchedPreset, anyOn) {
        if (!anyOn || matchedPreset != null) optimisticPresetId = null
    }
    val activePresetId = matchedPreset ?: optimisticPresetId

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = t.canvas,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
        ) {
            // Sheet Header: "Lights" + crisp X button
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = WcType.headlineSm.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                    color = t.ink,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("close", t.inkMuted, Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(16.dp))

            // Elevated Hero Card ("1 of 5 on · since 07:05", Power squircle, Pill Slider + v chevron)
            WcCard(padding = 18.dp, enter = false) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (anyOn) "$onCount of $totalCount on" else "All $totalCount off",
                            style = WcType.headlineSm.copy(fontSize = 18.5.sp, fontWeight = FontWeight.Bold),
                            color = t.ink,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = since ?: if (anyOn) "On" else "Tap a scene or power on",
                            style = WcType.bodySm.copy(fontSize = 12.5.sp),
                            color = t.inkMuted,
                        )
                    }
                    if (canTune) {
                        LightPaletteButton(active = tuneOpen, lampTint = avgTint, size = 40.dp) {
                            tuneOpen = !tuneOpen
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    LightPowerButton(on = anyOn, enabled = anyAvailable, size = 44.dp, cornerRadius = 14.dp) {
                        onToggleAll()
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (anyDimmable) {
                        CohesiveBrightnessSlider(
                            percent = avgPct,
                            isOn = anyOn,
                            enabled = anyAvailable,
                            lampTint = avgTint,
                            height = 40.dp,
                            cornerRadius = 12.dp,
                            modifier = Modifier.weight(1f),
                            onCommit = onGroupBrightness,
                        )
                    } else {
                        Box(
                            Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(12.dp))
                                .clickable(enabled = anyAvailable, onClick = onToggleAll)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            Text(if (anyOn) "On" else "Off", style = WcType.bodySm, color = t.inkMuted)
                        }
                    }
                    if (lights.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        LightExpandButton(
                            expanded = expandedLights,
                            size = 40.dp,
                            cornerRadius = 12.dp,
                            onClick = { expandedLights = !expandedLights },
                        )
                    }
                }

                AnimatedVisibility(
                    visible = tuneOpen && canTune,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                ) {
                    val kLights = lights.filter { LightsModel.hasKelvin(it) }
                    val minK = kLights.mapNotNull { it.int("min_color_temp_kelvin") }.maxOrNull() ?: 2200
                    val maxK = kLights.mapNotNull { it.int("max_color_temp_kelvin") }.minOrNull()?.coerceAtLeast(minK + 100) ?: 6500
                    val curK = kLights.filter { it.on }.mapNotNull { it.int("color_temp_kelvin") }
                        .takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 3000
                    LightTunePanel(
                        hasKelvin = anyKelvin && onGroupKelvin != null,
                        hasColor = anyColor && onGroupRgb != null,
                        currentKelvin = curK,
                        minKelvin = minK,
                        maxKelvin = maxK,
                        currentRgb = lights.firstOrNull { it.on }?.let { LightsModel.rgbOf(it) },
                        onKelvin = { k -> onGroupKelvin?.invoke(k) },
                        onRgb = { rgb -> onGroupRgb?.invoke(rgb) },
                    )
                }

                AnimatedVisibility(
                    visible = expandedLights && lights.isNotEmpty(),
                    enter = expandVertically(tween(240)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(200)) + fadeOut(tween(140)),
                ) {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        lights.forEach { light ->
                            HorizontalDivider(color = t.border, thickness = 1.dp)
                            CompactLightRow(
                                e = light,
                                onToggle = onToggleLight,
                                onBrightness = onLightBrightness,
                                onLightData = onLightData,
                            )
                        }
                    }
                }
            }

            // Only show colour/warmth lighting scenes when this room actually has colour/Kelvin lights or HA scenes
            if (showScenes) {
                Spacer(Modifier.height(16.dp))
                LightSceneStrip(
                    activePresetId = activePresetId,
                    onSelectPreset = { preset ->
                        optimisticPresetId = preset.id
                        onApplyPreset(preset)
                    },
                    includeCuratedPresets = anyKelvin || anyColor,
                    haScenes = haScenes,
                    onActivateHaScene = onActivateHaScene,
                    onCanvas = true,
                )
            }

            Spacer(Modifier.height(14.dp))
        }
    }
}

/* ========================================================================== */
/* COHESIVE LIGHTS TAB (WHOLE-HOME HERO + SCENES + EXPANDABLE ROOMS)          */
/* ========================================================================== */

@Composable
fun CohesiveLightsTab(
    summaries: List<AreaSummary>,
    entities: Map<String, Entity>,
    areaOf: Map<String, String> = emptyMap(),
    onAllOff: () -> Unit,
    onToggleAll: (List<Entity>, Boolean) -> Unit,
    onGroupBrightness: (String, List<Entity>, Int) -> Unit,
    onApplyPreset: (String, List<Entity>, LightScenePreset, Boolean) -> Unit,
    onGroupKelvin: (String, List<Entity>, Int) -> Unit,
    onGroupRgb: (String, List<Entity>, Triple<Int, Int, Int>) -> Unit,
    onArea: (AreaSummary) -> Unit,
    onToggleArea: (AreaSummary) -> Unit,
    onToggleLight: (Entity) -> Unit,
    onLightBrightness: (Entity, Int) -> Unit,
    onLightData: (Entity, JsonObject) -> Unit,
    onActivateScene: ((Entity) -> Unit)? = null,
    onLightCall: ((String, List<String>, JsonObject) -> Unit)? = null,
    areas: List<Area> = emptyList(),
    isAdmin: Boolean = false,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val protoPrefs = remember(ctx) { ctx.getSharedPreferences("lights_view_prefs", android.content.Context.MODE_PRIVATE) }
    var viewMode by remember { mutableStateOf(protoPrefs.getString("view_mode", "list") ?: "list") }
    var fadeSec by remember { mutableIntStateOf(protoPrefs.getInt("fade_sec", 1)) }
    val pinnedRooms = remember { mutableStateMapOf<String, Boolean>() }
    var sheetRoomId by remember { mutableStateOf<String?>(null) }

    fun sendLightService(service: String, lights: List<Entity>, data: JsonObject = JsonObject(emptyMap()), customFade: Int = fadeSec) {
        val ids = lights.filter { it.available }.map { it.id }.distinct()
        if (ids.isEmpty()) return
        val payload = com.houseconsole.app.core.LightDynamics.withTransition(data, customFade)
        if (onLightCall != null) {
            onLightCall(service, ids, payload)
        } else if (service == "turn_off") {
            onToggleAll(lights, false)
        } else if (payload.isEmpty()) {
            onToggleAll(lights, true)
        } else {
            lights.filter { it.available }.forEach { onLightData(it, payload) }
        }
    }
    val fadeToggle: (Entity) -> Unit = { e -> sendLightService(if (e.on) "turn_off" else "turn_on", listOf(e)) }
    val fadeBri: (Entity, Int) -> Unit = { e, pct -> sendLightService("turn_on", listOf(e), JsonObject(mapOf("brightness_pct" to JsonPrimitive(pct.coerceIn(1, 100))))) }
    val fadeData: (Entity, JsonObject) -> Unit = { e, data -> sendLightService("turn_on", listOf(e), data) }
    val fadeGroupBri: (String, List<Entity>, Int) -> Unit = { scopeLbl, ls, pct ->
        if (onLightCall != null) sendLightService("turn_on", LightsModel.groupBrightnessTargets(ls), JsonObject(mapOf("brightness_pct" to JsonPrimitive(pct.coerceIn(1, 100)))))
        else onGroupBrightness(scopeLbl, ls, pct)
    }
    val fadeGroupKelvin: (String, List<Entity>, Int) -> Unit = { scopeLbl, ls, k ->
        val targets = LightsModel.groupPresetTargets(ls, preferLitOnly = true).filter { LightsModel.hasKelvin(it) }
        if (onLightCall != null && targets.isNotEmpty()) sendLightService("turn_on", targets, JsonObject(mapOf("color_temp_kelvin" to JsonPrimitive(k))))
        else onGroupKelvin(scopeLbl, ls, k)
    }
    val fadeGroupRgb: (String, List<Entity>, Triple<Int, Int, Int>) -> Unit = { scopeLbl, ls, rgb ->
        val targets = LightsModel.groupPresetTargets(ls, preferLitOnly = true).filter { LightsModel.hasColor(it) }
        if (onLightCall != null && targets.isNotEmpty()) {
            sendLightService("turn_on", targets, JsonObject(mapOf("rgb_color" to JsonArray(listOf(JsonPrimitive(rgb.first), JsonPrimitive(rgb.second), JsonPrimitive(rgb.third))))))
        } else onGroupRgb(scopeLbl, ls, rgb)
    }

    val roomsWithLights = remember(summaries) { summaries.filter { it.lights > 0 } }
    val floors = remember(roomsWithLights) {
        roomsWithLights.mapNotNull { it.area.floor?.takeIf { f -> f.isNotBlank() } }.distinct()
    }
    var selectedFilter by remember { mutableStateOf("all") } // "all", "on", or floor name
    val expandedRooms = remember { mutableStateMapOf<String, Boolean>() }
    var globalTuneOpen by remember { mutableStateOf(false) }
    var optimisticPresetId by remember { mutableStateOf<String?>(null) }

    val filteredSummaries = remember(roomsWithLights, selectedFilter) {
        val base = when (selectedFilter) {
            "all" -> roomsWithLights
            "on" -> roomsWithLights.filter { it.lightsOn > 0 }
            else -> roomsWithLights.filter { it.area.floor == selectedFilter }
        }
        base.sortedWith(compareByDescending<AreaSummary> { it.lightsOn > 0 }.thenBy { it.area.name.lowercase() })
    }
    val orderedSummaries = rememberDelayedOrder(filteredSummaries, keyOf = { it.area.id })

    val scopedLights = remember(filteredSummaries, entities) {
        filteredSummaries.flatMap { it.lightIds }.distinct().mapNotNull { entities[it] }
    }
    val allHomeLights = remember(roomsWithLights, entities) {
        roomsWithLights.flatMap { it.lightIds }.distinct().mapNotNull { entities[it] }
    }
    val totalOn = remember(allHomeLights) { allHomeLights.count { it.on } }
    val totalCount = allHomeLights.size
    val scopedOn = remember(scopedLights) { scopedLights.count { it.on } }
    val scopedTotal = scopedLights.size
    val scopedAnyOn = scopedOn > 0
    val scopedAvgPct = remember(scopedLights) { LightsModel.averageBrightnessPct(scopedLights) }
    val scopedAvgTint = remember(scopedLights) { LightsModel.averageDisplayTint(scopedLights) }
    val homeZone = LocalHomeZone.current
    val scopedSince = remember(scopedLights, homeZone) { LightsModel.formatSince(scopedLights, zone = homeZone) }
    val scopedHasKelvin = remember(scopedLights) { scopedLights.any { LightsModel.hasKelvin(it) } }
    val scopedHasColor = remember(scopedLights) { scopedLights.any { LightsModel.hasColor(it) } }
    val matchedPreset = remember(scopedLights) { LightsModel.matchActivePreset(scopedLights) }
    LaunchedEffect(matchedPreset, scopedAnyOn) {
        if (!scopedAnyOn || matchedPreset != null) optimisticPresetId = null
    }
    val activePresetId = matchedPreset ?: optimisticPresetId

    val globalHaScenes = remember(entities, areaOf, selectedFilter) {
        entities.values
            .filter { it.domain == "scene" && it.available }
            .filter { sc ->
                if (selectedFilter == "all" || selectedFilter == "on") true
                else {
                    val aId = areaOf[sc.id]
                    roomsWithLights.any { it.area.id == aId && it.area.floor == selectedFilter }
                }
            }
            .sortedBy { it.name.lowercase() }
            .take(8)
    }

    val allVisibleExpanded = orderedSummaries.isNotEmpty() && orderedSummaries.all { expandedRooms[it.area.id] == true }
    val allowAnim = !LocalReducedMotion.current

    TabGrid(340.dp, 14.dp) {
        // 1. Native House Console Summary Hero Card + Master Dimmer + Scenes Strip
        item(key = "lights_hero", span = FullLine) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val activeRooms = filteredSummaries.count { it.lightsOn > 0 }
                val heroAccent = if (scopedAnyOn) WcTokens.Amber else t.accent2
                WcCard(padding = 20.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .background(heroAccent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon("lightbulb-group", heroAccent, Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            val scopeLabel = when {
                                totalCount == 0 -> "No lights configured"
                                selectedFilter == "all" || selectedFilter == "on" -> if (totalOn > 0) "$totalOn of $totalCount lights on" else "All $totalCount lights off"
                                else -> if (scopedOn > 0) "$scopedOn of $scopedTotal lights on" else "All $scopedTotal lights off"
                            }
                            Text(
                                text = scopeLabel,
                                style = WcType.headlineSm.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = when {
                                totalCount == 0 -> "Lights assigned to Home Assistant areas appear here"
                                scopedSince != null && activeRooms > 0 ->
                                    "$scopedSince · $activeRooms ${if (activeRooms == 1) "room" else "rooms"}"
                                scopedSince != null -> scopedSince
                                scopedAnyOn -> "$activeRooms ${if (activeRooms == 1) "room" else "rooms"} lit"
                                else -> "${filteredSummaries.size} ${if (filteredSummaries.size == 1) "room" else "rooms"} ready"
                            }
                            Text(
                                text = sub,
                                style = WcType.bodySm.copy(fontSize = 12.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (totalCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            if (scopedHasKelvin || scopedHasColor) {
                                LightPaletteButton(active = globalTuneOpen, lampTint = scopedAvgTint, size = 38.dp) {
                                    globalTuneOpen = !globalTuneOpen
                                }
                                Spacer(Modifier.width(8.dp))
                            }
                            val actionTargets = if (!scopedAnyOn && selectedFilter == "on") {
                                roomsWithLights.flatMap { r -> r.lightIds.mapNotNull { entities[it] } }
                            } else scopedLights
                            SummaryActionPill(
                                icon = if (scopedAnyOn) "power" else "lightbulb-on-outline",
                                label = if (scopedAnyOn) "All Off" else "All On",
                                enabled = actionTargets.any { it.available },
                                accent = t.lights,
                                contentColor = t.onLights,
                                onClick = {
                                    if (scopedAnyOn) {
                                        if (selectedFilter == "all" || selectedFilter == "on") onAllOff()
                                        else onToggleAll(scopedLights, false)
                                    } else {
                                        onToggleAll(actionTargets, true)
                                    }
                                },
                            )
                        }
                    }

                    if (totalCount > 0) {
                    Spacer(Modifier.height(14.dp))

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        CohesiveBrightnessSlider(
                            percent = scopedAvgPct,
                            isOn = scopedAnyOn,
                            enabled = scopedLights.any { it.available },
                            lampTint = scopedAvgTint,
                            height = 40.dp,
                            cornerRadius = 12.dp,
                            modifier = Modifier.weight(1f),
                            onCommit = { pct ->
                                val scopeName = if (selectedFilter == "all" || selectedFilter == "on") "Lights" else selectedFilter
                                fadeGroupBri(scopeName, scopedLights, pct)
                            },
                        )
                        if (orderedSummaries.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            LightExpandButton(
                                expanded = allVisibleExpanded,
                                size = 40.dp,
                                cornerRadius = 12.dp,
                                onClick = {
                                    val next = !allVisibleExpanded
                                    orderedSummaries.forEach { expandedRooms[it.area.id] = next }
                                },
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = globalTuneOpen && (scopedHasKelvin || scopedHasColor),
                        enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(180)) + fadeOut(tween(140)),
                    ) {
                        val kLights = scopedLights.filter { LightsModel.hasKelvin(it) }
                        val minK = kLights.mapNotNull { it.int("min_color_temp_kelvin") }.maxOrNull() ?: 2200
                        val maxK = kLights.mapNotNull { it.int("max_color_temp_kelvin") }.minOrNull()?.coerceAtLeast(minK + 100) ?: 6500
                        val curK = kLights.filter { it.on }.mapNotNull { it.int("color_temp_kelvin") }
                            .takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 3000
                        val scopeName = if (selectedFilter == "all" || selectedFilter == "on") "Lights" else selectedFilter
                        LightTunePanel(
                            hasKelvin = scopedHasKelvin,
                            hasColor = scopedHasColor,
                            currentKelvin = curK,
                            minKelvin = minK,
                            maxKelvin = maxK,
                            currentRgb = scopedLights.firstOrNull { it.on }?.let { LightsModel.rgbOf(it) },
                            onKelvin = { k -> fadeGroupKelvin(scopeName, scopedLights, k) },
                            onRgb = { rgb -> fadeGroupRgb(scopeName, scopedLights, rgb) },
                        )
                    }
                    if (scopedHasColor || globalHaScenes.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        val scopeName = if (selectedFilter == "all" || selectedFilter == "on") "Lights" else selectedFilter
                        LightSceneStrip(
                            activePresetId = activePresetId,
                            includeCuratedPresets = scopedHasColor,
                            haScenes = globalHaScenes,
                            onActivateHaScene = onActivateScene,
                            onSelectPreset = { preset ->
                                optimisticPresetId = preset.id
                                onApplyPreset(scopeName, scopedLights, preset, true)
                            },
                            onCanvas = false,
                        )
                    }
                    }
                }
            }
        }

        // 2. Native House Console Section Header + Filter Pills (matching Climate's "HEATING & COOLING  3 ACTIVE")
        if (totalCount > 0) {
        item(key = "lights_section_header", span = FullLine) {
            Column(Modifier.rise().fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "ROOMS",
                        style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        modifier = Modifier.weight(1f),
                    )
                    if (totalOn > 0) {
                        val litRoomCount = roomsWithLights.count { it.lightsOn > 0 }
                        Text(
                            text = "$litRoomCount ACTIVE",
                            style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
                            color = t.lights,
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .padding(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf("list" to "List", "gestures" to "Gestures").forEach { (id, lbl) ->
                            val sel = viewMode == id
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) t.lights else Color.Transparent)
                                    .clickable {
                                        viewMode = id
                                        protoPrefs.edit().putString("view_mode", id).apply()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    lbl,
                                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (sel) t.onLights else t.inkMuted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item("f_all") {
                        LightsFilterPill("All ($totalCount)", selected = selectedFilter == "all") {
                            selectedFilter = "all"
                        }
                    }
                    item("f_on") {
                        LightsFilterPill("On ($totalOn)", selected = selectedFilter == "on", accentDot = totalOn > 0) {
                            selectedFilter = "on"
                        }
                    }
                    if (floors.size > 1) {
                        items(floors, key = { "fl_$it" }) { fl ->
                            val flOn = roomsWithLights.filter { it.area.floor == fl }.sumOf { it.lightsOn }
                            LightsFilterPill(
                                label = if (flOn > 0) "$fl · $flOn" else fl,
                                selected = selectedFilter == fl,
                                accentDot = flOn > 0,
                            ) { selectedFilter = fl }
                        }
                    }
                }
            }
        }
        }

        // 3. Empty state when "On" filter has no lit rooms (or 0 lights configured)
        if (totalCount > 0 && orderedSummaries.isEmpty()) {
            item(key = "lights_empty", span = FullLine) {
                WcCard(padding = 24.dp) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon("lightbulb-outline", t.inkMuted, Modifier.size(24.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = if (selectedFilter == "on") "All lights are off" else "No lights in this view",
                            style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        if (selectedFilter == "on") {
                            Spacer(Modifier.height(8.dp))
                            LightsFilterPill("Show all rooms", selected = true) { selectedFilter = "all" }
                        }
                    }
                }
            }
        } else if (viewMode == "gestures") {
            // 4. Gesture Pads: Fade Times + Circadian Curve + Multi-Gesture Room Pads
            item(key = "light_gesture_controls", span = FullLine) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    LightFadeBar(
                        fadeSec = fadeSec,
                        onSelectFade = { sec ->
                            fadeSec = sec
                            protoPrefs.edit().putInt("fade_sec", sec).apply()
                        },
                        modifier = Modifier.rise(),
                    )
                    if (scopedHasKelvin) {
                        val unpinnedLitKelvin = orderedSummaries
                            .filter { pinnedRooms[it.area.id] != true }
                            .flatMap { it.lightIds }
                            .distinct()
                            .mapNotNull { entities[it] }
                            .filter { it.on && it.available && LightsModel.hasKelvin(it) }
                        CircadianLightingCard(
                            entities = entities,
                            areaOf = areaOf,
                            litKelvinCount = unpinnedLitKelvin.size,
                            pinnedRoomCount = pinnedRooms.count { it.value },
                            fadeSec = fadeSec,
                            onApplyCircadian = { target, applyFade ->
                                if (unpinnedLitKelvin.isNotEmpty()) {
                                    val bri = ((target.brightnessPct / 100f) * 255f).roundToInt().coerceIn(1, 255)
                                    val payload = JsonObject(
                                        mapOf(
                                            "color_temp_kelvin" to JsonPrimitive(target.kelvin),
                                            "brightness" to JsonPrimitive(bri),
                                        ),
                                    )
                                    sendLightService("turn_on", unpinnedLitKelvin, payload, customFade = applyFade)
                                }
                            },
                            onClearPins = { pinnedRooms.clear() },
                        )
                    }
                    Text(
                        text = if (scopedHasKelvin) {
                            "Tap · ↔ Dim · ↕ Warmth · Hold"
                        } else {
                            "Tap · ↔ Dim · Hold Details"
                        },
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = t.inkDim,
                        modifier = Modifier.rise().padding(horizontal = 4.dp),
                    )
                }
            }
            orderedSummaries.chunked(2).forEachIndexed { rowIdx, pair ->
                item(key = "light_pad_row_${rowIdx}_${pair.first().area.id}", span = FullLine) {
                    Row(
                        Modifier.rise().fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        pair.forEach { s ->
                            val roomLights = remember(s.lightIds, entities) {
                                s.lightIds.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() }
                            }
                            LightGesturePad(
                                title = s.area.name,
                                lights = roomLights,
                                iconName = s.area.icon,
                                isPinnedManual = pinnedRooms[s.area.id] == true,
                                fadeSec = fadeSec,
                                onTapToggle = {
                                    val turnOff = roomLights.any { it.on }
                                    if (turnOff) {
                                        sendLightService("turn_off", roomLights.filter { it.on })
                                    } else {
                                        sendLightService("turn_on", roomLights)
                                    }
                                },
                                onCommitBrightness = { pct ->
                                    pinnedRooms[s.area.id] = true
                                    val bri = ((pct / 100f) * 255f).roundToInt().coerceIn(1, 255)
                                    sendLightService(
                                        "turn_on",
                                        roomLights.filter { LightsModel.isDimmable(it) }.ifEmpty { roomLights },
                                        JsonObject(mapOf("brightness" to JsonPrimitive(bri))),
                                    )
                                },
                                onCommitKelvin = { k ->
                                    pinnedRooms[s.area.id] = true
                                    val kTargets = roomLights.filter { LightsModel.hasKelvin(it) }
                                    if (kTargets.isNotEmpty()) {
                                        sendLightService("turn_on", kTargets, JsonObject(mapOf("color_temp_kelvin" to JsonPrimitive(k))))
                                    }
                                },
                                onLongPressDetails = { sheetRoomId = s.area.id },
                                onUnpin = { pinnedRooms.remove(s.area.id) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            // 5. Cohesive Expandable Room Light Cards + WLED/Roles/Mood Sync
            item(key = "lights_fade_row", span = FullLine) {
                LightFadeBar(fadeSec = fadeSec, onSelectFade = { sec -> fadeSec = sec; protoPrefs.edit().putInt("fade_sec", sec).apply() })
            }
            item(key = "wled_roles_mood_sync", span = FullLine) {
                RoomFixtureRoleAndMusicSyncCard(areas = areas, entities = entities, areaOf = areaOf, isAdmin = isAdmin)
            }
            items(orderedSummaries, key = { it.area.id }) { s ->
                val roomLights = remember(s.lightIds, entities) {
                    s.lightIds.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() }
                }
                val since = remember(roomLights, homeZone) { LightsModel.formatSince(roomLights, zone = homeZone) }
                val sub = when {
                    s.lightsOn > 0 && since != null -> "${s.lightsOn} of ${s.lights} on · $since"
                    s.lightsOn > 0 -> "${s.lightsOn} of ${s.lights} on"
                    else -> "All off · ${s.lights}"
                }
                val isExp = expandedRooms[s.area.id] == true
                RoomLightsControlCard(
                    title = s.area.name,
                    subtitle = sub,
                    lights = roomLights,
                    iconName = s.area.icon,
                    expanded = isExp,
                    onToggleExpanded = { expandedRooms[s.area.id] = !isExp },
                    onToggleAll = {
                        if (onLightCall != null) {
                            val turnOff = roomLights.any { it.on }
                            sendLightService(if (turnOff) "turn_off" else "turn_on", if (turnOff) roomLights.filter { it.on } else roomLights)
                        } else onToggleArea(s)
                    },
                    onGroupBrightness = { pct -> fadeGroupBri(s.area.name, roomLights, pct) },
                    onGroupKelvin = { k -> fadeGroupKelvin(s.area.name, roomLights, k) },
                    onGroupRgb = { rgb -> fadeGroupRgb(s.area.name, roomLights, rgb) },
                    onToggleLight = fadeToggle,
                    onLightBrightness = fadeBri,
                    onLightData = fadeData,
                    onOpenRoom = { onArea(s) },
                    modifier = if (allowAnim) Modifier.animateItem(placementSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessLow)) else Modifier,
                )
            }
        }
    }

    sheetRoomId?.let { rid ->
        val summary = roomsWithLights.firstOrNull { it.area.id == rid }
        if (summary != null) {
            val roomLights = summary.lightIds.mapNotNull { entities[it] }.sortedBy { it.name.lowercase() }
            val roomScenes = entities.values
                .filter { it.domain == "scene" && it.available && areaOf[it.id] == rid }
                .sortedBy { it.name.lowercase() }
            RoomLightsSheet(
                title = summary.area.name,
                lights = roomLights,
                haScenes = roomScenes,
                onToggleAll = {
                    val turnOff = roomLights.any { it.on }
                    if (turnOff) sendLightService("turn_off", roomLights.filter { it.on })
                    else sendLightService("turn_on", roomLights)
                },
                onGroupBrightness = { pct -> pinnedRooms[rid] = true; fadeGroupBri(summary.area.name, roomLights, pct) },
                onApplyPreset = { preset -> onApplyPreset(summary.area.name, roomLights, preset, true) },
                onActivateHaScene = onActivateScene,
                onGroupKelvin = { k -> pinnedRooms[rid] = true; fadeGroupKelvin(summary.area.name, roomLights, k) },
                onGroupRgb = { rgb -> fadeGroupRgb(summary.area.name, roomLights, rgb) },
                onToggleLight = fadeToggle,
                onLightBrightness = fadeBri,
                onLightData = fadeData,
                onDismiss = { sheetRoomId = null },
            )
        } else {
            sheetRoomId = null
        }
    }
}
