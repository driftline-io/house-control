package com.houseconsole.app

import com.houseconsole.app.doorbell.AlertCallLatencyTracer
import com.houseconsole.app.doorbell.UnifiedPushContract
import com.houseconsole.app.ui.ClimateRules
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertCallsAndReadabilityTest {

    @Test
    fun unifiedPushEnvelopeVerifiesAlertCallAndCancelAndBlocksBadSecret() {
        val secret = "0123456789abcdef0123456789abcdef"
        val alertBytes = """{"type":"alert_call","call_id":"c1","preset":"water_leak","title":"Leak","single_screen":true,"secret":"$secret"}""".toByteArray()
        val env = UnifiedPushContract.verifyAlertEnvelope(alertBytes, secret, emptyList())
        assertNotNull(env)
        assertEquals("water_leak", env!!.preset)
        assertTrue(env.singleScreen)

        val cancelBytes = """{"type":"alert_cancelled","call_id":"c1","state":"answered","answered_by_name":"Alex","secret":"$secret"}""".toByteArray()
        val cEnv = UnifiedPushContract.verifyAlertEnvelope(cancelBytes, secret, emptyList())
        assertNotNull(cEnv)
        assertEquals(CoreAlertCallsAndPairing.AlertCallState.ANSWERED, cEnv!!.state)
        assertEquals("Alex", cEnv.answeredByName)

        assertNull(UnifiedPushContract.verifyAlertEnvelope(alertBytes, "wrong-secret-0123456789", emptyList()))
    }

    @Test
    fun latencyTracerRecordsFirstMarkPerStepAndClearsCleanly() {
        AlertCallLatencyTracer.clearMarks("test_call_1")
        AlertCallLatencyTracer.mark("test_call_1", "received", 100L)
        AlertCallLatencyTracer.mark("test_call_1", "received", 999L)
        AlertCallLatencyTracer.mark("test_call_1", "notified", 145L)
        val marks = AlertCallLatencyTracer.marksFor("test_call_1")
        assertEquals(100L, marks["received"])
        assertEquals(145L, marks["notified"])
        AlertCallLatencyTracer.clearMarks("test_call_1")
        assertTrue(AlertCallLatencyTracer.marksFor("test_call_1").isEmpty())
    }

    @Test
    fun climateRulesRetainsTimerPresetsForUnifiedCustomPicker() {
        assertEquals(listOf(15, 30, 45, 60, 90, 120), ClimateRules.timerPresets)
    }

    @Test
    fun pythonGeneratedAesGcmPushEnvelopeDecryptsInKotlin() {
        val secret = "0123456789abcdef0123456789abcdef"
        val keyB64 = "AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="
        val envelopeJson = """{"v":1,"ref":"ref-py-vec-1","enc":"AelvMWfkskqoUPpGOrGal8tcLpclR5GPMoCqtHxvZK7cTSZXf5/ZAbTrykwOtEmF5Not7YPPK153ZAdBAxfAI76s0avm6YoLRWVL+PAxqW4D6pMJoWJUY7OQ1HiS+lliy5UflMNk7XZnMuU4086qQuVoqhuYOkdbSm9hkOnZlziZIN05zRpX4o9Z7tnLnWalypXMPISks8Mj"}"""
        val env = UnifiedPushContract.verifyAlertEnvelope(
            envelopeJson.toByteArray(Charsets.UTF_8),
            secret,
            listOf(keyB64),
        )
        assertNotNull(env)
        assertEquals("pyvec1", env!!.callId)
        assertEquals("doorbell", env.preset)
        assertEquals("Front Door", env.title)
        // Wrong key must fail closed
        assertNull(
            UnifiedPushContract.verifyAlertEnvelope(
                envelopeJson.toByteArray(Charsets.UTF_8),
                secret,
                listOf("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="),
            ),
        )
    }
}
