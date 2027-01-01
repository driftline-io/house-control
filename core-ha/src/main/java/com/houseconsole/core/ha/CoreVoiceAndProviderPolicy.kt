package com.houseconsole.core.ha

import kotlinx.serialization.Serializable

/**
 * Pure JVM voice follow-up window, dual-probe WAN connectivity hysteresis,
 * and AI / TTS provider priority waterfall policies shared across modules.
 */
object CoreVoiceAndProviderPolicy {
    const val DEFAULT_FOLLOW_UP_SEC = 8
    val FOLLOW_UP_DURATIONS_SEC = listOf(0, 5, 8, 12)

    const val ROUTING_AUTO = "auto"
    const val AI_LOCAL_GEMMA = "local_gemma"
    const val AI_HA_ASSIST = "ha_assist"
    val DEFAULT_AI_ORDER = listOf(AI_LOCAL_GEMMA, AI_HA_ASSIST)

    const val TTS_HA_SPEAKERS = "ha_tts"
    const val TTS_DEVICE_LOCAL = "device_tts"
    val DEFAULT_TTS_ORDER = listOf(TTS_HA_SPEAKERS, TTS_DEVICE_LOCAL)

    val DEFAULT_PROBE_URLS = listOf(
        "https://connectivitycheck.gstatic.com/generate_204",
        "https://cp.cloudflare.com/generate_204",
    )

    private val CLOSING_PHRASES = setOf(
        "thanks",
        "thank you",
        "thank you very much",
        "done",
        "that's all",
        "thats all",
        "all good",
        "never mind",
        "nevermind",
        "stop",
        "cancel",
        "no thanks",
        "nothing else",
    )

    enum class WanState { UNKNOWN, ONLINE, OFFLINE }

    @Serializable
    data class WanSnapshot(
        val state: WanState = WanState.UNKNOWN,
        val consecutiveFailures: Int = 0,
        val consecutiveSuccesses: Int = 0,
        val checkedAtMs: Long = 0L,
    )

    data class LinkBannerState(
        val text: String,
        val isWarning: Boolean,
        val canRetryHa: Boolean,
    )

    /**
     * Evaluates parallel WAN probe outcomes using hysteresis (`failureThreshold` /
     * `recoveryThreshold`) so transient single-probe blips do not flap status banners.
     */
    fun evaluateWanProbe(
        prev: WanSnapshot,
        probeResults: List<Boolean>,
        nowMs: Long,
        failureThreshold: Int = 2,
        recoveryThreshold: Int = 1,
        osNetworkValidated: Boolean = false,
    ): WanSnapshot {
        val onlineNow = probeResults.any { it }
        val failures = if (onlineNow) 0 else prev.consecutiveFailures + 1
        val successes = if (onlineNow) prev.consecutiveSuccesses + 1 else 0
        val nextState = when (prev.state) {
            WanState.UNKNOWN -> when {
                onlineNow -> WanState.ONLINE
                !osNetworkValidated && failures >= failureThreshold.coerceAtLeast(1) -> WanState.OFFLINE
                osNetworkValidated -> WanState.ONLINE
                else -> WanState.UNKNOWN
            }
            WanState.ONLINE -> if (failures >= failureThreshold.coerceAtLeast(1)) WanState.OFFLINE else WanState.ONLINE
            WanState.OFFLINE -> if (successes >= recoveryThreshold.coerceAtLeast(1)) WanState.ONLINE else WanState.OFFLINE
        }
        return WanSnapshot(
            state = nextState,
            consecutiveFailures = failures,
            consecutiveSuccesses = successes,
            checkedAtMs = nowMs,
        )
    }

    /** Returns whether Home Assistant is using a local LAN URL (falling back to transport type when base URL is not yet resolved). */
    fun isHaConnectedLocally(
        activeBaseUrl: String,
        isLocalUrl: (String) -> Boolean,
        isOnLocalTransport: Boolean = true,
    ): Boolean {
        val clean = activeBaseUrl.trim()
        return if (clean.isNotEmpty()) isLocalUrl(clean) else isOnLocalTransport
    }

    /**
     * Reconciles dual-probe WAN state with provable internet signals:
     * - An online remote (non-local) HA link proves internet reachability immediately.
     * - On non-local connections (e.g. cellular / remote URL), OS-validated internet capability
     *   (`NET_CAPABILITY_VALIDATED`) acts as a fallback if hardcoded probe endpoints fail.
     */
    fun reconcileWanState(
        probedState: WanState,
        haOnline: Boolean,
        haConnectedLocally: Boolean,
        osNetworkValidated: Boolean = false,
    ): WanState {
        if (haOnline && !haConnectedLocally) return WanState.ONLINE
        if (!haConnectedLocally && osNetworkValidated && probedState == WanState.OFFLINE) return WanState.ONLINE
        return probedState
    }

