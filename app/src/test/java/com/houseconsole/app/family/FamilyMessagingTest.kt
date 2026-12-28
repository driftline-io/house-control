package com.houseconsole.app.family

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FamilyMessagingTest {

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap())): Entity =
        Entity(id, state, attrs, 0.0)

    @Test
    fun threadKeyIsSymmetricAndSeparatesGroupChat() {
        assertEquals(
            FamilyMessaging.threadKey("person.jordan", "person.alex"),
            FamilyMessaging.threadKey("person.alex", "person.jordan"),
        )
        assertEquals("dm:person.alex|person.jordan", FamilyMessaging.threadKey("person.jordan", "person.alex"))
        assertEquals("family", FamilyMessaging.threadKey("person.jordan", FamilyMessaging.FAMILY_GROUP_ID))
        assertEquals("family", FamilyMessaging.threadKey(FamilyMessaging.FAMILY_GROUP_ID, "person.alex"))
    }

    @Test
    fun lovelaceDocRoundTripsMergesAndRelaysMessages() {
        val m1 = FamilyMessage(
            id = "m1", ts = 1_000L,
            senderPersonId = "person.jordan", senderName = "Jordan", senderDeviceId = "dev_jordan",
            recipientPersonId = "person.alex", recipientName = "Alex",
            text = "Dinner's ready!", pushSent = false,
        )
        val m1Updated = m1.copy(pushSent = true, deliveryNote = "In-app + phone push sent")
        val m2 = FamilyMessage(
            id = "m2", ts = 2_000L,
            senderPersonId = "person.alex", senderName = "Alex", senderDeviceId = "dev_alex",
            recipientPersonId = "person.jordan", recipientName = "Jordan",
            text = "Be right there", pushSent = true,
        )

        val merged = FamilyMessaging.mergeMessages(local = listOf(m1, m2), remote = listOf(m1Updated))
        assertEquals(2, merged.size)
        assertTrue(merged.first { it.id == "m1" }.pushSent)

        val doc = FamilyMessaging.buildLovelaceDoc(merged, updatedAt = 3_000L)
        val parsed = FamilyMessaging.parseFromLovelaceDoc(doc)
        assertEquals(listOf("m1", "m2"), parsed.map { it.id })
        assertEquals("Dinner's ready!", parsed[0].text)

        val relayBody = FamilyMessaging.encodeRelayEnvelope(m2)
        val decoded = FamilyMessaging.parseRelayEnvelope("${FamilyMessaging.RELAY_NOTIF_PREFIX}m2", relayBody)
        assertNotNull(decoded)
        assertEquals("Be right there", decoded?.text)
        assertNull(FamilyMessaging.parseRelayEnvelope("other_notif", relayBody))
    }

    @Test
    fun resolvesExactFuzzyAndGroupNotifyServices() {
        val ents = mapOf(
            "person.jordan" to ent(
                "person.jordan", "home",
                buildJsonObject {
                    put("friendly_name", "Jordan")
                    put("source", "device_tracker.pixel_10")
                    put("device_trackers", JsonArray(listOf(JsonPrimitive("device_tracker.pixel_10"))))
                },
            ),
            "person.alex" to ent(
                "person.alex", "not_home",
                buildJsonObject {
                    put("friendly_name", "Alex")
                    put("source", "device_tracker.alex_router_mac")
                    put("device_trackers", JsonArray(listOf(JsonPrimitive("device_tracker.alex_router_mac"))))
                },
            ),
            "device_tracker.pixel_10" to ent("device_tracker.pixel_10", "home", buildJsonObject { put("source_type", "gps") }),
            "device_tracker.alex_router_mac" to ent("device_tracker.alex_router_mac", "not_home", buildJsonObject { put("source_type", "router") }),
        )
        val avail = setOf("mobile_app_pixel_10", "mobile_app_alexs_iphone", "persistent_notification")

        // Exact tracker match for Jordan
        assertEquals(
            listOf("mobile_app_pixel_10"),
            FamilyMessaging.resolveNotifyServices("person.jordan", "person.alex", ents, avail),
        )
        // Fuzzy name match for Alex when tracker is a router entity
        assertEquals(
            listOf("mobile_app_alexs_iphone"),
            FamilyMessaging.resolveNotifyServices("person.alex", "person.jordan", ents, avail),
        )
        // Family group excludes sender's own phone
        assertEquals(
            listOf("mobile_app_alexs_iphone"),
            FamilyMessaging.resolveNotifyServices(FamilyMessaging.FAMILY_GROUP_ID, "person.jordan", ents, avail),
        )
        // Home Tablet needs no mobile_app push
        assertEquals(
            emptyList<String>(),
            FamilyMessaging.resolveNotifyServices(FamilyMessaging.HOME_ID, "person.jordan", ents, avail),
        )
    }

    @Test
    fun unreadAndAddressedFilteringRespectsSelfAndTabletMode() {
        val dmToJordan = FamilyMessage(
            id = "m1", ts = 5_000L,
            senderPersonId = "person.alex", senderName = "Alex", senderDeviceId = "dev_alex",
            recipientPersonId = "person.jordan", recipientName = "Jordan",
            text = "Pick up milk?",
        )
        val toHome = FamilyMessage(
            id = "m2", ts = 6_000L,
            senderPersonId = "person.alex", senderName = "Alex", senderDeviceId = "dev_alex",
            recipientPersonId = FamilyMessaging.HOME_ID, recipientName = "Home Tablet",
            text = "Open the garage!",
        )
        val selfSent = FamilyMessage(
            id = "m3", ts = 7_000L,
            senderPersonId = "person.jordan", senderName = "Jordan", senderDeviceId = "dev_jordan",
            recipientPersonId = FamilyMessaging.FAMILY_GROUP_ID, recipientName = "Family Chat",
            text = "Omw",
        )
        val msgs = listOf(dmToJordan, toHome, selfSent)

        assertTrue(FamilyMessaging.isAddressedToDevice(dmToJordan, "person.jordan", "dev_jordan", isTabletMode = false))
        assertFalse(FamilyMessaging.isAddressedToDevice(toHome, "person.jordan", "dev_jordan", isTabletMode = false))
        assertTrue(FamilyMessaging.isAddressedToDevice(toHome, FamilyMessaging.HOME_ID, "dev_wall", isTabletMode = true))
        assertFalse(FamilyMessaging.isAddressedToDevice(selfSent, "person.jordan", "dev_jordan", isTabletMode = false))

        assertEquals(
            1,
            FamilyMessaging.totalUnreadCount(msgs, "person.jordan", emptyMap(), "dev_jordan", isTabletMode = false),
        )
        assertEquals(
            0,
            FamilyMessaging.totalUnreadCount(
                msgs,
                "person.jordan",
                mapOf(dmToJordan.threadKey() to 5_000L),
                "dev_jordan",
                isTabletMode = false,
            ),
        )
    }

    @Test
    fun voiceMessagesRoundTripAndPreferPromotedMediaIdOverInlineBase64() {
        val inlineRelay = FamilyMessage(
            id = "v1",
            ts = 10_000L,
            senderPersonId = "person.alex",
            senderName = "Alex",
            recipientPersonId = "person.sam",
            recipientName = "Sam",
            text = FamilyMessaging.voiceNoteSummaryText(7),
            audioBase64 = "AAAA",
            audioDurationSec = 7,
            audioWaveform = listOf(15, 62, 88, 40),
        )
        assertTrue(inlineRelay.isVoiceNote)

        val promoted = inlineRelay.copy(
            audioMediaId = "media-source://media_source/local/fmsg_10000.m4a",
            audioBase64 = "",
            pushSent = true,
        )
        val merged = FamilyMessaging.mergeMessages(local = listOf(inlineRelay), remote = listOf(promoted))
        assertEquals(1, merged.size)
        assertEquals("media-source://media_source/local/fmsg_10000.m4a", merged.first().audioMediaId)
        assertEquals("", merged.first().audioBase64)

        val doc = FamilyMessaging.buildLovelaceDoc(
            listOf(promoted.copy(audioBase64 = "SHOULD_BE_STRIPPED")),
            updatedAt = 20_000L,
        )
        val parsed = FamilyMessaging.parseFromLovelaceDoc(doc)
        assertEquals(1, parsed.size)
        assertTrue(parsed.first().isVoiceNote)
        assertEquals("", parsed.first().audioBase64)
        assertEquals(7, parsed.first().audioDurationSec)
        assertEquals(listOf(15, 62, 88, 40), parsed.first().audioWaveform)
    }

    @Test
    fun parseRelayedFamilyMessagesEnforcesSenderUserAndPrefix() {
        val entities = mapOf(
            "person.jordan" to ent("person.jordan", "home", buildJsonObject { put("user_id", "u_jordan") }),
        )
        val msg = FamilyMessage(
            id = "r1",
            ts = 25_000L,
            senderPersonId = "person.jordan",
            senderName = "Jordan",
            recipientPersonId = "person.alex",
            recipientName = "Alex",
            text = "On my way",
        )
        val env = FamilyMessaging.encodeRelayEnvelope(msg)
        val raw = listOf(
            buildJsonObject {
                put("notification_id", "${FamilyMessaging.RELAY_NOTIF_PREFIX}r1")
                put("message", env)
                put("context", buildJsonObject { put("user_id", "u_jordan") })
            },
            buildJsonObject {
                put("notification_id", "${FamilyMessaging.RELAY_NOTIF_PREFIX}r1_null")
                put("message", env)
            },
            buildJsonObject {
                put("notification_id", "${FamilyMessaging.RELAY_NOTIF_PREFIX}r1_spoof")
                put("message", env)
                put("context", buildJsonObject { put("user_id", "u_attacker") })
            },
            buildJsonObject {
                put("notification_id", "unrelated_notice")
                put("message", env)
                put("context", buildJsonObject { put("user_id", "u_jordan") })
            },
        )
        val parsed = com.houseconsole.app.ha.HaSocketHelpers.parseRelayedFamilyMessages(raw, entities)
        assertEquals(
            listOf("${FamilyMessaging.RELAY_NOTIF_PREFIX}r1", "${FamilyMessaging.RELAY_NOTIF_PREFIX}r1_null"),
            parsed.map { it.first },
        )
        assertEquals("On my way", parsed.first().second.text)
    }
}
