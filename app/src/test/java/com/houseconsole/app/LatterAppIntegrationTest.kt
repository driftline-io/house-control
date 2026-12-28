package com.houseconsole.app

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.AreaFusionSpec
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.FollowMeAudioConfig
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.PresenceFusionConfig
import com.houseconsole.app.core.ScannerNodeSpec
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.SpatialLens
import com.houseconsole.app.core.SpatialLensEngine
import com.houseconsole.app.core.TrackedPersonDeviceSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Auth
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.positioning.FollowMeAudioCoordinator
import com.houseconsole.app.ui.AreaSummary
import com.houseconsole.app.ui.IntercomSmartTargetResolver
import com.houseconsole.app.ui.IntercomTarget
import com.houseconsole.app.ui.PortableBackupSettingsCard
import com.houseconsole.app.ui.PresenceFusionCard
import com.houseconsole.app.ui.WallPanelIntelligenceSection
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.core.ha.HouseControlLatterProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp", application = Application::class)
class LatterAppIntegrationTest {

    @get:Rule
    val rule = createComposeRule()

    private fun ent(id: String, state: String, vararg attrs: Pair<String, JsonPrimitive>): Entity =
        Entity(id = id, state = state, attrs = JsonObject(attrs.toMap()), lastChanged = 1_760_000_000.0)

    @Test
    fun presenceFusionConfigSanitizesIrkAndBuildsPayloadAndHandoff() {
        val raw = PresenceFusionConfig(
            enabled = true,
            crossFloorPenaltyDb = 6.0,
            areas = listOf(AreaFusionSpec("kitchen", "Kitchen", floor = 1, mode = "weighted", thresholdPct = 55)),
            devices = listOf(
                TrackedPersonDeviceSpec(
                    deviceId = "alex_watch",
                    personId = "person.alex",
                    personName = "Alex",
                    deviceKind = "unplugged_wearable",
                    irk = "00112233445566778899aabbccddeeff",
                ),
            ),
            scanners = listOf(ScannerNodeSpec("hall_proxy", areaId = "hall", floor = 1, antennaTrimDb = 3.0)),
            followMeAudio = FollowMeAudioConfig(enabled = true, dwellSec = 10, preferMusicAssistantTransfer = true),
        )
        val sanitized = raw.sanitizedForSharedSync()
        assertEquals("", sanitized.devices.first().irk)
        assertTrue(raw.toHaBrainPayload().containsKey("devices"))

        val src = ent("media_player.living", "playing", "friendly_name" to JsonPrimitive("Living Speaker"))
        val dst = ent("media_player.kitchen", "idle", "friendly_name" to JsonPrimitive("Kitchen Speaker"))
        val maPlan = ChoreographyEngine.buildAudioHandoff(src, dst, targetPlatform = "music_assistant")
        assertNotNull(maPlan)
        assertEquals("music_assistant", maPlan!!.calls.first().domain)
        assertEquals("transfer_queue", maPlan.calls.first().service)

        val fused = HouseControlLatterProtocol.PresenceStateSnapshot(
            areas = mapOf("kitchen" to HouseControlLatterProtocol.PresenceAreaSnapshot("kitchen", "Kitchen", occupied = true, confidencePct = 88, occupants = listOf("Alex"))),
            people = mapOf("person.alex" to HouseControlLatterProtocol.PresencePersonSnapshot("person.alex", "Alex", areaId = "kitchen", areaName = "Kitchen", carryKind = "unplugged_wearable", confidencePct = 88)),
        )
        assertEquals("kitchen", FollowMeAudioCoordinator.resolveTrackedPersonArea(raw, "person.alex", fused, null))

        val ents = mapOf(
            src.id to src,
            dst.id to dst,
            "media_player.nursery" to ent("media_player.nursery", "idle", "friendly_name" to JsonPrimitive("Nursery")),
            "person.alex" to ent("person.alex", "home", "friendly_name" to JsonPrimitive("Alex")),
            "person.sam" to ent("person.sam", "home", "friendly_name" to JsonPrimitive("Sam"), "area" to JsonPrimitive("nursery")),
        )
        val areas = listOf(Area("living", "Living", null), Area("kitchen", "Kitchen", null), Area("nursery", "Nursery", null))
        val areaOf = mapOf(src.id to "living", dst.id to "kitchen", "media_player.nursery" to "nursery")
        val cfg = AppConfig(entities = EntityConfig(presenceFusion = raw))

        val occ = HouseholdMagic.resolveOccupiedTargets(ents, cfg, areas, areaOf, fusedPresence = fused)
        assertTrue("kitchen" in occ.areaIds)
        assertTrue("living" in occ.areaIds)

        val lens = SpatialLensEngine.evaluateAreas(SpatialLens.PRESENCE, cfg, ents, areas, areaOf, fusedPresence = fused)
        assertTrue(lens["kitchen"]!!.badgeText.contains("88%"))
        assertTrue(lens["kitchen"]!!.subText.contains("Alex"))

        // Smart Intercom targeting for person.<id> respects muted rooms and explicit opt-in
        val smartSpeakers = IntercomSmartTargetResolver.resolveIntercomSpeakers(
            target = IntercomTarget("custom", "Alex", personIds = listOf("person.alex", "person.sam"), speakInPersonRoom = true),
            appConfig = cfg,
            entities = ents,
            areaOf = areaOf,
            platformOf = emptyMap(),
            deviceOf = emptyMap(),
            occSpeakerIds = occ.speakerIds,
            allSpeakers = listOf(src.id, dst.id, "media_player.nursery"),
            presenceState = fused,
            mutedAreas = setOf("nursery"),
        )
        assertEquals(listOf("media_player.kitchen"), smartSpeakers)

        val silentSpeakers = IntercomSmartTargetResolver.resolveIntercomSpeakers(
            target = IntercomTarget("custom", "Alex", personIds = listOf("person.alex"), speakInPersonRoom = false),
            appConfig = cfg,
            entities = ents,
            areaOf = areaOf,
            platformOf = emptyMap(),
            deviceOf = emptyMap(),
            occSpeakerIds = occ.speakerIds,
            allSpeakers = listOf(src.id, dst.id),
            presenceState = fused,
            mutedAreas = emptySet(),
        )
        assertEquals(emptyList<String>(), silentSpeakers)
    }

