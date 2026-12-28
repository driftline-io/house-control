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
        val shedAt = limit * config.shedThresholdPct.coerceIn(50, 100) / 100.0
        val restoreAt = limit * config.restoreThresholdPct.coerceIn(30, config.shedThresholdPct - 5) / 100.0
        val holds = currentHolds.toMutableMap()
        val cmds = mutableListOf<ShedCommand>()
        val logs = mutableListOf<ShedJournalEntry>()

        if (gridImportW >= shedAt) {
            val nextVictim = config.priorityEntityIds.firstOrNull { id ->
                id !in holds && (onByEntity[id] == true || (modeByEntity[id] != null && modeByEntity[id] != "off"))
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
        for (rule in rules.filter { it.enabled }) {
            val openLongEnough = rule.contactEntityIds.any { cid ->
                val since = contactOpenSinceMs[cid]
                since != null && (nowMs - since) >= rule.delaySec.coerceAtLeast(10) * 1000L
            }
            val anyOpen = rule.contactEntityIds.any { contactOpenSinceMs[it] != null }
            for (hvac in rule.climateEntityIds) {
                val existing = holds[hvac]
                if (openLongEnough && existing == null) {
                    val mode = modeByEntity[hvac].orEmpty()
                    if (mode.isNotBlank() && mode != "off") {
                        val reason = "Window open in ${rule.areaName}"
                        holds[hvac] = ShedHold(hvac, "window", mode, tempByEntity[hvac], nowMs)
                        cmds += ShedCommand(hvac, restore = false, targetMode = "off", reason = reason)
                        logs += ShedJournalEntry(nowMs, hvac, "window_hold", reason)
                    }
                } else if (!anyOpen && existing?.reason == "window") {
                    holds.remove(hvac)
                    val reason = "Window closed in ${rule.areaName} — restoring"
                    cmds += ShedCommand(hvac, restore = true, targetMode = existing.previousMode.ifBlank { null }, targetTempC = existing.previousTempC, reason = reason)
                    logs += ShedJournalEntry(nowMs, hvac, "window_restore", reason)
                }
            }
        }
        return holds to (cmds to logs)
    }
}
