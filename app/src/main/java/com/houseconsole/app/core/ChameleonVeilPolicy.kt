package com.houseconsole.app.core

/**
 * 5.1 Chameleon Veil (User-Optional, Default OFF):
 * When enabled on a wall tablet, uncertain presence signals fail-closed into a calm
 * frosted welcome veil hiding private cameras, alarms, bills, and family maps.
 * Only an explicit owner unlock restores full controls until the next trigger or timeout.
 */
object ChameleonVeilPolicy {
    const val DEFAULT_AUTO_SEAL_MS = 5L * 60_000L

    data class Input(
        val featureEnabled: Boolean = false,
        val isWallTablet: Boolean = false,
        val hostingActive: Boolean = false,
        val guestModeActive: Boolean = false,
        val doorbellRinging: Boolean = false,
        val ownerVerifiedProximity: Boolean = false,
        val lastOwnerUnlockMs: Long = 0L,
        val nowMs: Long = 0L,
        val autoSealTimeoutMs: Long = DEFAULT_AUTO_SEAL_MS,
    )

    data class State(
        val isVeiled: Boolean,
        val reason: String,
    )

    fun evaluate(input: Input): State {
        if (!input.featureEnabled) return State(isVeiled = false, reason = "Disabled")
        if (!input.isWallTablet) return State(isVeiled = false, reason = "Personal device")

        val unlockedRecently = input.lastOwnerUnlockMs > 0L &&
            (input.nowMs - input.lastOwnerUnlockMs) in 0L..input.autoSealTimeoutMs
        if (unlockedRecently && !input.doorbellRinging) {
            return State(isVeiled = false, reason = "Owner unlocked")
        }

        return when {
            input.doorbellRinging -> State(isVeiled = true, reason = "Doorbell active")
            input.hostingActive -> State(isVeiled = true, reason = "Hosting mode active")
            input.guestModeActive -> State(isVeiled = true, reason = "Guest mode active")
            !input.ownerVerifiedProximity -> State(isVeiled = true, reason = "Owner away from tablet")
            else -> State(isVeiled = false, reason = "Owner nearby")
        }
    }
}
