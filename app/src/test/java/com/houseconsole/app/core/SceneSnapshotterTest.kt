package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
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

class SceneSnapshotterTest {

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap())) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = 1000.0)

    @Test
    fun capturesAndRestoresColorTempLightWithoutRgbConflict() {
        val light = ent(
            "light.living_ceiling",
            "on",
            buildJsonObject {
                put("brightness", 180)
                put("color_mode", "color_temp")
                put("color_temp_kelvin", 2700)
                put("rgb_color", JsonArray(listOf(JsonPrimitive(255), JsonPrimitive(200), JsonPrimitive(140))))
                put("effect", "none")
            },
        )
        val snap = SceneSnapshotter.capture(light)
        assertNotNull(snap)
        assertEquals("on", snap!!.state)
        assertEquals(180, snap.brightness)
        assertEquals(2700, snap.colorTempKelvin)
        assertNull(snap.effect) // "none" ignored

        val calls = SceneSnapshotter.buildRestoreCalls(listOf(snap))
        assertEquals(1, calls.size)
        val c = calls.first()
        assertEquals("light", c.domain)
        assertEquals("turn_on", c.service)
        assertEquals("light.living_ceiling", c.entityId)
        assertEquals(JsonPrimitive(180), c.data["brightness"])
        assertEquals(JsonPrimitive(2700), c.data["color_temp_kelvin"])
        assertFalse("Must not send rgb_color alongside color_temp_kelvin", c.data.containsKey("rgb_color"))
    }

    @Test
    fun capturesAndRestoresRgbEffectLightWithoutKelvinConflict() {
        val strip = ent(
            "light.media_strip",
            "on",
            buildJsonObject {
                put("brightness", 255)
                put("color_mode", "rgb")
                put("color_temp_kelvin", 4000)
                put("rgb_color", JsonArray(listOf(JsonPrimitive(255), JsonPrimitive(64), JsonPrimitive(12))))
                put("effect", "Aurora")
            },
        )
        val snap = SceneSnapshotter.capture(strip)!!
        val calls = SceneSnapshotter.buildRestoreCalls(listOf(snap))
        val c = calls.single()
        assertTrue(c.data.containsKey("rgb_color"))
        assertFalse("Must not send color_temp_kelvin when color_mode is rgb", c.data.containsKey("color_temp_kelvin"))
        assertEquals(JsonPrimitive("Aurora"), c.data["effect"])
        assertEquals("100% · Color · Aurora", SceneSnapshotter.describeState(snap))
    }

    @Test
    fun convertsLegacyMiredsToKelvinAndRestoresOffLights() {
        val warm = ent(
            "light.lamp",
            "on",
            buildJsonObject {
                put("brightness", 128)
                put("color_mode", "color_temp")
                put("color_temp", 370) // ~2703K
            },
        )
        val offLight = ent("light.hallway", "off")
        val snaps = SceneSnapshotter.captureAll(listOf(warm, offLight))
        assertEquals(2, snaps.size)
        assertEquals(2703, snaps[0].colorTempKelvin)
        assertEquals("off", snaps[1].state)

        val calls = SceneSnapshotter.buildRestoreCalls(snaps)
        assertEquals("turn_on", calls[0].service)
        assertEquals(JsonPrimitive(2703), calls[0].data["color_temp_kelvin"])
        assertEquals("turn_off", calls[1].service)
        assertEquals("light.hallway", calls[1].entityId)
    }

    @Test
    fun capturesAndRestoresCoverClimateAndSwitch() {
        val blind = ent("cover.living_blind", "open", buildJsonObject { put("current_position", 35) })
        val garage = ent("cover.garage_door", "closed")
        val fan = ent("fan.bedroom_fan", "on")
        val ac = ent("climate.living_ac", "cool", buildJsonObject { put("temperature", 22.5) })

        val calls = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(listOf(blind, garage, fan, ac)))
        assertEquals(5, calls.size) // cover pos + garage close + fan on + ac mode + ac temp
        assertEquals("set_cover_position", calls[0].service)
        assertEquals(JsonPrimitive(35), calls[0].data["position"])
        assertEquals("close_cover", calls[1].service)
        assertEquals("turn_on", calls[2].service)
        assertEquals("set_hvac_mode", calls[3].service)
        assertEquals(JsonPrimitive("cool"), calls[3].data["hvac_mode"])
        assertEquals("set_temperature", calls[4].service)
        assertEquals(JsonPrimitive(22.5), calls[4].data["temperature"])
    }

    @Test
    fun savedScenesAndDoorbellSettingsRoundTripInSharedHomeConfig() {
        val scene = SavedScene(
            id = "mood_movie_1",
            name = "Movie Night",
            areaId = "living",
            areaName = "Living Room",
            icon = "movie",
            createdAt = 123456L,
            states = listOf(
                CapturedEntityState("light.living_strip", "light", "on", brightness = 80, colorMode = "rgb", rgbColor = listOf(255, 140, 40)),
                CapturedEntityState("cover.living_blind", "cover", "closed", coverPosition = 0),
            ),
        )
        val cfg = AppConfig(
            homeName = "Sample Home",
            entities = EntityConfig(
                doorbellSpeaker = "media_player.entry_speaker",
                doorbellLight = "light.front_porch",
                doorbellQuickReplies = listOf("Coming now!", "Drop at porch"),
                savedScenes = listOf(scene),
            ),
        )
        val payload = AppConfig.buildHaConfigEventPayload(cfg.toSharedHomeConfig(updatedAt = 999L))
        val parsed = AppConfig.parseSharedFromHaEntity("999", payload)
        assertNotNull(parsed)
        assertEquals("media_player.entry_speaker", parsed!!.entities.doorbellSpeaker)
        assertEquals("light.front_porch", parsed.entities.doorbellLight)
        assertEquals(listOf("Coming now!", "Drop at porch"), parsed.entities.doorbellQuickReplies)
        assertEquals(1, parsed.entities.savedScenes.size)
        assertEquals("Movie Night", parsed.entities.savedScenes.first().name)
        assertEquals(2, parsed.entities.savedScenes.first().states.size)
    }

    @Test
    fun parsesIntercomEventFromNestedHaEventPayload() {
        val nested = buildJsonObject {
            put("event_type", AppConfig.HA_INTERCOM_EVENT_TYPE)
            put(
                "data",
                buildJsonObject {
                    put("id", "dev1_100")
                    put("sender", "Phone")
                    put("sender_id", "dev1")
                    put("target", "all")
                    put("message", "Dinner is ready")
                    put("media_content_id", "media-source://media_source/local/intercom_1.m4a")
                    put("timestamp", 1700000000000L)
                },
            )
        }
        val ev = HaSocket.parseIntercomEvent(nested)
        assertNotNull(ev)
        assertEquals("Phone", ev!!.sender)
        assertEquals("dev1", ev.senderId)
        assertEquals("all", ev.target)
        assertEquals("Dinner is ready", ev.message)
        assertEquals("media-source://media_source/local/intercom_1.m4a", ev.mediaContentId)

        val emptyEv = HaSocket.parseIntercomEvent(buildJsonObject { put("sender", "Phone") })
        assertNull(emptyEv)
    }

    @Test
    fun resolvesIntercomSpeakersAheadOfTvsAndAutoDetectsPorchLight() {
        val entities = mapOf(
            "media_player.living_tv" to ent("media_player.living_tv", "idle", buildJsonObject { put("device_class", "tv"); put("friendly_name", "Living TV") }),
            "media_player.kitchen_speaker" to ent("media_player.kitchen_speaker", "idle", buildJsonObject { put("device_class", "speaker"); put("friendly_name", "Kitchen Speaker") }),
            "light.front_porch" to ent("light.front_porch", "off", buildJsonObject { put("friendly_name", "Front Porch") }),
            "light.bedroom" to ent("light.bedroom", "on", buildJsonObject { put("friendly_name", "Bedroom") }),
        )
        val cfg = AppConfig()
        val speakers = EntityResolver.intercomSpeakers(cfg, entities)
        assertEquals(listOf("media_player.kitchen_speaker", "media_player.living_tv"), speakers.map { it.id })
        assertEquals("light.front_porch", EntityResolver.doorbellLight(cfg, entities)?.id)
        assertEquals(SceneSnapshotter.DEFAULT_DOORBELL_REPLIES, EntityResolver.doorbellQuickReplies(cfg))
    }
}
