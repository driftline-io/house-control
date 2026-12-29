package com.houseconsole.app.positioning

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import androidx.core.content.edit

/** Live state of an in-progress 10-second calibration capture. */
data class CalibrationState(
    val roomName: String,
    val progress: Float,
    val scansCaptured: Int,
    val visibleAps: List<ApReading>,
)

/**
 * Coordinates [WifiFingerprintScanner] and [RoomClassifier], persists settings & `rooms_fingerprint.json`,
 * and exposes reactive [StateFlow]s for the dashboard and Settings UI.
 */
class RoomPositioningManager(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
    val storageFile = File(context.filesDir, "rooms_fingerprint.json")
    val scanner = WifiFingerprintScanner(context, scope)
    val classifier = RoomClassifier(storageFile)

    private val _enabled = MutableStateFlow(prefs.getBoolean(PREF_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _autoMorphRoom = MutableStateFlow(prefs.getBoolean(PREF_AUTO_MORPH, true))
    val autoMorphRoom: StateFlow<Boolean> = _autoMorphRoom.asStateFlow()

    val detectedRoom: StateFlow<DetectedRoom?> = classifier.detectedRoom
    val profile: StateFlow<CalibrationProfile> = classifier.profile

    private val _lastScan = MutableStateFlow<AveragedScan?>(null)
    val lastScan: StateFlow<AveragedScan?> = _lastScan.asStateFlow()

    private val _calibrating = MutableStateFlow<CalibrationState?>(null)
    val calibrating: StateFlow<CalibrationState?> = _calibrating.asStateFlow()

    private var collectJob: Job? = null
    private var calibrationJob: Job? = null

    init {
        syncScannerFilters()
        collectJob = scope.launch {
            scanner.scans.collect { scan ->
                _lastScan.value = scan
                if (_enabled.value && _calibrating.value == null) {
                    classifier.classify(scan)
                }
            }
        }
        if (_enabled.value && scanner.hasPermissions()) {
            scanner.start()
        }
    }

    fun hasPermissions(): Boolean = scanner.hasPermissions()

    fun currentConnectedSsid(): String? = scanner.currentConnectedSsid()

    fun setAutoMorphRoom(on: Boolean) {
        _autoMorphRoom.value = on
        prefs.edit { putBoolean(PREF_AUTO_MORPH, on) }
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        prefs.edit { putBoolean(PREF_ENABLED, on) }
        if (on && scanner.hasPermissions()) {
            syncScannerFilters()
            scanner.start()
        } else {
            scanner.stop()
        }
    }

    fun onPermissionsGranted() {
        if (_enabled.value) {
            syncScannerFilters()
            scanner.start()
        }
    }

    fun scanNow() {
        syncScannerFilters()
        if (_enabled.value) {
            scanner.triggerBurstScan(reason = "manual")
        } else {
            scope.launch {
                val scan = runCatching { scanner.burstScan(scans = 3, spacingMs = 1500L) }.getOrNull() ?: return@launch
                _lastScan.value = scan
                classifier.classify(scan)
            }
        }
    }

    fun updateFilters(ssids: List<String>, prefixes: List<String>) {
        classifier.updateFilters(ssids, prefixes)
        syncScannerFilters()
    }

    /** Runs a 10-second multi-scan calibration capture and saves the resulting room fingerprint. */
    fun startCalibration(roomName: String, areaId: String?, durationMs: Long = 10_000L, onComplete: (Result<RoomProfile>) -> Unit = {}) {
        val cleanName = roomName.trim()
        if (cleanName.isEmpty()) return
        calibrationJob?.cancel()
        syncScannerFilters()
        calibrationJob = scope.launch {
            _calibrating.value = CalibrationState(cleanName, 0f, 0, emptyList())
            val res = runCatching {
                val samples = scanner.captureCalibration(durationMs = durationMs) { pct, count, latest ->
                    _calibrating.value = CalibrationState(cleanName, pct, count, latest)
                }
                if (samples.isEmpty()) error("No Wi-Fi APs detected. Check Location & Wi-Fi permissions.")
                val room = RoomClassifier.buildRoomProfile(cleanName, areaId, samples)
                classifier.upsertRoom(room)
                room
            }
            _calibrating.value = null
            onComplete(res)
            if (res.isSuccess && _enabled.value) {
                scanner.triggerBurstScan(reason = "post_calibration")
            }
        }
    }

    fun cancelCalibration() {
        calibrationJob?.cancel()
        calibrationJob = null
        _calibrating.value = null
    }

    fun deleteRoom(roomName: String) {
        classifier.deleteRoom(roomName)
    }

    fun exportJson(): String = classifier.exportJson()

    fun importJson(raw: String): Result<CalibrationProfile> = runCatching {
        val imported = classifier.importJson(raw)
        syncScannerFilters()
        imported
    }

    private fun syncScannerFilters() {
        val p = classifier.profile.value
        scanner.ssidFilter = p.ssidFilter.toSet()
        scanner.bssidPrefixes = p.bssidPrefixes.toSet()
    }

    companion object {
        private const val PREF_ENABLED = "room_positioning_enabled"
        private const val PREF_AUTO_MORPH = "room_auto_morph"
    }
}