    /** Distinguishes "Local HA healthy, Internet down" from "HA offline". */
    fun formatLinkBanner(
        haOnline: Boolean,
        haConnecting: Boolean,
        wanState: WanState,
        wanMonitorEnabled: Boolean,
        dataAsOfClock: String,
        haConnectedLocally: Boolean = true,
    ): LinkBannerState? {
        val remoteHaProvesInternet = haOnline && !haConnectedLocally
        val wanDown = wanMonitorEnabled && wanState == WanState.OFFLINE && !remoteHaProvesInternet
        if (!haOnline) {
            val base = if (haConnecting) "Reconnecting · data as of $dataAsOfClock" else "Offline · data as of $dataAsOfClock"
            val text = if (wanDown) "$base · No Internet" else base
            return LinkBannerState(text = text, isWarning = true, canRetryHa = true)
        }
        if (wanDown) {
            return LinkBannerState(
                text = "Home Assistant Local OK · Internet Offline",
                isWarning = false,
                canRetryHa = false,
            )
        }
        return null
    }

    data class WaterfallPlan(
        val firstChoice: String?,
        val candidates: List<String>,
        val isAutoMode: Boolean,
    )

    /**
     * Resolves candidate providers for Auto priority waterfall vs Manual single-provider routing.
     * In manual mode (`mode != "auto"`), only the explicitly selected provider is returned when eligible.
     */
    fun planProviderWaterfall(
        routingMode: String,
        priorityOrder: List<String>,
        eligibleProviders: Set<String>,
        defaultOrder: List<String>,
    ): WaterfallPlan {
        val cleanMode = routingMode.trim().lowercase()
        val ordered = (priorityOrder + defaultOrder)
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleanMode.isNotEmpty() && cleanMode != ROUTING_AUTO) {
            val picked = if (cleanMode in eligibleProviders) listOf(cleanMode) else emptyList()
            return WaterfallPlan(
                firstChoice = cleanMode,
                candidates = picked,
                isAutoMode = false,
            )
        }
        val filtered = ordered.filter { it in eligibleProviders }
        return WaterfallPlan(
            firstChoice = filtered.firstOrNull(),
            candidates = filtered,
            isAutoMode = true,
        )
    }

    fun providerDisplayName(id: String): String = when (id.trim().lowercase()) {
        AI_LOCAL_GEMMA -> "On-Device Gemma"
        AI_HA_ASSIST -> "HA Assist"
        TTS_HA_SPEAKERS -> "HA Speakers"
        TTS_DEVICE_LOCAL -> "This Device TTS"
        else -> id
    }

    fun isClosingPhrase(spoken: String): Boolean {
        val norm = spoken.trim().lowercase()
            .replace(Regex("""[.!?,;:'"]+"""), "")
            .replace(Regex("""\s+"""), " ")
        return norm.isNotEmpty() && norm in CLOSING_PHRASES
    }

    fun shouldOpenFollowUpWindow(
        followUpEnabled: Boolean,
        followUpSec: Int,
        lastInputWasVoice: Boolean,
        closingSpoken: Boolean,
        micMutedOrSilenced: Boolean,
        quietHoursActive: Boolean,
    ): Boolean {
        if (!followUpEnabled || followUpSec <= 0) return false
        if (!lastInputWasVoice || closingSpoken) return false
        if (micMutedOrSilenced || quietHoursActive) return false
        return true
    }

    fun remainingFollowUpMs(expiresAtMs: Long, nowMs: Long): Long =
        (expiresAtMs - nowMs).coerceAtLeast(0L)

    const val SENTINEL_STATUS_VERIFIED = "verified"
    const val SENTINEL_STATUS_CAUTION = "caution"
    const val SENTINEL_STATUS_UNKNOWN = "unknown"
    const val SENTINEL_STATUS_RECOMMENDED = "recommended"

    fun normalizeSentinelRowStatus(raw: String): String = when (raw.trim().lowercase()) {
        SENTINEL_STATUS_VERIFIED -> SENTINEL_STATUS_VERIFIED
        SENTINEL_STATUS_CAUTION -> SENTINEL_STATUS_CAUTION
        SENTINEL_STATUS_RECOMMENDED -> SENTINEL_STATUS_RECOMMENDED
        "not_collected" -> "not_collected"
        else -> SENTINEL_STATUS_UNKNOWN
    }

    fun shortSpokenSummaryForSentinel(incident: HouseControlProtocol.SentinelIncidentSnapshot): String {
        val title = EntityHealthDoctor.redactText(incident.title.ifBlank { "Homelab alert" }).take(80)
        return if (incident.status.equals("resolved", ignoreCase = true)) {
            "Resolved: $title."
        } else {
            "The Sentinel report is ready for review: $title."
        }
    }
}
