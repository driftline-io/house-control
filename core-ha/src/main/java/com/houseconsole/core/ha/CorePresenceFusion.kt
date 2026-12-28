package com.houseconsole.core.ha

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure JVM whole-home BLE occupancy fusion, multi-device carry arbitration, `person.<id>` /
 * `occupied_areas` smart speaker resolution, and dwell-gated Media Area Handoff policy.
 */
object CorePresenceFusion {

    const val DEFAULT_REF_TX_DBM = -59.0
    const val DEFAULT_CROSS_FLOOR_PENALTY_DB = 6.0
    const val DEFAULT_DECAY_DB_PER_SEC = 1.5
    const val DEFAULT_DECAY_GRACE_SEC = 2.0
    const val DEFAULT_STALE_SEC = 12.0
    const val DEFAULT_AREA_HOLD_SEC = 4.0
    const val DEFAULT_OVERRIDE_MARGIN_DB = 8.0
    const val DEFAULT_MAX_VELOCITY_DB_PER_SEC = 14.0
    const val MAX_SPOTS_PER_AREA = 6

    private val IRK_HEX_RE = Regex("^[0-9a-fA-F]{32}$")

    enum class BleAdKind(val wireName: String, val accepted: Boolean) {
        PRIVATE_BLE_IRK("private_ble_irk", true),
        HA_COMPANION_TRANSMITTER("ha_companion_transmitter", true),
        STATIC_BEACON("static_beacon", true),
        FILTERED_CLOUD_FINDMY("filtered_cloud_findmy", false),
        FILTERED_CLOUD_FMDN("filtered_cloud_fmdn", false),
    }

    enum class CarryDeviceKind(val wireName: String, val basePriority: Int) {
        UNPLUGGED_WEARABLE("unplugged_wearable", 500),
        UNPLUGGED_PHONE("unplugged_phone", 400),
        UNPLUGGED_HANDHELD("unplugged_handheld", 300),
        BLE_TAG("ble_tag", 200),
        DOCKED_OR_CHARGING("docked_or_charging", 100);

        companion object {
            fun fromWire(raw: String?): CarryDeviceKind {
                val clean = raw?.trim()?.lowercase().orEmpty()
                return entries.firstOrNull { it.wireName == clean } ?: BLE_TAG
            }
        }
    }

    enum class OccupancyMode(val wireName: String) {
        WEIGHTED("weighted"),
        ANY_OR("any_or"),
        BLE_ONLY("ble_only"),
        BLE_AND_SENSOR("ble_and_sensor"),
        SENSOR_ONLY("sensor_only");

        companion object {
            fun fromWire(raw: String?): OccupancyMode {
                val clean = raw?.trim()?.lowercase().orEmpty()
                return entries.firstOrNull { it.wireName == clean } ?: WEIGHTED
            }
        }
    }

    data class AdvertisementClassification(
        val kind: BleAdKind,
        val accepted: Boolean,
        val normalizedId: String,
        val refTxDbm: Double,
        val rpaRotationMs: Int = 0,
        val reason: String,
    )

    data class ScannerFilterState(
        val window: List<Double> = emptyList(),
        val kalmanDbm: Double? = null,
        val errCov: Double = 4.0,
        val lastSeenMs: Long = 0L,
        val packetCount: Int = 0,
    )

    data class BinarySensorReading(
        val entityId: String,
        val isOn: Boolean,
        val deviceClass: String = "",
    )

    data class AreaOccupancyResult(
        val areaId: String,
        val occupied: Boolean,
        val mode: OccupancyMode,
        val confidencePct: Int,
        val bleScore: Double,
        val sensorScore: Double,
        val sensorCount: Int,
    )

    data class CarryDeviceCandidate(
        val deviceId: String,
        val personId: String,
        val personName: String,
        val deviceKind: CarryDeviceKind,
        val isChargingOrDocked: Boolean,
        val areaId: String?,
        val confidencePct: Int,
        val lastUpdatedMs: Long,
    )

    data class PersonCarryWinner(
        val candidate: CarryDeviceCandidate,
        val effectivePriority: Int,
    )

