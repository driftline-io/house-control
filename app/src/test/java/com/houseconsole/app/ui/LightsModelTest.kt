package com.houseconsole.app.ui

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LightsModelTest {

    private fun light(
        id: String,
        state: String = "on",
        brightness: Int? = null,
        kelvin: Int? = null,
        minK: Int? = 2200,
        maxK: Int? = 6500,
        rgb: List<Int>? = null,
        modes: List<String> = listOf("color_temp"),
        lastChanged: Double = 0.0,
    ): Entity {
        val attrs = buildMap {
            put("friendly_name", JsonPrimitive(id))
            put("supported_color_modes", JsonArray(modes.map { JsonPrimitive(it) }))
            brightness?.let { put("brightness", JsonPrimitive(it)) }
            kelvin?.let { put("color_temp_kelvin", JsonPrimitive(it)) }
            minK?.let { put("min_color_temp_kelvin", JsonPrimitive(it)) }
            maxK?.let { put("max_color_temp_kelvin", JsonPrimitive(it)) }
            rgb?.let { put("rgb_color", JsonArray(it.map { c -> JsonPrimitive(c) })) }
        }
        return Entity(id = id, state = state, attrs = JsonObject(attrs), lastChanged = lastChanged)
    }

    @Test
    fun averageBrightnessUsesLitDimmablesOnly() {
        val l1 = light("light.a", state = "on", brightness = 128) // 50%
        val l2 = light("light.b", state = "on", brightness = 255) // 100%
        val l3 = light("light.c", state = "off", brightness = 0)
        val l4 = light("light.d", state = "on", modes = listOf("onoff"))
        assertEquals(75, LightsModel.averageBrightnessPct(listOf(l1, l2, l3, l4)))
        assertEquals(0, LightsModel.averageBrightnessPct(listOf(l3)))
    }

    @Test
    fun formatSinceFormatsSameDayAndYesterdayCleanly() {
        val zone = ZoneId.of("Australia/Sydney")
        val now = ZonedDateTime.of(2026, 12, 16, 19, 30, 0, 0, zone)
        val todayAt0705 = ZonedDateTime.of(2026, 12, 16, 7, 5, 0, 0, zone).toEpochSecond().toDouble()
        val todayAt1812 = ZonedDateTime.of(2026, 12, 16, 18, 12, 0, 0, zone).toEpochSecond().toDouble()
        val yesterdayAt1100 = ZonedDateTime.of(2026, 12, 15, 11, 0, 0, 0, zone).toEpochSecond().toDouble()

        val l1 = light("light.a", state = "on", lastChanged = todayAt0705)
        val l2 = light("light.b", state = "on", lastChanged = todayAt1812)
        val lOff = light("light.c", state = "off", lastChanged = todayAt1812)
        val lYest = light("light.d", state = "on", lastChanged = yesterdayAt1100)

        assertEquals("since 07:05", LightsModel.formatSince(listOf(l1), now.toInstant().toEpochMilli(), zone))
        assertEquals("since 18:12", LightsModel.formatSince(listOf(l1, l2), now.toInstant().toEpochMilli(), zone))
        assertNull(LightsModel.formatSince(listOf(lOff), now.toInstant().toEpochMilli(), zone))
        assertEquals("since yesterday 11:00", LightsModel.formatSince(listOf(lYest), now.toInstant().toEpochMilli(), zone))
    }

    @Test
    fun matchActivePresetMatchesBrightnessAndKelvin() {
        val eveningLamp = light("light.living", state = "on", brightness = 115, kelvin = 2500) // ~45%, 2500K
        assertEquals("evening", LightsModel.matchActivePreset(listOf(eveningLamp)))

        val morningLamp = light("light.kitchen", state = "on", brightness = 204, kelvin = 4100) // 80%, 4100K
        assertEquals("morning", LightsModel.matchActivePreset(listOf(morningLamp)))

        val nightLamp = light("light.hall", state = "on", brightness = 26, kelvin = 2200) // 10%, 2200K
        assertEquals("night", LightsModel.matchActivePreset(listOf(nightLamp)))

        val offLamp = light("light.off", state = "off", brightness = 0)
        assertNull(LightsModel.matchActivePreset(listOf(offLamp)))
    }

    @Test
    fun groupBrightnessTargetsPrefersLitDimmablesAndFallsBackToAllDimmables() {
        val onDim = light("light.a", state = "on", brightness = 128)
        val offDim = light("light.b", state = "off", brightness = 0)
        val offSwitch = light("light.c", state = "off", modes = listOf("onoff"))

        assertEquals(listOf("light.a"), LightsModel.groupBrightnessTargets(listOf(onDim, offDim, offSwitch)).map { it.id })
        assertEquals(listOf("light.b"), LightsModel.groupBrightnessTargets(listOf(offDim, offSwitch)).map { it.id })
    }

    @Test
    fun buildPresetPayloadRespectsCapabilitiesAndClampsKelvin() {
        val kelvinLight = light("light.k", state = "on", minK = 2700, maxK = 5000, modes = listOf("color_temp"))
        val rgbOnlyLight = light("light.rgb", state = "on", modes = listOf("rgb"))
        val dimOnlyLight = light("light.dim", state = "on", modes = listOf("brightness"))
        val onOffRelay = light("light.relay", state = "off", modes = listOf("onoff"))

        val movieKelvin = LightsModel.buildPresetPayload(kelvinLight, LightScenePresets.Movie)
        assertNotNull(movieKelvin)
        assertEquals(20, (movieKelvin!!["brightness_pct"] as JsonPrimitive).content.toInt())
        assertEquals(2700, (movieKelvin["color_temp_kelvin"] as JsonPrimitive).content.toInt()) // clamped from 2300 to minK 2700

        val movieRgb = LightsModel.buildPresetPayload(rgbOnlyLight, LightScenePresets.Movie)
        assertNotNull(movieRgb)
        assertTrue(movieRgb!!.containsKey("rgb_color"))
        assertFalse(movieRgb.containsKey("color_temp_kelvin"))

        val movieDim = LightsModel.buildPresetPayload(dimOnlyLight, LightScenePresets.Movie)
        assertNotNull(movieDim)
        assertEquals(setOf("brightness_pct"), movieDim!!.keys)

        // Relay stays off for dim Movie scene (20%), turns on for bright Morning scene (80%)
        assertNull(LightsModel.buildPresetPayload(onOffRelay, LightScenePresets.Movie))
        assertNotNull(LightsModel.buildPresetPayload(onOffRelay, LightScenePresets.Morning))
    }

    @Test
    fun batchPresetCallsGroupsIdenticalPayloads() {
        val l1 = light("light.a", state = "on", minK = 2200, maxK = 6500, modes = listOf("color_temp"))
        val l2 = light("light.b", state = "on", minK = 2200, maxK = 6500, modes = listOf("color_temp"))
        val l3 = light("light.c", state = "on", modes = listOf("brightness"))

        val batches = LightsModel.batchPresetCalls(listOf(l1, l2, l3), LightScenePresets.Dinner)
        assertEquals(2, batches.size)
        assertEquals(listOf("light.a", "light.b"), batches[0].first)
        assertEquals(listOf("light.c"), batches[1].first)
    }

    @Test
    fun displayTintUsesRgbThenKelvinThenWarmDefault() {
        val rgbLamp = light("light.rgb", state = "on", rgb = listOf(100, 150, 220), modes = listOf("rgb"))
        val tintRgb = LightsModel.displayTint(rgbLamp)
        assertNotNull(tintRgb)
        assertEquals(100, (tintRgb!!.red * 255f).toInt())

        val kLamp = light("light.k", state = "on", kelvin = 2200, modes = listOf("color_temp"))
        val tintWarm = LightsModel.displayTint(kLamp)
        assertNotNull(tintWarm)
        assertTrue(tintWarm!!.red > tintWarm.blue)

        val offLamp = light("light.off", state = "off")
        assertNull(LightsModel.displayTint(offLamp))
    }
}
