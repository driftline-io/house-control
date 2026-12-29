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

/**
 * FIFO-bounded key set for long-running 24/7 wall tablets so deduplication caches
 * never grow without limit across days of operation.
 */
class BoundedKeySet(
    private val maxSize: Int = 512,
) {
    private val lock = Any()
    private val keys = LinkedHashSet<String>()

    init {
        require(maxSize > 0) { "maxSize must be positive" }
    }

    operator fun contains(key: String): Boolean = synchronized(lock) { key in keys }

    fun add(key: String): Boolean = synchronized(lock) {
        if (key in keys) return false
        while (keys.size >= maxSize) {
            val it = keys.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            } else {
                break
            }
        }
        keys.add(key)
    }

    operator fun plusAssign(key: String) {
        add(key)
    }

    fun clear() = synchronized(lock) { keys.clear() }

    fun size(): Int = synchronized(lock) { keys.size }
}

/**
 * Bounded timestamp map that prunes inactive/expired anomaly start timestamps so
 * 24/7 tablet monitors cannot accumulate unbounded entity tracking state.
 */
class BoundedTimestampMap(
    private val maxSize: Int = 256,
    private val maxAgeMs: Long = 48L * 3_600_000L,
) {
    private val lock = Any()
    private val timestamps = LinkedHashMap<String, Long>()

    init {
        require(maxSize > 0) { "maxSize must be positive" }
    }

    fun recordOrElapsedMs(
        key: String,
        active: Boolean,
        fallbackStartMs: Long,
        nowMs: Long,
    ): Long = synchronized(lock) {
        if (!active) {
            timestamps.remove(key)
            return 0L
        }
        if (timestamps.size >= maxSize) {
            val expIt = timestamps.entries.iterator()
            while (expIt.hasNext()) {
                val entry = expIt.next()
                if (entry.key != key && (nowMs - entry.value) > maxAgeMs) {
                    expIt.remove()
                }
            }
            val oldestIt = timestamps.entries.iterator()
            while (timestamps.size >= maxSize && key !in timestamps && oldestIt.hasNext()) {
                oldestIt.next()
                oldestIt.remove()
            }
        }
        val startedAt = timestamps.getOrPut(key) { minOf(nowMs, fallbackStartMs) }
        (nowMs - startedAt).coerceAtLeast(0L)
    }

    fun clear() = synchronized(lock) { timestamps.clear() }

    fun size(): Int = synchronized(lock) { timestamps.size }
}

/**
 * Pure demand-gating rules deciding whether background hardware/polling loops need to run,
 * preventing unnecessary wakeups and sensor listeners on idle handheld phones.
 */
object BackgroundLoopPolicy {
    fun shouldRunTabletSensors(presenceEnabled: Boolean, isWallMode: Boolean): Boolean =
        presenceEnabled && isWallMode

    fun shouldRunTabletSensors(
        presenceEnabled: Boolean,
        publishHaSensors: Boolean,
        isWallMode: Boolean,
    ): Boolean = presenceEnabled && (isWallMode || publishHaSensors)

    fun shouldRunNxtpaperBridge(
        isSupportedDevice: Boolean,
        isWallMode: Boolean,
        isUiForeground: Boolean,
    ): Boolean = isSupportedDevice && (isWallMode || isUiForeground)

    fun shouldEvaluateFamilyAlerts(
        isOnline: Boolean,
        hasAlertRules: Boolean,
        hasLocatorTracking: Boolean,
    ): Boolean = isOnline && (hasAlertRules || hasLocatorTracking)

    fun shouldRunAssistantTick(
        isWallMode: Boolean,
        brainEnabled: Boolean,
        isUiForeground: Boolean,
    ): Boolean = isWallMode || brainEnabled || isUiForeground
}
