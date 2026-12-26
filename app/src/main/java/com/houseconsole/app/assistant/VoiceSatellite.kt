package com.houseconsole.app.assistant

import android.media.AudioManager
import android.media.ToneGenerator
import kotlinx.serialization.Serializable

/**
 * #4 Native Voice Satellite (wake word + hands-free HA Assist) + #5 Voice Match & Vision Match
 * + multi-tablet lease arbitration, shared mic ring buffer, and optional wake-word ack cue.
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
    /** Play a soft short beep when the wake word triggers (eyes-free confirmation). */
    val ackBeepEnabled: Boolean = true,
    /** Show a clear muted-mic badge whenever microphone access is revoked or silenced. */
    val micMutedIndicator: Boolean = true,
    /** Setup preset shown above advanced controls: "simple" | "local" | "custom". */
    val setupPreset: String = PRESET_SIMPLE,
    /** Arbitrate multi-tablet wake hits over LAN so only the nearest tablet responds. */
    val multiTabletLeaseEnabled: Boolean = true,
) {
    companion object {
        const val PRESET_SIMPLE = "simple"
        const val PRESET_LOCAL = "local"
        const val PRESET_CUSTOM = "custom"
    }
}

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

/**
 * Multi-tablet wake candidate submitted over `_houseconsole._tcp.` LAN peer discovery so
 * only one room tablet claims the microphone lease when several tablets hear "hey house".
 */
@Serializable
data class LeaseBid(
    val deviceId: String,
    val wakeConfidence: Double,
    val onAcPower: Boolean = true,
    val timestampMs: Long = 0L,
)

data class ActiveCapabilityLease(
    val holderDeviceId: String,
    val acquiredAtMs: Long,
    val expiresAtMs: Long,
    val score: Double,
)

/** Deterministic clean-room multi-tablet mic/voice lease arbiter. */
object CapabilityLeaseArbiter {
    const val DEFAULT_TTL_MS = 8_000L

    fun scoreBid(bid: LeaseBid): Double =
        bid.wakeConfidence.coerceIn(0.0, 1.0) + (if (bid.onAcPower) 0.05 else 0.0)

    /** Picks the winning tablet; breaks ties deterministically by lexicographic `deviceId`. */
    fun electWinner(
        bids: List<LeaseBid>,
        nowMs: Long = System.currentTimeMillis(),
        ttlMs: Long = DEFAULT_TTL_MS,
        existing: ActiveCapabilityLease? = null,
    ): ActiveCapabilityLease? {
        if (existing != null && nowMs < existing.expiresAtMs && bids.none { it.deviceId == existing.holderDeviceId }) {
            return existing
        }
        val fresh = bids.filter { it.deviceId.isNotBlank() && (nowMs - it.timestampMs) <= ttlMs }
        if (fresh.isEmpty()) return null
        val winner = fresh.maxWithOrNull(
            compareBy<LeaseBid> { scoreBid(it) }.thenBy { it.timestampMs }.thenByDescending { it.deviceId },
        ) ?: return null
        return ActiveCapabilityLease(
            holderDeviceId = winner.deviceId,
            acquiredAtMs = nowMs,
            expiresAtMs = nowMs + ttlMs,
            score = scoreBid(winner),
        )
    }
}

/**
 * Single-writer, multi-reader PCM ring buffer allowing one `AudioRecord` stream to fan out
 * frames concurrently to Sound Monitor, Wake-Word detection, and Voice Satellite without contention.
 */
class SharedAudioBuffer(private val capacitySamples: Int = 32_000) {
    private val ring = ShortArray(capacitySamples.coerceAtLeast(256))
    private var writePos = 0L

    @Synchronized
    fun write(frame: ShortArray, count: Int = frame.size) {
        val n = count.coerceIn(0, frame.size)
        for (i in 0 until n) {
            ring[(writePos % ring.size).toInt()] = frame[i]
            writePos++
        }
    }

    @Synchronized
    fun latestSamples(count: Int): ShortArray {
        val avail = minOf(count.coerceAtLeast(0), writePos.coerceAtMost(ring.size.toLong()).toInt())
        val out = ShortArray(avail)
        val start = writePos - avail
        for (i in 0 until avail) {
            out[i] = ring[((start + i) % ring.size).toInt()]
        }
        return out
    }

    @Synchronized
    fun totalSamplesWritten(): Long = writePos
}

/** Soft, non-intrusive audio ack beep when wake word fires (never throws on headless/muted devices). */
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
