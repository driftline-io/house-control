package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

/** One concrete Home Assistant service call for restoring or applying captured state. */
data class ServiceCallSpec(
    val domain: String,
    val service: String,
    val entityId: String,
    val data: JsonObject = JsonObject(emptyMap()),
)

/**
 * Pure, unit-testable snapshot & restore logic for:
 *  - Saved Moods / Scenes (capturing exact brightness, color temp, RGB, WLED effect, cover position, switches)
 *  - 6-Second Undo (restoring exact pre-action states after bulk toggles, 3D long-press, or scene activation)
 */
object SceneSnapshotter {
    val SUPPORTED_DOMAINS = setOf("light", "cover", "switch", "fan", "input_boolean", "climate")
    val MOOD_DOMAINS = setOf("light", "cover", "switch", "fan")
    private val RGB_COLOR_MODES = setOf("rgb", "rgbw", "rgbww", "hs", "xy")
    private val IGNORED_EFFECTS = setOf("none", "solid", "off", "")

    val DEFAULT_DOORBELL_REPLIES = listOf(
        "Be right there!",
        "Leave it at the door, thanks",
        "Just a minute",
        "No thanks, we're busy",
    )

    fun capture(entity: Entity): CapturedEntityState? {
        if (!entity.available || entity.domain !in SUPPORTED_DOMAINS) return null
        return when (entity.domain) {
            "light" -> {
                if (!entity.on) {
                    CapturedEntityState(entityId = entity.id, domain = "light", state = "off")
                } else {
                    val colorMode = entity.str("color_mode")?.lowercase()
                    val brightness = entity.int("brightness")?.coerceIn(1, 255)
                    val kelvin = entity.int("color_temp_kelvin")
                        ?: entity.double("color_temp")?.takeIf { it > 0.0 }?.let { (1_000_000.0 / it).roundToInt() }
                    val rgb = (entity.attrs["rgb_color"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                        ?.takeIf { it.size == 3 }
                    val rawEffect = entity.str("effect")?.trim()
                    val effect = rawEffect?.takeIf { it.lowercase() !in IGNORED_EFFECTS }
                    CapturedEntityState(
                        entityId = entity.id,
                        domain = "light",
                        state = "on",
                        brightness = brightness,
                        colorMode = colorMode,
                        colorTempKelvin = kelvin,
                        rgbColor = rgb,
                        effect = effect,
                    )
                }
            }
            "cover" -> {
                val pos = entity.int("current_position")?.coerceIn(0, 100)
                CapturedEntityState(
                    entityId = entity.id,
                    domain = "cover",
                    state = entity.state,
                    coverPosition = pos,
                )
            }
            "switch", "fan", "input_boolean" -> {
                CapturedEntityState(
                    entityId = entity.id,
                    domain = entity.domain,
                    state = if (entity.on) "on" else "off",
                )
            }
            "climate" -> {
                CapturedEntityState(
                    entityId = entity.id,
                    domain = "climate",
                    state = entity.state,
                    targetTemp = entity.double("temperature"),
                )
            }
            else -> null
        }
    }

    fun captureAll(entities: Iterable<Entity>): List<CapturedEntityState> =
        entities.mapNotNull(::capture)

    /**
     * Converts captured states back into HA service calls.
     * Carefully enforces HA's light schema rule: never send both `rgb_color` and `color_temp_kelvin`
     * in the same `light.turn_on` payload.
     */
    fun buildRestoreCalls(states: List<CapturedEntityState>): List<ServiceCallSpec> = buildList {
        for (s in states) {
            when (s.domain) {
                "light" -> {
                    if (s.state == "off") {
                        add(ServiceCallSpec("light", "turn_off", s.entityId))
                    } else {
                        val payload = buildJsonObject {
                            s.brightness?.let { put("brightness", it.coerceIn(1, 255)) }
                            val preferRgb = s.rgbColor != null && (s.colorMode in RGB_COLOR_MODES || s.colorTempKelvin == null)
                            val preferKelvin = s.colorTempKelvin != null && !preferRgb && (s.colorMode == "color_temp" || s.colorMode == null)
                            if (preferRgb && s.rgbColor != null) {
                                put("rgb_color", JsonArray(s.rgbColor.map { JsonPrimitive(it.coerceIn(0, 255)) }))
                            } else if (preferKelvin && s.colorTempKelvin != null) {
                                put("color_temp_kelvin", s.colorTempKelvin.coerceIn(1500, 9000))
                            }
                            s.effect?.takeIf { it.isNotBlank() }?.let { put("effect", it) }
                        }
                        add(ServiceCallSpec("light", "turn_on", s.entityId, payload))
                    }
                }
                "cover" -> {
                    if (s.coverPosition != null) {
                        add(
                            ServiceCallSpec(
                                "cover",
                                "set_cover_position",
                                s.entityId,
                                buildJsonObject { put("position", s.coverPosition.coerceIn(0, 100)) },
                            ),
                        )
                    } else {
                        val svc = if (s.state in setOf("closed", "closing")) "close_cover" else "open_cover"
                        add(ServiceCallSpec("cover", svc, s.entityId))
                    }
                }
                "switch", "fan", "input_boolean" -> {
                    val svc = if (s.state == "on") "turn_on" else "turn_off"
                    add(ServiceCallSpec(s.domain, svc, s.entityId))
                }
                "climate" -> {
                    add(
                        ServiceCallSpec(
                            "climate",
                            "set_hvac_mode",
                            s.entityId,
                            buildJsonObject { put("hvac_mode", s.state) },
                        ),
                    )
                    if (s.state != "off" && s.targetTemp != null) {
                        add(
                            ServiceCallSpec(
                                "climate",
                                "set_temperature",
                                s.entityId,
                                buildJsonObject { put("temperature", s.targetTemp) },
                            ),
                        )
                    }
                }
            }
        }
    }

    /** Short human-readable description of a captured state for preview chips. */
    fun describeState(s: CapturedEntityState): String = when (s.domain) {
        "light" -> {
            if (s.state == "off") "Off"
            else buildList {
                s.brightness?.let { add("${((it / 255.0) * 100.0).roundToInt()}%") }
                if (s.colorMode in RGB_COLOR_MODES && s.rgbColor != null) add("Color")
                else s.colorTempKelvin?.let { add("${it}K") }
                s.effect?.let { add(it) }
            }.ifEmpty { listOf("On") }.joinToString(" · ")
        }
        "cover" -> s.coverPosition?.let { "$it%" } ?: s.state.replaceFirstChar(Char::uppercase)
        "climate" -> if (s.state == "off") "Off" else buildList {
            add(s.state.replace('_', ' ').replaceFirstChar(Char::uppercase))
            s.targetTemp?.let { add("${it.roundToInt()}°") }
        }.joinToString(" · ")
        else -> if (s.state == "on") "On" else "Off"
    }

    /** Generates a stable slug ID for a newly captured mood. */
    fun makeSceneId(name: String, nowMs: Long = System.currentTimeMillis()): String {
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(28).ifBlank { "mood" }
        return "mood_${slug}_${nowMs % 100_000L}"
    }
}
