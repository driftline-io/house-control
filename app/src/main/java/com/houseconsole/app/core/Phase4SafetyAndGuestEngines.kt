package com.houseconsole.app.core

import android.content.SharedPreferences
import com.houseconsole.app.assistant.HabitEvent
import com.houseconsole.app.assistant.HabitState
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

object ApplianceAnomalyEngine {

    data class HealthAnomaly(
        val id: String,
        val entityId: String,
        val title: String,
        val detail: String,
        val severity: String, // "warn" | "info"
        val category: String, // "hvac" | "appliance" | "standby"
    )

    private val CONTINUOUS_OK = listOf("fridge", "freezer", "server", "nas", "router", "modem", "rack", "aquarium", "fish", "ups")
    private val INFRA_TOKENS = setOf(
        "solar", "pv", "pv1", "pv2", "inverter", "string", "array", "battery", "grid",
        "export", "import", "ev", "charger", "poe", "circuit", "phase", "mains",
        // Solar/ESS brands, gateways & static nameplate spec sensors (e.g. Sigenergy / Sigen Plant ESS rated charging power)
        "sigen", "sigenergy", "plant", "ess", "bms", "pcs", "hybrid", "mppt",
        "enphase", "fronius", "solaredge", "sungrow", "goodwe", "huawei", "powerwall", "byd",
        "growatt", "foxess", "victron", "rated", "max", "maximum", "min", "minimum",
        "nominal", "limit", "capacity", "apparent", "reactive", "backup", "gateway", "ct",
    )
    private val INFRA_PHRASES = listOf(
        "house_load", "house load", "home_load", "home load", "total_load",
        "wall_connector", "room_power", "room power",
        "active power", "active_power", "charging power", "discharging power",
        "rated power", "maximum power", "max power", "power factor",
    )
    private val HIGH_DRAW_APPLIANCE_HINTS = listOf(
        "heater", "oven", "cooktop", "induction", "dryer", "pool", "spa", "water_heater", "kiln", "sauna",
    )

    private fun isNonAppliancePower(config: AppConfig, e: Entity, areaOf: Map<String, String> = emptyMap()): Boolean {
        val ec = config.entities
        val infraIds = buildSet {
            add(ec.pvPower); add(ec.pv1Power); add(ec.pv2Power)
            add(ec.loadPower); add(ec.batteryPower); add(ec.gridImportPower)
            add(ec.gridExportPower); add(ec.evPower)
            ec.resolvedEvs().forEach { add(it.power) }
        }
        if (e.id in infraIds) return true
        val aid = areaOf[e.id]
        if (!aid.isNullOrBlank() && e.id == "sensor.${aid}_power") return true
        val lowId = "${e.id} ${e.name}".lowercase()
        if (CONTINUOUS_OK.any { it in lowId } || INFRA_PHRASES.any { it in lowId }) return true
        val tokens = lowId.split(Regex("[^a-z0-9]+"))
        if (tokens.any { it in INFRA_TOKENS }) return true
        // Skip bare whole-room aggregate sensors (e.g. sensor.kitchen_power / "Patio Power") without an appliance noun
        val roomAggregate = Regex("^sensor\\.(living|living_room|kitchen|study|office|bedroom|main_bedroom|master_bedroom|kids_room|nursery|patio|garage|dining|hallway|lounge|bathroom|ensuite|laundry)(_room)?_power$")
        return roomAggregate.matches(e.id.lowercase())
    }