    data class SmartTargetResult(
        val areaIds: List<String>,
        val speakerIds: List<String>,
        val personAreas: Map<String, String>,
    )

    data class MediaFollowMeDecision(
        val shouldHandoff: Boolean,
        val sourcePlayerId: String? = null,
        val targetPlayerId: String? = null,
        val targetAreaId: String? = null,
        val preferTransferQueue: Boolean = false,
        val reason: String = "",
    )

    private val OCCUPANCY_SENSOR_CLASSES = setOf("occupancy", "presence", "motion", "moving", "door", "opening")

    fun normalizeIrk(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        var txt = raw.trim()
        if (txt.startsWith("irk:", ignoreCase = true)) {
            txt = txt.substring(4)
        }
        val cleaned = txt.replace("-", "").replace(":", "").lowercase()
        return if (IRK_HEX_RE.matches(cleaned)) cleaned else null
    }

    fun referenceTxPowerDbm(txPowerPreset: String?, measuredPower: Double? = null): Double {
        if (measuredPower != null && measuredPower.isFinite() && measuredPower in -105.0..-20.0) {
            return measuredPower
        }
        return when (txPowerPreset?.trim()?.lowercase()?.replace(' ', '_')) {
            "ultralow", "ultra_low" -> -81.0
            "low" -> -75.0
            "medium" -> -67.0
            "high" -> -59.0
            else -> DEFAULT_REF_TX_DBM
        }
    }

    fun classifyBleAdvertisement(
        sourceEntityId: String = "",
        irk: String? = null,
        manufacturerId: Int? = null,
        payloadType: Int? = null,
        serviceUuid: String? = null,
        frameType: Int? = null,
        txPowerPreset: String? = null,
        measuredPower: Double? = null,
        knownIrks: Set<String>? = null,
    ): AdvertisementClassification {
        val normIrk = normalizeIrk(irk)
        val eidLow = sourceEntityId.trim().lowercase()
        if (normIrk != null && (knownIrks == null || normIrk in knownIrks || eidLow.startsWith("device_tracker."))) {
            return AdvertisementClassification(
                kind = BleAdKind.PRIVATE_BLE_IRK,
                accepted = true,
                normalizedId = "irk:$normIrk",
                refTxDbm = referenceTxPowerDbm(txPowerPreset, measuredPower),
                rpaRotationMs = 0,
                reason = "Private BLE IRK (0 ms RPA rotation)",
            )
        }
        if (manufacturerId == 0x004C && payloadType == 0x12) {
            return AdvertisementClassification(
                kind = BleAdKind.FILTERED_CLOUD_FINDMY,
                accepted = false,
                normalizedId = "",
                refTxDbm = DEFAULT_REF_TX_DBM,
                reason = "Filtered rolling Apple Find My advertisement",
            )
        }
        val cleanUuid = serviceUuid.orEmpty().trim().lowercase().removePrefix("0x").trimStart('0')
        if (cleanUuid == "feaa" && frameType == 0x40) {
            return AdvertisementClassification(
                kind = BleAdKind.FILTERED_CLOUD_FMDN,
                accepted = false,
                normalizedId = "",
                refTxDbm = DEFAULT_REF_TX_DBM,
                reason = "Filtered rolling Google FMDN EID advertisement",
            )
        }
        if ("ble_transmitter" in eidLow) {
            return AdvertisementClassification(
                kind = BleAdKind.HA_COMPANION_TRANSMITTER,
                accepted = true,
                normalizedId = eidLow,
                refTxDbm = referenceTxPowerDbm(txPowerPreset, measuredPower),
                reason = "HA Companion BLE transmitter",
            )
        }
        return AdvertisementClassification(
            kind = BleAdKind.STATIC_BEACON,
            accepted = true,
            normalizedId = eidLow.ifEmpty { "beacon" },
            refTxDbm = referenceTxPowerDbm(txPowerPreset, measuredPower),
            reason = "Explicit BLE beacon",
        )
    }

