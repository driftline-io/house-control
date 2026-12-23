package com.houseconsole.app.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CompressedTest {
    private fun j(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun addsChangesAndRemoves() {
        var m = Compressed.apply(emptyMap(), j("""{"a":{"light.k":{"s":"off","a":{"friendly_name":"Kitchen","brightness":null},"lc":1.5},"light.x":{"s":"on","a":{}}}}"""))
        assertEquals("off", m["light.k"]!!.state)
        assertEquals("Kitchen", m["light.k"]!!.name)
        m = Compressed.apply(m, j("""{"c":{"light.k":{"+":{"s":"on","a":{"brightness":128},"lc":2.0}}}}"""))
        assertEquals("on", m["light.k"]!!.state)
        assertEquals(128, m["light.k"]!!.int("brightness"))
        assertEquals(2.0, m["light.k"]!!.lastChanged, 0.0)
        m = Compressed.apply(m, j("""{"c":{"light.k":{"-":{"a":["brightness"]}}}}"""))
        assertNull(m["light.k"]!!.int("brightness"))
        assertEquals("Kitchen", m["light.k"]!!.name)
        m = Compressed.apply(m, j("""{"r":["light.x"]}"""))
        assertFalse(m.containsKey("light.x"))
    }

    @Test fun changeToUnknownEntityIsIgnored() {
        val m = Compressed.apply(emptyMap(), j("""{"c":{"light.nope":{"+":{"s":"on"}}}}"""))
        assertEquals(0, m.size)
    }
}
