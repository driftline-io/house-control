package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.BatteryArbitrageSummary
import com.houseconsole.core.ha.BatteryPlanMode
import com.houseconsole.core.ha.CoreEnergyInsights
import com.houseconsole.core.ha.DayEnergyCostSummary
import com.houseconsole.core.ha.FuseHeadroomSnapshot
import com.houseconsole.core.ha.GoodMomentEvaluation
import com.houseconsole.core.ha.MeterSeriesState
import com.houseconsole.core.ha.PhaseLoadReading
import com.houseconsole.core.ha.SpotPriceSlot
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Synced configuration & runtime detector for clean-room Fusewatch-inspired features (#1–#4):
 *  - #1 Per-phase amperage bars & main-fuse headroom + 5m staleness guard
 *  - #2 Dynamic wholesale spot pricing (Today + Tomorrow + debounced Good Moment triggers)
 *  - #3 Gap-safe cumulative meter ledger + `approximate` badge + Gas meter support
 *  - #4 Battery arbitrage mode plan & carried-over charge value separation
 */
@Serializable
data class EnergyWatchConfig(
    val enabled: Boolean = true,
    val mainFuseAmps: Double = 25.0,
    val limitAmps: Double? = null,
    val phaseCurrentEntities: List<String> = emptyList(),
    val phasePowerEntities: List<String> = emptyList(),
    val spotPriceEntity: String = "",
    val feedInPriceEntity: String = "",
    val cheapThresholdPerKwh: Double = 0.14,
    val carChargeThresholdPerKwh: Double = 0.10,
    val gasMeterEntity: String = "",
    val gasPricePerUnit: Double = 0.0,
    val batteryModeEntity: String = "",
    val carriedOverValue: Double? = null,
)

data class ResolvedEnergyWatchState(
    val fuseSnapshot: FuseHeadroomSnapshot? = null,
    val spotSlots: List<SpotPriceSlot> = emptyList(),
    val goodMoment: GoodMomentEvaluation? = null,
    val dayCostSummary: DayEnergyCostSummary? = null,
    val gasUsedToday: Double? = null,
    val gasCostToday: Double? = null,
    val batteryArbitrage: BatteryArbitrageSummary? = null,
    val detectedPhaseCount: Int = 0,
    val detectedSpotEntity: String = "",
    val detectedGasEntity: String = "",
    val detectedBatteryModeEntity: String = "",
)

object EnergyWatchDetector {
    private val ledgerLock = Any()
    private val meters = LinkedHashMap<String, MeterSeriesState>()
    private var prevGood = false
    private var prevAvail = true

    fun autoDetect(current: EnergyWatchConfig, entities: Map<String, Entity>): EnergyWatchConfig {
        val phaseAmps = if (current.phaseCurrentEntities.isNotEmpty()) current.phaseCurrentEntities else detectPhaseEntities(entities, "current")
        val phaseWatts = if (current.phasePowerEntities.isNotEmpty()) current.phasePowerEntities else detectPhaseEntities(entities, "power")
        val spotId = current.spotPriceEntity.ifBlank { detectSpotEntity(entities).orEmpty() }
        val gasId = current.gasMeterEntity.ifBlank { detectGasEntity(entities).orEmpty() }
        val modeId = current.batteryModeEntity.ifBlank { detectBatteryModeEntity(entities).orEmpty() }
        return current.copy(
            phaseCurrentEntities = phaseAmps,
            phasePowerEntities = phaseWatts,
            spotPriceEntity = spotId,
            gasMeterEntity = gasId,
            batteryModeEntity = modeId,
        )
    }

    fun evaluateAll(
        config: AppConfig,
        entities: Map<String, Entity>,
        zone: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis(),
    ): ResolvedEnergyWatchState {
        val ec = config.entities
        val ew = autoDetect(ec.energyWatch, entities)
        if (!ew.enabled) return ResolvedEnergyWatchState()
        val nowSec = nowMs / 1000L

        // #1 Per-phase headroom
        val phaseReadings = buildPhaseReadings(ew, entities)
        val newestPhaseTs = listOf(ew.phaseCurrentEntities, ew.phasePowerEntities)
            .flatten()
            .mapNotNull { entities[it]?.takeIf { e -> e.available && e.state.toDoubleOrNull() != null } }
            .maxOfOrNull { if (it.lastChanged > 0.0) (it.lastChanged * 1000.0).toLong() else nowMs } ?: 0L
        val fuseSnap = if (phaseReadings.isNotEmpty()) {
            val protectionActive = (ew.limitAmps ?: ew.mainFuseAmps) < ew.mainFuseAmps
            CoreEnergyInsights.evaluateFuseHeadroom(
                phases = phaseReadings,
                fuseAmps = ew.mainFuseAmps,
                limitAmps = ew.limitAmps,
                protectionActive = protectionActive,
                measuredAtMs = newestPhaseTs,
                nowMs = nowMs,
            )
        } else null

        // #2 Dynamic spot slots + Good Moment debounce (protect shared prevGood/prevAvail under lock)
        val spotEnt = ew.spotPriceEntity.takeIf { it.isNotBlank() }?.let { entities[it] }
        val slots = parseSpotSlots(spotEnt, ew.batteryModeEntity.takeIf { it.isNotBlank() }?.let { entities[it] }, nowSec)
        val goodMoment = if (spotEnt != null) {
            synchronized(ledgerLock) {
                val res = CoreEnergyInsights.evaluateGoodMoment(
                    slots = slots,
                    nowSec = nowSec,
                    cheapThresholdPerKwh = ew.cheapThresholdPerKwh,
                    carChargeThresholdPerKwh = ew.carChargeThresholdPerKwh,
                    previousWasGood = prevGood,
                    previousWasAvailable = prevAvail,
                    sensorAvailableNow = spotEnt.available && (slots.isNotEmpty() || spotEnt.state.toDoubleOrNull() != null),
                )
                prevGood = res.isGoodNow
                prevAvail = res.available
                res
            }
        } else null

        // #3 Gap-safe cumulative meter ledger + Gas cost
        val todayStart = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).truncatedTo(ChronoUnit.DAYS)
        val dayStartSec = todayStart.toEpochSecond()
        val dayEndSec = todayStart.plusDays(1).toEpochSecond()
        val usageIds = listOf(ec.dailyGridImport).filter { it.isNotBlank() }
        val exportIds = listOf(ec.dailyGridExport).filter { it.isNotBlank() }

        var costSummary: DayEnergyCostSummary? = null
        var gasUsedToday: Double? = null
        var gasCostToday: Double? = null

        synchronized(ledgerLock) {
            usageIds.forEach { id -> recordEntity(id, entities[id], nowSec, isGas = false) }
            exportIds.forEach { id -> recordEntity(id, entities[id], nowSec, isGas = false) }
            val gasEnt = ew.gasMeterEntity.takeIf { it.isNotBlank() }?.let { entities[it] }
            if (gasEnt != null) {
                recordEntity(gasEnt.id, gasEnt, nowSec, isGas = true)
                val gm = meters[gasEnt.id]
                val dayQuarters = gm?.quarters?.filterKeys { it in dayStartSec until dayEndSec }.orEmpty()
                val directVal = gasEnt.state.toDoubleOrNull()
                val isDailyDirect = gasEnt.str("state_class") != "total_increasing" ||
                    "today" in gasEnt.id.lowercase() ||
                    "daily" in gasEnt.id.lowercase()
                gasUsedToday = when {
                    dayQuarters.isNotEmpty() -> dayQuarters.values.sum()
                    isDailyDirect -> directVal
                    else -> 0.0
                }
                val usedVal = gasUsedToday
                if (ew.gasPricePerUnit > 0.0 && usedVal != null) {
                    gasCostToday = usedVal * ew.gasPricePerUnit
                }
            }
            if (usageIds.isNotEmpty() || gasEnt != null) {
                val buyByQ = slots.associate { ((it.startEpochSec / 900L) * 900L) to it.buyPerKwh }
                val sellByQ = slots.mapNotNull { s -> s.sellPerKwh?.let { ((s.startEpochSec / 900L) * 900L) to it } }.toMap()
                costSummary = CoreEnergyInsights.summarizeDayCost(
                    usageMeters = usageIds.mapNotNull { meters[it] },
                    feedInMeters = exportIds.mapNotNull { meters[it] },
                    gasMeter = ew.gasMeterEntity.takeIf { it.isNotBlank() }?.let { meters[it] },
                    buyPricesByQuarter = buyByQ,
                    sellPricesByQuarter = sellByQ,
                    gasPricePerUnit = ew.gasPricePerUnit.takeIf { it > 0.0 },
                    dayStartSec = dayStartSec,
                    dayEndSec = dayEndSec,
                    fixedDailyCost = ec.tariff.dailySupply,
                    nowSec = nowSec,
                )
            }
        }

        // #4 Battery arbitrage mode summary
        val batSummary = if (slots.any { it.batteryMode != BatteryPlanMode.NONE } || ew.carriedOverValue != null) {
            CoreEnergyInsights.summarizeBatteryArbitrage(
                slots = slots,
                nowSec = nowSec,
                carriedOverValue = ew.carriedOverValue,
            )
        } else null

        return ResolvedEnergyWatchState(
            fuseSnapshot = fuseSnap,
            spotSlots = slots,
            goodMoment = goodMoment,
            dayCostSummary = costSummary,
            gasUsedToday = gasUsedToday,
            gasCostToday = gasCostToday,
            batteryArbitrage = batSummary,
            detectedPhaseCount = phaseReadings.size,
            detectedSpotEntity = ew.spotPriceEntity,
            detectedGasEntity = ew.gasMeterEntity,
            detectedBatteryModeEntity = ew.batteryModeEntity,
        )
    }

    private fun recordEntity(id: String, entity: Entity?, nowSec: Long, isGas: Boolean) {
        if (entity == null || !entity.available) return
        val valNum = entity.state.toDoubleOrNull() ?: return
        val repSec = if (entity.lastChanged > 0.0) entity.lastChanged.toLong() else nowSec
        meters[id] = CoreEnergyInsights.recordMeterReading(meters[id], id, nowSec, valNum, repSec, isGas = isGas)
    }

    private fun buildPhaseReadings(ew: EnergyWatchConfig, entities: Map<String, Entity>): List<PhaseLoadReading> {
        val labels = listOf("L1", "L2", "L3")
        val maxLen = maxOf(ew.phaseCurrentEntities.size, ew.phasePowerEntities.size).coerceAtMost(3)
        if (maxLen == 0) return emptyList()
        return (0 until maxLen).mapNotNull { idx ->
            val ampEnt = ew.phaseCurrentEntities.getOrNull(idx)?.let { entities[it] }
            val wattEnt = ew.phasePowerEntities.getOrNull(idx)?.let { entities[it] }
            val amp = ampEnt?.takeIf { it.available }?.state?.toDoubleOrNull()
            val wattRaw = wattEnt?.takeIf { it.available }?.state?.toDoubleOrNull()
            val unit = wattEnt?.str("unit_of_measurement")?.lowercase().orEmpty()
            val watt = if (wattRaw != null && "kw" in unit) wattRaw * 1000.0 else wattRaw
            if (amp == null && watt == null) return@mapNotNull null
            PhaseLoadReading(
                name = labels.getOrElse(idx) { "L${idx + 1}" },
                amp = amp,
                watt = watt,
                entityId = ampEnt?.id ?: wattEnt?.id.orEmpty(),
            )
        }
    }

    private fun parseSpotSlots(spotEnt: Entity?, modeEnt: Entity?, nowSec: Long): List<SpotPriceSlot> {
        if (spotEnt == null) return emptyList()
        val modeByQuarter = HashMap<Long, BatteryPlanMode>()
        (modeEnt?.attrs?.get("quarters") as? JsonArray)?.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val ts = (o["start_ts"] as? JsonPrimitive)?.longOrNull ?: return@forEach
            val m = when ((o["mode"] as? JsonPrimitive)?.content?.lowercase()) {
                "normal" -> BatteryPlanMode.NORMAL
                "hold" -> BatteryPlanMode.HOLD
                "charge" -> BatteryPlanMode.CHARGE
                "sell" -> BatteryPlanMode.SELL
                else -> BatteryPlanMode.NONE
            }
            modeByQuarter[(ts / 900L) * 900L] = m
        }

        val out = mutableListOf<SpotPriceSlot>()
        fun addSlot(startSec: Long, durSec: Int, buy: Double, sell: Double? = null, forecast: Boolean = false, lo: Double? = null, hi: Double? = null) {
            val qKey = (startSec / 900L) * 900L
            out += SpotPriceSlot(
                startEpochSec = startSec,
                durationSec = durSec,
                buyPerKwh = buy,
                sellPerKwh = sell,
                isForecast = forecast,
                lowForecastPerKwh = lo,
                highForecastPerKwh = hi,
                batteryMode = modeByQuarter[qKey] ?: BatteryPlanMode.NONE,
            )
        }

        for (attrKey in listOf("prices", "forecasts", "raw_today", "raw_tomorrow", "data")) {
            val arr = spotEnt.attrs[attrKey] as? JsonArray ?: continue
            for (item in arr) {
                val obj = item as? JsonObject ?: continue
                val startSec = obj.longVal("start_ts")
                    ?: obj.strVal("start_time")?.let(::parseEpochSec)
                    ?: obj.strVal("start")?.let(::parseEpochSec)
                    ?: continue
                val endSec = obj.longVal("end_ts")
                    ?: obj.strVal("end_time")?.let(::parseEpochSec)
                    ?: obj.strVal("end")?.let(::parseEpochSec)
                val dur = obj.longVal("duration_sec")?.toInt()
                    ?: endSec?.let { (it - startSec).toInt().coerceIn(300, 3600) }
                    ?: if (attrKey in setOf("raw_today", "raw_tomorrow")) 3600 else 900
                val buy = obj.doubleVal("buy_eur_kwh")
                    ?: obj.doubleVal("per_kwh")
                    ?: obj.doubleVal("value")
                    ?: obj.doubleVal("price")
                    ?: obj.doubleVal("total")
                    ?: continue
                val sell = obj.doubleVal("sell_eur_kwh") ?: obj.doubleVal("feed_in")
                val lo = obj.doubleVal("low_eur_kwh") ?: obj.doubleVal("low")
                val hi = obj.doubleVal("high_eur_kwh") ?: obj.doubleVal("high")
                val isFc = obj.strVal("descriptor") == "predicted" || (lo != null && hi != null)
                addSlot(startSec, dur, buy, sell, isFc, lo, hi)
            }
        }
        if (out.isEmpty()) {
            val cur = spotEnt.state.toDoubleOrNull()
            if (cur != null) {
                val qNow = (nowSec / 900L) * 900L
                addSlot(qNow, 900, cur)
            }
        }
        return out.distinctBy { it.startEpochSec }.sortedBy { it.startEpochSec }
    }

    private fun detectPhaseEntities(entities: Map<String, Entity>, deviceClass: String): List<String> {
        val sensors = entities.values.filter { it.domain == "sensor" && it.str("device_class") == deviceClass }
        val keys = listOf(listOf("l1", "phase_1", "phase_a", "phase1"), listOf("l2", "phase_2", "phase_b", "phase2"), listOf("l3", "phase_3", "phase_c", "phase3"))
        return keys.mapNotNull { tokens ->
            sensors.firstOrNull { s -> tokens.any { t -> "_$t" in s.id.lowercase() || "$t " in s.name.lowercase() } }?.id
        }
    }

    private fun detectSpotEntity(entities: Map<String, Entity>): String? =
        entities.values.firstOrNull { e ->
            e.domain == "sensor" && (
                "general_price" in e.id.lowercase() ||
                    "nordpool" in e.id.lowercase() ||
                    "electricity_price" in e.id.lowercase() ||
                    "price_now" in e.id.lowercase() ||
                    e.attrs.containsKey("raw_today") ||
                    e.attrs.containsKey("forecasts") ||
                    e.attrs.containsKey("prices")
                )
        }?.id

    private fun detectGasEntity(entities: Map<String, Entity>): String? =
        entities.values.firstOrNull { e ->
            e.domain == "sensor" && e.str("device_class") == "gas"
        }?.id

    private fun detectBatteryModeEntity(entities: Map<String, Entity>): String? =
        entities.values.firstOrNull { e ->
            e.domain in setOf("sensor", "select") && (
                e.attrs.containsKey("quarters") ||
                    "battery_mode" in e.id.lowercase() ||
                    "fusewatch_mode" in e.id.lowercase()
                )
        }?.id

    private fun JsonObject.strVal(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.doubleVal(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.longVal(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull

    private fun parseEpochSec(iso: String): Long? =
        runCatching { Instant.parse(iso).epochSecond }.getOrNull()
}
