package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Clean-room pure-Kotlin reading freshness, metered-plug tap guard,
 * active load-shedding, and per-room open-window HVAC hold engines.
 */
object CoreEnergyProtection {
    const val DEFAULT_FRESHNESS_METER_MS = 120_000L
    const val DEFAULT_FRESHNESS_SLOW_MS = 600_000L
    const val MAX_FRESHNESS_BUDGET_MS = 1_800_000L
    const val CADENCE_MULTIPLIER = 2.5

    // -----------------------------------------------------------------------
    // 1.3 Adaptive Reading Freshness & Metered-Plug Tap Guard
    // -----------------------------------------------------------------------

    fun resolveFreshnessBudgetMs(
        observedCadenceMs: Long? = null,
        declaredCadenceMs: Long? = null,
        isDedicatedMeter: Boolean = false,
    ): Long {
        val base = observedCadenceMs?.takeIf { it > 0L } ?: declaredCadenceMs?.takeIf { it > 0L }
            ?: return if (isDedicatedMeter) DEFAULT_FRESHNESS_METER_MS else DEFAULT_FRESHNESS_SLOW_MS
        return (base * CADENCE_MULTIPLIER).toLong().coerceIn(DEFAULT_FRESHNESS_METER_MS, MAX_FRESHNESS_BUDGET_MS)
    }

    fun isReadingStale(lastUpdatedMs: Long, nowMs: Long, budgetMs: Long): Boolean =
        lastUpdatedMs <= 0L || (nowMs - lastUpdatedMs) > max(DEFAULT_FRESHNESS_METER_MS, budgetMs)

    fun isMeteredPowerPlug(domain: String, deviceClass: String?, hasPowerReading: Boolean, name: String): Boolean {
        if (!domain.equals("switch", ignoreCase = true)) return false
        val dc = deviceClass?.lowercase().orEmpty()
        val low = name.lowercase()
        return hasPowerReading || (dc == "outlet" && ("power" in low || "plug" in low || "meter" in low))
    }

    // -----------------------------------------------------------------------
    // 3.2 Active Load-Shedding & Per-Room Open-Window HVAC Holds
    // -----------------------------------------------------------------------

    @Serializable
    data class LoadSheddingConfig(
        val enabled: Boolean = false,
        val subscribedPowerW: Double = 12_000.0,
        val shedThresholdPct: Int = 90,
        val restoreThresholdPct: Int = 78,
        val priorityEntityIds: List<String> = emptyList(),
    )

    @Serializable
    data class OpenWindowRule(
        val areaId: String,
        val areaName: String,
        val contactEntityIds: List<String>,
        val climateEntityIds: List<String>,
        val delaySec: Int = 120,
        val enabled: Boolean = true,
    )

    @Serializable
    data class ShedHold(
        val entityId: String,
        val reason: String,
        val previousMode: String = "",
        val previousTempC: Double? = null,
        val heldSinceMs: Long = 0L,
    )

    @Serializable
    data class ShedJournalEntry(
        val tsMs: Long,
        val entityId: String,
        val action: String,
        val reason: String,
    )

    data class ShedCommand(
        val entityId: String,
        val restore: Boolean,
        val targetMode: String? = null,
        val targetTempC: Double? = null,
        val reason: String,
    )

    fun evaluateLoadShedding(
        config: LoadSheddingConfig,
        gridImportW: Double?,
        nowMs: Long,
        currentHolds: Map<String, ShedHold>,
        modeByEntity: Map<String, String>,
        tempByEntity: Map<String, Double?>,
        onByEntity: Map<String, Boolean>,
    ): Pair<Map<String, ShedHold>, Pair<List<ShedCommand>, List<ShedJournalEntry>>> {
        if (!config.enabled || gridImportW == null || !gridImportW.isFinite()) {
            return currentHolds to (emptyList<ShedCommand>() to emptyList())
        }
        val limit = config.subscribedPowerW.coerceAtLeast(1000.0)
        val shedPct = config.shedThresholdPct.coerceIn(50, 100)
        val shedAt = limit * shedPct / 100.0
        val restoreAt = limit * config.restoreThresholdPct.coerceIn(30, shedPct - 5) / 100.0
        val holds = currentHolds.toMutableMap()
        val cmds = mutableListOf<ShedCommand>()
        val logs = mutableListOf<ShedJournalEntry>()

        if (gridImportW >= shedAt) {
            val nextVictim = config.priorityEntityIds.firstOrNull { id ->
                val mode = modeByEntity[id]?.trim()?.lowercase().orEmpty()
                id !in holds && (onByEntity[id] == true || (mode.isNotEmpty() && mode !in setOf("off", "unavailable", "unknown")))
            }
            if (nextVictim != null) {
                val reason = "Grid ${gridImportW.roundToInt()} W ≥ ${shedAt.roundToInt()} W limit"
                holds[nextVictim] = ShedHold(nextVictim, "shed", modeByEntity[nextVictim].orEmpty(), tempByEntity[nextVictim], nowMs)
                cmds += ShedCommand(nextVictim, restore = false, targetMode = "off", reason = reason)
                logs += ShedJournalEntry(nowMs, nextVictim, "shed", reason)
            }
        } else if (gridImportW <= restoreAt) {
            val nextRestore = config.priorityEntityIds.reversed().firstOrNull { holds[it]?.reason == "shed" }
            if (nextRestore != null) {
                val h = holds.remove(nextRestore)!!
                val reason = "Headroom restored (${gridImportW.roundToInt()} W ≤ ${restoreAt.roundToInt()} W)"
                cmds += ShedCommand(nextRestore, restore = true, targetMode = h.previousMode.ifBlank { null }, targetTempC = h.previousTempC, reason = reason)
                logs += ShedJournalEntry(nowMs, nextRestore, "restore", reason)
            }
        }
        return holds to (cmds to logs)
    }

