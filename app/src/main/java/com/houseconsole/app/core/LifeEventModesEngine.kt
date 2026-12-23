package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * #3 Situational "Life-Event Modes" Engine (zero HA YAML, synced household-wide):
 *  - `nap`          : Per-room Nap / Baby Asleep shield (mutes room TTS, dims lights, steady temp, calm badge)
 *  - `hosting`      : Hosting / Dinner Party (warm dining lighting, gentle AC comfort, hides private rooms on wall tablet)
 *  - `sick_day`     : Sick Day / Rest Mode (room dim + comfortable climate, mutes room chimes/TTS, pauses kid nudges)
 *  - `storm_outage` : Grid Outage / Storm Survival (auto-detects islanding, computes battery hours + live Load Shedding)
 *  - `focus_call`   : Focus / On-a-Call (crisp desk lighting, hallway "On Air" tint, mutes office TTS)
 */
object LifeEventModesEngine {

    const val KIND_NAP = "nap"
    const val KIND_HOSTING = "hosting"
    const val KIND_SICK_DAY = "sick_day"
    const val KIND_STORM_OUTAGE = "storm_outage"
    const val KIND_FOCUS_CALL = "focus_call"

    data class ModeActivationPlan(
        val mode: ActiveLifeEventMode,
        val applyCalls: List<ServiceCallSpec>,
        val summary: String,
    )

    data class LoadShedCandidate(
        val entityId: String,
        val name: String,
        val domain: String,
        val estimatedWatts: Double,
        val extraHoursGained: Double,
        val shutoffCall: ServiceCallSpec,
    )

    data class StormSurvivalStatus(
        val gridOutageDetected: Boolean,
        val modeArmed: Boolean,
        val batterySocPct: Double?,
        val storedKwh: Double?,
        val currentLoadWatts: Double?,
        val survivalHours: Double?,
        val loadShedCandidates: List<LoadShedCandidate>,
        val totalSheddableWatts: Double,
        val survivalHoursAfterShed: Double?,
    )

    /** Returns only non-expired active modes. */
    fun activeModes(config: AppConfig, nowMs: Long = System.currentTimeMillis()): List<ActiveLifeEventMode> =
        config.entities.lifeEventModes.activeModes.filter { it.untilMs == 0L || it.untilMs > nowMs }

    /** Returns expired modes whose captured pre-mode states should be restored. */
    fun expiredModes(config: AppConfig, nowMs: Long = System.currentTimeMillis()): List<ActiveLifeEventMode> =
        config.entities.lifeEventModes.activeModes.filter { it.untilMs > 0L && it.untilMs <= nowMs }

    /** Area IDs whose speakers/TTS should be silenced right now (Nap, Sick Day, Focus). */
    fun mutedAreaIds(config: AppConfig, nowMs: Long = System.currentTimeMillis()): Set<String> =
        activeModes(config, nowMs)
            .filter { it.muteRoomTts && it.areaId.isNotBlank() }
            .map { it.areaId }
            .toSet()

    /** True when Hosting mode is hiding private bedroom rooms/cameras on Wall Tablet mode. */
    fun shouldHidePrivateAreasOnWall(config: AppConfig, nowMs: Long = System.currentTimeMillis()): Boolean =
        activeModes(config, nowMs).any { it.kind == KIND_HOSTING && it.hidePrivateAreasOnWall }

    /** True when any room has active Nap/Baby Asleep mode (triggers whisper-aware audio etiquette). */
    fun isNapOrQuietModeActive(config: AppConfig, nowMs: Long = System.currentTimeMillis()): Boolean =
        activeModes(config, nowMs).any { it.kind == KIND_NAP || it.kind == KIND_SICK_DAY }