    fun stepScannerReading(
        prev: ScannerFilterState?,
        rawRssi: Double,
        nowMs: Long,
        antennaTrimDb: Double = 0.0,
        refTxDbm: Double = DEFAULT_REF_TX_DBM,
        maxVelocityDbPerSec: Double = DEFAULT_MAX_VELOCITY_DB_PER_SEC,
    ): ScannerFilterState {
        val clamped = rawRssi.coerceIn(-110.0, -20.0)
        val trim = antennaTrimDb.coerceIn(-25.0, 25.0)
        val normalized = clamped + trim + (DEFAULT_REF_TX_DBM - refTxDbm)
        val nextWindow = ((prev?.window ?: emptyList()).takeLast(2)) + normalized
        val sorted = nextWindow.sorted()
        val med = if (sorted.size == 1) sorted[0] else if (sorted.size == 2) (sorted[0] + sorted[1]) / 2.0 else sorted[1]

        val prevEst = prev?.kalmanDbm
        val prevMs = prev?.lastSeenMs ?: 0L
        val nextPkts = (prev?.packetCount ?: 0) + 1
        if (prevEst == null || prevMs <= 0L || nowMs <= prevMs) {
            return ScannerFilterState(
                window = nextWindow,
                kalmanDbm = (med * 100.0).roundToInt() / 100.0,
                errCov = 2.0,
                lastSeenMs = nowMs,
                packetCount = nextPkts,
            )
        }

        val dtSec = ((nowMs - prevMs) / 1000.0).coerceAtLeast(0.05)
        val maxStep = (maxVelocityDbPerSec * dtSec).coerceAtLeast(2.0)
        val target = med.coerceIn(prevEst - maxStep, prevEst + maxStep)
        val q = 0.08 * dtSec
        val r = 6.0
        val pPred = (prev.errCov) + q
        val gain = pPred / (pPred + r)
        val nextEst = prevEst + gain * (target - prevEst)
        return ScannerFilterState(
            window = nextWindow,
            kalmanDbm = (nextEst * 100.0).roundToInt() / 100.0,
            errCov = ((1.0 - gain) * pPred * 10000.0).roundToInt() / 10000.0,
            lastSeenMs = nowMs,
            packetCount = nextPkts,
        )
    }

    fun effectiveScannerDbm(
        state: ScannerFilterState?,
        nowMs: Long,
        crossFloor: Boolean = false,
        crossFloorPenaltyDb: Double = DEFAULT_CROSS_FLOOR_PENALTY_DB,
        decayGraceSec: Double = DEFAULT_DECAY_GRACE_SEC,
        decayDbPerSec: Double = DEFAULT_DECAY_DB_PER_SEC,
        staleSec: Double = DEFAULT_STALE_SEC,
    ): Double? {
        val est = state?.kalmanDbm ?: return null
        if (state.lastSeenMs <= 0L) return null
        val ageSec = ((nowMs - state.lastSeenMs) / 1000.0).coerceAtLeast(0.0)
        if (ageSec > staleSec) return null
        var decayed = est - (ageSec - decayGraceSec).coerceAtLeast(0.0) * decayDbPerSec
        if (crossFloor) {
            decayed -= crossFloorPenaltyDb.coerceAtLeast(0.0)
        }
        return (decayed * 100.0).roundToInt() / 100.0
    }

    fun scoreAreaSignatures(
        liveByScanner: Map<String, Double>,
        spots: List<Map<String, Double>>,
        scannerFloors: Map<String, Int> = emptyMap(),
        areaFloor: Int? = null,
        crossFloorPenaltyDb: Double = DEFAULT_CROSS_FLOOR_PENALTY_DB,
    ): Double? {
        if (liveByScanner.isEmpty()) return null
        if (spots.isEmpty()) {
            return liveByScanner.entries.maxOfOrNull { (sid, dbm) ->
                val diffFloor = areaFloor != null && scannerFloors[sid] != null && scannerFloors[sid] != areaFloor
                if (diffFloor) dbm - crossFloorPenaltyDb else dbm
            }
        }
        var bestScore: Double? = null
        for (spot in spots.take(MAX_SPOTS_PER_AREA)) {
            if (spot.isEmpty()) continue
            var sum = 0.0
            var matched = 0
            for ((sid, target) in spot) {
                val live = liveByScanner[sid]
                if (live == null) {
                    sum += 18.0
                } else {
                    matched++
                    sum += abs(live - target)
                }
            }
            if (matched == 0) continue
            val sc = -52.0 - (sum / spot.size.toDouble())
            if (bestScore == null || sc > bestScore) bestScore = sc
        }
        return bestScore?.let { (it * 100.0).roundToInt() / 100.0 }
    }

