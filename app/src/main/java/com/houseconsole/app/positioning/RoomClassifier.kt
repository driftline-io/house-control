package com.houseconsole.app.positioning

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

/** Per-BSSID RSSI statistics collected during calibration in a room. */
@Serializable
data class ApStats(
    val meanRssi: Double,
    val stdDev: Double = 0.0,
    val frequencyMhz: Int = 5180,
    val ssid: String = "",
    val sampleCount: Int = 1,
)

/** Calibrated Wi-Fi fingerprint for one room, storing both per-AP statistics and raw sample vectors for k-NN. */
@Serializable
data class RoomProfile(
    val roomName: String,
    val areaId: String? = null,
    val aps: Map<String, ApStats>,
    val samples: List<Map<String, Int>> = emptyList(),
    val calibratedAtMs: Long = 0L,
)

/** Root JSON document persisted at `filesDir/rooms_fingerprint.json`. */
@Serializable
data class CalibrationProfile(
    val version: Int = 1,
    val ssidFilter: List<String> = emptyList(),
    val bssidPrefixes: List<String> = emptyList(),
    val rooms: List<RoomProfile> = emptyList(),
)

/** Live classification output exposed to the UI. */
data class DetectedRoom(
    val roomName: String,
    val areaId: String?,
    val confidence: Float,
    val distance: Double,
    val secondBestMargin: Double,
    val lastUpdatedMs: Long,
)

/**
 * Weighted Euclidean + k-Nearest Neighbors (k-NN) indoor room classifier.
 *
 * - 5 GHz / 6 GHz BSSIDs are weighted [HIGH_BAND_WEIGHT] (1.5x) vs 2.4 GHz [LOW_BAND_WEIGHT] (0.7x)
 *   because higher-frequency radios attenuate more sharply through interior walls.
 * - Calibrated BSSIDs absent from a live scan receive a floor penalty of [MISSING_RSSI_FLOOR] (-95 dBm).
 * - Hysteresis prevents boundary flickering by requiring [consecutiveRequired] matching scans
 *   (or an overwhelming distance margin) before switching away from the active room.
 */
