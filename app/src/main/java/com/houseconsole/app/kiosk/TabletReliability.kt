package com.houseconsole.app.kiosk

/**
 * Exponential reconnect backoff helper (e.g. Music Assistant / media polling) so unreachable
 * services back off cleanly instead of being hammered every 5 seconds.
 */
class ReconnectBackoff(
    private val stepsMs: LongArray = longArrayOf(2_000L, 5_000L, 10_000L, 20_000L, 60_000L),
) {
    private var failures = 0
    private var nextAllowedMs = 0L

    @Synchronized
    fun failureCount(): Int = failures

    @Synchronized
    fun shouldAttempt(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs >= nextAllowedMs

    @Synchronized
    fun recordFailure(nowMs: Long = System.currentTimeMillis()): Long {
        val idx = failures.coerceAtMost(stepsMs.lastIndex)
        val wait = stepsMs[idx]
        failures++
        nextAllowedMs = nowMs + wait
        return wait
    }

    @Synchronized
    fun recordSuccess() {
        failures = 0
        nextAllowedMs = 0L
    }
}

/**
 * Tracks reloads/config updates occurring while Ambient screensaver is active so waking from
 * ambient always verifies a redraw frame (avoids waking to a stale or black screen).
 */
class WakeRedrawWatchdog {
    @Volatile private var dirtyWhileAmbient = false
    @Volatile private var lastRedrawConfirmMs = 0L

    fun markDataReloaded(ambientActive: Boolean) {
        if (ambientActive) dirtyWhileAmbient = true
    }

    /** Returns true when waking should trigger an explicit redraw / refresh pass. */
    fun consumeNeedsRedrawOnWake(): Boolean {
        val needed = dirtyWhileAmbient
        dirtyWhileAmbient = false
        return needed
    }

    fun confirmRedrawn(nowMs: Long = System.currentTimeMillis()) {
        dirtyWhileAmbient = false
        lastRedrawConfirmMs = nowMs
    }

    fun lastConfirmedAtMs(): Long = lastRedrawConfirmMs
}