    @Test
    fun composeLuxCalibrationBackupRestoreGuardAndPresenceFusionRender() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val secrets = Secrets(ctx)
        val store = AppConfigStore(ctx, secrets)
        val http = OkHttpClient()
        val auth = Auth(ctx, http, secrets, store)
        val ha = HaSocket(scope, http, auth, secrets = secrets)
        try {
            val luxEnt = ent(
                "sensor.living_illuminance",
                "120",
                "friendly_name" to JsonPrimitive("Living Lux"),
                "device_class" to JsonPrimitive("illuminance"),
                "unit_of_measurement" to JsonPrimitive("lx"),
            )
            val area = AreaSummary(Area("living", "Living Room", floor = "Ground", floorLevel = 1), 1, 2, listOf("light.living"), 0, 0, 21.5)
            val ents = mapOf(
                luxEnt.id to luxEnt,
                "person.alex" to ent("person.alex", "home", "friendly_name" to JsonPrimitive("Alex")),
            )

            rule.setContent {
                WcTheme(WcTokens.Light) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        WallPanelIntelligenceSection(
                            ambient = AmbientSettings(luxNightEnabled = true, luxEntityId = luxEnt.id),
                            entities = ents,
                            deviceLux = null,
                            showInAppIdleControls = true,
                            onUpdate = {},
                        )
                        PortableBackupSettingsCard(
                            ha = ha,
                            appConfig = store.current,
                            configStore = store,
                            onRunProtected = { fn -> fn() },
                        )
                        PresenceFusionCard(
                            fusionConfig = PresenceFusionConfig(enabled = true),
                            areas = listOf(area),
                            entities = ents,
                            areaOf = mapOf(luxEnt.id to "living"),
                            ha = ha,
                            onSaveConfig = {},
                        )
                    }
                }
            }
            rule.waitForIdle()
            rule.onNodeWithText("Auto-calibrate 7d lux").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("PORTABLE BACKUP & HA REPAIRS").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("BLE OCCUPANCY FUSION & FOLLOW-ME AUDIO").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Follow-Me Media Handoff").performScrollTo().assertIsDisplayed()

            // Verify Restore Backup inline "Download backup first" guard blocks Restore initially
            rule.onNodeWithText("Restore Backup…").performScrollTo().performClick()
            rule.onNodeWithText("Safety check: Download current backup first").assertIsDisplayed()
            rule.onNodeWithText("Restore").assertIsNotEnabled()
        } finally {
            scope.cancel()
        }
    }
}