    fun detect(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<HealthAnomaly> {
        val out = mutableListOf<HealthAnomaly>()
        val nowSec = nowMs / 1000.0

        // 1. HVAC thermal drift / struggling compressor check
        for (e in entities.values) {
            if (e.domain != "climate" || !e.available) continue
            if (EntityResolver.isEvEntity(config, e.id) || e.id == config.entities.poolHeater) continue
            val action = e.str("hvac_action")?.lowercase().orEmpty()
            val cur = e.double("current_temperature") ?: continue
            val tgt = e.double("temperature") ?: continue
            val runtimeSec = if (e.lastChanged > 1_000_000.0) (nowSec - e.lastChanged).coerceAtLeast(0.0) else 0.0
            val strugglingCool = action == "cooling" && (cur - tgt) >= 2.2 && runtimeSec >= 5400.0
            val strugglingHeat = action == "heating" && (tgt - cur) >= 2.2 && runtimeSec >= 5400.0
            if (strugglingCool || strugglingHeat) {
                val mins = (runtimeSec / 60.0).roundToInt()
                out += HealthAnomaly(
                    id = "anom_hvac_${e.id}",
                    entityId = e.id,
                    title = "${e.name} ${if (strugglingCool) "cooling slowly" else "heating slowly"}",
                    detail = "${String.format(Locale.US, "%.1f", cur)}° vs ${String.format(Locale.US, "%.1f", tgt)}° target after ${mins}m — check filters or open doors",
                    severity = "warn",
                    category = "hvac",
                )
            }
        }

        // 2. Runaway continuous high-watt smart plug detection (> 100W for > 4h on non-always-on gear)
        for (e in entities.values) {
            if (e.domain != "sensor" || !e.available) continue
            val dc = e.str("device_class")?.lowercase()
            val unit = e.str("unit_of_measurement")?.lowercase().orEmpty()
            if (dc != "power" && unit != "w") continue
            if (isNonAppliancePower(config, e)) continue
            val watts = e.state.toDoubleOrNull()?.let { if (unit == "kw") it * 1000.0 else it } ?: continue
            val lowId = "${e.id} ${e.name}".lowercase()
            if (watts > 9500.0 && HIGH_DRAW_APPLIANCE_HINTS.none { it in lowId }) continue
            val runSec = if (e.lastChanged > 1_000_000.0) (nowSec - e.lastChanged).coerceAtLeast(0.0) else 0.0
            if (watts >= 120.0 && runSec >= 4 * 3600.0) {
                out += HealthAnomaly(
                    id = "anom_plug_${e.id}",
                    entityId = e.id,
                    title = "${e.name} drawing ${watts.roundToInt()}W continuously",
                    detail = "Active for ${(runSec / 3600.0).roundToInt()}h — verify heater/pump isn't stuck on",
                    severity = "warn",
                    category = "appliance",
                )
            }
        }

        // 3. Overnight phantom load spike (01:00..05:00 > 900W with lights off)
        val hour = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId).hour
        val totalKw = EnergyNow(entities, config).loadKw
        val lightsOn = entities.values.count { it.domain == "light" && it.on }
        if (hour in 1..4 && totalKw != null && totalKw >= 1.1 && lightsOn == 0) {
            out += HealthAnomaly(
                id = "anom_overnight_base",
                entityId = config.entities.loadPower.ifBlank { "sensor.house_load" },
                title = "High overnight baseload (${String.format(Locale.US, "%.2f", totalKw)} kW)",
                detail = "Unusual night draw with all lights off — check pool, EV, or standby heaters",
                severity = "info",
                category = "standby",
            )
        }

        return out.take(5)
    }
}

/* ========================================================================== */
/* 5. ZERO-YAML CIRCADIAN SUN-MIRROR + "HOUSE TUCK-IN" BEDTIME SWEEP          */
/* ========================================================================== */

object CircadianTuckInEngine {

    data class TuckInPlan(
        val summary: String,
        val steps: List<String>,
        val calls: List<ServiceCallSpec>,
    )

    private val BEDROOM_HINTS = listOf("bed", "master", "suite", "kids", "nursery", "guest", "sleep")