class RoomClassifier(
    private val storageFile: File? = null,
    private val kNeighbors: Int = 3,
    private val consecutiveRequired: Int = 2,
    private val minConfidence: Float = 0.30f,
    private val strongMarginDb: Double = 8.0,
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _profile = MutableStateFlow(CalibrationProfile())
    val profile: StateFlow<CalibrationProfile> = _profile.asStateFlow()

    private val _detectedRoom = MutableStateFlow<DetectedRoom?>(null)
    val detectedRoom: StateFlow<DetectedRoom?> = _detectedRoom.asStateFlow()

    private var pendingRoomName: String? = null
    private var pendingCount: Int = 0

    init {
        storageFile?.takeIf { it.exists() }?.let { runCatching { load(it) } }
    }

    fun load(file: File): CalibrationProfile {
        val loaded = json.decodeFromString<CalibrationProfile>(file.readText())
        _profile.value = loaded
        resetHysteresis()
        return loaded
    }

    fun save(file: File? = storageFile) {
        val target = file ?: return
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(exportJson())
        tmp.renameTo(target)
    }

    fun exportJson(): String = json.encodeToString(_profile.value)

    fun importJson(raw: String): CalibrationProfile {
        val parsed = json.decodeFromString<CalibrationProfile>(raw)
        _profile.value = parsed
        resetHysteresis()
        save()
        return parsed
    }

    fun setProfile(newProfile: CalibrationProfile, persist: Boolean = true) {
        _profile.value = newProfile
        resetHysteresis()
        if (persist) save()
    }

    fun updateFilters(ssids: List<String>, prefixes: List<String>) {
        _profile.value = _profile.value.copy(
            ssidFilter = ssids.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
            bssidPrefixes = prefixes.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct(),
        )
        save()
    }

    fun upsertRoom(room: RoomProfile) {
        val updated = _profile.value.rooms.filterNot { it.roomName.equals(room.roomName, ignoreCase = true) } + room
        _profile.value = _profile.value.copy(rooms = updated.sortedBy { it.roomName.lowercase() })
        resetHysteresis()
        save()
    }

    fun deleteRoom(roomName: String) {
        val updated = _profile.value.rooms.filterNot { it.roomName.equals(roomName, ignoreCase = true) }
        _profile.value = _profile.value.copy(rooms = updated)
        if (_detectedRoom.value?.roomName.equals(roomName, ignoreCase = true)) {
            _detectedRoom.value = null
        }
        resetHysteresis()
        save()
    }

    fun resetHysteresis() {
        pendingRoomName = null
        pendingCount = 0
    }

    /**
     * Classifies an averaged live scan against all calibrated rooms, applying band weighting,
     * missing-BSSID floor penalties, k-NN / centroid scoring, and hysteresis.
     */
    fun classify(scan: AveragedScan): DetectedRoom? = classify(scan.readings, scan.timestampMs)

    fun classify(readings: Map<String, ApReading>, timestampMs: Long = System.currentTimeMillis()): DetectedRoom? {
        val rooms = _profile.value.rooms
        if (rooms.isEmpty() || readings.isEmpty()) return _detectedRoom.value

        val live = readings.entries.associate { (k, v) -> k.lowercase() to v }
        val knownFreq = buildFrequencyTable(rooms, live)
        val knownBssids = knownFreq.keys

        data class Scored(val room: RoomProfile, val distance: Double)
        val scored = rooms.map { room ->
            Scored(room, roomDistance(room, live, knownFreq, knownBssids))
        }.sortedBy { it.distance }

        val best = scored.first()
        val secondDist = scored.getOrNull(1)?.distance
        val margin = if (secondDist != null) (secondDist - best.distance).coerceAtLeast(0.0) else 12.0

        val qualityScore = exp(-best.distance / 18.0)
        val marginScore = if (secondDist != null) margin / (margin + 5.0) else 0.9
        val confidence = (qualityScore * (0.45 + 0.55 * marginScore)).toFloat().coerceIn(0f, 1f)

        if (confidence < minConfidence) return _detectedRoom.value

        val candidate = DetectedRoom(
            roomName = best.room.roomName,
            areaId = best.room.areaId,
            confidence = confidence,
            distance = best.distance,
            secondBestMargin = margin,
            lastUpdatedMs = timestampMs,
        )

        val current = _detectedRoom.value
        if (current == null) {
            pendingRoomName = null
            pendingCount = 0
            _detectedRoom.value = candidate
            return candidate
        }

        if (current.roomName.equals(candidate.roomName, ignoreCase = true)) {
            pendingRoomName = null
            pendingCount = 0
            _detectedRoom.value = candidate
            return candidate
        }

        // Hysteresis: switch immediately only on overwhelming margin + high confidence; otherwise require consecutive matches
        val strongOverride = margin >= strongMarginDb && confidence >= 0.78f
        if (strongOverride) {
            pendingRoomName = null
            pendingCount = 0
            _detectedRoom.value = candidate
            return candidate
        }

        if (pendingRoomName.equals(candidate.roomName, ignoreCase = true)) {
            pendingCount++
        } else {
            pendingRoomName = candidate.roomName
            pendingCount = 1
        }

        if (pendingCount >= consecutiveRequired) {
            pendingRoomName = null
            pendingCount = 0
            _detectedRoom.value = candidate
            return candidate
        }

        // Still holding current room until hysteresis threshold is met
        return current
    }

    /** Computes the weighted distance from [live] to [room], using k-NN over raw samples when available. */
    internal fun roomDistance(
        room: RoomProfile,
        live: Map<String, ApReading>,
        knownFreq: Map<String, Int>,
        knownBssids: Set<String>,
    ): Double {
        val centroid = HashMap<String, Double>(room.aps.size * 2)
        for ((k, st) in room.aps) centroid[k] = st.meanRssi
        val centroidDist = weightedEuclidean(live, centroid, knownFreq, knownBssids)
        if (room.samples.isEmpty()) return centroidDist

        val k = minOf(kNeighbors, room.samples.size)
        val distances = DoubleArray(room.samples.size) { idx ->
            weightedEuclideanInt(live, room.samples[idx], knownFreq, knownBssids)
        }
        distances.sort()
        var sumTop = 0.0
        for (i in 0 until k) sumTop += distances[i]
        return 0.65 * (sumTop / k) + 0.35 * centroidDist
    }

    private fun weightedEuclideanInt(
        live: Map<String, ApReading>,
        reference: Map<String, Int>,
        knownFreq: Map<String, Int>,
        knownBssids: Set<String>,
    ): Double {
        if (reference.isEmpty() && live.isEmpty()) return 100.0
        var sumSq = 0.0
        var sumW = 0.0
        var seenAny = false
        for ((rawKey, refInt) in reference) {
            seenAny = true
            val bssid = rawKey.lowercase()
            val liveRssi = live[bssid]?.rssi?.toDouble() ?: MISSING_RSSI_FLOOR
            val freq = live[bssid]?.frequencyMhz ?: knownFreq[bssid] ?: 5180
            val w = weightForFrequency(freq)
            val diff = liveRssi - refInt.toDouble()
            sumSq += w * diff * diff
            sumW += w
        }
        for ((bssid, ap) in live) {
            if (bssid !in knownBssids) continue
            if (reference.containsKey(bssid)) continue
            seenAny = true
            val freq = ap.frequencyMhz ?: knownFreq[bssid] ?: 5180
            val w = weightForFrequency(freq)
            val diff = ap.rssi.toDouble() - MISSING_RSSI_FLOOR
            sumSq += w * diff * diff
            sumW += w
        }
        if (!seenAny) return 100.0
        return if (sumW > 0.0) sqrt(sumSq / sumW) else 100.0
    }

    /**
     * Weighted RMS Euclidean distance over the union of BSSIDs in [reference] and live BSSIDs that
     * belong to the calibrated AP set (so an AP strongly visible in room B penalizes room A).
     */
    internal fun weightedEuclidean(
        live: Map<String, ApReading>,
        reference: Map<String, Double>,
        knownFreq: Map<String, Int>,
        knownBssids: Set<String>,
    ): Double {
        if (reference.isEmpty() && live.isEmpty()) return 100.0
        var sumSq = 0.0
        var sumW = 0.0
        var seenAny = false
        for ((rawKey, refRssi) in reference) {
            seenAny = true
            val bssid = rawKey.lowercase()
            val liveRssi = live[bssid]?.rssi?.toDouble() ?: MISSING_RSSI_FLOOR
            val freq = live[bssid]?.frequencyMhz ?: knownFreq[bssid] ?: 5180
            val w = weightForFrequency(freq)
            val diff = liveRssi - refRssi
            sumSq += w * diff * diff
            sumW += w
        }
        for ((bssid, ap) in live) {
            if (bssid !in knownBssids || reference.containsKey(bssid)) continue
            seenAny = true
            val freq = ap.frequencyMhz ?: knownFreq[bssid] ?: 5180
            val w = weightForFrequency(freq)
            val diff = ap.rssi.toDouble() - MISSING_RSSI_FLOOR
            sumSq += w * diff * diff
            sumW += w
        }
        if (!seenAny) return 100.0
        return if (sumW > 0.0) sqrt(sumSq / sumW) else 100.0
    }

    private fun buildFrequencyTable(rooms: List<RoomProfile>, live: Map<String, ApReading>): Map<String, Int> {
        val freq = HashMap<String, Int>()
        for (r in rooms) {
            for ((bssid, stats) in r.aps) {
                freq[bssid.lowercase()] = stats.frequencyMhz
            }
        }
        for ((bssid, ap) in live) {
            freq.putIfAbsent(bssid, ap.frequencyMhz)
        }
        return freq
    }

    companion object {
        const val HIGH_BAND_WEIGHT = 1.5
        const val LOW_BAND_WEIGHT = 0.7
        const val MISSING_RSSI_FLOOR = -95.0

        fun weightForFrequency(frequencyMhz: Int): Double =
            if (frequencyMhz >= 4900) HIGH_BAND_WEIGHT else LOW_BAND_WEIGHT

        /** Builds a [RoomProfile] (mean + stddev per BSSID + raw sample vectors) from a calibration capture. */
        fun buildRoomProfile(
            roomName: String,
            areaId: String?,
            captures: List<Map<String, ApReading>>,
            calibratedAtMs: Long = System.currentTimeMillis(),
        ): RoomProfile {
            val byBssid = LinkedHashMap<String, MutableList<ApReading>>()
            val rawSamples = captures.map { scan ->
                scan.entries.associate { (bssid, ap) ->
                    val norm = bssid.lowercase()
                    byBssid.getOrPut(norm) { mutableListOf() }.add(ap)
                    norm to ap.rssi
                }
            }
            val aps = byBssid.mapValues { (_, list) ->
                val mean = list.map { it.rssi.toDouble() }.average()
                val variance = if (list.size > 1) list.map { (it.rssi - mean).pow(2) }.average() else 0.0
                val first = list.first()
                ApStats(
                    meanRssi = mean,
                    stdDev = sqrt(variance),
                    frequencyMhz = first.frequencyMhz,
                    ssid = first.ssid,
                    sampleCount = list.size,
                )
            }
            return RoomProfile(
                roomName = roomName.trim(),
                areaId = areaId,
                aps = aps,
                samples = rawSamples,
                calibratedAtMs = calibratedAtMs,
            )
        }
    }
}
