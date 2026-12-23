package com.houseconsole.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class AudioSyncAlarmPeerTest {

    @Test
    fun audioSyncPlannerComputesClampedDelayAndBlocksUnsafeUrls() {
        assertEquals(0L, AudioSyncPlanner.computeStartDelayMs(null, 1_000L))
        assertEquals(0L, AudioSyncPlanner.computeStartDelayMs(900L, 1_000L))
        assertEquals(1_250L, AudioSyncPlanner.computeStartDelayMs(2_250L, 1_000L))
        assertEquals(5_000L, AudioSyncPlanner.computeStartDelayMs(20_000L, 1_000L))
        assertEquals(1_050L, AudioSyncPlanner.computeStartDelayMs(2_250L, 1_000L, clockOffsetMs = 200L))

        assertTrue(AudioSyncPlanner.isAllowedAudioStreamUrl("https://stream.example.com/live.mp3"))
        assertTrue(AudioSyncPlanner.isAllowedAudioStreamUrl("http://192.168.1.50:8095/track.flac"))
        assertFalse(AudioSyncPlanner.isAllowedAudioStreamUrl("http://evil.example.com/track.mp3"))
        assertFalse(AudioSyncPlanner.isAllowedAudioStreamUrl("file:///etc/passwd"))
        assertFalse(AudioSyncPlanner.isAllowedAudioStreamUrl("https://user:pass@stream.example.com/live.mp3"))
    }

    @Test
    fun offlineAlarmMathSchedulesEarliestEnabledOccurrenceInZone() {
        val zone = ZoneId.of("Australia/Sydney")
        val now = ZonedDateTime.of(2026, 12, 23, 6, 30, 0, 0, zone) // Wednesday (3)
        val disabled = LocalAlarm(id = "a0", hour = 6, minute = 45, enabled = false)
        val morning = LocalAlarm(id = "a1", hour = 7, minute = 0, weekdays = listOf(1, 2, 3, 4, 5), enabled = true)
        val snoozed = LocalAlarm(
            id = "a2",
            hour = 8,
            minute = 0,
            enabled = true,
            snoozedUntilMs = now.plusMinutes(10).toInstant().toEpochMilli(),
        )
        assertNull(OfflineAlarmMath.nextScheduledAlarm(listOf(disabled), now))
        val next = OfflineAlarmMath.nextScheduledAlarm(listOf(disabled, morning, snoozed), now)
        assertNotNull(next)
        assertEquals("a2", next!!.first.id)
        val nextNoSnooze = OfflineAlarmMath.nextScheduledAlarm(listOf(morning), now)
        assertEquals("a1", nextNoSnooze!!.first.id)
    }

    @Test
    fun lanPeerProtocolValidatesAddressesAndRoundTripsSignals() {
        assertTrue(LanPeerCallProtocol.isAllowedLanAddress("127.0.0.1"))
        assertTrue(LanPeerCallProtocol.isAllowedLanAddress("192.168.1.42"))
        assertTrue(LanPeerCallProtocol.isAllowedLanAddress("10.0.0.12"))
        assertTrue(LanPeerCallProtocol.isAllowedLanAddress("172.16.4.9"))
        assertFalse(LanPeerCallProtocol.isAllowedLanAddress("0.0.0.0"))
        assertFalse(LanPeerCallProtocol.isAllowedLanAddress("8.8.8.8"))
        assertFalse(LanPeerCallProtocol.isAllowedLanAddress("100.64.0.5"))
        assertFalse(LanPeerCallProtocol.isAllowedLanAddress("example.com"))

        val sig = LanPeerCallProtocol.CallSignal(
            callId = "call-1",
            type = LanPeerCallProtocol.SignalType.INVITE,
            fromDeviceId = "dev-a",
            fromName = "Kitchen Tablet",
            fromRoom = "Kitchen",
            videoRequested = true,
            timestampMs = 12345L,
        )
        val decoded = LanPeerCallProtocol.decodeSignal(LanPeerCallProtocol.encodeSignal(sig))
        assertEquals(sig, decoded)
        assertTrue(LanPeerCallProtocol.constantTimeEquals("abc123", "abc123"))
        assertFalse(LanPeerCallProtocol.constantTimeEquals("abc123", "abc124"))
    }
}
