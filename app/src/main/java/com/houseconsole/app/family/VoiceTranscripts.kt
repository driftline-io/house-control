package com.houseconsole.app.family

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * #6 Voice Message Transcription via Home Assistant STT (e.g., Wyoming Whisper).
 * Defaults strictly to HA-local transcription with cloud/browser fallback OFF.
 */
@Serializable
data class VoiceTranscriptConfig(
    val enabled: Boolean = false,
    /** e.g. "stt.faster_whisper" — blank uses HA's default configured STT engine. */
    val sttEntityId: String = "",
    val language: String = "en",
    /** Strictly local by default: never fall back to cloud STT unless explicitly opted in. */
    val haOnly: Boolean = true,
)

object HaSttTranscriptHelper {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Builds the Home Assistant `/api/stt/<engine>` URL for raw audio transcription.
     */
    fun buildSttUrl(baseUrl: String, sttEntityId: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val engine = sttEntityId.trim().removePrefix("stt.").ifBlank { "default" }
        return "$cleanBase/api/stt/$engine"
    }

    /**
     * Extracts transcript text from Home Assistant STT JSON responses:
     * `{"result": "success", "text": "Hello world"}`.
     */
    fun parseSttResponse(body: String): String? {
        if (body.isBlank()) return null
        val obj = runCatching { json.decodeFromString<JsonObject>(body) }.getOrNull() ?: return null
        val result = (obj["result"] as? JsonPrimitive)?.content
        if (result != null && !result.equals("success", ignoreCase = true)) return null
        return (obj["text"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Content-Type header matching the audio container format expected by HA STT. */
    fun contentTypeHeader(mimeType: String = "audio/mp4", sampleRateHz: Int = 16_000): String =
        if (mimeType.contains("wav", ignoreCase = true) || mimeType.contains("pcm", ignoreCase = true)) {
            "audio/wav; codec=audio/pcm; rate=$sampleRateHz; bit=16; channel=1"
        } else {
            mimeType
        }
}
