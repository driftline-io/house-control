package com.houseconsole.app

import com.houseconsole.app.assistant.IdentityMatchProfile
import com.houseconsole.app.assistant.VoiceSatellitePolicy
import com.houseconsole.app.core.AlarmAndTimerPolicy
import com.houseconsole.app.core.HomeAlarm
import com.houseconsole.app.core.HomeTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun voiceSatelliteAndIdentityMatch_workCleanly() {
        assertTrue(VoiceSatellitePolicy.matchesWakeWord("Hey house, turn on kitchen lights", "hey house"))
        assertEquals("turn on kitchen lights", VoiceSatellitePolicy.stripWakeWord("Hey house, turn on kitchen lights", "hey house"))

        val profiles = listOf(
            IdentityMatchProfile("person.alice", "Alice", voiceTag = "alice_v1", visionTag = "alice_face"),
            IdentityMatchProfile("person.kid", "Sam", voiceTag = "sam_v1", kidMode = true),
        )
        assertEquals("person.alice", VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "alice_v1")?.personId)
        assertTrue(VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "sam_v1")?.kidMode == true)
        assertNull(VoiceSatellitePolicy.matchIdentity(profiles, voiceTag = "unknown"))
    }
}
