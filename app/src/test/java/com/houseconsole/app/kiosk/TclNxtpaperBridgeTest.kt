package com.houseconsole.app.kiosk

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TclNxtpaperBridgeTest {

    private fun entity(id: String, state: String, options: List<String> = emptyList()) = Entity(
        id = id,
        state = state,
        attrs = JsonObject(
            buildMap {
                if (options.isNotEmpty()) put("options", JsonArray(options.map { JsonPrimitive(it) }))
            },
        ),
        lastChanged = 0.0,
    )

    @Test
    fun parsesAustralianUsAndNumericModeLabels() {
        assertEquals(NxtpaperMode.REGULAR, parseNxtpaperMode("Regular"))
        assertEquals(NxtpaperMode.REGULAR, parseNxtpaperMode("normal"))
        assertEquals(NxtpaperMode.REGULAR, parseNxtpaperMode("0"))

        assertEquals(NxtpaperMode.COLOR_PAPER, parseNxtpaperMode("Colour Paper"))
        assertEquals(NxtpaperMode.COLOR_PAPER, parseNxtpaperMode("Color Paper"))
        assertEquals(NxtpaperMode.COLOR_PAPER, parseNxtpaperMode("color_paper"))
        assertEquals(NxtpaperMode.COLOR_PAPER, parseNxtpaperMode("1"))

        assertEquals(NxtpaperMode.INK_PAPER, parseNxtpaperMode("Ink Paper"))
        assertEquals(NxtpaperMode.INK_PAPER, parseNxtpaperMode("ink_paper"))
        assertEquals(NxtpaperMode.INK_PAPER, parseNxtpaperMode("Monochrome"))
        assertEquals(NxtpaperMode.INK_PAPER, parseNxtpaperMode("2"))

        assertNull(parseNxtpaperMode("unavailable"))
        assertNull(parseNxtpaperMode(""))
        assertNull(parseNxtpaperMode(null))
    }

    @Test
    fun discoversInputSelectNxtpaperHelperFirst() {
        val entities = mapOf(
            "sensor.nxtpaper_battery" to entity("sensor.nxtpaper_battery", "80"),
            "input_text.nxtpaper_mode" to entity("input_text.nxtpaper_mode", "Ink Paper"),
            "input_select.tcl_nxtpaper_mode" to entity(
                "input_select.tcl_nxtpaper_mode",
                "Colour Paper",
                options = listOf("Regular", "Colour Paper", "Ink Paper"),
            ),
        )
        val helper = findNxtpaperHelper(entities)
        assertEquals("input_select.tcl_nxtpaper_mode", helper?.id)
        assertEquals("Colour Paper", matchingOptionForMode(helper!!.strings("options"), NxtpaperMode.COLOR_PAPER))
        assertEquals("Ink Paper", matchingOptionForMode(helper.strings("options"), NxtpaperMode.INK_PAPER))
        assertEquals("Regular", matchingOptionForMode(helper.strings("options"), NxtpaperMode.REGULAR))
    }
}