    fun buildTuckInPlan(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): TuckInPlan {
        val areaNames = areas.associate { it.id to it.name }
        val calls = mutableListOf<ServiceCallSpec>()
        val steps = mutableListOf<String>()

        // 1. Close open blinds/shades
        val openCovers = entities.values.filter { e ->
            e.domain == "cover" && e.available && !EntityResolver.isEvEntity(config, e.id) &&
                e.state in setOf("open", "opening")
        }
        if (openCovers.isNotEmpty()) {
            openCovers.forEach { calls += ServiceCallSpec("cover", "close_cover", it.id) }
            steps += "Close ${openCovers.size} blind${if (openCovers.size == 1) "" else "s"}"
        }

        // 2. Bedroom lights -> warm 2200K 20% nightglow if on; common lights -> turn off
        val lit = entities.values.filter { it.domain == "light" && it.available && it.on && it.attrs["entity_id"] == null }
        val bedLights = lit.filter { l ->
            val roomName = areaOf[l.id]?.let { areaNames[it] }.orEmpty()
            val hay = "${l.name} ${l.id} $roomName".lowercase()
            BEDROOM_HINTS.any { it in hay }
        }
        val commonLights = lit.filterNot { it in bedLights }
        if (bedLights.isNotEmpty()) {
            bedLights.forEach { l ->
                calls += ServiceCallSpec(
                    "light",
                    "turn_on",
                    l.id,
                    buildJsonObject {
                        put("brightness_pct", 20)
                        put("color_temp_kelvin", 2200)
                    },
                )
            }
            steps += "Soften ${bedLights.size} bedroom light${if (bedLights.size == 1) "" else "s"} to 2200K amber"
        }
        if (commonLights.isNotEmpty()) {
            commonLights.forEach { calls += ServiceCallSpec("light", "turn_off", it.id) }
            steps += "Turn off ${commonLights.size} living/common light${if (commonLights.size == 1) "" else "s"}"
        }

        // 3. Lock unlocked exterior doors
        val unlocked = entities.values.filter {
            it.domain == "lock" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.state != "locked"
        }
        if (unlocked.isNotEmpty()) {
            unlocked.forEach { calls += ServiceCallSpec("lock", "lock", it.id) }
            steps += "Lock ${unlocked.joinToString(", ") { it.name }}"
        }

        val summary = if (steps.isEmpty()) "Everything is already tucked in for night" else steps.joinToString(" → ")
        return TuckInPlan(summary = summary, steps = steps, calls = calls)
    }
}

/* ========================================================================== */
/* 6. EPHEMERAL SCOPED GUEST PASS                                            */
/* ========================================================================== */

object GuestPassEngine {

    private val SENSITIVE_GUEST_DOMAINS = setOf("lock", "alarm_control_panel", "siren", "camera")

    fun createScopedGuestPolicy(
        userId: String,
        displayName: String,
        allowedAreaIds: List<String>,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        allowLights: Boolean = true,
        allowClimate: Boolean = true,
        allowCovers: Boolean = false,
        durationHours: Int = 24,
        nowMs: Long = System.currentTimeMillis(),
    ): UserAccessPolicy {
        val allowedDomains = buildSet {
            if (allowLights) add("light")
            if (allowClimate) { add("climate"); add("fan") }
            if (allowCovers) add("cover")
            add("media_player")
        }
        val allowMap = linkedMapOf<String, List<String>>()
        for (aid in allowedAreaIds) {
            val ids = entities.values
                .filter { areaOf[it.id] == aid && it.domain in allowedDomains && it.domain !in SENSITIVE_GUEST_DOMAINS }
                .map { it.id }
            allowMap[aid] = ids
        }
        val tabs = listOf(com.houseconsole.core.ha.SpaceMigration.SPACE_ROOMS)
        val subViews = buildList {
            add(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_ROOMS)
            if (allowLights) add(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_LIGHTS)
            if (allowClimate) add(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_CLIMATE)
            if (allowCovers) add(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_COVERS)
        }
        val hrs = durationHours.coerceIn(1, 336)
        return UserAccessPolicy(
            userId = userId.trim(),
            displayName = displayName.ifBlank { "Guest Pass" },
            enabled = true,
            allowedTabs = tabs,
            allowedAreaIds = allowedAreaIds.distinct(),
            allowedEntitiesByArea = allowMap,
            uiMode = AppConfig.UI_MODE_SIMPLE,
            hideExactGps = true,
            expiresAtMs = nowMs + hrs * 3_600_000L,
            schemaVersion = 2,
            allowedSubViews = subViews,
        )
    }

    fun withPolicyReplaced(existing: List<UserAccessPolicy>, policy: UserAccessPolicy): List<UserAccessPolicy> {
        val kept = existing.filterNot {
            (policy.userId.isNotBlank() && it.userId == policy.userId) ||
                it.displayName.equals(policy.displayName, ignoreCase = true)
        }
        return kept + policy
    }
}
