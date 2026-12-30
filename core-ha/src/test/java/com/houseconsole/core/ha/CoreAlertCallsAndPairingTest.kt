package com.houseconsole.core.ha

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreAlertCallsAndPairingTest {

    @Test
    fun presetsAndAnsweredNoticeMatchContract() {
        assertEquals(6, CoreAlertCallsAndPairing.PRESETS.size)
        val leak = CoreAlertCallsAndPairing.presetById("water_leak")
        assertTrue(leak.singleScreen)
        assertTrue(leak.broadcast)
        assertEquals("Answered by Alex", CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(CoreAlertCallsAndPairing.AlertCallState.ANSWERED, "Alex"))
        assertEquals("Declined on all devices", CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(CoreAlertCallsAndPairing.AlertCallState.DECLINED, null))
    }

    @Test
    fun parseSnapshotAndPushEnvelope() {
        val snapObj = buildJsonObject {
            put("call_id", "abc123")
            put("preset", "water_leak")
            put("state", "ringing")
            put("title", "Laundry Leak")
            put("body", "Sensor wet")
            put("snapshot_url", "/api/house_control/alert_image/abc123")
            put("active_entities", buildJsonArray {
                add(buildJsonObject { put("entity_id", "binary_sensor.leak"); put("name", "Leak"); put("state", "on") })
            })
            put("actions", buildJsonArray {
                add(buildJsonObject { put("id", "shut"); put("label", "Shut Valve"); put("kind", "perform"); put("requires_unlock", true) })
            })
        }
        val snap = CoreAlertCallsAndPairing.parseAlertCallSnapshot(snapObj)
        assertNotNull(snap)
        assertEquals("Laundry Leak", snap!!.title)
        assertTrue(snap.singleScreen)
        assertEquals(1, snap.activeEntities.size)
        assertTrue(snap.actions.first().requiresUnlock)

        val cancelEnv = CoreAlertCallsAndPairing.parseUnifiedPushEnvelope(
            buildJsonObject {
                put("type", "alert_cancelled")
                put("call_id", "abc123")
                put("state", "answered")
                put("answered_by_name", "Sam")
                put("broadcast", false)
            },
        )
        assertNotNull(cancelEnv)
        assertEquals("Sam", cancelEnv!!.answeredByName)
        assertFalse(cancelEnv.broadcast)
    }

    @Test
    fun qrPairingUriValidationRejectsUnsafeHostsAndBadCodes() {
        val good = CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri(
            "housecontrol://pair?url=https%3A%2F%2Fha.example.com&code=AbCdEfGhIjKlMnOpQrSt1234",
        )
        assertNotNull(good)
        assertEquals("https://ha.example.com", good!!.baseUrl)

        val goodLan = CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri(
            "housecontrol-debug://pair?url=http%3A%2F%2F192.168.1.25%3A8123&code=AbCdEfGhIjKlMnOpQrSt1234",
        )
        assertNotNull(goodLan)

        assertNull(CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri("housecontrol://pair?url=http%3A%2F%2F100.64.0.1%3A8123&code=AbCdEfGhIjKlMnOpQrSt1234"))
        assertNull(CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri("housecontrol://pair?url=https%3A%2F%2Fuser%3Apass%40ha.example.com&code=AbCdEfGhIjKlMnOpQrSt1234"))
        assertNull(CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri("housecontrol://pair?url=https%3A%2F%2Fha.example.com&code=short"))
    }

    @Test
    fun ntpMidpointLatencyMath() {
        val sync = CoreAlertCallsAndPairing.AlertLatencyMath.computeClockOffset(sentMonoMs = 100L, receivedMonoMs = 140L, serverTimeMs = 10_120L)
        assertEquals(10_000.0, sync.offsetMs, 0.01)
        assertEquals(20.0, sync.syncErrorMs, 0.01)
        val summary = CoreAlertCallsAndPairing.AlertLatencyMath.summarizeHops(
            triggerAtMs = 10_000L,
            pushSentAtMs = 10_020L,
            pushDoneAtMs = 10_050L,
            marksMonoMs = mapOf("received" to 110L, "notified" to 145L, "screen" to 245L, "loaded" to 305L),
            sync = sync,
        )
        assertEquals(20L, summary.haMs)
        assertEquals(30L, summary.pushMs)
        assertEquals(60L, summary.deliveryMs)
        assertEquals(35L, summary.phoneMs)
        assertEquals(100L, summary.openMs)
        assertEquals(60L, summary.loadMs)
        assertEquals(145L, summary.totalMs)
    }

    @Test
    fun alertCallsStateRoundTripsThroughProtocolAndDetectsSensitiveActions() {
        val stateJson = buildJsonObject {
            put("version", 5L)
            put("updated_at_ms", 1000L)
            put("alert_calls", buildJsonObject {
                put("updated_at_ms", 999L)
                put("active", buildJsonArray {
                    add(buildJsonObject {
                        put("call_id", "call-1")
                        put("preset", "doorbell")
                        put("state", "ringing")
                        put("title", "Front Door")
                        put("body", "Visitor waiting")
                        put("actions", buildJsonArray {
                            add(buildJsonObject { put("id", "unlock"); put("label", "Unlock"); put("kind", "unlock") })
                            add(buildJsonObject { put("id", "chime"); put("label", "Reply"); put("kind", "tts") })
                        })
                    })
                })
            })
        }
        val snap = HouseControlProtocol.parseStateSnapshot(stateJson)
        assertEquals(1, snap.alertCalls.active.size)
        val call = snap.alertCalls.active.single()
        assertEquals("call-1", call.callId)
        assertTrue(CoreAlertCallsAndPairing.isSensitiveAlertAction(call.actions[0]))
        assertFalse(CoreAlertCallsAndPairing.isSensitiveAlertAction(call.actions[1]))

        val deltaJson = buildJsonObject {
            put("version", 6L)
            put("updated_at_ms", 2000L)
            put("changed", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("alert_calls")) })
            put("alert_calls", buildJsonObject { put("updated_at_ms", 2000L); put("active", buildJsonArray {}) })
        }
        val updated = HouseControlProtocol.applyDelta(snap, HouseControlProtocol.parseDeltaEvent(deltaJson))
        assertTrue(updated.alertCalls.active.isEmpty())
        assertEquals(6L, updated.version)
    }
}
