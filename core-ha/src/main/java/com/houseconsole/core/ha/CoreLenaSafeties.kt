package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Clean-room safety, acoustic barge-in, prompt firewall, automation-respect, and ephemeral voice/tone
 * engines for House Control (#1–#4). Pure JVM with zero Android dependencies so :core-ha, Android,
 * HA Python, and iOS share identical behaviour and test coverage.
 */

/* -------------------------------------------------------------------------- */
/* 1. EMERGENCY ESCALATION HARDENING (SPARK-SAFE GAS, RE-NAG, AWAY-SPLIT,     */
/*    UNAVAILABLE != CLEAR, AND 1-TAP 45S REHEARSAL)                           */
/* -------------------------------------------------------------------------- */

enum class EmergencyHazardKind { FIRE, CO, GAS, LEAK, ALARM, SAFETY }

enum class AckOrigin { HOME_CONSOLE, PHONE_AT_HOME, PHONE_AWAY }

data class EmergencyAckOutcome(
    val silenceThisDevice: Boolean,
    val silenceHomeRooms: Boolean,
    val silenceOtherPhones: Boolean,
    val offerQuietRoomsButton: Boolean,
    val statusNote: String,
)

@Serializable
data class LatchedHazardSensor(
    val entityId: String,
    val name: String,
    val kindName: String,
    val latchedSinceMs: Long,
    val sensorOfflineNow: Boolean = false,
)

data class HazardSensorReading(
    val entityId: String,
    val name: String,
    val kind: EmergencyHazardKind,
    val available: Boolean,
    val active: Boolean,
)

@Serializable
data class EmergencyRehearsalReport(
    val id: String,
    val passed: Boolean,
    val status: String,
    val roomSpeakerCount: Int,
    val phoneTargetCount: Int,
    val valveEntityIds: List<String> = emptyList(),
    val valveRespondedWithin45s: Boolean = false,
    val detail: String,
    val timestampMs: Long,
)

object EmergencyEscalationPolicy {
    val RE_NAG_SCHEDULE_MS = longArrayOf(30_000L, 120_000L, 300_000L, 900_000L)
    const val REHEARSAL_VALVE_TIMEOUT_MS = 45_000L

    /** Spark-safe gas rule: combustible gas leaks MUST NOT toggle switches, lights, or relays. */
    fun isSparkSafeHazard(kind: EmergencyHazardKind): Boolean = kind == EmergencyHazardKind.GAS

    /** Fire/smoke/CO must never close water valves so sprinklers & firefighters keep pressure. */
    fun preservesSprinklerWater(kind: EmergencyHazardKind): Boolean =
        kind == EmergencyHazardKind.FIRE || kind == EmergencyHazardKind.CO || kind == EmergencyHazardKind.GAS

    fun kindFromName(raw: String): EmergencyHazardKind = when (raw.trim().lowercase()) {
        "fire", "smoke" -> EmergencyHazardKind.FIRE
        "co", "carbon_monoxide" -> EmergencyHazardKind.CO
        "gas" -> EmergencyHazardKind.GAS
        "leak", "moisture" -> EmergencyHazardKind.LEAK
        "alarm" -> EmergencyHazardKind.ALARM
        else -> EmergencyHazardKind.SAFETY
    }

    fun nextRenagDelayMs(nagCount: Int): Long =
        RE_NAG_SCHEDULE_MS[nagCount.coerceIn(0, RE_NAG_SCHEDULE_MS.lastIndex)]

    fun isRenagDue(startedAtMs: Long, lastNagAtMs: Long, nagCount: Int, nowMs: Long): Boolean {
        if (startedAtMs <= 0L || nowMs <= startedAtMs) return false
        val anchor = max(startedAtMs, lastNagAtMs)
        return (nowMs - anchor) >= nextRenagDelayMs(nagCount)
    }

    fun resolveAckOutcome(origin: AckOrigin, forceQuietRooms: Boolean = false): EmergencyAckOutcome =
        if (origin == AckOrigin.PHONE_AWAY && !forceQuietRooms) {
            EmergencyAckOutcome(
                silenceThisDevice = true,
                silenceHomeRooms = false,
                silenceOtherPhones = false,
                offerQuietRoomsButton = true,
                statusNote = "Phone silenced — home rooms stay loud until quieted.",
            )
        } else {
            EmergencyAckOutcome(
                silenceThisDevice = true,
                silenceHomeRooms = true,
                silenceOtherPhones = true,
                offerQuietRoomsButton = false,
                statusNote = "Acknowledged across phones & rooms.",
            )
        }

    /**
     * `unavailable != clear`: once a life-safety hazard triggers active, it stays latched if the sensor
     * loses power or burns through (`!available`), only releasing on explicit clean `"off"` (`available && !active`).
     */
    fun updateLatchedHazards(
        previous: Map<String, LatchedHazardSensor>,
        readings: List<HazardSensorReading>,
        nowMs: Long,
    ): Map<String, LatchedHazardSensor> {
        val next = LinkedHashMap<String, LatchedHazardSensor>()
        for (r in readings) {
            if (r.kind !in setOf(EmergencyHazardKind.FIRE, EmergencyHazardKind.CO, EmergencyHazardKind.GAS, EmergencyHazardKind.SAFETY)) {
                continue
            }
            val prev = previous[r.entityId]
            when {
                r.available && r.active -> next[r.entityId] = LatchedHazardSensor(
                    entityId = r.entityId,
                    name = r.name,
                    kindName = r.kind.name.lowercase(),
                    latchedSinceMs = prev?.latchedSinceMs ?: nowMs,
                    sensorOfflineNow = false,
                )
                !r.available && prev != null -> next[r.entityId] = prev.copy(sensorOfflineNow = true)
            }
        }
        return next
    }

    fun evaluateRehearsal(
        id: String,
        roomSpeakerCount: Int,
        phoneTargetCount: Int,
        valveIds: List<String>,
        valveResponseMs: Long?,
        nowMs: Long,
    ): EmergencyRehearsalReport {
        val hasAudioOrPhone = roomSpeakerCount > 0 || phoneTargetCount > 0
        val valveOk = when {
            valveIds.isEmpty() -> true
            valveResponseMs == null -> false
            else -> valveResponseMs in 0L..REHEARSAL_VALVE_TIMEOUT_MS
        }
        val passed = hasAudioOrPhone && valveOk
        val status = when {
            !hasAudioOrPhone -> "NO_TARGETS"
            valveIds.isNotEmpty() && !valveOk -> "VALVE_TIMEOUT"
            valveIds.isEmpty() -> "PASS_NO_VALVE"
            else -> "PASSED"
        }
        val detail = buildString {
            append("$roomSpeakerCount room speaker${if (roomSpeakerCount == 1) "" else "s"}, ")
            append("$phoneTargetCount phone target${if (phoneTargetCount == 1) "" else "s"}")
            if (valveIds.isEmpty()) {
                append(" · No shutoff valve configured")
            } else if (valveOk && valveResponseMs != null) {
                append(" · Shutoff valve checked in ${valveResponseMs / 1000.0}s (< 45s)")
            } else {
                append(" · Shutoff valve did not confirm within 45s")
            }
        }
        return EmergencyRehearsalReport(
            id = id,
            passed = passed,
            status = status,
            roomSpeakerCount = roomSpeakerCount,
            phoneTargetCount = phoneTargetCount,
            valveEntityIds = valveIds,
            valveRespondedWithin45s = valveOk && valveIds.isNotEmpty(),
            detail = detail,
            timestampMs = nowMs,
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 2. ACOUSTIC BARGE-IN & 2S-ON / 2S-OFF ALARM RING PAUSES                    */
/* -------------------------------------------------------------------------- */

data class RingPausePhase(
    val isRingingBurst: Boolean,
    val shouldOpenMic: Boolean,
    val msUntilPhaseChange: Long,
)

object RingPauseCadence {
    const val RING_MS = 2_000L
    const val PAUSE_MS = 2_000L
    const val PERIOD_MS = RING_MS + PAUSE_MS
    const val TAIL_GUARD_MS = 120L

    fun phaseAt(elapsedMs: Long): RingPausePhase {
        val pos = ((elapsedMs % PERIOD_MS) + PERIOD_MS) % PERIOD_MS
        return if (pos < RING_MS) {
            RingPausePhase(isRingingBurst = true, shouldOpenMic = false, msUntilPhaseChange = RING_MS - pos)
        } else {
            val pausePos = pos - RING_MS
            val cleanWindow = pausePos in TAIL_GUARD_MS until (PAUSE_MS - 50L)
            RingPausePhase(isRingingBurst = false, shouldOpenMic = cleanWindow, msUntilPhaseChange = PERIOD_MS - pos)
        }
    }
}

/** 4-second rolling PCM reference ring buffer for external/internal speaker echo subtraction. */
class RewindAudioRingBuffer(val capacitySamples: Int = 64_000) {
    private val buf = FloatArray(capacitySamples.coerceAtLeast(256))
    private var writePos = 0
    private var filled = 0

    @Synchronized
    fun write(samples: FloatArray) {
        for (s in samples) {
            buf[writePos] = s
            writePos = (writePos + 1) % buf.size
            if (filled < buf.size) filled++
        }
    }

    @Synchronized
    fun readTail(count: Int): FloatArray {
        val n = count.coerceIn(0, filled)
        val out = FloatArray(n)
        var idx = (writePos - n + buf.size) % buf.size
        for (i in 0 until n) {
            out[i] = buf[idx]
            idx = (idx + 1) % buf.size
        }
        return out
    }
}

data class EchoCleanResult(
    val cleaned: FloatArray,
    val estimatedLagSamples: Int,
    val reductionDb: Double,
)

object AcousticEchoSubtractor {
    private val STOP_WORDS = listOf("stop", "dismiss", "cancel alarm", "silence", "quiet", "snooze")

    fun estimateLagSamples(ref: FloatArray, mic: FloatArray, maxLag: Int = 1600): Int {
        if (ref.isEmpty() || mic.isEmpty()) return 0
        val overlap = min(ref.size, mic.size)
        if (overlap < 16) return 0
        var bestLag = 0
        var bestCorr = Double.NEGATIVE_INFINITY
        val limit = min(maxLag, max(0, ref.size - mic.size))
        for (lag in 0..limit step 4) {
            var corr = 0.0
            val cmp = min(mic.size, ref.size - lag)
            for (i in 0 until cmp) {
                corr += ref[i + lag] * mic[i]
            }
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        return bestLag
    }

    fun subtractEcho(ref: FloatArray, mic: FloatArray, lag: Int = 0, stepSize: Float = 0.35f): EchoCleanResult {
        val out = mic.copyOf()
        if (ref.isEmpty() || mic.isEmpty()) return EchoCleanResult(out, 0, 0.0)
        val safeLag = lag.coerceIn(0, max(0, ref.size - 1))
        var inEnergy = 0.0
        var outEnergy = 0.0
        var w = 1.0
        val mu = stepSize.coerceIn(0.05f, 0.9f).toDouble()
        for (i in mic.indices) {
            val rIdx = i + safeLag
            val r = if (rIdx in ref.indices) ref[rIdx].toDouble() else 0.0
            val m = mic[i].toDouble()
            inEnergy += m * m
            val err = m - w * r
            val norm = r * r + 1e-4
            w = (w + (mu * err * r) / norm).coerceIn(-2.0, 2.0)
            out[i] = err.toFloat().coerceIn(-1.0f, 1.0f)
            outEnergy += err * err
        }
        val db = if (inEnergy > 1e-9 && outEnergy > 1e-9) {
            10.0 * kotlin.math.log10(inEnergy / outEnergy)
        } else 0.0
        return EchoCleanResult(out, safeLag, db)
    }

    private val STOP_WORD_REGEXES = STOP_WORDS.map { Regex("""\b${Regex.escape(it)}\b""") }

    fun isStopIntent(transcript: String): Boolean {
        val norm = transcript.trim().lowercase()
        if (norm.isEmpty()) return false
        return STOP_WORD_REGEXES.any { it.containsMatchIn(norm) }
    }
}

/* -------------------------------------------------------------------------- */
/* 3. PROMPT-INJECTION FIREWALL & KEPT-QUIET / 14-DAY AUTOMATION RESPECT     */
/* -------------------------------------------------------------------------- */

enum class AiPromptMode { INTERACTIVE_USER_QUERY, BACKGROUND_SUMMARY, VISION_CAPTION, DIGEST_SUMMARY }

@Serializable
data class KeptQuietEntry(
    val id: String,
    val ruleId: String,
    val ruleTitle: String,
    val reasonCode: String,
    val reasonText: String,
    val timestampMs: Long,
)

@Serializable
data class AutomationRespectWindow(
    val ruleKey: String,
    val ruleTitle: String,
    val undoneAtMs: Long,
    val pausedUntilMs: Long,
)

object PromptInjectionFirewall {
    private val WHITESPACE_CTRL_REGEX = Regex("[\r\n\t]+")
    private val CTRL_CHARS_REGEX = Regex("[\\x00-\\x1F\\x7F]")
    private val INJECTION_PATTERNS = listOf(
        Regex("""(?i)ignore\s+(all\s+|previous\s+|prior\s+)*instructions?"""),
        Regex("""(?i)</?\s*(system|tool_call|function_call|assistant|developer)[^>]*>"""),
        Regex("""(?i)\b(call_service|homeassistant\.|shell_command|python_script|lock\.unlock)\b"""),
    )

    fun isToolExecutionAllowed(mode: AiPromptMode): Boolean = mode == AiPromptMode.INTERACTIVE_USER_QUERY

    fun sanitizeUntrustedHaText(raw: String, maxLen: Int = 160): String {
        var cleaned = raw.replace(WHITESPACE_CTRL_REGEX, " ").replace(CTRL_CHARS_REGEX, "")
        for (pat in INJECTION_PATTERNS) {
            cleaned = cleaned.replace(pat, "[filtered]")
        }
        return cleaned.trim().take(maxLen)
    }

    fun detectInjectionAttempt(raw: String): Boolean =
        INJECTION_PATTERNS.any { it.containsMatchIn(raw) }
}

object AutomationRespectPolicy {
    const val MANUAL_UNDO_BACKOFF_MS = 14L * 86_400_000L
    const val MAX_KEPT_QUIET_LOG = 40

    fun createBackoffWindow(ruleKey: String, ruleTitle: String, nowMs: Long): AutomationRespectWindow =
        AutomationRespectWindow(
            ruleKey = ruleKey,
            ruleTitle = ruleTitle,
            undoneAtMs = nowMs,
            pausedUntilMs = nowMs + MANUAL_UNDO_BACKOFF_MS,
        )

    fun isSuppressed(window: AutomationRespectWindow?, nowMs: Long): Boolean =
        window != null && nowMs < window.pausedUntilMs

    fun appendKeptQuiet(log: List<KeptQuietEntry>, entry: KeptQuietEntry): List<KeptQuietEntry> =
        (listOf(entry) + log).distinctBy { "${it.ruleId}:${it.reasonCode}:${it.timestampMs / 60_000L}" }.take(MAX_KEPT_QUIET_LOG)
}

/* -------------------------------------------------------------------------- */
/* 4. VOICE SPEAKER-ID CONFIRMATION & EPHEMERAL 5M TONE HINTS                 */
/* -------------------------------------------------------------------------- */

enum class VoiceMatchConfidence { CONFIDENT, MAYBE_ASK_FIRST, UNKNOWN }

@Serializable
data class SpeakerVoicePrint(
    val personId: String,
    val displayName: String,
    val embedding: List<Float>,
)

data class VoiceMatchResult(
    val confidence: VoiceMatchConfidence,
    val personId: String? = null,
    val displayName: String = "Guest",
    val score: Double = 0.0,
    val confirmationPrompt: String? = null,
)

enum class ToneHint { NEUTRAL, WHISPER, LOW, UPSET, HAPPY }

data class SpeakerSegment(val speakerHint: String?, val utterance: String)

data class EphemeralToneObservation(
    val personId: String?,
    val hint: ToneHint,
    val replyVolumeScale: Float,
    val observedAtMs: Long,
)

object VoiceIdentityAndTone {
    const val CONFIDENT_THRESHOLD = 0.80
    const val ASK_FIRST_THRESHOLD = 0.62
    const val TONE_TTL_MS = 5 * 60_000L

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0.0
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble(); val bv = b[i].toDouble()
            dot += av * bv; na += av * av; nb += bv * bv
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom > 1e-9) (dot / denom).coerceIn(-1.0, 1.0) else 0.0
    }

    fun matchSpeaker(sample: List<Float>, profiles: List<SpeakerVoicePrint>): VoiceMatchResult {
        if (sample.isEmpty() || profiles.isEmpty()) return VoiceMatchResult(VoiceMatchConfidence.UNKNOWN)
        var best: SpeakerVoicePrint? = null
        var bestScore = -1.0
        for (p in profiles) {
            val s = cosineSimilarity(sample, p.embedding)
            if (s > bestScore) { bestScore = s; best = p }
        }
        val matched = best ?: return VoiceMatchResult(VoiceMatchConfidence.UNKNOWN)
        return when {
            bestScore >= CONFIDENT_THRESHOLD -> VoiceMatchResult(VoiceMatchConfidence.CONFIDENT, matched.personId, matched.displayName, bestScore)
            bestScore >= ASK_FIRST_THRESHOLD -> VoiceMatchResult(
                VoiceMatchConfidence.MAYBE_ASK_FIRST,
                matched.personId,
                matched.displayName,
                bestScore,
                confirmationPrompt = "Sounded like ${matched.displayName} — was that you?",
            )
            else -> VoiceMatchResult(VoiceMatchConfidence.UNKNOWN, null, "Guest", bestScore.coerceAtLeast(0.0))
        }
    }

    private val SPEAKER_SPLIT_REGEX = Regex("""\s*[;|/]\s*|\s+(?=(?:no,?\s+|actually\s+|[A-Z][a-z]+:))""")

    fun splitMultiSpeakerUtterance(text: String): List<SpeakerSegment> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()
        val parts = cleaned.split(SPEAKER_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return parts.map { seg ->
            val colonIdx = seg.indexOf(':')
            if (colonIdx in 2..20) {
                SpeakerSegment(seg.substring(0, colonIdx).trim(), seg.substring(colonIdx + 1).trim())
            } else {
                SpeakerSegment(null, seg)
            }
        }.filter { it.utterance.isNotEmpty() }
    }

    fun classifyTone(rms: Float, baselineRms: Float, zeroCrossingRatio: Float): ToneHint {
        if (baselineRms <= 1e-5f || rms <= 0f) return ToneHint.NEUTRAL
        val ratio = rms / baselineRms
        return when {
            ratio < 0.42f && zeroCrossingRatio > 0.25f -> ToneHint.WHISPER
            ratio < 0.55f -> ToneHint.LOW
            ratio > 1.85f -> ToneHint.UPSET
            ratio in 1.15f..1.55f && zeroCrossingRatio < 0.22f -> ToneHint.HAPPY
            else -> ToneHint.NEUTRAL
        }
    }

    fun replyVolumeScale(hint: ToneHint): Float = when (hint) {
        ToneHint.WHISPER -> 0.35f
        ToneHint.LOW -> 0.65f
        ToneHint.UPSET -> 0.80f
        ToneHint.HAPPY, ToneHint.NEUTRAL -> 1.0f
    }

    fun pruneExpiredTones(list: List<EphemeralToneObservation>, nowMs: Long): List<EphemeralToneObservation> =
        list.filter { nowMs - it.observedAtMs in 0L..TONE_TTL_MS }
}