    fun selectAreaWithHysteresis(
        prevAreaId: String?,
        prevSwitchedMs: Long,
        candidateScores: Map<String, Double>,
        packetCounts: Map<String, Int>,
        nowMs: Long,
        holdSec: Double = DEFAULT_AREA_HOLD_SEC,
        overrideMarginDb: Double = DEFAULT_OVERRIDE_MARGIN_DB,
    ): Triple<String?, Long, Boolean> {
        val best = candidateScores.maxByOrNull { it.value } ?: return Triple(null, 0L, false)
        if (prevAreaId == null || prevAreaId !in candidateScores) {
            return Triple(best.key, nowMs, true)
        }
        if (best.key == prevAreaId) {
            return Triple(prevAreaId, if (prevSwitchedMs > 0L) prevSwitchedMs else nowMs, false)
        }
        val prevScore = candidateScores.getValue(prevAreaId)
        val margin = best.value - prevScore
        val heldSec = if (prevSwitchedMs > 0L) ((nowMs - prevSwitchedMs) / 1000.0).coerceAtLeast(0.0) else holdSec
        val newPkts = packetCounts[best.key] ?: 0
        if (margin >= overrideMarginDb && newPkts >= 2) return Triple(best.key, nowMs, true)
        if (heldSec >= holdSec && margin >= 1.5) return Triple(best.key, nowMs, true)
        return Triple(prevAreaId, if (prevSwitchedMs > 0L) prevSwitchedMs else nowMs, false)
    }

    fun evaluateAreaOccupancy(
        areaId: String,
        mode: OccupancyMode = OccupancyMode.WEIGHTED,
        thresholdPct: Int = 50,
        bleConfidencePct: Int = 0,
        binarySensors: List<BinarySensorReading> = emptyList(),
        ownEntityIds: Set<String> = emptySet(),
    ): AreaOccupancyResult {
        val thresh = thresholdPct.coerceIn(20, 95) / 100.0
        val bleScore = (bleConfidencePct / 100.0).coerceIn(0.0, 1.0)
        val ownLow = ownEntityIds.map { it.lowercase() }.toSet()
        val filtered = binarySensors.filter { s ->
            val eid = s.entityId.trim().lowercase()
            eid.isNotEmpty() &&
                eid !in ownLow &&
                !eid.startsWith("binary_sensor.house_control_") &&
                (s.deviceClass.isBlank() || s.deviceClass.lowercase() in OCCUPANCY_SENSOR_CLASSES)
        }
        val sensorOn = filtered.any { it.isOn }
        val sensorScore = if (sensorOn) 1.0 else 0.0
        val (fused, occupied) = when (mode) {
            OccupancyMode.BLE_ONLY -> bleScore to (bleScore >= thresh)
            OccupancyMode.SENSOR_ONLY -> sensorScore to sensorOn
            OccupancyMode.ANY_OR -> maxOf(bleScore, sensorScore) to (bleScore >= thresh || sensorOn)
            OccupancyMode.BLE_AND_SENSOR -> {
                val f = if (filtered.isNotEmpty()) minOf(bleScore, sensorScore) else 0.0
                f to (bleScore >= thresh && sensorOn)
            }
            OccupancyMode.WEIGHTED -> {
                val f = when {
                    filtered.isEmpty() -> bleScore
                    bleScore <= 0.0 -> sensorScore * 0.75
                    else -> minOf(1.0, (0.55 * bleScore) + (0.65 * sensorScore))
                }
                f to (f >= thresh)
            }
        }
        return AreaOccupancyResult(
            areaId = areaId,
            occupied = occupied,
            mode = mode,
            confidencePct = (fused.coerceIn(0.0, 1.0) * 100.0).roundToInt(),
            bleScore = bleScore,
            sensorScore = sensorScore,
            sensorCount = filtered.size,
        )
    }

