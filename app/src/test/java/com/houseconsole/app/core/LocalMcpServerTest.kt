package com.houseconsole.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class LocalMcpServerTest {

    @Test
    fun configDefaultsAreSecureAndDeviceLocal() {
        val cfg = LocalMcpGateway.Config()
        assertFalse(cfg.enabled)
        assertFalse(cfg.allowLan)
        assertFalse(cfg.allowWrites)
        assertEquals(8765, cfg.port)
        assertEquals("", cfg.token)
        assertTrue(cfg.allowedWriteEntities.isEmpty())
    }

    @Test
    fun writeAllowlistFailsClosedWhenEmptyAndRestrictsLightsAndScenes() {
        assertFalse(LocalMcpGateway.isWriteEntityAllowed("light.kitchen", emptySet()))
        val allowlist = setOf("light.kitchen", "scene.movie_night")
        assertTrue(LocalMcpGateway.isWriteEntityAllowed("light.kitchen", allowlist))
        assertTrue(LocalMcpGateway.isWriteEntityAllowed("LIGHT.KITCHEN", allowlist))
        assertTrue(LocalMcpGateway.isWriteEntityAllowed("scene.movie_night", allowlist))
        assertFalse(LocalMcpGateway.isWriteEntityAllowed("light.bedroom", allowlist))
        assertFalse(LocalMcpGateway.isWriteEntityAllowed("scene.dinner", allowlist))
    }

    @Test
    fun constantTimeEqualsComparesSha256DigestsSafely() {
        assertTrue(LocalMcpGateway.constantTimeEquals("abc123token", "abc123token"))
        assertTrue(LocalMcpGateway.constantTimeEquals("", ""))
        assertFalse(LocalMcpGateway.constantTimeEquals("abc123token", "abc123tokeN"))
        assertFalse(LocalMcpGateway.constantTimeEquals("short", "much-longer-token"))
    }

    @Test
    fun isSensitiveSceneBlocksSecurityKeywordsAndAllowsComfortScenes() {
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.lock_up", "Night"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.goodnight", "Unlock Front Door"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.arm_house", "Away"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.disarm_alarm", "Home"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.open_garage", "Arrive"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.gate_toggle", "Driveway"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.panic_siren", "Alert"))
        assertTrue(LocalMcpGateway.isSensitiveScene("scene.security_mode", "Evening"))

        assertFalse(LocalMcpGateway.isSensitiveScene("scene.movie_night", "Movie Night"))
        assertFalse(LocalMcpGateway.isSensitiveScene("scene.evening_relax", "Warm Evening"))
        assertFalse(LocalMcpGateway.isSensitiveScene("scene.dinner", "Kitchen Dinner"))
    }

    @Test
    fun isAllowedHostEnforcesLoopbackAndSamePortLanOnly() {
        assertTrue(LocalMcpGateway.isAllowedHost("localhost:8765", 8765))
        assertTrue(LocalMcpGateway.isAllowedHost("127.0.0.1:8765", 8765))
        assertTrue(LocalMcpGateway.isAllowedHost("[::1]:8765", 8765))
        assertFalse(LocalMcpGateway.isAllowedHost("192.168.1.40:8765", 8765, allowLan = false))
        assertTrue(LocalMcpGateway.isAllowedHost("192.168.1.40:8765", 8765, allowLan = true))
        assertTrue(LocalMcpGateway.isAllowedHost("10.0.0.12:8765", 8765, allowLan = true))

        assertFalse(LocalMcpGateway.isAllowedHost("evil.example.com:8765", 8765, allowLan = true))
        assertFalse(LocalMcpGateway.isAllowedHost("8.8.8.8:8765", 8765, allowLan = true))
        assertFalse(LocalMcpGateway.isAllowedHost("192.168.1.40:9999", 8765, allowLan = true))
        assertFalse(LocalMcpGateway.isAllowedHost("192.168.1.40", 8765, allowLan = true))
    }

    @Test
    fun readAsciiLineHandlesCrlfEofAndOversizedHeaders() {
        val stream = ByteArrayInputStream("POST /mcp HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        assertEquals("POST /mcp HTTP/1.1", LocalMcpGateway.readAsciiLine(stream))
        assertEquals("Host: localhost", LocalMcpGateway.readAsciiLine(stream))
        assertEquals("", LocalMcpGateway.readAsciiLine(stream))
        assertNull(LocalMcpGateway.readAsciiLine(stream))

        val noNewline = ByteArrayInputStream("partial".toByteArray(Charsets.ISO_8859_1))
        assertEquals("partial", LocalMcpGateway.readAsciiLine(noNewline))
        assertNull(LocalMcpGateway.readAsciiLine(noNewline))

        val tooLong = ByteArrayInputStream(("A".repeat(128) + "\r\n").toByteArray(Charsets.ISO_8859_1))
        val threw = runCatching { LocalMcpGateway.readAsciiLine(tooLong, maxBytes = 64) }.isFailure
        assertTrue("Expected oversized header line to throw", threw)
    }

    @Test
    fun readExactBodyUtf8PreservesMultibyteAndStopsAtEof() {
        val payload = """{"msg":"Café ☀️"}"""
        val bytes = payload.toByteArray(Charsets.UTF_8)
        assertEquals(payload, LocalMcpGateway.readExactBodyUtf8(ByteArrayInputStream(bytes), bytes.size))
        assertEquals("hi", LocalMcpGateway.readExactBodyUtf8(ByteArrayInputStream("hi".toByteArray()), 100))
        assertEquals("", LocalMcpGateway.readExactBodyUtf8(ByteArrayInputStream(bytes), 0))
    }
}
