package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.DEFAULT_OVERVIEW_CARDS
import com.houseconsole.app.ui.OverviewLayout
import com.houseconsole.app.ui.reorderOverviewKeys
import com.houseconsole.app.ui.resolveContextualAmbientMode
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MagicalHomeEnginesTest {

    private val utc = ZoneId.of("UTC")

    private fun ent(
        id: String,
        state: String,
        name: String = id.substringAfter('.').replace('_', ' '),
        attrs: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        lastChanged: Double = 0.0,
    ): Entity = Entity(
        id = id,
        state = state,
        attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(name)) + attrs),
        lastChanged = lastChanged,
    )

    private fun epochAt(hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 6, 15, hour, minute, 0, 0, utc).toInstant().toEpochMilli()

    /* ---------------- #0 Customizable Overview Card Order ---------------- */

    @Test
    fun overviewCardReorder_preservesUniquenessAndRespectsHidden() {
        val base = DEFAULT_OVERVIEW_CARDS.map { it.key }
        val moved = reorderOverviewKeys(base, fromIndex = 3, toIndex = 0)
        assertEquals(base.size, moved.size)
        assertEquals(base.toSet(), moved.toSet())
        assertEquals(base[3], moved[0])

        val layout = OverviewLayout(
            order = moved,
            hidden = setOf(moved[0], moved[1]),
            autoReorderWhenAway = false,
            wideCards = setOf("power"),
        )
        val visible = layout.visibleKeys()
        assertFalse(moved[0] in visible)
        assertFalse(moved[1] in visible)
        assertEquals(moved[2], visible.first())
        assertTrue(layout.isWide("power"))
        assertFalse(layout.isWide("favorites"))

        val ents = mapOf("person.sam" to ent("person.sam", "home", "Sam"))
        val (morningOrder, morningLbl) = HouseIntelligence.smartContextOrder(
            baseKeys = listOf("right_now", "day_plan", "bedtime"),
            entities = ents,
            hourOfDay = 7,
        )
        assertEquals("Morning", morningLbl)
        assertEquals("day_plan", morningOrder.first())
    }

    /* ---------------- #1 Predictive "Right Now" Engine ---------------- */

    @Test
    fun predictiveEngine_surfacesMorningCoffeeAndRespectsDismissCooldown() {
        val cfg = AppConfig(entities = EntityConfig(coffeeSwitch = "switch.espresso"))
        val entities = mapOf(
            "switch.espresso" to ent("switch.espresso", "off", "Espresso Machine"),
            "sun.sun" to ent("sun.sun", "above_horizon", attrs = mapOf("elevation" to JsonPrimitive(12.0))),
        )
        val nowMs = epochAt(7, 15)
        val first = PredictiveActionEngine.evaluate(
            config = cfg,
            entities = entities,
            areas = emptyList(),
            areaOf = emptyMap(),
            nowMs = nowMs,
            zoneId = utc,
        )
        assertTrue("Expected morning coffee action", first.any { it.id == "pred_morning_coffee" })

        val dismissed = PredictiveActionEngine.evaluate(
            config = cfg,
            entities = entities,
            areas = emptyList(),
            areaOf = emptyMap(),
            learning = mapOf(
                "pred_morning_coffee" to PredictiveActionEngine.ActionLearningEntry(
                    id = "pred_morning_coffee",
                    dismissCount = 1,
                    lastDismissMs = nowMs - 10 * 60_000L,
                ),
            ),
            nowMs = nowMs,
            zoneId = utc,
        )
        assertFalse("Dismissed action should stay suppressed during cooldown", dismissed.any { it.id == "pred_morning_coffee" })
    }

    @Test
    fun predictiveEngine_surfacesGoodnightSweepLateAtNight() {
        val entities = mapOf(
            "light.living" to ent("light.living", "on", "Living Lamp"),
            "light.kitchen" to ent("light.kitchen", "on", "Kitchen Strip"),
            "sun.sun" to ent("sun.sun", "below_horizon"),
        )
        val actions = PredictiveActionEngine.evaluate(
            config = AppConfig(),
            entities = entities,
            areas = emptyList(),
            areaOf = emptyMap(),
            nowMs = epochAt(22, 45),
            zoneId = utc,
        )
        val goodnight = actions.firstOrNull { it.id == "pred_bedtime_sweep" }
        assertNotNull(goodnight)
        assertEquals(2, goodnight!!.calls.size)
        assertTrue(goodnight.calls.all { it.service == "turn_off" })
    }

    /* ---------------- #3 Situational Life-Event Modes ---------------- */

    @Test
    fun lifeEventModes_napCapturesSnapshotMutesAreaAndRestores() {
        val areas = listOf(Area("nursery", "Nursery", "Upstairs", null, 1))
        val entities = mapOf(
            "light.nursery" to ent("light.nursery", "on", "Nursery Lamp", attrs = mapOf("brightness" to JsonPrimitive(180))),
            "cover.nursery" to ent("cover.nursery", "open", "Nursery Blind", attrs = mapOf("current_position" to JsonPrimitive(85))),
        )
        val areaOf = mapOf("light.nursery" to "nursery", "cover.nursery" to "nursery")
        val nowMs = epochAt(13, 0)

        val plan = LifeEventModesEngine.buildActivationPlan(
            kind = LifeEventModesEngine.KIND_NAP,
            config = AppConfig(),
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            areaId = "nursery",
            durationMinutes = 90,
            nowMs = nowMs,
        )
        assertEquals("nursery", plan.mode.areaId)
        assertTrue(plan.mode.muteRoomTts)
        assertEquals(2, plan.applyCalls.size)
        assertEquals(2, plan.mode.restoreStates.size)

        val cfgWithNap = AppConfig(
            entities = EntityConfig(lifeEventModes = LifeEventModesConfig(activeModes = listOf(plan.mode))),
        )
        assertEquals(setOf("nursery"), LifeEventModesEngine.mutedAreaIds(cfgWithNap, nowMs + 60_000L))
        assertTrue(LifeEventModesEngine.isNapOrQuietModeActive(cfgWithNap, nowMs + 60_000L))
        assertEquals(1, LifeEventModesEngine.expiredModes(cfgWithNap, nowMs + 91 * 60_000L).size)

        val restoreCalls = LifeEventModesEngine.buildRestoreCalls(plan.mode)
        assertTrue(restoreCalls.any { it.entityId == "light.nursery" && it.service == "turn_on" })
        assertTrue(restoreCalls.any { it.entityId == "cover.nursery" && it.service == "set_cover_position" })
    }

    @Test
    fun stormSurvival_detectsOutageComputesRunwayAndLoadShedding() {
        val cfg = AppConfig(
            entities = EntityConfig(
                batterySoc = "sensor.bat_soc",
                batteryCapacity = "sensor.bat_cap",
                loadPower = "sensor.house_load",
            ),
        )
        val entities = mapOf(
            "sensor.bat_soc" to ent("sensor.bat_soc", "50", "Battery", attrs = mapOf("unit_of_measurement" to JsonPrimitive("%"))),
            "sensor.bat_cap" to ent("sensor.bat_cap", "20", "Capacity", attrs = mapOf("unit_of_measurement" to JsonPrimitive("kWh"))),
            "sensor.house_load" to ent("sensor.house_load", "4000", "Load", attrs = mapOf("unit_of_measurement" to JsonPrimitive("W"))),
            "binary_sensor.grid_status" to ent("binary_sensor.grid_status", "off", "Grid Status"),
            "switch.ev_charger" to ent("switch.ev_charger", "on", "EV Charger"),
            "climate.living" to ent("climate.living", "cool", "Living AC"),
        )
        val status = LifeEventModesEngine.evaluateStormSurvival(cfg, entities, nowMs = epochAt(19, 0))
        assertTrue(status.gridOutageDetected)
        assertNotNull(status.survivalHours)
        assertEquals(2.5, status.survivalHours!!, 0.05) // 10 kWh / 4 kW = 2.5h
        assertTrue(status.loadShedCandidates.size >= 2)
        assertTrue((status.survivalHoursAfterShed ?: 0.0) > status.survivalHours)
    }

    /* ---------------- #4 Cross-Device Choreography ---------------- */

    @Test
    fun movieChoreography_dimsOnPlayGlowsPathwayOnPauseRestoresOnIdle() {
        val areas = listOf(
            Area("living", "Living Room", "Ground", null, 0),
            Area("hallway", "Hallway", "Ground", null, 0),
        )
        val areaOf = mapOf(
            "media_player.living_tv" to "living",
            "light.living_main" to "living",
            "light.hall_spot" to "hallway",
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                choreography = ChoreographyConfig(
                    movieDimEnabled = true,
                    movieMediaPlayerId = "media_player.living_tv",
                    movieAreaId = "living",
                    movieDimBrightnessPct = 18,
                    pausePathwayBrightnessPct = 30,
                ),
            ),
        )
        val tracker = ChoreographyEngine.MovieChoreographyTracker()
        val nightMs = epochAt(21, 0)

        fun world(tvState: String, livingBrightness: Int = 220, hallOn: Boolean = false) = mapOf(
            "sun.sun" to ent("sun.sun", "below_horizon"),
            "media_player.living_tv" to ent("media_player.living_tv", tvState, "Living TV"),
            "light.living_main" to ent("light.living_main", "on", "Living Main", attrs = mapOf("brightness" to JsonPrimitive(livingBrightness))),
            "light.hall_spot" to ent("light.hall_spot", if (hallOn) "on" else "off", "Hall Spot"),
        )

        // Initial baseline (idle)
        assertNull(tracker.step(cfg, world("idle"), areas, areaOf, nightMs, utc))

        // Start movie -> dims living room
        val playStep = tracker.step(cfg, world("playing"), areas, areaOf, nightMs + 5_000L, utc)
        assertNotNull(playStep)
        assertTrue(playStep!!.calls.any { it.entityId == "light.living_main" && it.service == "turn_on" })

        // Pause -> hallway pathway glow turns on
        val pauseStep = tracker.step(cfg, world("paused", livingBrightness = 46), areas, areaOf, nightMs + 10_000L, utc)
        assertNotNull(pauseStep)
        assertTrue(pauseStep!!.calls.any { it.entityId == "light.hall_spot" && it.service == "turn_on" })

        // Stop/Idle -> restores both living light and hallway light
        val idleStep = tracker.step(cfg, world("idle", livingBrightness = 46, hallOn = true), areas, areaOf, nightMs + 20_000L, utc)
        assertNotNull(idleStep)
        assertTrue(idleStep!!.calls.any { it.entityId == "light.hall_spot" && it.service == "turn_off" })
        assertTrue(idleStep.calls.any { it.entityId == "light.living_main" && it.service == "turn_on" })
    }

    @Test
    fun audioHandoff_usesJoinUnjoinForGroupableSpeakers() {
        val src = ent("media_player.kitchen", "playing", "Kitchen", attrs = mapOf("group_members" to JsonArray(emptyList()), "media_title" to JsonPrimitive("Jazz")))
        val dst = ent("media_player.patio", "idle", "Patio", attrs = mapOf("group_members" to JsonArray(emptyList())))
        val plan = ChoreographyEngine.buildAudioHandoff(src, dst)
        assertNotNull(plan)
        assertEquals(2, plan!!.calls.size)
        assertEquals("join", plan.calls[0].service)
        assertEquals("unjoin", plan.calls[1].service)
    }

    /* ---------------- #6 Auto-Calm Ambient ---------------- */

    @Test
    fun contextualAmbientResolver_adaptsToRainSolarAndNight() {
        val enabled = setOf("clock", "weather", "energy", "night_sky")
        assertEquals("weather", resolveContextualAmbientMode(14, "pouring", false, true, 3.0, false, enabled))
        assertEquals("energy", resolveContextualAmbientMode(13, "sunny", false, true, 4.2, false, enabled))
        assertEquals("night_sky", resolveContextualAmbientMode(23, "clear-night", true, true, 0.0, false, enabled))
        assertEquals("clock", resolveContextualAmbientMode(7, "cloudy", false, true, 0.1, true, enabled))
    }

    /* ---------------- #8 Mood Painter & Compound Concierge ---------------- */

    @Test
    fun moodPainter_mapsCapabilitiesWithoutSendingBothRgbAndKelvin() {
        val pixels = IntArray(64) { 0xFFFF8833.toInt() }
        val palette = MoodPainterEngine.extractPaletteFromArgbPixels(pixels, "Sunset")
        assertTrue(palette.primaryRgb[0] > 200)
        assertTrue(palette.kelvin in 2100..5500)

        val rgbLight = ent("light.strip", "on", "Strip", attrs = mapOf("supported_color_modes" to JsonArray(listOf(JsonPrimitive("rgb")))))
        val ctLight = ent("light.downlight", "on", "Downlight", attrs = mapOf("supported_color_modes" to JsonArray(listOf(JsonPrimitive("color_temp")))))
        val dimLight = ent("light.pendant", "on", "Pendant", attrs = mapOf("supported_color_modes" to JsonArray(listOf(JsonPrimitive("brightness")))))

        val calls = MoodPainterEngine.buildRoomPaintCalls(palette, listOf(rgbLight, ctLight, dimLight))
        assertEquals(3, calls.size)
        val stripCall = calls.first { it.entityId == "light.strip" }
        assertTrue(stripCall.data.containsKey("rgb_color"))
        assertFalse(stripCall.data.containsKey("color_temp_kelvin"))

        val ctCall = calls.first { it.entityId == "light.downlight" }
        assertTrue(ctCall.data.containsKey("color_temp_kelvin"))
        assertFalse(ctCall.data.containsKey("rgb_color"))

        val dimCall = calls.first { it.entityId == "light.pendant" }
        assertTrue(dimCall.data.containsKey("brightness_pct"))
        assertFalse(dimCall.data.containsKey("rgb_color"))
    }

    @Test
    fun compoundConcierge_parsesMultiClauseRequestAndWhisperMode() {
        val areas = listOf(Area("living", "Living Room", "Ground", null, 0))
        val entities = mapOf(
            "climate.living" to ent("climate.living", "off", "Living AC"),
            "todo.shopping_list" to ent("todo.shopping_list", "3", "Shopping List"),
            "light.living" to ent("light.living", "on", "Living Lamp"),
        )
        val areaOf = mapOf("climate.living" to "living", "light.living" to "living")
        val plan = CompoundConciergeEngine.parse(
            query = "warm living room for 30 min, add oat milk to shopping list, and set a 10 min timer",
            config = AppConfig(),
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            nowMs = epochAt(23, 15),
            zoneId = utc,
        )
        assertTrue("Expected whisper mode at 23:15", plan.whisperRecommended)
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps.any { it is CompoundConciergeEngine.ConciergeStep.ClimateOverrideStep })
        assertTrue(plan.steps.any { it is CompoundConciergeEngine.ConciergeStep.ShoppingAddStep })
        assertTrue(plan.steps.any { it is CompoundConciergeEngine.ConciergeStep.TimerStep })
    }

    /* ---------------- #9 Spatial Data Lenses ---------------- */

    @Test
    fun spatialLenses_computesPowerAndAudioHandoffSnapshots() {
        val areas = listOf(
            Area("kitchen", "Kitchen", "Ground", null, 0),
            Area("patio", "Patio", "Ground", null, 0),
        )
        val entities = mapOf(
            "sensor.kettle_power" to ent("sensor.kettle_power", "1850", "Kettle Power", attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W"))),
            "media_player.kitchen" to ent("media_player.kitchen", "playing", "Kitchen Speaker", attrs = mapOf("media_title" to JsonPrimitive("Morning Lo-Fi"))),
            "media_player.patio" to ent("media_player.patio", "idle", "Patio Speaker"),
        )
        val areaOf = mapOf(
            "sensor.kettle_power" to "kitchen",
            "media_player.kitchen" to "kitchen",
            "media_player.patio" to "patio",
        )

        val powerSnaps = SpatialLensEngine.evaluateAreas(SpatialLens.POWER, AppConfig(), entities, areas, areaOf)
        assertEquals(1850.0, powerSnaps["kitchen"]!!.watts, 0.1)
        assertEquals(3, powerSnaps["kitchen"]!!.tone)

        val audioSnaps = SpatialLensEngine.evaluateAreas(SpatialLens.AUDIO, AppConfig(), entities, areas, areaOf)
        assertEquals("Playing", audioSnaps["kitchen"]!!.badgeText)
        assertTrue(audioSnaps["patio"]!!.canReceiveAudioHandoff)
        assertEquals("media_player.kitchen", audioSnaps["patio"]!!.activeSourceSpeakerId)
    }

    /* ---------------- Synced JSON Serialization Parity ---------------- */

    @Test
    fun sharedEntityConfig_roundTripsNewMagicalHomeFields() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val original = EntityConfig(
            lifeEventModes = LifeEventModesConfig(
                activeModes = listOf(ActiveLifeEventMode(id = "nap_nursery", kind = "nap", label = "Nap · Nursery", areaId = "nursery")),
            ),
            choreography = ChoreographyConfig(movieDimEnabled = true, movieDimBrightnessPct = 15),
            fridgeBoard = FridgeBoardConfig(
                sketches = listOf(FridgeSketchNote(id = "sk1", author = "Sam", caption = "Hi!", strokes = listOf(FridgeSketchStroke(points = listOf(0.1f, 0.2f, 0.8f, 0.9f))))),
                meals = listOf(MealPlanEntry(dayOfWeek = 1, title = "Pasta")),
            ),
            whisperNightMode = false,
        )
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<EntityConfig>(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun lanPairing_encryptDecryptAndParseRoundTripsSafely() {
        val bundle = com.houseconsole.app.ha.LanPairingManager.PairingBundle(
            homeName = "Oakridge House",
            haLocalUrl = "http://192.168.1.50:8123",
            haRemoteUrl = "https://ha.example.com",
            llatToken = "test_llat_secret_token",
            homeWifiSsid = "HomeWiFi",
        )
        val salt = "0123456789abcdef01234567"
        val env = com.houseconsole.app.ha.LanPairingManager.encryptBundle(bundle, pin = "482910", salt = salt)
        assertEquals(bundle, com.houseconsole.app.ha.LanPairingManager.decryptEnvelope(env, "482910"))

        val wrongPin = runCatching { com.houseconsole.app.ha.LanPairingManager.decryptEnvelope(env, "000000") }
        assertTrue(wrongPin.isFailure)

        val parsed = com.houseconsole.app.ha.LanPairingManager.parsePairingInput("housepair://192.168.1.50:49152/$salt")
        assertNotNull(parsed)
        assertEquals("192.168.1.50", parsed!!.first)
        assertEquals(49152, parsed.second)
        assertEquals(salt, parsed.third)

        // Reject public/non-LAN pairing URIs to prevent token exfiltration
        assertNull(com.houseconsole.app.ha.LanPairingManager.parsePairingInput("housepair://evil.example.com:8080/$salt"))

        // Live P-256 ECDH + HKDF-SHA256 PAKE session succeeds with correct PIN and rejects wrong PIN
        val session = com.houseconsole.app.ha.LanPairingManager.startSenderSession(kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO), bundle) {}
        if (session != null) {
            try {
                val client = okhttp3.OkHttpClient()
                val wrong = kotlinx.coroutines.runBlocking {
                    com.houseconsole.app.ha.LanPairingManager.receiveFromSession(session.uri, "000000", client)
                }
                assertTrue(wrong.isFailure)
                val ok = kotlinx.coroutines.runBlocking {
                    com.houseconsole.app.ha.LanPairingManager.receiveFromSession(session.uri, session.pin, client)
                }
                assertTrue(ok.isSuccess)
                assertEquals(bundle, ok.getOrThrow())
            } finally {
                session.close()
            }
        }
    }
}
