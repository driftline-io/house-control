package com.houseconsole.app

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.houseconsole.app.ai.AiHouseAnswer
import com.houseconsole.app.assistant.AiRouteResult
import com.houseconsole.app.assistant.ProviderWaterfallRouter
import com.houseconsole.app.assistant.VoiceSatelliteConfig
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ha.HaSocketHelpers
import com.houseconsole.app.kiosk.KioskPreferences
import com.houseconsole.app.kiosk.WanConnectivityMonitor
import com.houseconsole.app.ui.ProviderWaterfallAnswerCard
import com.houseconsole.app.ui.SentinelIncidentDeck
import com.houseconsole.app.ui.VoiceFollowUpBanner
import com.houseconsole.app.ui.WanAndHaStatusBanner
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp", application = Application::class)
class VoiceWaterfallAndSentinelTest {

    @get:Rule
    val rule = createComposeRule()

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun legacyVoiceSatelliteConfigDecodesWithSafeFollowUpAndWaterfallDefaults() {
        val legacy = json.decodeFromString<VoiceSatelliteConfig>("""{"enabled":true,"wakeWord":"hey house"}""")
        assertTrue(legacy.followUpEnabled)
        assertEquals(8, legacy.followUpWindowSec)
        assertFalse(legacy.speakRepliesEnabled)
        assertEquals(CoreVoiceAndProviderPolicy.ROUTING_AUTO, legacy.aiRoutingMode)
        assertEquals(CoreVoiceAndProviderPolicy.DEFAULT_AI_ORDER, legacy.aiProviderOrder)
        assertEquals(CoreVoiceAndProviderPolicy.ROUTING_AUTO, legacy.ttsRoutingMode)
        assertEquals(CoreVoiceAndProviderPolicy.DEFAULT_TTS_ORDER, legacy.ttsProviderOrder)
    }

    @Test
    fun kioskPreferencesPerDeviceSentinelAudioAndWanTogglePersistIsolatedDefaults() {
        val ctx = RuntimeEnvironment.getApplication()
        val prefs = KioskPreferences(ctx)
        assertFalse(prefs.sentinelAudioAlerts.value)
        assertEquals(com.houseconsole.app.BuildConfig.KIOSK_EDITION, prefs.wanMonitorEnabled.value)
        prefs.setSentinelAudioAlerts(true)
        prefs.setWanMonitorEnabled(false)
        assertTrue(prefs.sentinelAudioAlerts.value)
        assertFalse(prefs.wanMonitorEnabled.value)
        prefs.setSentinelAudioAlerts(false)
        prefs.setWanMonitorEnabled(true)
    }

