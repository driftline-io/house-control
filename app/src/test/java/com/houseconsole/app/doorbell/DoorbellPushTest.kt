package com.houseconsole.app.doorbell

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DoorbellPushTest {

    @Test
    fun constantTimeEqualsRejectsEmptyAndMismatch() {
        assertTrue(UnifiedPushContract.constantTimeEquals("secret-token-123456", "secret-token-123456"))
        assertFalse(UnifiedPushContract.constantTimeEquals("secret-token-123456", "secret-token-123457"))
        assertFalse(UnifiedPushContract.constantTimeEquals("", ""))
    }

    @Test
    fun endpointValidationEnforcesHttpsOrLocalHttpAndLengthBound() {
        val localStub: (String) -> Boolean = { "192.168." in it }
        assertTrue(UnifiedPushContract.isValidEndpoint("https://ntfy.example.com/up12345", localStub))
        assertTrue(UnifiedPushContract.isValidEndpoint("http://192.168.1.50:8080/up12345", localStub))
        assertFalse(UnifiedPushContract.isValidEndpoint("http://ntfy.example.com/up12345", localStub))
        assertFalse(UnifiedPushContract.isValidEndpoint("ftp://ntfy.example.com/up12345", localStub))
        assertFalse(UnifiedPushContract.isValidEndpoint("", localStub))
        assertFalse(UnifiedPushContract.isValidEndpoint("https://ntfy.example.com/" + "a".repeat(1_000), localStub))
    }

    @Test
    fun verifyDoorbellPayloadRequiresExactTypeAndSecret() {
        val secret = "0123456789abcdef01234567"
        val good = buildJsonObject {
            put("type", "doorbell_ring")
            put("secret", secret)
        }.toString().toByteArray(Charsets.UTF_8)
        assertTrue(UnifiedPushContract.verifyDoorbellPayload(good, secret))

        val wrongSecret = buildJsonObject {
            put("type", "doorbell_ring")
            put("secret", "wrong-secret-0000000000")
        }.toString().toByteArray(Charsets.UTF_8)
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(wrongSecret, secret))

        val wrongType = buildJsonObject {
            put("type", "other")
            put("secret", secret)
        }.toString().toByteArray(Charsets.UTF_8)
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(wrongType, secret))

        assertFalse(UnifiedPushContract.verifyDoorbellPayload("not json".toByteArray(), secret))
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(ByteArray(0), secret))
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(good, "short"))
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(ByteArray(5_000), secret))
    }

    @Test
    fun buildHomeAssistantYamlIncludesRestCommandEndpointSecretAndTrigger() {
        val yaml = UnifiedPushContract.buildHomeAssistantYaml(
            endpointUrl = "https://ntfy.example.com/up999",
            payloadSecret = "secretABCDEF12345678",
            triggerEntityId = "event.front_door_chime",
        )
        assertTrue(yaml.contains("https://ntfy.example.com/up999"))
        assertTrue(yaml.contains("secretABCDEF12345678"))
        assertTrue(yaml.contains("event.front_door_chime"))
        assertTrue(yaml.contains("Priority: \"max\""))
        assertEquals(1, Regex("house_control_doorbell_push:").findAll(yaml).count())
    }
}
