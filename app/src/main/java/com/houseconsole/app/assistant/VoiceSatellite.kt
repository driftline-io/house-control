package com.houseconsole.app.assistant

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.serialization.Serializable

/**
 * Voice Assist configuration and local confirmation chime.
 */
@Serializable
data class VoiceSatelliteConfig(
    val enabled: Boolean = false,
    val wakeWord: String = "hey house",
    val screenOffListening: Boolean = false,
    /** Animated listening skin: "orb" | "wave" | "pulse" | "minimal". */
    val skin: String = "orb",
    val voiceMatchEnabled: Boolean = false,
    val visionMatchEnabled: Boolean = false,
    /** Play a soft short beep when toggled or when local Assist begins listening. */
    val ackBeepEnabled: Boolean = true,
    /** Show a clear muted-mic badge whenever microphone access is revoked or silenced. */
    val micMutedIndicator: Boolean = true,
    /** Setup preset shown above advanced controls: "simple" | "local" | "custom". */
    val setupPreset: String = PRESET_SIMPLE,
) {
    companion object {
        const val PRESET_SIMPLE = "simple"
        const val PRESET_LOCAL = "local"
        const val PRESET_CUSTOM = "custom"
    }
}

/** Soft, non-intrusive audio ack beep when enabled (never throws on headless/muted devices). */
object VoiceAckCue {
    fun playAckBeep(enabled: Boolean): Boolean {
        if (!enabled) return false
        return runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
            try {
                tg.startTone(ToneGenerator.TONE_PROP_ACK, 110)
            } finally {
                tg.release()
            }
            true
        }.getOrDefault(false)
    }
}
