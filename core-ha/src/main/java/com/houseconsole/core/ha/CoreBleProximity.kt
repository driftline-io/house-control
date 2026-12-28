package com.houseconsole.core.ha

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure clean-room BLE "Hotter / Colder" Proximity Radar engine (#17):
 * - Deduplicates unchanged OS-cached advertisement RSSI callbacks within a short window.
 * - Applies exponential moving average (EMA) smoothing + stale timeout detection.
 * - Computes warmth zones, parking-sensor chime intervals, and Home Assistant ESPHome
 *   Bluetooth-proxy "Last seen in <Room>" lookups.
 */
object CoreBleProximity {

    enum class WarmthZone(val label: String, val distanceHint: String) {
        RIGHT_HERE("Right Here", "< 1 m"),
        HOT("Hot", "1 – 3 m"),
        WARM("Warm", "3 – 7 m"),
        COOL("Cool", "7 – 12 m"),
        COLD("Cold", "> 12 m"),
        STALE("Signal Paused", "Waiting for ping"),
    }

    data class ReadingState(
        val rawRssi: Int? = null,
        val smoothedRssi: Double? = null,
        val zone: WarmthZone = WarmthZone.STALE,
        val lastAcceptedMs: Long = 0L,
        val sampleCount: Int = 0,
        val normalizedStrength: Float = 0f,
    )

    data class BtProxySnapshot(
        val entityId: String,
        val name: String,
        val state: String,
        val areaName: String? = null,
        val source: String? = null,
        val mac: String? = null,
    )

    const val DEFAULT_EMA_ALPHA = 0.35
    const val DEFAULT_STALE_MS = 4_500L
    const val DEFAULT_DEDUPE_MS = 220L

    fun clampRssi(rssi: Int): Int = rssi.coerceIn(-110, -20)

    fun zoneForRssi(smoothedDbm: Double): WarmthZone = when {
        smoothedDbm >= -45.0 -> WarmthZone.RIGHT_HERE
        smoothedDbm >= -60.0 -> WarmthZone.HOT
        smoothedDbm >= -72.0 -> WarmthZone.WARM
        smoothedDbm >= -85.0 -> WarmthZone.COOL
        else -> WarmthZone.COLD
    }

    fun normalizeStrength(smoothedDbm: Double): Float {
        // Maps -98 dBm -> 0.0f and -38 dBm -> 1.0f
        return ((smoothedDbm + 98.0) / 60.0).toFloat().coerceIn(0f, 1f)
    }

    fun ingestRssi(
        previous: ReadingState,
        rawRssi: Int,
        nowMs: Long,
        fromConnectedGatt: Boolean = false,
        alpha: Double = DEFAULT_EMA_ALPHA,
        dedupeWindowMs: Long = DEFAULT_DEDUPE_MS,
    ): ReadingState {
        // OS BLE stacks often re-deliver identical cached advertisement RSSI values rapidly;
        // suppress rapid duplicate values unless read actively from a connected GATT link.
        if (!fromConnectedGatt &&
            previous.rawRssi == rawRssi &&
            previous.lastAcceptedMs > 0L &&
            (nowMs - previous.lastAcceptedMs) in 0L until dedupeWindowMs
        ) {
            return previous
        }
        val clamped = clampRssi(rawRssi)
        val a = alpha.coerceIn(0.05, 0.95)
        val nextSmooth = previous.smoothedRssi?.let { prev ->
            a * clamped + (1.0 - a) * prev
        } ?: clamped.toDouble()
        return ReadingState(
            rawRssi = clamped,
            smoothedRssi = nextSmooth,
            zone = zoneForRssi(nextSmooth),
            lastAcceptedMs = nowMs,
            sampleCount = previous.sampleCount + 1,
            normalizedStrength = normalizeStrength(nextSmooth),
        )
    }

    fun evaluateFreshness(
        state: ReadingState,
        nowMs: Long,
        staleAfterMs: Long = DEFAULT_STALE_MS,
    ): ReadingState {
        if (state.lastAcceptedMs <= 0L || nowMs - state.lastAcceptedMs >= staleAfterMs) {
            return state.copy(zone = WarmthZone.STALE)
        }
        val smooth = state.smoothedRssi ?: return state.copy(zone = WarmthZone.STALE)
        return state.copy(zone = zoneForRssi(smooth))
    }

    /** Returns audible/haptic pulse cadence in milliseconds, or `null` when signal is stale. */
    fun beepIntervalMs(zone: WarmthZone, smoothedRssi: Double?): Long? {
        if (zone == WarmthZone.STALE || smoothedRssi == null) return null
        return when (zone) {
            WarmthZone.RIGHT_HERE -> 160L
            WarmthZone.HOT -> 300L
            WarmthZone.WARM -> 620L
            WarmthZone.COOL -> 1_100L
            WarmthZone.COLD -> 1_800L
            WarmthZone.STALE -> null
        }
    }

    /** Looks up Home Assistant Bermuda / ESPHome Bluetooth-proxy room placement cleanly. */
    fun resolveHaBtProxyRoom(
        snapshots: List<BtProxySnapshot>,
        targetName: String,
        targetMac: String? = null,
    ): String? {
        val normMac = targetMac.orEmpty().replace(":", "").replace("-", "").trim().lowercase()
        val nameTokens = targetName.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 }
        if (normMac.isEmpty() && nameTokens.isEmpty()) return null

        val invalidStates = setOf("", "unknown", "unavailable", "not_home", "away", "none")
        for (snap in snapshots) {
            val idLow = snap.entityId.lowercase()
            val isProxyHint = idLow.contains("ble") || idLow.contains("bermuda") ||
                idLow.contains("espresense") || idLow.contains("bt_") ||
                idLow.contains("room") || idLow.contains("area") ||
                !snap.areaName.isNullOrBlank() || !snap.mac.isNullOrBlank()
            if (!isProxyHint) continue

            val snapMac = snap.mac.orEmpty().replace(":", "").replace("-", "").trim().lowercase()
            val macHit = normMac.isNotEmpty() && (snapMac == normMac || idLow.replace("_", "").contains(normMac))
            val hay = "${snap.entityId} ${snap.name}".lowercase()
            val nameHit = nameTokens.isNotEmpty() && nameTokens.any { hay.contains(it) }
            if (!macHit && !nameHit) continue

            val candidateRoom = snap.areaName?.trim()?.takeIf { it.isNotEmpty() }
                ?: snap.state.trim().takeIf { it.lowercase() !in invalidStates && abs(it.toDoubleOrNull() ?: Double.NaN).isNaN() }
                ?: snap.source?.trim()?.takeIf { it.isNotEmpty() }
            if (!candidateRoom.isNullOrBlank()) {
                return "Last seen in $candidateRoom"
            }
        }
        return null
    }

    fun formatDbm(smoothedRssi: Double?): String =
        smoothedRssi?.let { "${it.roundToInt()} dBm" } ?: "—"
}
