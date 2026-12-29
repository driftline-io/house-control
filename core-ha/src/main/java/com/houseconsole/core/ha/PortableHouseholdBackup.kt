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

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Clean-room portable Household Backup & Restore validator (`house_control.backup.v1`)
 * with optional passphrase-protected AES-256-GCM envelopes (`house_control.backup.enc.v1`).
 * Never serializes or accepts secrets (`token`, `password`, `secret`, `api_key`, `pin`, etc.).
 */
object PortableHouseholdBackup {
    const val SCHEMA_V1 = "house_control.backup.v1"
    const val SCHEMA_ENC_V1 = "house_control.backup.enc.v1"
    const val MAX_BACKUP_BYTES = 524_288
    private const val ENC_PBKDF2_ITERS = 200_000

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

    fun isEncryptedEnvelope(rawJson: String): Boolean {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return false
        return (obj["schema"] as? JsonPrimitive)?.content == SCHEMA_ENC_V1
    }

    fun encryptEnvelope(
        plaintextJson: String,
        passphrase: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        require(passphrase.length >= 8) { "Passphrase must be at least 8 characters." }
        val plainBytes = plaintextJson.toByteArray(Charsets.UTF_8)
        require(plainBytes.size <= MAX_BACKUP_BYTES) { "Backup exceeds ${MAX_BACKUP_BYTES / 1024} KB limit." }
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val b64 = Base64.getEncoder()
        val saltB64 = b64.encodeToString(salt)
        val key = deriveBackupKey(passphrase, salt, ENC_PBKDF2_ITERS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD("$SCHEMA_ENC_V1:$saltB64".toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plainBytes)
        val env = buildJsonObject {
            put("schema", SCHEMA_ENC_V1)
            put("kdf", "pbkdf2-sha256")
            put("iterations", ENC_PBKDF2_ITERS)
            put("salt", saltB64)
            put("iv", b64.encodeToString(iv))
            put("ciphertext", b64.encodeToString(ct))
            put("created_at_ms", nowMs)
        }
        return json.encodeToString(JsonObject.serializer(), env)
    }

    fun decryptEnvelope(rawJson: String, passphrase: String): Result<String> = runCatching {
        if (passphrase.isEmpty()) error("Passphrase required to restore encrypted backup.")
        val bytes = rawJson.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BACKUP_BYTES * 2) error("Encrypted backup exceeds size limit.")
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val schema = (obj["schema"] as? JsonPrimitive)?.content.orEmpty()
        if (schema != SCHEMA_ENC_V1) error("Unsupported encrypted backup schema '$schema'.")
        val iters = (obj["iterations"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
        if (iters !in 100_000..1_000_000) error("Unsupported KDF iteration count.")
        val saltB64 = (obj["salt"] as? JsonPrimitive)?.content.orEmpty()
        val ivB64 = (obj["iv"] as? JsonPrimitive)?.content.orEmpty()
        val ctB64 = (obj["ciphertext"] as? JsonPrimitive)?.content.orEmpty()
        val dec = Base64.getDecoder()
        val salt = dec.decode(saltB64)
        val iv = dec.decode(ivB64)
        val ct = dec.decode(ctB64)
        if (salt.size < 16 || iv.size != 12 || ct.size < 16) error("Corrupted encrypted backup envelope.")
        val key = deriveBackupKey(passphrase, salt, iters)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD("$SCHEMA_ENC_V1:$saltB64".toByteArray(Charsets.UTF_8))
        runCatching { String(cipher.doFinal(ct), Charsets.UTF_8) }
            .getOrElse { error("Invalid passphrase or corrupted encrypted backup.") }
    }

    private fun deriveBackupKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }
}