    /** Builds an activation plan with pre-mode `SceneSnapshotter` capture for 1-tap full restore. */
    fun buildActivationPlan(
        kind: String,
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        areaId: String = "",
        personName: String = "",
        durationMinutes: Int = defaultDurationMinutes(kind),
        nowMs: Long = System.currentTimeMillis(),
    ): ModeActivationPlan {
        val area = areas.firstOrNull { it.id == areaId }
        val areaName = area?.name.orEmpty()
        val untilMs = if (durationMinutes > 0) nowMs + durationMinutes * 60_000L else 0L
        val id = if (areaId.isNotBlank()) "${kind}_$areaId" else kind

        val touchedEntities = mutableListOf<Entity>()
        val calls = mutableListOf<ServiceCallSpec>()

        when (kind) {
            KIND_NAP -> {
                val roomEnts = entitiesInArea(entities, areaOf, areaId)
                roomEnts.filter { it.domain == "light" && it.available && it.on && it.attrs["entity_id"] == null }.forEach { l ->
                    touchedEntities += l
                    calls += ServiceCallSpec("light", "turn_off", l.id)
                }
                roomEnts.filter { it.domain == "cover" && it.available && it.state != "closed" }.forEach { c ->
                    touchedEntities += c
                    calls += ServiceCallSpec("cover", "close_cover", c.id)
                }
            }
            KIND_HOSTING -> {
                val publicKeywords = listOf("living", "dining", "kitchen", "lounge", "patio", "alfresco", "entry", "family")
                val publicAreaIds = areas.filter { a -> publicKeywords.any { it in a.name.lowercase() } }.map { it.id }.toSet()
                val publicLights = entities.values.filter { e ->
                    e.domain == "light" && e.available && e.attrs["entity_id"] == null &&
                        (areaOf[e.id] in publicAreaIds || publicKeywords.any { it in e.name.lowercase() })
                }.take(8)
                publicLights.forEach { l ->
                    touchedEntities += l
                    val modes = l.strings("supported_color_modes").map { it.lowercase() }
                    val payload = buildJsonObject {
                        put("brightness_pct", 68)
                        if ("color_temp" in modes || l.int("min_color_temp_kelvin") != null) {
                            put("color_temp_kelvin", 2700)
                        }
                    }
                    calls += ServiceCallSpec("light", "turn_on", l.id, payload)
                }
            }
            KIND_SICK_DAY -> {
                val roomEnts = entitiesInArea(entities, areaOf, areaId)
                roomEnts.filter { it.domain == "light" && it.available && it.on && it.attrs["entity_id"] == null }.forEach { l ->
                    touchedEntities += l
                    calls += ServiceCallSpec("light", "turn_on", l.id, buildJsonObject { put("brightness_pct", 22) })
                }
                roomEnts.firstOrNull { it.domain == "climate" && it.available && !EntityResolver.isEvEntity(config, it.id) }?.let { cl ->
                    touchedEntities += cl
                    calls += ServiceCallSpec("climate", "set_temperature", cl.id, buildJsonObject { put("temperature", 21.5) })
                }
            }
            KIND_STORM_OUTAGE -> {
                // Shed high-draw non-essential loads cleanly (EV, pool pump, dryer) when armed
                val storm = evaluateStormSurvival(config, entities, nowMs)
                storm.loadShedCandidates.filter { it.estimatedWatts >= 400.0 }.forEach { cand ->
                    entities[cand.entityId]?.let { touchedEntities += it }
                    calls += cand.shutoffCall
                }
            }
            KIND_FOCUS_CALL -> {
                val roomEnts = entitiesInArea(entities, areaOf, areaId)
                roomEnts.filter { it.domain == "light" && it.available && it.attrs["entity_id"] == null }.take(3).forEach { l ->
                    touchedEntities += l
                    val modes = l.strings("supported_color_modes").map { it.lowercase() }
                    val payload = buildJsonObject {
                        put("brightness_pct", 85)
                        if ("color_temp" in modes || l.int("min_color_temp_kelvin") != null) {
                            put("color_temp_kelvin", 4500)
                        }
                    }
                    calls += ServiceCallSpec("light", "turn_on", l.id, payload)
                }
                val onAirId = config.entities.lifeEventModes.focusOnAirLightId.takeIf { it.isNotBlank() }
                onAirId?.let { entities[it] }?.takeIf { it.available }?.let { lamp ->
                    touchedEntities += lamp
                    val modes = lamp.strings("supported_color_modes").map { it.lowercase() }
                    val payload = buildJsonObject {
                        put("brightness_pct", 55)
                        if (modes.any { it in setOf("rgb", "rgbw", "rgbww", "hs", "xy") }) {
                            put("rgb_color", JsonArray(listOf(JsonPrimitive(239), JsonPrimitive(68), JsonPrimitive(68))))
                        }
                    }
                    calls += ServiceCallSpec("light", "turn_on", lamp.id, payload)
                }
            }
        }

        val label = when (kind) {
            KIND_NAP -> if (areaName.isNotBlank()) "Nap · $areaName" else "Nap / Baby Asleep"
            KIND_HOSTING -> "Hosting / Dinner Party"
            KIND_SICK_DAY -> listOfNotNull("Rest Mode", personName.takeIf { it.isNotBlank() } ?: areaName.takeIf { it.isNotBlank() }).joinToString(" · ")
            KIND_STORM_OUTAGE -> "Storm / Outage Survival"
            KIND_FOCUS_CALL -> if (areaName.isNotBlank()) "On a Call · $areaName" else "Focus / On a Call"
            else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

        val mode = ActiveLifeEventMode(
            id = id,
            kind = kind,
            label = label,
            areaId = areaId,
            areaName = areaName,
            personName = personName,
            startedAtMs = nowMs,
            untilMs = untilMs,
            muteRoomTts = kind in setOf(KIND_NAP, KIND_SICK_DAY, KIND_FOCUS_CALL),
            hidePrivateAreasOnWall = kind == KIND_HOSTING,
            restoreStates = SceneSnapshotter.captureAll(touchedEntities.distinctBy { it.id }),
        )

        val summary = if (calls.isEmpty()) "$label active" else "$label (${calls.size} change${if (calls.size == 1) "" else "s"})"
        return ModeActivationPlan(mode = mode, applyCalls = calls, summary = summary)
    }

    /** Builds restore service calls when ending or expiring a Life-Event Mode. */
    fun buildRestoreCalls(mode: ActiveLifeEventMode): List<ServiceCallSpec> =
        SceneSnapshotter.buildRestoreCalls(mode.restoreStates)

    /**
     * Evaluates Grid Outage / Storm Survival status:
     * detects islanding (grid voltage = 0 or binary grid-connected = off while battery supplies house),
     * computes exact battery survival hours, and ranks live Load-Shedding candidates with `+Xh Ym gained`.
     */
    fun evaluateStormSurvival(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
    ): StormSurvivalStatus {
        val ec = config.entities
        val modeArmed = activeModes(config, nowMs).any { it.kind == KIND_STORM_OUTAGE }

        val soc = ec.batterySoc.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            ?: entities.values.firstOrNull {
                it.domain == "sensor" && it.str("device_class") == "battery" &&
                    ("home_battery" in it.id.lowercase() || "powerwall" in it.id.lowercase() || "sungrow" in it.id.lowercase()) &&
                    it.state.toDoubleOrNull() != null
            }?.state?.toDoubleOrNull()

        val capacityKwh = ec.batteryCapacity.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            ?.takeIf { it > 1.0 } ?: 13.5

        val storedKwh = soc?.let { (it.coerceIn(0.0, 100.0) / 100.0) * capacityKwh }

        val loadWatts = readWatts(ec.loadPower.takeIf { it.isNotBlank() }?.let { entities[it] })
            ?: readWatts(entities.values.firstOrNull {
                it.domain == "sensor" && it.str("device_class") == "power" &&
                    ("load_power" in it.id.lowercase() || "house_load" in it.id.lowercase() || "home_load" in it.id.lowercase())
            })

        // Detect grid islanding / outage from standard inverter / Powerwall / grid sensors
        val gridDownSensor = entities.values.any { e ->
            val low = e.id.lowercase()
            when {
                e.domain == "binary_sensor" && ("grid_status" in low || "grid_connected" in low || "grid_available" in low) ->
                    e.state.equals("off", true)
                e.domain == "sensor" && ("grid_status" in low || "off_grid" in low || "island" in low) ->
                    e.state.lowercase() in setOf("off", "disconnected", "islanded", "off_grid", "outage", "fault")
                e.domain == "sensor" && "grid_voltage" in low && e.available ->
                    (e.state.toDoubleOrNull() ?: 230.0) < 30.0
                else -> false
            }
        }

        val currentHours = if (storedKwh != null && loadWatts != null && loadWatts > 50.0) {
            (storedKwh * 1000.0) / loadWatts
        } else null

        val shedList = mutableListOf<LoadShedCandidate>()
        fun addCandidate(entityId: String, name: String, domain: String, watts: Double, call: ServiceCallSpec) {
            if (watts < 60.0) return
            val gained = if (storedKwh != null && loadWatts != null && loadWatts > watts + 80.0) {
                val after = (storedKwh * 1000.0) / (loadWatts - watts)
                (after - (currentHours ?: 0.0)).coerceAtLeast(0.0)
            } else 0.0
            shedList += LoadShedCandidate(entityId, name, domain, watts, gained, call)
        }

        // Active house climates
        entities.values.filter {
            it.domain == "climate" && it.available && it.state != "off" &&
                !EntityResolver.isEvEntity(config, it.id)
        }.forEach { cl ->
            val est = if (cl.id == ec.poolHeater) 3200.0 else 1400.0
            addCandidate(
                cl.id,
                cl.name,
                "climate",
                est,
                ServiceCallSpec("climate", "set_hvac_mode", cl.id, buildJsonObject { put("hvac_mode", "off") }),
            )
        }

        // Pool pump
        ec.poolPump.takeIf { it.isNotBlank() }?.let { entities[it] }?.takeIf { it.available && it.on }?.let { p ->
            addCandidate(p.id, p.name, p.domain, 1100.0, ServiceCallSpec(p.domain, "turn_off", p.id))
        }

        // Active EV charger switches / high-draw switches (dryer, heater, spa, ev_charger)
        entities.values.filter {
            it.domain == "switch" && it.available && it.on && it.id != ec.poolPump &&
                listOf("charger", "ev_", "heater", "dryer", "spa", "pool", "towel", "underfloor").any { kw ->
                    kw in it.id.lowercase() || kw in it.name.lowercase()
                }
        }.forEach { sw ->
            val est = when {
                "charger" in sw.id.lowercase() || "ev_" in sw.id.lowercase() -> 7000.0
                "dryer" in sw.id.lowercase() || "spa" in sw.id.lowercase() -> 2400.0
                "heater" in sw.id.lowercase() || "underfloor" in sw.id.lowercase() -> 1800.0
                else -> 600.0
            }
            addCandidate(sw.id, sw.name, "switch", est, ServiceCallSpec("switch", "turn_off", sw.id))
        }

        val sortedShed = shedList.distinctBy { it.entityId }.sortedByDescending { it.estimatedWatts }
        val totalShedW = sortedShed.sumOf { it.estimatedWatts }
        val afterAllHours = if (storedKwh != null && loadWatts != null && totalShedW > 0.0) {
            val residual = (loadWatts - totalShedW).coerceAtLeast(250.0)
            (storedKwh * 1000.0) / residual
        } else currentHours

        return StormSurvivalStatus(
            gridOutageDetected = gridDownSensor,
            modeArmed = modeArmed,
            batterySocPct = soc,
            storedKwh = storedKwh,
            currentLoadWatts = loadWatts,
            survivalHours = currentHours,
            loadShedCandidates = sortedShed,
            totalSheddableWatts = totalShedW,
            survivalHoursAfterShed = afterAllHours,
        )
    }

    fun formatDurationHours(hours: Double): String {
        val totalMin = (hours.coerceAtLeast(0.0) * 60.0).roundToInt()
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h >= 24 -> "${h / 24}d ${h % 24}h"
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    fun defaultDurationMinutes(kind: String): Int = when (kind) {
        KIND_NAP -> 90
        KIND_HOSTING -> 240
        KIND_SICK_DAY -> 360
        KIND_STORM_OUTAGE -> 0 // manual until grid returns
        KIND_FOCUS_CALL -> 60
        else -> 120
    }

    private fun entitiesInArea(entities: Map<String, Entity>, areaOf: Map<String, String>, areaId: String): List<Entity> =
        if (areaId.isBlank()) emptyList() else entities.values.filter { areaOf[it.id] == areaId }

    private fun readWatts(e: Entity?): Double? {
        if (e == null || !e.available) return null
        val v = e.state.toDoubleOrNull() ?: return null
        val u = e.str("unit_of_measurement")?.trim()?.lowercase().orEmpty()
        return if (u == "kw") abs(v) * 1000.0 else abs(v)
    }
}
