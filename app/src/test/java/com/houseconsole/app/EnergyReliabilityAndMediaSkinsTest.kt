package com.houseconsole.app

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FloorplanProposalEngine
import com.houseconsole.app.core.PowerBreakdown
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.TlsPinStore
import com.houseconsole.app.core.TofuTlsManager
import com.houseconsole.app.core.WeatherEnsembleClient
import com.houseconsole.app.core.WeatherEnsembleConfidenceCard
import com.houseconsole.app.doorbell.UnifiedPushContract
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.OptimisticStateOverlay
import com.houseconsole.app.media.MusicAssistantClient
import com.houseconsole.app.media.MusicAssistantClient.MaLibraryItem
import com.houseconsole.app.media.MusicAssistantClient.MaPartySong
import com.houseconsole.app.media.MusicAssistantClient.MaPartyState
import com.houseconsole.app.ui.ComfortProfilesCard
import com.houseconsole.app.ui.FloorplanProposalSheet
import com.houseconsole.app.ui.LoadSheddingCard
import com.houseconsole.app.ui.LocalMotionLevel
import com.houseconsole.app.ui.MeteredPlugDetailSheet
import com.houseconsole.app.ui.MotionLevel
import com.houseconsole.app.ui.OpenWindowHoldBanner
import com.houseconsole.app.ui.OrderOutcomeBanner
import com.houseconsole.app.ui.PartyJukeboxOverlay
import com.houseconsole.app.ui.PvPanelHealthCard
import com.houseconsole.app.ui.RetroCdShelfView
import com.houseconsole.app.ui.RetroRadioDialView
import com.houseconsole.app.ui.RetroTapeDeckView
import com.houseconsole.app.ui.RuleConflictBanner
import com.houseconsole.app.ui.SurplusArbiterCard
import com.houseconsole.app.ui.TlsPinReviewDialog
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterConfig
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterLoadConfig
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.ArbiterRuntimeState
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvDailyRatio
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth.PvHealthState
import com.houseconsole.core.ha.CoreEnergyProtection.LoadSheddingConfig
import com.houseconsole.core.ha.CoreEnergyProtection.ShedHold
import com.houseconsole.core.ha.CoreReliabilityAndRules.OrderOutcomeStatus
import com.houseconsole.core.ha.CoreReliabilityAndRules.PushCrypto
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleConflict
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TrackedOrder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.cert.CertificateException
import java.security.cert.X509Certificate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp", application = Application::class)
class EnergyReliabilityAndMediaSkinsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap()), lc: Double = 0.0) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = lc)

    @Test
    fun `energy arbiter pv and load shedding cards render cleanly`() {
        rule.setContent {
            WcTheme(WcTokens.Dark) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SurplusArbiterCard(
                        config = ArbiterConfig(enabled = true, loads = listOf(ArbiterLoadConfig("switch.pool", "Pool Pump", 1200.0))),
                        runtime = ArbiterRuntimeState(statusNote = "Solar surplus 2200 W"),
                        batteryRefused = true,
                        isAdmin = true,
                        onUpdateConfig = {},
                    )
                    PvPanelHealthCard(
                        health = PvHealthState(alertActive = true, qualifyingDaysCount = 45, summary = "Output down 22%"),
                        dailyRatios = listOf(PvDailyRatio("2026-10-01", 0.78, 5, 3120.0)),
                        isAdmin = true,
                        onResetBaseline = {},
                    )
                    LoadSheddingCard(
                        config = LoadSheddingConfig(enabled = true, subscribedPowerW = 10_000.0, shedThresholdPct = 90),
                        gridImportW = 9200.0,
                        holds = mapOf("switch.dryer" to ShedHold("switch.dryer", "shed")),
                        journal = emptyList(),
                        isAdmin = true,
                        onUpdateConfig = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Free Solar Scheduler").assertIsDisplayed()
        rule.onNodeWithText("Solar Panel Health").assertIsDisplayed()
        rule.onNodeWithText("Main Fuse Guard").assertIsDisplayed()
    }

    @Test
    fun `climate comfort rules outcomes and metered plug sheets render`() {
        val plug = ent("switch.washer_plug", "on", buildJsonObject { put("friendly_name", "Washer Plug"); put("device_class", "outlet") })
        rule.setContent {
            WcTheme(WcTokens.Light) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ComfortProfilesCard(onApplyProfile = {})
                    OpenWindowHoldBanner(listOf(ShedHold("climate.living", "window", "cool")))
                    RuleConflictBanner(listOf(RuleConflict("a", "b", "Rule A", "Rule B", "light.hall", "on vs off")))
                    OrderOutcomeBanner(listOf(TrackedOrder("o1", "cover.garage", "cover", "open", setOf("open"), false, 0L, 60_000L, OrderOutcomeStatus.NO_CONFIRMATION, "Check visually"))) {}
                }
                MeteredPlugDetailSheet(plug, "620 W", stale = false, onToggle = {}, onTimedAction = {}, onDismiss = {})
            }
        }
        rule.onNodeWithText("Washer Plug").assertIsDisplayed()
    }

    @Test
    fun `climate comfort cards render without dialog overlay`() {
        rule.setContent {
            WcTheme(WcTokens.Light) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ComfortProfilesCard(onApplyProfile = {})
                    OpenWindowHoldBanner(listOf(ShedHold("climate.living", "window", "cool")))
                    RuleConflictBanner(listOf(RuleConflict("a", "b", "Rule A", "Rule B", "light.hall", "on vs off")))
                    OrderOutcomeBanner(listOf(TrackedOrder("o1", "cover.garage", "cover", "open", setOf("open"), false, 0L, 60_000L, OrderOutcomeStatus.NO_CONFIRMATION, "Check visually"))) {}
                }
            }
        }
        rule.onNodeWithText("COMFORT PROFILES").assertIsDisplayed()
        rule.onNodeWithText("Open-window HVAC hold active").assertIsDisplayed()
        rule.onNodeWithText("1 cross-rule conflict").assertIsDisplayed()
        rule.onNodeWithText("Check visually").assertIsDisplayed()
    }

    @Test
    fun `retro media skins work under STILL motion and party overlay renders`() {
        val album = MaLibraryItem("k1", "library://album/1", "album", "1", "lib", "Oakridge Sessions", "Jordan & Alex", qualityBadge = "FLAC", year = 2026)
        val party = MaPartyState(
            active = true, partyUrl = "https://music.example.local/party", partyName = "Oakridge Party",
            nowPlaying = MaPartySong("s1", "Warm Tape", "Alex", 180, isGuestRequest = true, isBoosted = true),
            upNext = listOf(MaPartySong("s2", "Night Drive", "Jordan", 200, isGuestRequest = true)),
        )
        rule.setContent {
            CompositionLocalProvider(LocalMotionLevel provides MotionLevel.STILL) {
                WcTheme(WcTokens.Dark) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        RetroCdShelfView(listOf(album), "k1", emptyList(), {}, {})
                        RetroTapeDeckView(listOf(album), album, playing = true, emptyList(), {}, {})
                        RetroRadioDialView(listOf(album), 0) { _, _ -> }
                    }
                    PartyJukeboxOverlay(party, onDismiss = {})
                }
            }
        }
        rule.onNodeWithText("Oakridge Party").assertIsDisplayed()
        rule.onNodeWithText("Warm Tape").assertIsDisplayed()
        rule.onNodeWithText("Guest request").assertIsDisplayed()
    }

    @Test
    fun `floorplan proposal dialog renders`() {
        val prop = FloorplanProposalEngine.validateProposalJson(
            """{"id":"p1","createdAtMs":1000,"summary":"Oakridge Ground Floor","rooms":[{"areaId":"living","name":"Living Room","x":0.2,"y":0.3}],"uncertaintyNotes":["Check garage wall"]}""",
        ).getOrThrow()
        rule.setContent { WcTheme(WcTokens.Light) { FloorplanProposalSheet(prop, {}, {}, {}) } }
        rule.onNodeWithText("Review Floorplan Proposal").assertIsDisplayed()
    }

    @Test
    fun `tls review dialog and weather ensemble card render`() {
        rule.setContent {
            WcTheme(WcTokens.Light) {
                TlsPinReviewDialog(TlsCertPin("ha.local:8123", "deadbeef"), {}, {})
            }
        }
        rule.onNodeWithText("Trust Server Certificate?").assertIsDisplayed()
    }

    @Test
    fun `weather ensemble card renders`() {
        rule.setContent {
            WcTheme(WcTokens.Light) {
                WeatherEnsembleConfidenceCard(enabled = false, lat = -33.868, lon = 151.209, http = OkHttpClient(), onToggleEnabled = {})
            }
        }
        rule.onNodeWithText("Forecast Confidence (Multi-Model)").assertIsDisplayed()
    }

    @Test
    fun `music assistant url validation parsers and weather ensemble parser`() {
        assertTrue(MusicAssistantClient.isAllowedMaUrl("https://music.example.com"))
        assertTrue(MusicAssistantClient.isAllowedMaUrl("http://192.168.1.50:8095"))
        assertFalse(MusicAssistantClient.isAllowedMaUrl("http://evil.example.com:8095"))
        assertFalse(MusicAssistantClient.isAllowedMaUrl("http://user:pass@192.168.1.50:8095"))

        val det = """{"daily":{"time":["2026-10-01"],"temperature_2m_max_icon_eu":[20.0],"temperature_2m_max_gfs_seamless":[26.5]}}"""
        val ens = """{"daily":{"time":["2026-10-01"],"temperature_2m_max_member01":[19.0],"temperature_2m_max_member02":[27.0],"precipitation_sum_member01":[0.0],"precipitation_sum_member02":[2.0]}}"""
        val days = WeatherEnsembleClient.parseConfidence(det, ens)
        assertEquals(1, days.size)
        assertEquals(50, days.first().rainProbPct)
        assertEquals("Low", days.first().confidence.label)
    }

    @Test
    fun `solarThermalAdvice softens precool target when forecast models disagree`() {
        val cfg = AppConfig(
            entities = com.houseconsole.app.core.EntityConfig(
                pvPower = "sensor.pv_kw",
                loadPower = "sensor.load_kw",
                batterySoc = "sensor.bat_soc",
                preconditionClimates = listOf("climate.living"),
                preCoolHotTempC = 30.0,
            ),
        )
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon"),
            "sensor.pv_kw" to ent("sensor.pv_kw", "4.2"),
            "sensor.load_kw" to ent("sensor.load_kw", "1.0"),
            "sensor.bat_soc" to ent("sensor.bat_soc", "92"),
            "sensor.bom_weather_max_today" to ent("sensor.bom_weather_max_today", "33"),
            "climate.living" to ent("climate.living", "off", buildJsonObject {
                put("friendly_name", "Living AC")
                put("current_temperature", 24.0)
                put("temperature", 24.0)
                put("hvac_modes", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("off"))
                    add(kotlinx.serialization.json.JsonPrimitive("cool"))
                })
            }),
        )
        val lowConf = com.houseconsole.core.ha.CoreReliabilityAndRules.computeEnsembleConfidence(
            dateIso = "2027-01-01",
            deterministicMaxTemps = listOf(26.0, 34.0),
            ensembleMaxTemps = listOf(25.0, 35.0),
            ensemblePrecipMm = listOf(0.0, 3.0),
        )
        val highConf = com.houseconsole.core.ha.CoreReliabilityAndRules.computeEnsembleConfidence(
            dateIso = "2027-01-01",
            deterministicMaxTemps = listOf(32.8, 33.2),
            ensembleMaxTemps = listOf(32.7, 33.3),
            ensemblePrecipMm = listOf(0.0, 0.0),
        )
        com.houseconsole.app.core.Endpoints.setTestConfig(cfg)
        try {
            val normal = com.houseconsole.app.ui.solarThermalAdvice(w = null, entities = entities, ensembleToday = highConf)
            val softened = com.houseconsole.app.ui.solarThermalAdvice(w = null, entities = entities, ensembleToday = lowConf)
            assertTrue(normal!!.title.contains("21"))
            assertFalse(normal.detail.contains("disagree"))
            assertTrue(softened!!.title.contains("22"))
            assertTrue(softened.detail.contains("Forecast models disagree today"))
        } finally {
            com.houseconsole.app.core.Endpoints.setTestConfig(null)
        }
    }

    @Test
    fun `power breakdown excludes stale readings and optimistic overlay holds commands`() {
        val nowSec = System.currentTimeMillis() / 1000.0
        val steadySensor = ent("sensor.old_heater_power", "1500", buildJsonObject {
            put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Old Heater Power")
        }, lc = nowSec - 900.0)
        val steadyRes = PowerBreakdown.compute(AppConfig(), mapOf(steadySensor.id to steadySensor), totalHouseWatts = 2000.0)
        assertFalse(steadyRes.consumers.first().stale)
        assertEquals("Measured sensor", steadyRes.consumers.first().detail)
        assertEquals(1500.0, steadyRes.measuredWatts, 0.01)

        val unavailSensor = ent("sensor.dead_heater_power", "unavailable", buildJsonObject {
            put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Dead Heater Power")
        }, lc = nowSec - 900.0)
        val unavailRes = PowerBreakdown.compute(AppConfig(), mapOf(unavailSensor.id to unavailSensor), totalHouseWatts = 2000.0)
        assertEquals(0.0, unavailRes.measuredWatts, 0.01)

        val overlay = OptimisticStateOverlay()
        val rawLight = ent("light.porch", "off")
        overlay.recordCommand("light", "turn_on", "light.porch", buildJsonObject { put("brightness_pct", JsonPrimitive(80)) }, rawLight)
        assertEquals("on", overlay.overlayEntity(rawLight).state)
    }

    @Test
    fun `doorbell push e2e encryption tls fail closed and floorplan 64kb guard`() {
        val secret = "synthetic-doorbell-secret-012345"
        val key = PushCrypto.generateKeyBase64()
        val plain = """{"type":"doorbell_ring","secret":"$secret"}"""
        val enc = PushCrypto.encryptPayload(plain, ref = "evt1", keyBase64 = key)
        assertTrue(UnifiedPushContract.verifyDoorbellPayload(plain.toByteArray(), secret))
        assertTrue(UnifiedPushContract.verifyDoorbellPayload(enc.toByteArray(), secret, pushE2eKeyBase64 = key))
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(enc.toByteArray(), secret, pushE2eKeyBase64 = PushCrypto.generateKeyBase64()))

        val ctx = RuntimeEnvironment.getApplication()
        val pushSecrets = Secrets(ctx).also { s ->
            val testKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            Secrets::class.java.getDeclaredField("cachedKey").apply { isAccessible = true; set(s, testKey) }
        }
        val k1 = TofuTlsManager.getOrCreatePushKey(pushSecrets)
        val nowMs = 1_700_000_000_000L
        val k2 = TofuTlsManager.rotatePushKey(pushSecrets, nowMs = nowMs)
        assertTrue(k1 != k2)
        val validDuringGrace = TofuTlsManager.getValidPushKeys(pushSecrets, nowMs = nowMs + 1_000L)
        assertEquals(listOf(k2, k1), validDuringGrace)
        val oldEnc = PushCrypto.encryptPayload(plain, ref = "grace-evt-1", keyBase64 = k1)
        assertTrue(UnifiedPushContract.verifyDoorbellPayload(oldEnc.toByteArray(), secret, validDuringGrace, context = ctx))
        UnifiedPushContract.clearInMemoryReplayRefsForTest()
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(oldEnc.toByteArray(), secret, validDuringGrace, context = ctx))
        val validAfterExpiry = TofuTlsManager.getValidPushKeys(pushSecrets, nowMs = nowMs + TlsPinStore.PUSH_KEY_GRACE_MS + 1_000L)
        assertEquals(listOf(k2), validAfterExpiry)
        val oldEnc2 = PushCrypto.encryptPayload(plain, ref = "grace-evt-2", keyBase64 = k1)
        assertFalse(UnifiedPushContract.verifyDoorbellPayload(oldEnc2.toByteArray(), secret, validAfterExpiry, context = ctx))

        val tls = TofuTlsManager(TlsPinStore(pushSecrets))
        var threw = false
        try {
            tls.trustManager.checkServerTrusted(emptyArray<X509Certificate>(), "RSA")
        } catch (_: CertificateException) {
            threw = true
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)

        val dir = File(ctx.cacheDir, "fp-test-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            assertTrue(FloorplanProposalEngine.saveProposal(dir, "x".repeat(70_000)).isFailure)
            val saved = FloorplanProposalEngine.saveProposal(dir, """{"id":"fp1","createdAtMs":1,"summary":"Test","rooms":[{"areaId":"kitchen","name":"Kitchen"}]}""")
            assertTrue(saved.isSuccess)
            assertNotNull(FloorplanProposalEngine.loadProposal(dir))
            assertEquals(1, FloorplanProposalEngine.proposalToPins(saved.getOrThrow()).size)
            FloorplanProposalEngine.clearProposal(dir)
            assertNull(FloorplanProposalEngine.loadProposal(dir))
        } finally {
            dir.deleteRecursively()
        }
    }
}
