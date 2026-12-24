package com.houseconsole.app.doorbell

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoorbellCallPolicyTest {

    @Test
    fun firstHydrationNeverFalseRingsEvenWhenChimeExists() {
        val res = DoorbellCallPolicy.evaluateRing(
            hydrated = false,
            lastChime = null,
            currentChime = "event.doorbell|2026-12-24T10:00:00Z|100.0",
            entitiesNonEmpty = true,
            config = AppConfig(),
            isTabletMode = false,
            hasDoorbellCamera = true,
            isRestricted = false,
        )
        assertTrue(res.hydrated)
        assertEquals("event.doorbell|2026-12-24T10:00:00Z|100.0", res.lastChime)
        assertFalse(res.shouldFire)
    }

    @Test
    fun emptyEntitiesKeepListenerUnhydrated() {
        val res = DoorbellCallPolicy.evaluateRing(
            hydrated = false,
            lastChime = null,
            currentChime = null,
            entitiesNonEmpty = false,
            config = AppConfig(),
            isTabletMode = false,
            hasDoorbellCamera = false,
            isRestricted = false,
        )
        assertFalse(res.hydrated)
        assertNull(res.lastChime)
        assertFalse(res.shouldFire)
    }

    @Test
    fun unchangedChimeDoesNotFireAndChangedChimeFiresWhenAllowed() {
        val prev = "event.doorbell|1|10.0"
        val unchanged = DoorbellCallPolicy.evaluateRing(
            hydrated = true,
            lastChime = prev,
            currentChime = prev,
            entitiesNonEmpty = true,
            config = AppConfig(),
            isTabletMode = false,
            hasDoorbellCamera = true,
            isRestricted = false,
        )
        assertFalse(unchanged.shouldFire)

        val next = "event.doorbell|2|20.0"
        val changed = DoorbellCallPolicy.evaluateRing(
            hydrated = true,
            lastChime = prev,
            currentChime = next,
            entitiesNonEmpty = true,
            config = AppConfig(),
            isTabletMode = false,
            hasDoorbellCamera = true,
            isRestricted = false,
        )
        assertTrue(changed.shouldFire)
        assertEquals(next, changed.lastChime)
    }

    @Test
    fun restrictedPhoneDisabledOrMissingCameraSuppressRing() {
        val prev = "event.doorbell|1|10.0"
        val next = "event.doorbell|2|20.0"

        assertFalse(
            DoorbellCallPolicy.evaluateRing(
                hydrated = true,
                lastChime = prev,
                currentChime = next,
                entitiesNonEmpty = true,
                config = AppConfig(),
                isTabletMode = false,
                hasDoorbellCamera = true,
                isRestricted = true,
            ).shouldFire,
        )
        assertFalse(
            DoorbellCallPolicy.evaluateRing(
                hydrated = true,
                lastChime = prev,
                currentChime = next,
                entitiesNonEmpty = true,
                config = AppConfig(entities = EntityConfig(doorbellPopupOnPhones = false)),
                isTabletMode = false,
                hasDoorbellCamera = true,
                isRestricted = false,
            ).shouldFire,
        )
        assertFalse(
            DoorbellCallPolicy.evaluateRing(
                hydrated = true,
                lastChime = prev,
                currentChime = next,
                entitiesNonEmpty = true,
                config = AppConfig(),
                isTabletMode = false,
                hasDoorbellCamera = false,
                isRestricted = false,
            ).shouldFire,
        )
    }

    @Test
    fun notificationCooldownAndQuietHoursWork() {
        assertTrue(DoorbellCallPolicy.shouldFireCallNotification(nowMs = 1_000L, lastFiredMs = 0L))
        assertFalse(DoorbellCallPolicy.shouldFireCallNotification(nowMs = 5_000L, lastFiredMs = 1_000L))
        assertTrue(DoorbellCallPolicy.shouldFireCallNotification(nowMs = 10_000L, lastFiredMs = 1_000L))
        assertTrue(DoorbellCallPolicy.shouldFireCallNotification(nowMs = 1_500L, lastFiredMs = 1_000L, isTest = true))

        assertTrue(DoorbellCallPolicy.isQuietHour(22))
        assertTrue(DoorbellCallPolicy.isQuietHour(3))
        assertFalse(DoorbellCallPolicy.isQuietHour(12))
    }
}