    @Test
    fun dualProbeWanConnectivityMonitorUsesHysteresis() = runBlocking {
        val code1 = AtomicInteger(204)
        val code2 = AtomicInteger(503)
        val srv1 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/204") { ex ->
                ex.sendResponseHeaders(code1.get(), -1)
                ex.close()
            }
            start()
        }
        val srv2 = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/204") { ex ->
                ex.sendResponseHeaders(code2.get(), -1)
                ex.close()
            }
            start()
        }
        try {
            val monitor = WanConnectivityMonitor(
                baseClient = OkHttpClient(),
                probeUrls = listOf("http://127.0.0.1:${srv1.address.port}/204", "http://127.0.0.1:${srv2.address.port}/204"),
            )
            // Initial probe succeeds on endpoint 1 even if endpoint 2 fails
            val s1 = monitor.probeOnce(1_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s1.state)

            // 1st failure keeps ONLINE (no single-blip flap)
            code1.set(500); code2.set(500)
            val s2 = monitor.probeOnce(2_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s2.state)

            // 2nd consecutive failure transitions OFFLINE
            val s3 = monitor.probeOnce(3_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s3.state)

            // Default recoveryThreshold=1 recovers on 1st successful probe
            code1.set(204); code2.set(503)
            val s4 = monitor.probeOnce(4_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s4.state)
        } finally {
            srv1.stop(0)
            srv2.stop(0)
        }
    }

    @Test
    fun providerEligibilityAndSentinelSnapshotMergeWorkCleanly() {
        val speaker = Entity(
            "media_player.kitchen",
            "idle",
            JsonObject(
                mapOf(
                    "friendly_name" to JsonPrimitive("Kitchen Speaker"),
                    "mass_player_type" to JsonPrimitive("player"),
                ),
            ),
            0.0,
        )
        val cfg = AppConfig()
        val ttsOnline = ProviderWaterfallRouter.eligibleTtsProviders(
            haOnline = true, opsUnlocked = true, config = cfg, entities = mapOf(speaker.id to speaker), hasDeviceTts = true,
        )
        assertTrue(CoreVoiceAndProviderPolicy.TTS_HA_SPEAKERS in ttsOnline)
        assertTrue(CoreVoiceAndProviderPolicy.TTS_DEVICE_LOCAL in ttsOnline)

        val ttsOffline = ProviderWaterfallRouter.eligibleTtsProviders(
            haOnline = false, opsUnlocked = true, config = cfg, entities = mapOf(speaker.id to speaker), hasDeviceTts = true,
        )
        assertFalse(CoreVoiceAndProviderPolicy.TTS_HA_SPEAKERS in ttsOffline)
        assertTrue(CoreVoiceAndProviderPolicy.TTS_DEVICE_LOCAL in ttsOffline)

        val merged = HaSocketHelpers.mergeSentinelResultIntoSnapshot(
            HouseControlProtocol.StateSnapshot(version = 1),
            buildJsonObject {
                put("version", 2)
                put("configured", true)
                put(
                    "sentinel_incidents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("id", "inc-test")
                                put("title", "Disk Almost Full")
                                put("status", "firing")
                                put("severity", "warning")
                            },
                        )
                    },
                )
            },
        )
        assertTrue(merged.sentinelConfigured)
        assertEquals(1, merged.sentinelIncidents.size)
        assertEquals("Disk Almost Full", merged.sentinelIncidents.first().title)
    }

    @Test
    fun composeSentinelIncidentDeckFollowUpBannerWaterfallAndWanBannerRenderCleanly() {
        var ackedId = ""
        var endedFollowUp = false
        val snap = HouseControlProtocol.StateSnapshot(
            version = 4,
            updatedAtMs = 9_000L,
            sentinelConfigured = true,
            sentinelIncidents = listOf(
                HouseControlProtocol.SentinelIncidentSnapshot(
                    id = "gf:123",
                    title = "Proxmox RAM High",
                    status = "firing",
                    severity = "critical",
                    target = "pve1",
                    summary = "Firing · Proxmox RAM High (pve1)",
                    updatedAtMs = 9_000L,
                    acknowledged = false,
                    rows = listOf(
                        HouseControlProtocol.SentinelRowSnapshot("Target", "pve1", "verified", "Grafana"),
                        HouseControlProtocol.SentinelRowSnapshot("HA correlation", "sensor.pve_mem=94%", "caution", "HA read-only states"),
                    ),
                ),
            ),
        )
        val wanOffline = CoreVoiceAndProviderPolicy.WanSnapshot(state = CoreVoiceAndProviderPolicy.WanState.OFFLINE)
        val routeRes = AiRouteResult(
            answer = AiHouseAnswer("Kitchen lights are off."),
            usedProvider = CoreVoiceAndProviderPolicy.AI_HA_ASSIST,
            firstChoiceProvider = CoreVoiceAndProviderPolicy.AI_LOCAL_GEMMA,
            fallbackUsed = true,
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SentinelIncidentDeck(snap) { id, _, _ -> ackedId = id }
                    VoiceFollowUpBanner(remainingMs = 7_200L, totalSec = 8, onListenNow = {}, onEndConversation = { endedFollowUp = true })
                    ProviderWaterfallAnswerCard(
                        query = "kitchen lights",
                        loading = false,
                        result = routeRes,
                        errorText = null,
                        ranActionKeys = emptySet(),
                        speakEnabled = false,
                        onAsk = {},
                        onSpeakReply = null,
                        onRunAiAction = null,
                    )
                    WanAndHaStatusBanner(
                        link = HaSocket.Link.Online,
                        hasEntities = true,
                        wanSnapshot = wanOffline,
                        wanMonitorEnabled = true,
                        onRetryHa = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("SENTINEL HOMELAB ALERTS").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Proxmox RAM High").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("CRITICAL").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Follow-up window · 8s (no wake phrase needed)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("HA Assist").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Fallback from On-Device Gemma").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Home Assistant Local OK · Internet Offline").performScrollTo().assertIsDisplayed()

        rule.onNodeWithText("Acknowledge").performScrollTo().performClick()
        assertEquals("gf:123", ackedId)
        rule.onNodeWithText("Done").performScrollTo().performClick()
        assertTrue(endedFollowUp)
    }

    @Test
    fun wanMonitorUsesOsValidationFallbackAndBannerHidesOnRemoteHa() = runBlocking {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/204") { ex ->
                ex.sendResponseHeaders(503, -1)
                ex.close()
            }
            start()
        }
        try {
            val monitor = WanConnectivityMonitor(
                baseClient = OkHttpClient(),
                probeUrls = listOf("http://127.0.0.1:${srv.address.port}/204"),
                osValidatedProvider = { true },
            )
            val s1 = monitor.probeOnce(1_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.ONLINE, s1.state)
            val s2 = monitor.probeOnce(2_000L)
            assertEquals(CoreVoiceAndProviderPolicy.WanState.OFFLINE, s2.state)
        } finally {
            srv.stop(0)
        }

        val wanOffline = CoreVoiceAndProviderPolicy.WanSnapshot(state = CoreVoiceAndProviderPolicy.WanState.OFFLINE)
        rule.setContent {
            WcTheme(WcTokens.Light) {
                WanAndHaStatusBanner(
                    link = HaSocket.Link.Online,
                    hasEntities = true,
                    wanSnapshot = wanOffline,
                    wanMonitorEnabled = true,
                    onRetryHa = {},
                    haConnectedLocally = false,
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Home Assistant Local OK · Internet Offline").assertDoesNotExist()
    }

    @Test
    fun wanInfoBannerCanBeDismissedByUser() {
        val wanOffline = CoreVoiceAndProviderPolicy.WanSnapshot(state = CoreVoiceAndProviderPolicy.WanState.OFFLINE)
        rule.setContent {
            WcTheme(WcTokens.Light) {
                WanAndHaStatusBanner(
                    link = HaSocket.Link.Online,
                    hasEntities = true,
                    wanSnapshot = wanOffline,
                    wanMonitorEnabled = true,
                    onRetryHa = {},
                    haConnectedLocally = true,
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Home Assistant Local OK · Internet Offline").assertIsDisplayed()
        rule.onNodeWithContentDescription("Dismiss connectivity notice").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Home Assistant Local OK · Internet Offline").assertDoesNotExist()
    }
}