    fun evaluateOpenWindowHolds(
        rules: List<OpenWindowRule>,
        contactOpenSinceMs: Map<String, Long>,
        nowMs: Long,
        currentHolds: Map<String, ShedHold>,
        modeByEntity: Map<String, String>,
        tempByEntity: Map<String, Double?>,
    ): Pair<Map<String, ShedHold>, Pair<List<ShedCommand>, List<ShedJournalEntry>>> {
        val holds = currentHolds.toMutableMap()
        val cmds = mutableListOf<ShedCommand>()
        val logs = mutableListOf<ShedJournalEntry>()
        // Aggregate contact states per HVAC entity across all enabled rules to avoid oscillation.
        data class Agg(var openLong: Boolean = false, var anyOpen: Boolean = false, var label: String = "")
        val perHvac = LinkedHashMap<String, Agg>()
        for (rule in rules.filter { it.enabled }) {
            val openLongEnough = rule.contactEntityIds.any { cid ->
                val since = contactOpenSinceMs[cid]
                since != null && (nowMs - since) >= rule.delaySec.coerceAtLeast(10) * 1000L
            }
            val anyOpen = rule.contactEntityIds.any { contactOpenSinceMs[it] != null }
            for (hvac in rule.climateEntityIds) {
                val a = perHvac.getOrPut(hvac) { Agg(label = rule.areaName) }
                a.openLong = a.openLong || openLongEnough
                a.anyOpen = a.anyOpen || anyOpen
                if (openLongEnough && rule.areaName.isNotBlank()) a.label = rule.areaName
            }
        }
        for ((hvac, a) in perHvac) {
            val existing = holds[hvac]
            if (a.openLong && existing == null) {
                val mode = modeByEntity[hvac]?.trim()?.lowercase().orEmpty()
                if (mode.isNotEmpty() && mode !in setOf("off", "unavailable", "unknown")) {
                    val reason = "Window open in ${a.label}"
                    holds[hvac] = ShedHold(hvac, "window", mode, tempByEntity[hvac], nowMs)
                    cmds += ShedCommand(hvac, restore = false, targetMode = "off", reason = reason)
                    logs += ShedJournalEntry(nowMs, hvac, "window_hold", reason)
                }
            } else if (!a.anyOpen && existing?.reason == "window") {
                holds.remove(hvac)
                val reason = "Window closed in ${a.label} — restoring"
                cmds += ShedCommand(hvac, restore = true, targetMode = existing.previousMode.ifBlank { null }, targetTempC = existing.previousTempC, reason = reason)
                logs += ShedJournalEntry(nowMs, hvac, "window_restore", reason)
            }
        }
        return holds to (cmds to logs)
    }

