package com.houseconsole.app.assistant

import android.media.AudioManager
import android.media.ToneGenerator
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import kotlinx.serialization.Serializable

/**
 * Voice Assist configuration, provider routing priorities, follow-up window, and confirmation chime.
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
    /** Acoustic speaker echo subtraction + 2s alarm ring-pause "Stop" gating. */
    val bargeInEchoFilter: Boolean = true,
    /** Ask a brief confirmation when local voice ID confidence falls in the uncertain band. */
    val voiceIdConfirmMaybe: Boolean = true,
    /** Transient 5m-TTL whisper/tone adaptation in RAM only (never persisted). */
    val ephemeralToneHints: Boolean = true,
    /** #3 Hands-free 8s follow-up listening window after a spoken voice reply. */
    val followUpEnabled: Boolean = true,
    val followUpWindowSec: Int = CoreVoiceAndProviderPolicy.DEFAULT_FOLLOW_UP_SEC,
    /** Optional local spoken reply for voice queries (respects Quiet Hours). */
    val speakRepliesEnabled: Boolean = false,
    /** #4 AI & TTS routing mode ("auto" priority waterfall or manual provider ID). */
    val aiRoutingMode: String = CoreVoiceAndProviderPolicy.ROUTING_AUTO,
    val aiProviderOrder: List<String> = CoreVoiceAndProviderPolicy.DEFAULT_AI_ORDER,
    val ttsRoutingMode: String = CoreVoiceAndProviderPolicy.ROUTING_AUTO,
    val ttsProviderOrder: List<String> = CoreVoiceAndProviderPolicy.DEFAULT_TTS_ORDER,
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
