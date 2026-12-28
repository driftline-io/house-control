package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CoreHaDeltaSyncTest {
    @Test
    fun appliesAddChangeRemoveAndReplaceAllCleanly() {
        val addEv = Json.parseToJsonElement(
            """
            {
              "a": {
                "light.kitchen": {
                  "s": "on",
                  "lc": 1700000100.5,
                  "a": {"brightness": 180, "friendly_name": "Kitchen"}
                },
                "switch.fan": {
                  "s": "off",
                  "a": {"friendly_name": "Fan"}
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val initial = CoreHaDeltaSync.applyCompressedDelta(emptyMap(), addEv, replaceAll = false)
        assertEquals(2, initial.size)
        assertEquals("on", initial["light.kitchen"]?.state)
        assertEquals("Kitchen", (initial["light.kitchen"]?.attrs?.get("friendly_name") as? JsonPrimitive)?.content)

        val patchEv = Json.parseToJsonElement(
            """
            {
              "r": ["switch.fan"],
              "c": {
                "light.kitchen": {
                  "+": {"s": "off", "lc": 1700000200.0, "a": {"color_temp": 300}},
                  "-": {"a": ["brightness"]}
                }
              }
            }
            """.trimIndent(),
        ).jsonObject

        val patched = CoreHaDeltaSync.applyCompressedDelta(initial, patchEv)
        assertEquals(1, patched.size)
        assertNull(patched["switch.fan"])
        val kitchen = patched["light.kitchen"]!!
        assertEquals("off", kitchen.state)
        assertEquals(1700000200.0, kitchen.lastChangedSec, 0.01)
        assertFalse("brightness" in kitchen.attrs)
        assertEquals("Kitchen", (kitchen.attrs["friendly_name"] as? JsonPrimitive)?.content)
        assertEquals("300", (kitchen.attrs["color_temp"] as? JsonPrimitive)?.content)

        val reset = CoreHaDeltaSync.applyCompressedDelta(patched, JsonObject(emptyMap()), replaceAll = true)
        assertEquals(0, reset.size)
    }
}
