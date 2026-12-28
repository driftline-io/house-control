package com.houseconsole.app

import com.houseconsole.app.assistant.VoiceAckCue
import com.houseconsole.app.assistant.VoiceSatelliteConfig
import com.houseconsole.app.core.AlarmAndTimerPolicy
import com.houseconsole.app.core.HomeAlarm
import com.houseconsole.app.core.HomeTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class KioskSatelliteFeaturesTest {

    @Test
    fun alarmsAndTimers_computeCountdownDueSnoozeAndAmbientSummary() {
        val now = 10_000L
        val timer = AlarmAndTimerPolicy.startTimer(HomeTimer("t1", "Pasta", durationSec = 300), now)
        assertEquals(240, AlarmAndTimerPolicy.remainingSec(timer, now + 60_000L))
        assertEquals("04:00", AlarmAndTimerPolicy.formatCountdown(240))
        assertEquals("Pasta: 04:00", AlarmAndTimerPolicy.ambientSummary(emptyList(), listOf(timer), now + 60_000L))

        val z = ZoneId.of("UTC")
        val dt = ZonedDateTime.of(2026, 12, 26, 7, 30, 0, 0, z)
        val alarm = HomeAlarm("a1", "Wake", hour = 7, minute = 30)
        assertTrue(AlarmAndTimerPolicy.isAlarmDue(alarm, dt))
        val snoozed = AlarmAndTimerPolicy.snooze(alarm, dt.toInstant().toEpochMilli())
        assertFalse(AlarmAndTimerPolicy.isAlarmDue(snoozed, dt.plusMinutes(5)))
        assertTrue(AlarmAndTimerPolicy.isAlarmDue(snoozed, dt.plusMinutes(10)))
    }

    @Test
    fun voiceSatelliteConfigAndAckCue_behaveCleanly() {
        val cfg = VoiceSatelliteConfig()
        assertEquals(VoiceSatelliteConfig.PRESET_SIMPLE, cfg.setupPreset)
        assertTrue(cfg.ackBeepEnabled)
        assertTrue(cfg.micMutedIndicator)
        assertFalse(VoiceAckCue.playAckBeep(enabled = false))
    }
}