    fun effectiveCarryPriority(candidate: CarryDeviceCandidate): Int =
        if (candidate.isChargingOrDocked) CarryDeviceKind.DOCKED_OR_CHARGING.basePriority else candidate.deviceKind.basePriority

    fun arbitratePersonDevices(candidates: List<CarryDeviceCandidate>): PersonCarryWinner? {
        val valid = candidates.filter { !it.areaId.isNullOrBlank() }
        val best = valid.maxWithOrNull(
            compareBy<CarryDeviceCandidate>(
                { effectiveCarryPriority(it) },
                { it.confidencePct },
                { it.lastUpdatedMs },
            ),
        ) ?: return null
        return PersonCarryWinner(best, effectiveCarryPriority(best))
    }

    fun resolveSmartPersonAndOccupiedTargets(
        personAreas: Map<String, String>,
        occupiedAreaIds: Set<String>,
        speakersByArea: Map<String, List<String>>,
        targetPersonIds: List<String>,
        includeOccupiedAreas: Boolean,
        mutedAreaIds: Set<String> = emptySet(),
    ): SmartTargetResult {
        val chosenAreas = ArrayList<String>()
        if (includeOccupiedAreas) {
            for (aid in occupiedAreaIds.sorted()) {
                if (aid !in mutedAreaIds && aid !in chosenAreas) chosenAreas += aid
            }
        }
        val resolvedPeople = LinkedHashMap<String, String>()
        for (pid in targetPersonIds) {
            val aid = personAreas[pid]?.takeIf { it.isNotBlank() && it !in mutedAreaIds } ?: continue
            resolvedPeople[pid] = aid
            if (aid !in chosenAreas) chosenAreas += aid
        }
        val speakers = ArrayList<String>()
        for (aid in chosenAreas) {
            for (sp in speakersByArea[aid].orEmpty()) {
                if (sp !in speakers) speakers += sp
            }
        }
        return SmartTargetResult(chosenAreas, speakers, resolvedPeople)
    }

    fun evaluateMediaFollowMeHandoff(
        enabled: Boolean,
        carriedAreaId: String?,
        dwellStartedMs: Long,
        dwellSec: Int,
        nowMs: Long,
        lastHandoffMs: Long,
        cooldownSec: Int,
        activeSourcePlayerId: String?,
        activeSourceAreaId: String?,
        targetPlayerId: String?,
        targetAreaOccupied: Boolean = true,
        skipUnoccupied: Boolean = true,
        targetIsMusicAssistant: Boolean = false,
    ): MediaFollowMeDecision {
        val clampedDwell = dwellSec.coerceIn(3, 60)
        if (!enabled || carriedAreaId.isNullOrBlank() || activeSourcePlayerId.isNullOrBlank() || targetPlayerId.isNullOrBlank()) {
            return MediaFollowMeDecision(false, reason = "unconfigured_or_inactive")
        }
        if (activeSourcePlayerId == targetPlayerId || carriedAreaId == activeSourceAreaId) {
            return MediaFollowMeDecision(false, reason = "same_area_or_speaker")
        }
        if (skipUnoccupied && !targetAreaOccupied) {
            return MediaFollowMeDecision(false, reason = "target_unoccupied")
        }
        if (dwellStartedMs <= 0L || (nowMs - dwellStartedMs) < clampedDwell * 1000L) {
            return MediaFollowMeDecision(false, reason = "waiting_dwell")
        }
        if (lastHandoffMs > 0L && (nowMs - lastHandoffMs) < cooldownSec.coerceAtLeast(15) * 1000L) {
            return MediaFollowMeDecision(false, reason = "cooldown")
        }
        return MediaFollowMeDecision(
            shouldHandoff = true,
            sourcePlayerId = activeSourcePlayerId,
            targetPlayerId = targetPlayerId,
            targetAreaId = carriedAreaId,
            preferTransferQueue = targetIsMusicAssistant,
            reason = "ready",
        )
    }
}
