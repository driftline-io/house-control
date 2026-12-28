package com.houseconsole.app.ha

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.PresenceFusionConfig
import com.houseconsole.core.ha.CoreWallPanelPolicy
import com.houseconsole.core.ha.HouseControlLatterProtocol
import com.houseconsole.core.ha.PortableHouseholdBackup
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Extension client wrapper for lux calibration, backup, repairs, and presence fusion on top of [HaSocket]:
 * 7-day lux auto-calibration, portable backup/restore, HA Repairs audit, and BLE fusion sync.
 * Kept in its own file so `HaSocket.kt` stays well beneath its ratcheted baseline cap.
 */
object HaLatterClient {
    private val compactJson = kotlinx.serialization.json.Json { encodeDefaults = true }

    suspend fun calibrateLuxThresholds(
        ha: HaSocket,
        entityId: String,
        days: Int = 7,
    ): CoreWallPanelPolicy.LuxCalibrationResult {
        val cleanId = entityId.trim()
        if (cleanId.isBlank() || '.' !in cleanId) {
            return CoreWallPanelPolicy.LuxCalibrationResult(
                ok = false,
                sampleCount = 0,
                summary = "Pick a Home Assistant lux sensor first.",
            )
        }
        val caps = ha.haBrainCapabilities.value
        if (ha.haBrainActive.value && "lux_calibration" in caps) {
            val brainRes = runCatching {
                ha.call(
                    HouseControlLatterProtocol.CMD_CALIBRATE_PANEL_LUX,
                    HouseControlLatterProtocol.calibratePanelLuxPayload(cleanId, days),
                ).obj()
            }.getOrNull()
            if (brainRes != null && (brainRes["ok"] as? JsonPrimitive)?.booleanOrNull == true) {
                val sampleCount = (brainRes["sample_count"] as? JsonPrimitive)?.intOrNull ?: 0
                val enter = (brainRes["enter_below_lux"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 5f
                val exit = (brainRes["exit_above_lux"] as? JsonPrimitive)?.doubleOrNull?.toFloat() ?: 10f
                val summary = (brainRes["summary"] as? JsonPrimitive)?.content.orEmpty()
                return CoreWallPanelPolicy.LuxCalibrationResult(
                    ok = true,
                    sampleCount = sampleCount,
                    minLux = (brainRes["min_lux"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    medianLux = (brainRes["median_lux"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    p75Lux = (brainRes["p75_lux"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    enterBelowLux = enter,
                    exitAboveLux = exit,
                    summary = summary,
                )
            }
        }

        // Direct 7-day history query fallback works on any Home Assistant instance
        val endMs = System.currentTimeMillis()
        val startMs = endMs - days.coerceIn(1, 30) * 86_400_000L
        val hist = runCatching {
            ha.history(
                ids = listOf(cleanId),
                startMs = startMs,
                endMs = endMs,
                significantChangesOnly = false,
                minimalResponse = true,
                noAttributes = true,
            )
        }.getOrElse { err ->
            return CoreWallPanelPolicy.LuxCalibrationResult(
                ok = false,
                sampleCount = 0,
                summary = "History lookup failed: ${err.message}",
            )
        }
        val samples = hist[cleanId].orEmpty().mapNotNull { row ->
            val raw = (row["s"] as? JsonPrimitive)?.content ?: (row["state"] as? JsonPrimitive)?.content
            raw?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        }
        return CoreWallPanelPolicy.calibrateLuxThresholds(samples)
    }

    suspend fun exportPortableBackup(
        ha: HaSocket,
        appConfig: AppConfig,
        wallPanelJson: JsonObject? = null,
        roomFingerprintsJson: JsonObject? = null,
    ): JsonObject {
        val brainBackup = if (ha.haBrainActive.value && ha.isAdmin.value) {
            runCatching {
                val res = ha.call(HouseControlLatterProtocol.CMD_EXPORT_BACKUP, JsonObject(emptyMap())).obj()
                res?.get("backup") as? JsonObject
            }.getOrNull()
        } else {
            null
        }
        val sharedJson = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(
                compactJson.encodeToString(com.houseconsole.app.core.SharedHomeConfig.serializer(), appConfig.toSharedHomeConfig()),
            ).jsonObject
        }.getOrNull()
        return PortableHouseholdBackup.buildEnvelope(
            sharedConfig = sharedJson,
            haBrainBackup = brainBackup,
            wallPanelAmbientJson = wallPanelJson,
            roomFingerprintsJson = roomFingerprintsJson,
        )
    }

    suspend fun restorePortableBackup(
        ha: HaSocket,
        rawJson: String,
        applyAppSharedConfig: (JsonObject) -> Unit,
        applyWallAmbient: (JsonObject) -> Unit = {},
        applyRoomFingerprints: (JsonObject) -> Unit = {},
    ): Result<String> {
        val validation = PortableHouseholdBackup.validateEnvelope(rawJson)
        val env: JsonObject = validation.sanitizedEnvelope
            ?: return Result.failure(IllegalArgumentException(validation.error.ifBlank { "Invalid backup" }))
        if (!validation.valid) {
            return Result.failure(IllegalArgumentException(validation.error.ifBlank { "Invalid backup" }))
        }
        val notes = mutableListOf<String>()

        (env["app_shared_config"] as? JsonObject)?.let { sharedObj ->
            applyAppSharedConfig(sharedObj)
            notes += "app config"
        }
        (env["wall_panel_ambient"] as? JsonObject)?.let { ambObj ->
            applyWallAmbient(ambObj)
            notes += "ambient panel"
        }
        (env["room_fingerprints"] as? JsonObject)?.let { fpObj ->
            applyRoomFingerprints(fpObj)
            notes += "room fingerprints"
        }
        if (ha.haBrainActive.value && ha.isAdmin.value) {
            val haPayload = PortableHouseholdBackup.extractHaBrainRestorePayload(env)
            val ok = runCatching {
                ha.call(
                    HouseControlLatterProtocol.CMD_RESTORE_BACKUP,
                    HouseControlLatterProtocol.restoreBackupPayload(haPayload),
                )
                true
            }.getOrDefault(false)
            if (ok) notes += "HA Brain"
        }
        return Result.success(
            if (notes.isEmpty()) "Backup verified (${validation.sectionNames.size} section(s))."
            else "Restored ${notes.joinToString(", ")}.",
        )
    }

    suspend fun auditHaRepairs(
        ha: HaSocket,
    ): Pair<List<HouseControlLatterProtocol.RepairIssueSnapshot>, String?> {
        if (!ha.haBrainActive.value || !ha.isAdmin.value) {
            return emptyList<HouseControlLatterProtocol.RepairIssueSnapshot>() to
                "House Control HA integration not active as admin."
        }
        val res = runCatching {
            ha.call(HouseControlLatterProtocol.CMD_AUDIT_REPAIRS, JsonObject(emptyMap())).obj()
        }.getOrElse { err ->
            return emptyList<HouseControlLatterProtocol.RepairIssueSnapshot>() to
                "Repairs audit failed: ${err.message}"
        }
        val arr = (res?.get("issues") as? JsonArray)
        return HouseControlLatterProtocol.parseRepairIssues(arr) to null
    }

    suspend fun syncPresenceConfig(ha: HaSocket, cfg: PresenceFusionConfig): Boolean {
        if (!ha.haBrainActive.value || !ha.isAdmin.value) return false
        return ha.callHaBrain(
            HouseControlLatterProtocol.CMD_CONFIGURE_PRESENCE,
            buildJsonObject { put("config", cfg.toHaBrainPayload()) },
        )
    }

    suspend fun capturePresenceSpot(
        ha: HaSocket,
        areaId: String,
        readings: Map<String, Double>,
        spotIndex: Int? = null,
    ): Boolean {
        if (!ha.haBrainActive.value || !ha.isAdmin.value || readings.isEmpty()) return false
        return ha.callHaBrain(
            HouseControlLatterProtocol.CMD_RECORD_PRESENCE_SPOT,
            HouseControlLatterProtocol.recordPresenceSpotPayload(areaId, readings, spotIndex),
        )
    }

    suspend fun ingestBleSightings(ha: HaSocket, sightings: JsonArray): Boolean {
        if (!ha.haBrainActive.value || !ha.isAdmin.value || sightings.isEmpty()) return false
        return ha.callHaBrain(
            HouseControlLatterProtocol.CMD_INGEST_BLE_SIGHTINGS,
            buildJsonObject { put("sightings", sightings) },
        )
    }
}
