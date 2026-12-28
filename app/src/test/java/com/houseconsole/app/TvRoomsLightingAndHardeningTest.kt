package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ChoreographyConfig
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.CompoundConciergeEngine
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.MediaControlEngine
import com.houseconsole.app.core.MoodPainterEngine
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.LanPairingManager
import com.houseconsole.app.ui.ClapStateMachine
import com.houseconsole.core.ha.AccessEntityInfo
import com.houseconsole.core.ha.AccessPersonRole
import com.houseconsole.core.ha.AccessPolicyRule
import com.houseconsole.core.ha.CoreTvAndMediaControl
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomSpec
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomsState
import com.houseconsole.core.ha.CoreWledAndAudioDsp
import com.houseconsole.core.ha.RoleAccessControl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class TvRoomsLightingAndHardeningTest {

    @Test
    fun appConfigSanitizesWledControllersAndPreservesTvRooms() {
        val room = TvRoomSpec(roomId = "living_tv", areaId = "living", name = "Living Room TV")
        val ec = EntityConfig(
            tvRooms = TvRoomsState(rooms = listOf(room)),
            wledControllers = listOf("192.168.1.50", "100.64.0.10", "8.8.8.8", "127.0.0.1"),
            fixtureRoles = mapOf("light.living_ceiling" to "overhead", "light.tv_bias" to "tv_bias"),
        )
        val sanitized = ec.sanitizedForSharedSync()
        assertEquals(listOf("192.168.1.50"), sanitized.wledControllers)
        assertEquals(1, sanitized.tvRooms.rooms.size)
        val cfg = AppConfig(showDeveloperTools = false, entities = sanitized)
        assertFalse(cfg.showDeveloperTools)
    }

    @Test
    fun roleAccessControlAllowsMediaRemoteForNonChildAndBlocksForChild() {
        val remoteEnt = AccessEntityInfo(id = "remote.apple_tv", domain = "remote", areaId = "living")
        assertTrue(RoleAccessControl.isEntityAllowed(remoteEnt, policy = null, isRestrictedChild = false))
        assertFalse(RoleAccessControl.isEntityAllowed(remoteEnt, policy = null, isRestrictedChild = true))
        val adultMediaPolicy = AccessPolicyRule(
            userId = "u_spouse",
            enabled = true,
            allowedSubViews = listOf("media"),
            schemaVersion = 2,
        )
        assertTrue(RoleAccessControl.isEntityAllowed(remoteEnt, adultMediaPolicy, isRestrictedChild = false))
        assertFalse(RoleAccessControl.isEntityAllowed(remoteEnt, adultMediaPolicy, isRestrictedChild = true))
    }

    @Test
    fun volumeCoordinatorDebouncesAndClampsLimit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val dispatched = mutableListOf<Pair<String, Float>>()
            val coord = MediaControlEngine.MediaVolumeCoordinator(scope) { id, v ->
                dispatched += id to v
            }
            coord.enqueueVolume("media_player.avr", 0.30f, limitPct = 65, debounceMs = 40L)
            coord.enqueueVolume("media_player.avr", 0.90f, limitPct = 65, debounceMs = 40L)
            delay(120L)
            assertEquals(1, dispatched.size)
            assertEquals("media_player.avr", dispatched[0].first)
            assertEquals(0.65f, dispatched[0].second, 0.01f)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun roleAwareRoomPaintKeepsOverheadLowWhenBiasPresentAndHysteresisIgnoresBuffering() {
        val palette = MoodPainterEngine.PRESETS.first().copy(brightnessPct = 70)
        val overhead = Entity(
            id = "light.living_ceiling",
            state = "on",
            attrs = kotlinx.serialization.json.JsonObject(
                mapOf("brightness" to JsonPrimitive(240), "supported_color_modes" to JsonArray(listOf(JsonPrimitive("color_temp")))),
            ),
            lastChanged = 0.0,
        )
        val bias = Entity(
            id = "light.tv_bias_strip",
            state = "on",
            attrs = kotlinx.serialization.json.JsonObject(
                mapOf("brightness" to JsonPrimitive(200), "supported_color_modes" to JsonArray(listOf(JsonPrimitive("rgb")))),
            ),
            lastChanged = 0.0,
        )
        val calls = MediaControlEngine.buildRoleAwareRoomPaintCalls(
            palette = palette,
            lights = listOf(overhead, bias),
            fixtureRoles = emptyMap(),
            labelsOf = emptyMap(),
        )
        val overheadPct = calls.first { it.entityId == overhead.id }.data["brightness_pct"]!!.jsonPrimitive.intOrNull!!
        val biasPct = calls.first { it.entityId == bias.id }.data["brightness_pct"]!!.jsonPrimitive.intOrNull!!
        assertTrue("Overhead ($overheadPct) should dim below bias ($biasPct)", overheadPct < biasPct)

        val tracker = ChoreographyEngine.MovieChoreographyTracker(confirmSamples = 2)
        val cfg = AppConfig(entities = EntityConfig(choreography = ChoreographyConfig(movieDimEnabled = true, movieMediaPlayerId = "media_player.tv")))
        val areas = listOf(Area("living", "Living Room", floor = null))
        val areaOf = mapOf("media_player.tv" to "living", overhead.id to "living", bias.id to "living")
        fun world(st: String) = mapOf(
            "sun.sun" to Entity("sun.sun", "below_horizon", kotlinx.serialization.json.JsonObject(emptyMap()), 0.0),
            "media_player.tv" to Entity("media_player.tv", st, kotlinx.serialization.json.JsonObject(emptyMap()), 0.0),
            overhead.id to overhead,
            bias.id to bias,
        )
        assertNull(tracker.step(cfg, world("idle"), areas, areaOf, 1_700_000_000_000L, ZoneOffset.UTC))
        // Buffering jitter must not trigger
        assertNull(tracker.step(cfg, world("buffering"), areas, areaOf, 1_700_000_005_000L, ZoneOffset.UTC))
        // First playing sample arming hysteresis
        assertNull(tracker.step(cfg, world("playing"), areas, areaOf, 1_700_000_010_000L, ZoneOffset.UTC))
        // Second consecutive playing sample fires movie dim with bias brighter than overhead
        val dimStep = tracker.step(cfg, world("playing"), areas, areaOf, 1_700_000_015_000L, ZoneOffset.UTC)
        assertNotNull(dimStep)
        val dimOver = dimStep!!.calls.first { it.entityId == overhead.id }.data["brightness_pct"]!!.jsonPrimitive.intOrNull!!
        val dimBias = dimStep.calls.first { it.entityId == bias.id }.data["brightness_pct"]!!.jsonPrimitive.intOrNull!!
        assertTrue(dimOver < dimBias)
    }

    @Test
    fun conciergeTvVoiceAndSilenceFrozenClapAndPakeV1Reject() {
        val cfg = AppConfig(
            entities = EntityConfig(
                tvRooms = TvRoomsState(
                    rooms = listOf(
                        TvRoomSpec("living_tv", "living", "Living Room TV"),
                        TvRoomSpec("bed_tv", "bedroom", "Bedroom TV"),
                    ),
                ),
            ),
        )
        val plan = CompoundConciergeEngine.parse(
            query = "pause tv please",
            config = cfg,
            entities = emptyMap(),
            areas = listOf(Area("living", "Living", floor = null), Area("bedroom", "Bedroom", floor = null)),
            areaOf = emptyMap(),
            detectedAreaId = "bedroom",
        )
        val tvStep = plan.steps.single() as CompoundConciergeEngine.ConciergeStep.TvVoiceStep
        assertEquals("bed_tv", tvStep.roomId)
        assertEquals("key", tvStep.action)
        assertEquals("pause", tvStep.param)

        // Silence never drags ClapStateMachine floor down toward 250
        val sm = ClapStateMachine()
        repeat(80) { i -> assertFalse(sm.feed(rms = 20.0, peak = 40.0, nowMs = i * 30L)) }
        // Moderate 2500 peak shouldn't trigger because noiseFloor stayed frozen at 900 (threshold >= 4200)
        assertFalse(sm.feed(rms = 1200.0, peak = 2500.0, nowMs = 3_000L))
        assertFalse(sm.feed(rms = 1200.0, peak = 2500.0, nowMs = 3_300L))

        // Pake v1 downgrade payload must be rejected by receiveFromSession
        val body = """{"v":1,"salt":"0123456789abcdef","iv":"AA==","ciphertext":"AA=="}"""
        val srv = ServerSocket(0)
        val t = thread(isDaemon = true) {
            runCatching {
                srv.accept().use { s ->
                    s.getInputStream().read(ByteArray(1024))
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }
        try {
            val res = runBlocking {
                LanPairingManager.receiveFromSession(
                    "housepair://127.0.0.1:${srv.localPort}/0123456789abcdef",
                    "123456",
                    OkHttpClient(),
                )
            }
            assertTrue(res.isFailure)
        } finally {
            runCatching { srv.close() }
            t.join(1_000L)
        }
    }

    @Test
    fun hardeningChecksPathTraversalOptimisticOverlayVolumeErrorsAndWeatherModel() {
        // Traversal & encoded dots blocked on restricted HA image paths
        listOf(
            "/api/camera_proxy/camera.front/../../local/secret.png",
            "/api/camera_proxy/camera.front/%2e%2e/local/secret.png",
        ).forEach { bad ->
            assertTrue("Expected rejection for $bad", runCatching {
                com.houseconsole.app.core.SafetyAndTruthHelpers.checkRestrictedHaImagePath(bad, sameOrigin = true) {}
            }.isFailure)
        }

        // OptimisticStateOverlay matches virtual on/hvac_mode, forgets, and clears cleanly
        val overlay = com.houseconsole.app.ha.OptimisticStateOverlay()
        val rawLightOff = Entity("light.desk", "off", kotlinx.serialization.json.JsonObject(emptyMap()), 0.0)
        overlay.recordCommand("light", "turn_on", "light.desk", kotlinx.serialization.json.JsonObject(emptyMap()), rawLightOff)
        val rawLightOn = Entity("light.desk", "on", kotlinx.serialization.json.JsonObject(emptyMap()), 0.0)
        assertTrue(overlay.overlayEntity(rawLightOn).on)
        val rawClim = Entity("climate.den", "heat", kotlinx.serialization.json.JsonObject(emptyMap()), 0.0)
        overlay.recordCommand("climate", "turn_off", "climate.den", kotlinx.serialization.json.JsonObject(emptyMap()), rawClim)
        overlay.forgetExpected("climate.den")
        overlay.clear()
        assertFalse(overlay.overlayEntity(rawLightOff).on)

        // MediaVolumeCoordinator isolates non-cancellation failures without cancelling siblings
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            var goodCommitted = false
            val coord = MediaControlEngine.MediaVolumeCoordinator(scope) { id, _ ->
                if (id == "media_player.bad") error("HA offline") else goodCommitted = true
            }
            coord.enqueueVolume("media_player.bad", 0.4f, debounceMs = 0L)
            coord.enqueueVolume("media_player.good", 0.5f, debounceMs = 0L)
            runBlocking { delay(120L) }
            assertTrue(goodCommitted)
        } finally {
            scope.cancel()
        }

        // WeatherEnsembleClient uses global icon_seamless instead of Europe-only icon_eu
        val (detUrl, ensUrl) = com.houseconsole.app.core.WeatherEnsembleClient.buildUrls(-31.95, 115.86)
        assertTrue("icon_seamless" in detUrl && "icon_eu" !in detUrl)
        assertTrue("icon_seamless" in ensUrl && "icon_eu" !in ensUrl)
    }
}
