package com.houseconsole.app.core

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashTelemetryTest {

    @Test
    fun `AppConfig defaults keep crash telemetry strictly opt-in disabled`() {
        val cfg = AppConfig()
        assertFalse(cfg.crashTelemetryEnabled)
        assertEquals("", cfg.crashTelemetryEndpoint)
    }

    @Test
    fun `TelemetryRedactor strips JWTs, bearer tokens, JSON secrets, URLs, IPs, GPS coordinates, and emails`() {
        val sampleJwt = listOf(
            "eyJhbGciOiJFUzI1NiIsInR5cCI6IkpXVCJ9",
            "eyJzdWIiOiIxMjM0NTY3ODkwIn0",
            "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c",
        ).joinToString(".")
        val sample = """
            Authorization: Bearer super_secret_token_ABC123
            jwt=$sampleJwt
            {"access_token":"tok-123","llatToken":"long_lived_999","password":"hunter2"}
            Endpoint https://myhome.ui.nabu.casa:8123/api/websocket failed from 192.168.1.42:8123
            GPS=-31.950512, 115.860512 user=alex.family@example.com
        """.trimIndent()

        val redacted = TelemetryRedactor.redact(sample)
        assertFalse(redacted.contains("super_secret_token_ABC123"))
        assertFalse(redacted.contains("eyJhbGciOi"))
        assertFalse(redacted.contains("tok-123"))
        assertFalse(redacted.contains("long_lived_999"))
        assertFalse(redacted.contains("hunter2"))
        assertFalse(redacted.contains("nabu.casa"))
        assertFalse(redacted.contains("192.168.1.42"))
        assertFalse(redacted.contains("-31.950512"))
        assertFalse(redacted.contains("115.860512"))
        assertFalse(redacted.contains("alex.family@example.com"))

        assertTrue(redacted.contains("Bearer [REDACTED]"))
        assertTrue(redacted.contains("[JWT_REDACTED]"))
        assertTrue(redacted.contains("[URL_REDACTED]"))
        assertTrue(redacted.contains("[IP_REDACTED]"))
        assertTrue(redacted.contains("[COORDS_REDACTED]"))
        assertTrue(redacted.contains("[EMAIL_REDACTED]"))
    }

    @Test
    fun `ParsedSentryDsn validates HTTPS only and formats Envelope v7 URL`() {
        val parsed = ParsedSentryDsn.parse("https://abcdef123456@o450123.ingest.us.sentry.io/450999")
        assertNotNull(parsed)
        assertEquals("abcdef123456", parsed!!.publicKey)
        assertEquals("450999", parsed.projectId)
        assertEquals("https://o450123.ingest.us.sentry.io/api/450999/envelope/", parsed.envelopeUrl)
        assertTrue(parsed.authHeader("house-console/1.0").contains("sentry_version=7"))

        assertNull(ParsedSentryDsn.parse("http://abcdef@sentry.local/1"))
        assertNull(ParsedSentryDsn.parse("not a url"))
        assertNull(ParsedSentryDsn.parse(""))
    }

    @Test
    fun `buildSentryEnvelopePayload emits redacted 3-line NDJSON envelope`() {
        val report = CrashReport(
            id = "12345678-1234-1234-1234-1234567890ab",
            timestampMs = 1_700_000_000_000L,
            kind = "non_fatal",
            platform = "android",
            appVersion = "2.1.0",
            versionCode = 42,
            osVersion = "Android 15 (API 35)",
            deviceModel = "Google Pixel 10",
            threadName = "main",
            exceptionType = "IllegalStateException",
            message = "Failure talking to https://10.0.0.5:8123",
            stackTrace = "at Foo.bar(Bearer secret999)",
            breadcrumbs = listOf(
                TelemetryBreadcrumb(1_699_999_999_000L, "nav", "Opened tab Overview"),
            ),
        )
        val env = CrashTelemetry.buildSentryEnvelopePayload(report)
        val lines = env.trim().split('\n')
        assertEquals(3, lines.size)
        assertTrue(lines[0].contains("\"event_id\""))
        assertTrue(lines[1].contains("\"type\":\"event\""))
        assertFalse(lines[2].contains("10.0.0.5"))
        assertFalse(lines[2].contains("secret999"))
        assertTrue(lines[2].contains("[URL_REDACTED]"))
    }

    @Test
    fun `uploadPendingIfEnabled never transmits when crashTelemetryEnabled is false`() {
        val cfg = AppConfig(
            crashTelemetryEnabled = false,
            crashTelemetryEndpoint = "https://abcdef123456@o450123.ingest.us.sentry.io/450999",
        )
        val uploaded = CrashTelemetry.uploadPendingIfEnabled(OkHttpClient(), cfg)
        assertEquals(0, uploaded)
    }

    @Test
    fun `TelemetryRedactor handles empty strings, query secrets, IPv6, and truncation`() {
        assertEquals("", TelemetryRedactor.redact(""))
        val q = TelemetryRedactor.redact("GET /api/stream?authSig=secret123&api_key=k999 from [fd12:3456:789a::1]:8123")
        assertFalse(q.contains("secret123"))
        assertFalse(q.contains("k999"))
        assertFalse(q.contains("fd12:3456"))
        assertTrue(q.contains("[IP6_REDACTED]"))

        val truncated = TelemetryRedactor.redact("x".repeat(200), maxLength = 50)
        assertTrue(truncated.endsWith("...[TRUNCATED]"))
    }

    @Test
    fun `ParsedSentryDsn handles custom ports, nested paths, and rejects missing fields`() {
        val nested = ParsedSentryDsn.parse("https://pubKey@logs.example.com:8443/sentry/42")
        assertNotNull(nested)
        assertEquals("logs.example.com:8443", nested!!.hostWithPort)
        assertEquals("42", nested.projectId)
        assertEquals("https://logs.example.com:8443/sentry/api/42/envelope/", nested.envelopeUrl)

        assertNull(ParsedSentryDsn.parse("https://logs.example.com/42"))
        assertNull(ParsedSentryDsn.parse("https://key@logs.example.com/"))
    }

    @Test
    fun `buildSentryEnvelopePayload marks uncaught and unexpected_exit as fatal`() {
        for (kind in listOf("uncaught", "unexpected_exit")) {
            val report = CrashReport(
                id = "abcdef01-2345-6789-abcd-ef0123456789",
                timestampMs = 1_700_000_000_000L,
                kind = kind,
                platform = "android",
                appVersion = "1.0.0",
                versionCode = 1,
                osVersion = "Android 15",
                deviceModel = "Pixel",
                threadName = "main",
                exceptionType = "RuntimeException",
                message = "Boom",
                stackTrace = "at Foo.bar()",
            )
            assertTrue(CrashTelemetry.buildSentryEnvelopePayload(report).contains("\"level\":\"fatal\""))
        }
    }

    @Test
    fun `uploadPendingIfEnabled rejects insecure HTTP and blank endpoints`() {
        val httpCfg = AppConfig(crashTelemetryEnabled = true, crashTelemetryEndpoint = "http://logs.example.com/ingest")
        assertEquals(0, CrashTelemetry.uploadPendingIfEnabled(OkHttpClient(), httpCfg))
        val blankCfg = AppConfig(crashTelemetryEnabled = true, crashTelemetryEndpoint = "   ")
        assertEquals(0, CrashTelemetry.uploadPendingIfEnabled(OkHttpClient(), blankCfg))
    }
}
