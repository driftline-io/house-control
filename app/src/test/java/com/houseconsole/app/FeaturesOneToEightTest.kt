package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.QuietHoursConfig
import com.houseconsole.app.core.QuietHoursPolicy
import com.houseconsole.app.core.RtcPrivacyConfig
import com.houseconsole.app.core.RtcPrivacyPolicy
import com.houseconsole.app.doorbell.DoorbellCallPolicy
import com.houseconsole.app.doorbell.VisitorSnapshotStore
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime

class FeaturesOneToEightTest {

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
