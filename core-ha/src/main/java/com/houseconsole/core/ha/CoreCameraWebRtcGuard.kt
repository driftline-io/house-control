package com.houseconsole.core.ha

import kotlin.math.ceil

/**
 * Thread-safe Nest/HA WebRTC offer burst guard and HTTP 429 circuit breaker.
 * Prevents camera wall opens, sheet auto-retries, and duplicate reconnects from exhausting
 * Google Nest SDM's per-minute `ExecuteDeviceCommand` / `GenerateWebRtcStream` rate limits.
 */
class CoreCameraWebRtcGuard(
    private val minEntityIntervalMs: Long = 2_500L,
    private val burstWindowMs: Long = 10_000L,
    private val maxOffersPerBurst: Int = 4,
    private val rollingWindowMs: Long = 60_000L,
    private val maxOffersPerMinute: Int = 8,
    private val rateLimitStepsMs: List<Long> = listOf(20_000L, 45_000L, 90_000L),
) {
    data class OfferDecision(
        val allowed: Boolean,
        val reason: String? = null,
        val retryAfterMs: Long = 0L,
        val isRateLimit: Boolean = false,
    )

    private val inFlight = LinkedHashSet<String>()
    private val lastEntityOfferMs = HashMap<String, Long>()
    private val offerTimestamps = ArrayDeque<Long>()
    private var consecutiveRateLimits = 0
    private var rateLimitUntilMs = 0L

    @Synchronized
    fun tryAcquireOffer(entityId: String, nowMs: Long = System.currentTimeMillis()): OfferDecision {
        if (nowMs < rateLimitUntilMs) {
            val remaining = rateLimitUntilMs - nowMs
            val secs = ceil(remaining / 1000.0).toInt().coerceAtLeast(1)
            return OfferDecision(
                allowed = false,
                reason = "rate_limit_429:${secs}s",
                retryAfterMs = remaining,
                isRateLimit = true,
            )
        }
        if (entityId in inFlight) {
            return OfferDecision(
                allowed = false,
                reason = "offer_in_flight",
                retryAfterMs = 1_500L,
            )
        }
        val prevEntityMs = lastEntityOfferMs[entityId]
        if (prevEntityMs != null && nowMs - prevEntityMs < minEntityIntervalMs) {
            return OfferDecision(
                allowed = false,
                reason = "burst_guard",
                retryAfterMs = (minEntityIntervalMs - (nowMs - prevEntityMs)).coerceAtLeast(250L),
            )
        }
        pruneOldTimestamps(nowMs)
        val burstCount = offerTimestamps.count { nowMs - it < burstWindowMs }
        if (burstCount >= maxOffersPerBurst) {
            val oldestInBurst = offerTimestamps.firstOrNull { nowMs - it < burstWindowMs } ?: nowMs
            val waitMs = (burstWindowMs - (nowMs - oldestInBurst)).coerceAtLeast(250L)
            return OfferDecision(allowed = false, reason = "burst_guard", retryAfterMs = waitMs)
        }
        if (offerTimestamps.size >= maxOffersPerMinute) {
            val oldest = offerTimestamps.firstOrNull() ?: nowMs
            val waitMs = (rollingWindowMs - (nowMs - oldest)).coerceAtLeast(500L)
            return OfferDecision(allowed = false, reason = "burst_guard", retryAfterMs = waitMs)
        }
        inFlight += entityId
        lastEntityOfferMs[entityId] = nowMs
        offerTimestamps.addLast(nowMs)
        return OfferDecision(allowed = true)
    }

    @Synchronized
    fun recordOfferFinished(
        entityId: String,
        succeeded: Boolean,
        errorMessage: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        inFlight.remove(entityId)
        if (succeeded) {
            consecutiveRateLimits = 0
            rateLimitUntilMs = 0L
        } else if (isRateLimitError(errorMessage)) {
            consecutiveRateLimits += 1
            val steps = rateLimitStepsMs.ifEmpty { listOf(20_000L) }
            val idx = (consecutiveRateLimits - 1).coerceIn(0, steps.lastIndex)
            val cooldown = steps[idx].coerceAtLeast(1_000L)
            rateLimitUntilMs = maxOf(rateLimitUntilMs, nowMs + cooldown)
        }
    }

    @Synchronized
    fun releaseInFlight(entityId: String) {
        inFlight.remove(entityId)
    }

    @Synchronized
    fun rateLimitRemainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        (rateLimitUntilMs - nowMs).coerceAtLeast(0L)

    @Synchronized
    fun reset() {
        inFlight.clear()
        lastEntityOfferMs.clear()
        offerTimestamps.clear()
        consecutiveRateLimits = 0
        rateLimitUntilMs = 0L
    }

    private fun pruneOldTimestamps(nowMs: Long) {
        while (offerTimestamps.isNotEmpty() && nowMs - offerTimestamps.first() >= rollingWindowMs) {
            offerTimestamps.removeFirst()
        }
    }

    companion object {
        fun isRateLimitError(raw: String?): Boolean {
            val msg = raw?.trim()?.lowercase().orEmpty()
            if (msg.isEmpty()) return false
            return "429" in msg ||
                "resource_exhausted" in msg ||
                "too many requests" in msg ||
                "rate limit" in msg ||
                "rate_limit" in msg ||
                "quota" in msg ||
                "throttl" in msg
        }
    }
}
