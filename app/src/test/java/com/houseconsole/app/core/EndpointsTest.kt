package com.houseconsole.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointsTest {
    @Test
    fun isTrustedCompanionOriginAllowsConfiguredHttpsOriginsOnly() {
        val cfg = AppConfig(
            haLocalUrl = "http://192.168.1.10:8123",
            haRemoteUrl = "https://ha.example.com",
        )
        Endpoints.setTestConfig(cfg)
        try {
            assertTrue(Endpoints.isTrustedCompanionOrigin("https://ha.example.com/api/states"))
            assertFalse(Endpoints.isTrustedCompanionOrigin("http://ha.example.com/api/states"))
            assertFalse(Endpoints.isTrustedCompanionOrigin("https://user:pass@ha.example.com/api/states"))
            assertFalse(Endpoints.isTrustedCompanionOrigin("https://ha.example.com:8443/api/states"))
            assertFalse(Endpoints.isTrustedCompanionOrigin("https://evil.example.com/api/states"))
            assertFalse(Endpoints.isTrustedCompanionOrigin("https://ha.example.com.evil.test/api/states"))
        } finally {
            Endpoints.setTestConfig(null)
        }
    }

    @Test
    fun isSameOriginRejectsEmbeddedCredentialsAndMismatchedPorts() {
        assertTrue(Endpoints.isSameOrigin("https://ha.example.com:443/api", "https://ha.example.com"))
        assertFalse(Endpoints.isSameOrigin("https://ha.example.com:8443/api", "https://ha.example.com"))
        assertFalse(Endpoints.isSameOrigin("https://a:b@ha.example.com/api", "https://ha.example.com"))
        assertFalse(Endpoints.isSameOrigin("http://ha.example.com/api", "https://ha.example.com"))
    }
}
