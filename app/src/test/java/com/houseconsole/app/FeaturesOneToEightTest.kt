package com.houseconsole.app

import com.houseconsole.app.audio.SleepSoundSynthesizer
import com.houseconsole.app.audio.SoundEventClassifier
import com.houseconsole.app.audio.SoundEventKind
import com.houseconsole.app.audio.SoundMonitorConfig
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.BroadcastAlert
import com.houseconsole.app.core.BroadcastAlertParser
import com.houseconsole.app.core.BroadcastAlertQueue
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.QuietHoursConfig
import com.houseconsole.app.core.QuietHoursPolicy
import com.houseconsole.app.core.RtcPrivacyConfig
import com.houseconsole.app.core.RtcPrivacyPolicy
import com.houseconsole.app.doorbell.DoorbellCallPolicy
import com.houseconsole.app.doorbell.VisitorSnapshotStore
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.family.HaSttTranscriptHelper
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.sin

class FeaturesOneToEightTest {

    private fun sineWave(freqHz: Double, amp: Double, durationMs: Int = 250, sr: Int = 16_000): ShortArray {
        val n = (sr * durationMs) / 1000
        return ShortArray(n) { i ->
            (sin(2.0 * PI * freqHz * i / sr) * amp * Short.MAX_VALUE).toInt().toShort()
        }
    }

    @Test
    fun soundMonitor_detectsSmokeAlarmAndBabyCryAndIgnoresSilence() {
        val cfg = SoundMonitorConfig(enabled = true, mode = SoundMonitorConfig.MODE_ALL, sensitivity = 70)
        assertNull(SoundEventClassifier.classify(ShortArray(4000), cfg))

        val smoke = SoundEventClassifier.classify(sineWave(3150.0, 0.5), cfg)
        assertNotNull(smoke)
        assertEquals(SoundEventKind.SMOKE_ALARM, smoke!!.kind)

        val cry = SoundEventClassifier.classify(sineWave(460.0, 0.45), cfg)
        assertNotNull(cry)
        assertEquals(SoundEventKind.BABY_CRY, cry!!.kind)

        val out = ShortArray(512)
        SleepSoundSynthesizer.fillBuffer(SoundMonitorConfig.SLEEP_RAIN, out, 0.0)
        assertTrue(out.any { it != 0.toShort() })
    }

    @Test
    fun quietHours_handlesOvernightWindowAndDayOfWeek() {
        val cfg = QuietHoursConfig(
            enabled = true,
            startHour = 20,
            startMinute = 0,
            endHour = 7,
            endMinute = 0,
            daysOfWeek = setOf(1), // Monday night -> Tuesday 06:30
        )
        val z = ZoneId.of("UTC")
        // 2026-12-21 is Monday
        assertTrue(QuietHoursPolicy.isQuietAt(cfg, ZonedDateTime.of(2026, 12, 21, 21, 0, 0, 0, z)))
        assertTrue(QuietHoursPolicy.isQuietAt(cfg, ZonedDateTime.of(2026, 12, 22, 6, 30, 0, 0, z)))
        assertFalse(QuietHoursPolicy.isQuietAt(cfg, ZonedDateTime.of(2026, 12, 22, 12, 0, 0, 0, z)))
        assertFalse(QuietHoursPolicy.isQuietAt(cfg, ZonedDateTime.of(2026, 12, 22, 21, 0, 0, 0, z)))

        val appCfg = AppConfig(entities = EntityConfig(doorbellRingSound = true, quietHours = cfg))
        assertFalse(DoorbellCallPolicy.shouldRingAudibly(appCfg, ZonedDateTime.of(2026, 12, 21, 22, 0, 0, 0, z)))
        assertTrue(DoorbellCallPolicy.shouldRingAudibly(appCfg, ZonedDateTime.of(2026, 12, 21, 14, 0, 0, 0, z)))
    }

