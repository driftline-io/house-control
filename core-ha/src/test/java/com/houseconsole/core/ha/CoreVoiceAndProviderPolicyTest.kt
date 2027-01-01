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
        // First failure from UNKNOWN stays UNKNOWN (no single-blip offline transition)
        val u1 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s0, listOf(false, false), nowMs = 500L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.UNKNOWN, u1.state)
        assertEquals(1, u1.consecutiveFailures)
        // Second consecutive failure from UNKNOWN flips OFFLINE
        val u2 = CoreVoiceAndProviderPolicy.evaluateWanProbe(u1, listOf(false, false), nowMs = 750L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, u2.state)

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

        // Default recoveryThreshold=1 recovers immediately on 1st successful probe
        val fastRecover = CoreVoiceAndProviderPolicy.evaluateWanProbe(s3, listOf(false, true), nowMs = 4_000L)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, fastRecover.state)

        // Explicit recoveryThreshold=2 still requires 2 consecutive successes
        val s4 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s3, listOf(false, true), nowMs = 4_000L, recoveryThreshold = 2)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s4.state)
        val s5 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s4, listOf(true, false), nowMs = 5_000L, recoveryThreshold = 2)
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
    fun remoteHaAndOsValidationSuppressFalseInternetOfflineWithoutBreakingLanDetection() {
        // Remote HA online suppresses "Internet Offline" even when probes report OFFLINE
        assertNull(
            CoreVoiceAndProviderPolicy.formatLinkBanner(
                haOnline = true,
                haConnecting = false,
                wanState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                wanMonitorEnabled = true,
                dataAsOfClock = "20:00",
                haConnectedLocally = false,
            ),
        )
        // Local LAN HA online still shows the ISP-outage banner
        assertEquals(
            "Home Assistant Local OK · Internet Offline",
            CoreVoiceAndProviderPolicy.formatLinkBanner(
                haOnline = true,
                haConnecting = false,
                wanState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                wanMonitorEnabled = true,
                dataAsOfClock = "20:00",
                haConnectedLocally = true,
            )?.text,
        )
        // Reconciliation matrix
        assertEquals(
            CoreVoiceAndProviderPolicy.WanState.ONLINE,
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                haOnline = true,
                haConnectedLocally = false,
                osNetworkValidated = false,
            ),
        )
        assertEquals(
            CoreVoiceAndProviderPolicy.WanState.ONLINE,
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                haOnline = false,
                haConnectedLocally = false,
                osNetworkValidated = true,
            ),
        )
        assertEquals(
            CoreVoiceAndProviderPolicy.WanState.OFFLINE,
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                haOnline = false,
                haConnectedLocally = false,
                osNetworkValidated = false,
            ),
        )
        assertEquals(
            CoreVoiceAndProviderPolicy.WanState.OFFLINE,
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
                haOnline = true,
                haConnectedLocally = true,
                osNetworkValidated = true,
            ),
        )
        // UNKNOWN + OS-validated starts ONLINE on 1st failed probe, flips OFFLINE on 2nd consecutive failure
        val s0 = CoreVoiceAndProviderPolicy.WanSnapshot()
        val s1 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s0, listOf(false, false), nowMs = 1_000L, osNetworkValidated = true)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s1.state)
        assertEquals(1, s1.consecutiveFailures)
        val s2 = CoreVoiceAndProviderPolicy.evaluateWanProbe(s1, listOf(false, false), nowMs = 2_000L, osNetworkValidated = true)
        assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s2.state)
        // Locality helper prefers activeBaseUrl and falls back to transport flag when blank
        assertTrue(CoreVoiceAndProviderPolicy.isHaConnectedLocally("http://192.168.1.5:8123", { it.startsWith("http://") }, isOnLocalTransport = false))
        assertFalse(CoreVoiceAndProviderPolicy.isHaConnectedLocally("https://example.invalid", { it.startsWith("http://") }, isOnLocalTransport = true))
        assertFalse(CoreVoiceAndProviderPolicy.isHaConnectedLocally("", { true }, isOnLocalTransport = false))
        assertTrue(CoreVoiceAndProviderPolicy.isHaConnectedLocally("", { false }, isOnLocalTransport = true))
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
