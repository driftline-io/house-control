package com.houseconsole.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NextGenMagicEnginesTest {

    @Test
    fun chameleonVeilStaysOffWhenDisabledAndFailsClosedWhenEnabled() {
        val disabled = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(featureEnabled = false, isWallTablet = true, hostingActive = true),
        )
        assertFalse(disabled.isVeiled)

        val veiled = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(featureEnabled = true, isWallTablet = true, ownerVerifiedProximity = false),
        )
        assertTrue(veiled.isVeiled)

        val unlocked = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(
                featureEnabled = true,
                isWallTablet = true,
                ownerVerifiedProximity = false,
                lastOwnerUnlockMs = 1_000L,
                nowMs = 60_000L,
            ),
        )
        assertFalse(unlocked.isVeiled)

        val doorbellOverridesUnlock = ChameleonVeilPolicy.evaluate(
            ChameleonVeilPolicy.Input(
                featureEnabled = true,
                isWallTablet = true,
                doorbellRinging = true,
                lastOwnerUnlockMs = 1_000L,
                nowMs = 60_000L,
            ),
        )
        assertTrue(doorbellOverridesUnlock.isVeiled)
    }

    @Test
    fun housePulsePrioritizesUrgentOverOpenEntryOverArrivingOverSurplus() {
        assertEquals(HousePulseEngine.State.CALM, HousePulseEngine.evaluate().state)
        assertEquals(HousePulseEngine.State.SURPLUS, HousePulseEngine.evaluate(hasFreeSolarSurplus = true).state)
        assertEquals(HousePulseEngine.State.ARRIVING, HousePulseEngine.evaluate(isSomeoneArrivingSoon = true, hasFreeSolarSurplus = true).state)
        assertEquals(HousePulseEngine.State.OPEN_ENTRY, HousePulseEngine.evaluate(hasOpenEntry = true, isSomeoneArrivingSoon = true).state)
        assertEquals(HousePulseEngine.State.ALERT, HousePulseEngine.evaluate(hasUrgentAlert = true, hasOpenEntry = true).state)
        assertEquals(HousePulseEngine.State.OPEN_ENTRY, HousePulseEngine.State.fromCode(3))
    }
}
