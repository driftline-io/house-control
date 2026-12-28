package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Clean-room portable Household Backup & Restore validator (`house_control.backup.v1`).
 * Never serializes or accepts secrets (`token`, `password`, `secret`, `api_key`, `pin`, etc.).
 */
object PortableHouseholdBackup {
    const val SCHEMA_V1 = "house_control.backup.v1"
    const val MAX_BACKUP_BYTES = 524_288

    private val SENSITIVE_KEY_TOKENS = setOf(
        "password",
        "token",
        "secret",
        "api_key",
        "apikey",
        "pin",
        "credential",
        "private_key",
        "ssh_key",
    )

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    @Serializable
    data class BackupValidationResult(
        val valid: Boolean,
        val schema: String = "",
        val exportedAtMs: Long = 0L,
        val sectionNames: List<String> = emptyList(),
        val error: String = "",
        val sanitizedEnvelope: JsonObject? = null,
    )

    fun containsSensitiveKey(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.entries.any { (k, v) ->
            val kl = k.lowercase()
            SENSITIVE_KEY_TOKENS.any { tok -> tok in kl } || containsSensitiveKey(v)
        }
        is JsonArray -> element.any { containsSensitiveKey(it) }
        else -> false
    }

    fun buildEnvelope(
        sharedConfig: JsonObject? = null,
        haBrainBackup: JsonObject? = null,
        wallPanelAmbientJson: JsonObject? = null,
        roomFingerprintsJson: JsonObject? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): JsonObject = buildJsonObject {
        put("schema", SCHEMA_V1)
        put("exported_at_ms", nowMs)
        if (haBrainBackup != null) {
            for ((k, v) in haBrainBackup) {
                if (k == "schema" || k == "exported_at_ms" || k == "sentinel_secret_sha256") continue
                put(k, v)
            }
        }
        if (sharedConfig != null && !containsSensitiveKey(sharedConfig)) {
            put("app_shared_config", sharedConfig)
        }
        if (wallPanelAmbientJson != null && !containsSensitiveKey(wallPanelAmbientJson)) {
            put("wall_panel_ambient", wallPanelAmbientJson)
        }
        if (roomFingerprintsJson != null && !containsSensitiveKey(roomFingerprintsJson)) {
            put("room_fingerprints", roomFingerprintsJson)
        }
    }

    fun validateEnvelope(rawJson: String): BackupValidationResult {
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BACKUP_BYTES) {
            return BackupValidationResult(
                valid = false,
                error = "Backup exceeds ${MAX_BACKUP_BYTES / 1024} KB limit (${bytes.size} bytes).",
            )
        }
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrElse { err ->
            return BackupValidationResult(valid = false, error = "Invalid JSON: ${err.message}")
        }
        val schema = (obj["schema"] as? JsonPrimitive)?.content.orEmpty()
        if (schema != SCHEMA_V1) {
            return BackupValidationResult(
                valid = false,
                schema = schema,
                error = "Unsupported backup schema '$schema' (expected '$SCHEMA_V1').",
            )
        }
        if (containsSensitiveKey(obj)) {
            return BackupValidationResult(
                valid = false,
                schema = schema,
                error = "Rejected backup containing private credential/token keys.",
            )
        }
        val exportedAt = (obj["exported_at_ms"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
        val sections = obj.keys.filterNot { it == "schema" || it == "exported_at_ms" }.sorted()
        return BackupValidationResult(
            valid = true,
            schema = schema,
            exportedAtMs = exportedAt,
            sectionNames = sections,
            sanitizedEnvelope = obj,
        )
    }

    fun extractHaBrainRestorePayload(envelope: JsonObject): JsonObject = buildJsonObject {
        put("schema", SCHEMA_V1)
        (envelope["exported_at_ms"])?.let { put("exported_at_ms", it) }
        for (key in listOf("shared_config", "promises", "thermostats", "light_schedules", "energy_watch", "wall_panels", "presence_config", "tv_rooms")) {
            envelope[key]?.let { put(key, it) }
        }
    }
}