    @Test
    fun visitorSnapshots_savesListsPrunesAndDeletes() {
        val dir: File = Files.createTempDirectory("hc_snaps").toFile()
        try {
            val store = VisitorSnapshotStore(dir, maxKeep = 2)
            val s1 = store.save(byteArrayOf(1, 2, 3), "camera.front", "Ring 1", ts = 1000L)!!
            val s2 = store.save(byteArrayOf(4, 5, 6), "camera.front", "Ring 2", ts = 2000L)!!
            val s3 = store.save(byteArrayOf(7, 8, 9), "camera.front", "Ring 3", ts = 3000L)!!
            val list = store.list()
            assertEquals(listOf(s3.id, s2.id), list.map { it.id })
            assertFalse(store.fileFor(s1)?.exists() == true)
            store.delete(s2.id)
            assertEquals(1, store.list().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun broadcastAlerts_parsesDeduplicatesAndExpires() {
        val payload = buildJsonObject {
            put("id", "parcel_1")
            put("title", "Parcel arrived")
            put("message", "Parcel box opened")
            put("category", "parcel")
            put("ttl_sec", 60)
        }
        val a = BroadcastAlertParser.parseEvent(payload, nowMs = 10_000L)!!
        assertEquals("package-variant-closed", a.icon)
        val q = BroadcastAlertQueue()
        assertTrue(q.offer(a, nowMs = 10_000L))
        assertFalse(q.offer(a, nowMs = 12_000L)) // deduped
        assertEquals(1, q.active(nowMs = 20_000L).size)
        assertEquals(0, q.active(nowMs = 80_000L).size) // expired
    }

    @Test
    fun voiceTranscripts_buildsUrlAndParsesResponse() {
        assertEquals(
            "http://ha.local:8123/api/stt/faster_whisper",
            HaSttTranscriptHelper.buildSttUrl("http://ha.local:8123/", "stt.faster_whisper"),
        )
        assertEquals(
            "Pick up milk",
            HaSttTranscriptHelper.parseSttResponse("""{"result":"success","text":" Pick up milk "}"""),
        )
        assertNull(HaSttTranscriptHelper.parseSttResponse("""{"result":"error","text":"oops"}"""))
    }

    @Test
    fun familyChatActions_reactionsEditDeletePinForwardTodoAndMerge() {
        val base = FamilyMessage(
            id = "m1",
            ts = 100L,
            senderPersonId = "person.alice",
            senderName = "Alice",
            recipientPersonId = FamilyMessaging.FAMILY_GROUP_ID,
            text = "Buy eggs",
        )
        val reacted = FamilyMessaging.toggleReaction(base, "👍", "person.bob")
        assertEquals(listOf("person.bob"), reacted.reactions["👍"])
        val edited = FamilyMessaging.editMessage(reacted, "Buy organic eggs", nowMs = 200L)
        val pinned = FamilyMessaging.togglePin(edited)
        assertTrue(pinned.pinned)
        assertEquals("Buy organic eggs", FamilyMessaging.toTodoItemTitle(pinned))

        val fwd = FamilyMessaging.forwardMessage(pinned, "m2", "person.bob", "Bob", "person.carol", "Carol", ts = 300L)
        assertEquals("Alice", fwd.forwardedFrom)

        val mergedEdit = FamilyMessaging.mergeMessages(listOf(base), listOf(pinned))
        assertEquals("Buy organic eggs", mergedEdit.single().text)
        assertEquals(listOf("person.bob"), mergedEdit.single().reactions["👍"])

        val deleted = FamilyMessaging.deleteMessage(pinned, nowMs = 400L)
        val mergedDelete = FamilyMessaging.mergeMessages(listOf(pinned), listOf(deleted))
        assertTrue(mergedDelete.single().deleted)
        assertNull(FamilyMessaging.toTodoItemTitle(deleted))
    }

    @Test
    fun rtcPrivacyPolicy_defaultsToLocalOnlyAndRejectsUnsafeSchemes() {
        val def = RtcPrivacyConfig()
        assertTrue(RtcPrivacyPolicy.resolveIceServers(def).isEmpty())

        val unsafe = RtcPrivacyConfig(localOnly = false, customTurnUrl = "http://evil.example.com")
        assertTrue(RtcPrivacyPolicy.resolveIceServers(unsafe).isEmpty())

        val custom = RtcPrivacyConfig(localOnly = true, customTurnUrl = "turn:turn.home.local:3478", turnUsername = "home")
        val resolved = RtcPrivacyPolicy.resolveIceServers(custom)
        assertEquals(1, resolved.size)
        assertEquals("turn:turn.home.local:3478", resolved[0].url)

        val pub = RtcPrivacyConfig(localOnly = false, allowPublicStun = true)
        assertEquals(listOf(RtcPrivacyPolicy.DEFAULT_PUBLIC_STUN), RtcPrivacyPolicy.resolveIceServers(pub).map { it.url })
    }
}
