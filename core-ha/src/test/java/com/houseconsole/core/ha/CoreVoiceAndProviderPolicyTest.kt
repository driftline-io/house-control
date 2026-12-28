package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreVoiceAndProviderPolicyTest {

    @Test
    fun wanProbeHysteresisPreventsSingleBlipFlapAndFormatsBannerClearly() {
        val s0 = CoreVoiceAndProviderPolicy.WanSnapshot()
        val s1 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s0, listOf(true, false), nowMs = 1_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s1.state)

        // First failure does not flip offline
        val s2 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s1, listOf(false, false), nowMs = 2_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s2.state)
        assertEquals(1, s2.consecutiveFailures)

        // Second consecutive failure flips offline
        val s3 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s2, listOf(false, false), nowMs = 3_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s3.state)

        val localBanner = CoreVoiceAndProviderPolicy.formatLinkBanner(
            haOnline = true,
            haConnecting = false,
            wanState = s3.state,
            wanMonitorEnabled = true,
            dataAsOfClock = "17:30",
        )
        assertEquals("Home Assistant Local OK · Internet Offline", localBanner?.text)
        assertFalse(localBanner!!.isWarning)
        assertFalse(localBanner.canRetryHa)

        // Requires 2 consecutive successes to recover online
        val s4 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s3, listOf(false, true), nowMs = 4_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s4.state)
        val s5 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s4, listOf(true, false), nowMs = 5_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s5.state)
        assertNull(
            CoreVoiceAndProviderPolicy.formatLinkBanner(
                haOnline = true,
                haConnecting = false,
                wanState = s5.state,
                wanMonitorEnabled = true,
                dataAsOfClock = "17:30",
            ),
        )
    }

    @Test
    fun providerWaterfallRespectsAutoOrderAndStrictManualMode() {
        val auto = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode = "auto",
            priorityOrder = listOf("local_gemma", "ha_assist"),
            eligibleProviders = setOf("ha_assist"),
            defaultOrder = CoreVoiceAndProviderPolicy.DEFAULT_AI_ORDER,
        )
        assertTrue(auto.isAutoMode)
        assertEquals("ha_assist", auto.firstChoice)
        assertEquals(listOf("ha_assist"), auto.candidates)

        val manual = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode = "local_gemma",
            priorityOrder = listOf("local_gemma", "ha_assist"),
            eligibleProviders = setOf("ha_assist"),
            defaultOrder = CoreVoiceAndProviderPolicy.DEFAULT_AI_ORDER,
        )
        assertFalse(manual.isAutoMode)
        assertEquals("local_gemma", manual.firstChoice)
        assertEquals(emptyList<String>(), manual.candidates)
    }

    @Test
    fun voiceFollowUpAndSentinelProtocolContractsWorkCleanly() {
        assertTrue(CoreVoiceAndProviderPolicy.isClosingPhrase("Thank you!"))
        assertTrue(CoreVoiceAndProviderPolicy.isClosingPhrase("done"))
        assertFalse(CoreVoiceAndProviderPolicy.isClosingPhrase("turn on kitchen light"))

        assertTrue(
            CoreVoiceAndProviderPolicy.shouldOpenFollowUpWindow(
                followUpEnabled = true,
                followUpSec = 8,
                lastInputWasVoice = true,
                closingSpoken = false,
                micMutedOrSilenced = false,
                quietHoursActive = false,
            ),
        )
        assertFalse(
            CoreVoiceAndProviderPolicy.shouldOpenFollowUpWindow(
                followUpEnabled = true,
                followUpSec = 8,
                lastInputWasVoice = true,
                closingSpoken = true,
                micMutedOrSilenced = false,
                quietHoursActive = false,
            ),
        )

        assertTrue("sentinel" in HouseControlProtocol.EXPECTED_CAPABILITIES)
        assertTrue("sentinel_incidents" in HouseControlProtocol.TRACKED_SECTIONS)
        val deltaJson = Json.parseToJsonElement(
            """
            {
              "version": 12,
              "updated_at_ms": 5000,
              "changed": ["sentinel_incidents"],
              "sentinel_configured": true,
              "sentinel_incidents": [
                {
                  "id": "alert-1",
                  "title": "Frigate High CPU",
                  "status": "firing",
                  "severity": "warning",
                  "target": "frigate",
                  "summary": "Firing · Frigate High CPU",
                  "updated_at_ms": 5000,
                  "acknowledged": false,
                  "rows": [
                    { "label": "Target", "value": "frigate", "status": "verified", "source": "Grafana" }
                  ]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val delta = HouseControlProtocol.parseDeltaEvent(deltaJson)
        val state = HouseControlProtocol.applyDelta(HouseControlProtocol.StateSnapshot(), delta)
        assertTrue(state.sentinelConfigured)
        assertEquals(1, state.sentinelIncidents.size)
        val speech = CoreVoiceAndProviderPolicy.shortSpokenSummaryForSentinel(state.sentinelIncidents.first())
        assertTrue(speech.contains("Frigate High CPU"))
    }
}