    /** Snake_case HA Brain wire serializers and parsers for Energy Arbiter, PV Health & Load Shedding. */
    fun arbiterConfigToHaJson(cfg: CoreEnergyArbiterAndPvHealth.ArbiterConfig): kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            put("enabled", kotlinx.serialization.json.JsonPrimitive(cfg.enabled))
            put("priority_order", kotlinx.serialization.json.JsonArray(cfg.priorityOrder.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("loads", kotlinx.serialization.json.JsonArray(cfg.loads.map { l ->
                kotlinx.serialization.json.buildJsonObject {
                    put("entity_id", kotlinx.serialization.json.JsonPrimitive(l.entityId))
                    put("name", kotlinx.serialization.json.JsonPrimitive(l.name))
                    put("enabled", kotlinx.serialization.json.JsonPrimitive(l.enabled))
                    put("nominal_watts", kotlinx.serialization.json.JsonPrimitive(l.nominalWatts))
                    put("tolerated_import_w", kotlinx.serialization.json.JsonPrimitive(l.toleratedImportW))
                    put("min_run_sec", kotlinx.serialization.json.JsonPrimitive(l.minRunSec))
                    put("min_rest_sec", kotlinx.serialization.json.JsonPrimitive(l.minRestSec))
                }
            }))
            put("engage_margin_w", kotlinx.serialization.json.JsonPrimitive(cfg.engageMarginW))
            put("engage_hold_sec", kotlinx.serialization.json.JsonPrimitive(cfg.engageHoldSec))
            put("release_hold_sec", kotlinx.serialization.json.JsonPrimitive(cfg.releaseHoldSec))
            put("smoothing_sec", kotlinx.serialization.json.JsonPrimitive(cfg.smoothingSec))
            put("meter_stale_sec", kotlinx.serialization.json.JsonPrimitive(cfg.meterStaleSec))
            put("manual_override_sec", kotlinx.serialization.json.JsonPrimitive(cfg.manualOverrideSec))
        }

    fun loadSheddingConfigToHaJson(cfg: LoadSheddingConfig): kotlinx.serialization.json.JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            put("enabled", kotlinx.serialization.json.JsonPrimitive(cfg.enabled))
            put("subscribed_power_w", kotlinx.serialization.json.JsonPrimitive(cfg.subscribedPowerW))
            put("shed_threshold_pct", kotlinx.serialization.json.JsonPrimitive(cfg.shedThresholdPct))
            put("restore_threshold_pct", kotlinx.serialization.json.JsonPrimitive(cfg.restoreThresholdPct))
            put("priority_entity_ids", kotlinx.serialization.json.JsonArray(cfg.priorityEntityIds.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }

    private fun num(obj: kotlinx.serialization.json.JsonObject, k1: String, k2: String = k1): Double? =
        ((obj[k1] ?: obj[k2]) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun str(obj: kotlinx.serialization.json.JsonObject, k1: String, k2: String = k1): String? =
        ((obj[k1] ?: obj[k2]) as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" }

    fun parsePvHealthFromHa(el: kotlinx.serialization.json.JsonElement?): Pair<List<CoreEnergyArbiterAndPvHealth.PvDailyRatio>, String?> {
        val obj = el as? kotlinx.serialization.json.JsonObject ?: return emptyList<CoreEnergyArbiterAndPvHealth.PvDailyRatio>() to null
        val arr = obj["daily_ratios"] as? kotlinx.serialization.json.JsonArray
        val ratios = arr?.mapNotNull { row ->
            val ro = row as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val date = str(ro, "date_iso", "dateIso")?.takeIf { it.length >= 10 } ?: return@mapNotNull null
            val ratio = num(ro, "ratio") ?: return@mapNotNull null
            CoreEnergyArbiterAndPvHealth.PvDailyRatio(
                dateIso = date,
                ratio = ratio,
                qualifyingHours = num(ro, "qualifying_hours", "qualifyingHours")?.toInt() ?: 0,
                totalProductionWh = num(ro, "total_production_wh", "totalProductionWh") ?: 0.0,
            )
        }.orEmpty()
        val resetDate = (obj["state"] as? kotlinx.serialization.json.JsonObject)?.let { str(it, "capacity_reset_date", "capacityResetDate") }
        return ratios to resetDate
    }

    fun parseLoadSheddingFromHa(el: kotlinx.serialization.json.JsonElement?): Triple<LoadSheddingConfig?, Map<String, ShedHold>, List<ShedJournalEntry>> {
        val obj = el as? kotlinx.serialization.json.JsonObject ?: return Triple(null, emptyMap(), emptyList())
        val cfgObj = obj["config"] as? kotlinx.serialization.json.JsonObject
        val cfg = cfgObj?.let {
            LoadSheddingConfig(
                enabled = ((it["enabled"]) as? kotlinx.serialization.json.JsonPrimitive)?.content == "true",
                subscribedPowerW = num(it, "subscribed_power_w", "subscribedPowerW") ?: 12_000.0,
                shedThresholdPct = num(it, "shed_threshold_pct", "shedThresholdPct")?.toInt() ?: 90,
                restoreThresholdPct = num(it, "restore_threshold_pct", "restoreThresholdPct")?.toInt() ?: 78,
                priorityEntityIds = ((it["priority_entity_ids"] ?: it["priorityEntityIds"]) as? kotlinx.serialization.json.JsonArray)
                    ?.mapNotNull { e -> (e as? kotlinx.serialization.json.JsonPrimitive)?.content }?.filter { e -> '.' in e }.orEmpty(),
            )
        }
        val holds = (obj["holds"] as? kotlinx.serialization.json.JsonObject)?.entries?.mapNotNull { (k, v) ->
            val ho = v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            k to ShedHold(k, str(ho, "reason").orEmpty(), str(ho, "previous_mode", "previousMode").orEmpty(), num(ho, "previous_temp_c", "previousTempC"), num(ho, "held_since_ms", "heldSinceMs")?.toLong() ?: 0L)
        }?.toMap().orEmpty()
        val journal = (obj["journal"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { e ->
            val jo = e as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            ShedJournalEntry(num(jo, "ts_ms", "tsMs")?.toLong() ?: 0L, str(jo, "entity_id", "entityId").orEmpty(), str(jo, "action").orEmpty(), str(jo, "reason").orEmpty())
        }.orEmpty()
        return Triple(cfg, holds, journal)
    }

    fun parseArbiterConfigFromHa(el: kotlinx.serialization.json.JsonElement?): CoreEnergyArbiterAndPvHealth.ArbiterConfig? {
        val obj = (el as? kotlinx.serialization.json.JsonObject)?.get("config") as? kotlinx.serialization.json.JsonObject ?: return null
        val loads = (obj["loads"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { row ->
            val lo = row as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val eid = str(lo, "entity_id", "entityId")?.takeIf { '.' in it } ?: return@mapNotNull null
            CoreEnergyArbiterAndPvHealth.ArbiterLoadConfig(
                entityId = eid,
                name = str(lo, "name").orEmpty().ifBlank { eid },
                enabled = ((lo["enabled"]) as? kotlinx.serialization.json.JsonPrimitive)?.content != "false",
                nominalWatts = num(lo, "nominal_watts", "nominalWatts") ?: 1000.0,
                toleratedImportW = num(lo, "tolerated_import_w", "toleratedImportW") ?: 0.0,
                minRunSec = num(lo, "min_run_sec", "minRunSec")?.toInt() ?: 300,
                minRestSec = num(lo, "min_rest_sec", "minRestSec")?.toInt() ?: 300,
            )
        }.orEmpty()
        val order = ((obj["priority_order"] ?: obj["priorityOrder"]) as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty()
        return CoreEnergyArbiterAndPvHealth.ArbiterConfig(
            enabled = ((obj["enabled"]) as? kotlinx.serialization.json.JsonPrimitive)?.content == "true",
            priorityOrder = order,
            loads = loads,
            engageMarginW = num(obj, "engage_margin_w", "engageMarginW") ?: 100.0,
            engageHoldSec = num(obj, "engage_hold_sec", "engageHoldSec")?.toInt() ?: 120,
            releaseHoldSec = num(obj, "release_hold_sec", "releaseHoldSec")?.toInt() ?: 600,
            smoothingSec = num(obj, "smoothing_sec", "smoothingSec")?.toInt() ?: 60,
            meterStaleSec = num(obj, "meter_stale_sec", "meterStaleSec")?.toInt() ?: 300,
            manualOverrideSec = num(obj, "manual_override_sec", "manualOverrideSec")?.toInt() ?: 7200,
        )
    }

    fun parseComfortProfilesFromHa(el: kotlinx.serialization.json.JsonElement?): List<CoreReliabilityAndRules.ComfortProfile> {
        val arr = el as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return arr.mapNotNull { row ->
            val po = row as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val id = str(po, "id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val targets = (po["targets"] as? kotlinx.serialization.json.JsonObject)?.entries?.mapNotNull { (k, v) ->
                val to = v as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val mode = str(to, "hvac_mode", "hvacMode") ?: return@mapNotNull null
                val tc = num(to, "target_temp_c", "targetTempC") ?: return@mapNotNull null
                k to CoreReliabilityAndRules.ComfortZoneTarget(mode, tc, str(to, "fan_mode", "fanMode"))
            }?.toMap().orEmpty()
            CoreReliabilityAndRules.ComfortProfile(
                id = id,
                name = str(po, "name").orEmpty().ifBlank { id },
                colorHex = str(po, "color_hex", "colorHex").orEmpty().ifBlank { "#16A34A" },
                icon = str(po, "icon").orEmpty().ifBlank { "home" },
                targets = targets,
            )
        }
    }
}
