package com.houseconsole.app.assistant

import kotlinx.serialization.Serializable

/**
 * #4 Native Voice Satellite (wake word + hands-free HA Assist) + #5 Voice Match & Vision Match.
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
)

enum class VoiceSatelliteState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR,
}

@Serializable
data class IdentityMatchProfile(
    val personId: String,
    val displayName: String,
    val voiceTag: String = "",
    val visionTag: String = "",
    val preferredTheme: String = "auto",
    val preferredTab: String = "overview",
    val kidMode: Boolean = false,
)

object VoiceSatellitePolicy {
    fun matchesWakeWord(transcript: String, wakeWord: String): Boolean {
        val cleanT = transcript.trim().lowercase()
        val cleanW = wakeWord.trim().lowercase()
        if (cleanW.isEmpty()) return false
        return cleanT.startsWith(cleanW) || cleanT.contains(" $cleanW")
    }

    fun stripWakeWord(transcript: String, wakeWord: String): String {
        val cleanW = wakeWord.trim()
        if (cleanW.isEmpty()) return transcript.trim()
        return transcript.trim()
            .replace(Regex("^${Regex.escape(cleanW)}[,\\s:]*", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    /** #5 Matches an incoming speaker/camera identity label to a household profile. */
    fun matchIdentity(
        profiles: List<IdentityMatchProfile>,
        voiceTag: String? = null,
        visionTag: String? = null,
    ): IdentityMatchProfile? {
        if (!voiceTag.isNullOrBlank()) {
            profiles.firstOrNull { it.voiceTag.equals(voiceTag.trim(), ignoreCase = true) }?.let { return it }
        }
        if (!visionTag.isNullOrBlank()) {
            profiles.firstOrNull { it.visionTag.equals(visionTag.trim(), ignoreCase = true) }?.let { return it }
        }
        return null
    }
}
