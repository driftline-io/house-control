package com.houseconsole.app.ui

import androidx.compose.ui.graphics.Color
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Stress tests verifying:
 * 1. Empty, null/JsonNull, unknown, unavailable, and malformed data never crashes or leaks "null"/"NaN".
 * 2. Extreme 120-character names, summaries, and values flow cleanly through all summary & domain formatters.
 * 3. Doorbell trigger detection, popup gating, and EntityConfig settings persistence work end-to-end.
 */
class UiEmptyAndLongTextStressTest {

    private val long120 = "Super Extraordinarily Long Residential Smart Home Label That Exceeds Narrow Mobile And Tablet Viewport Widths Completely 12345"

    private fun entity(
        id: String,
        state: String = "on",
        attrs: JsonObject = JsonObject(emptyMap()),
        lastChanged: Double = 0.0,
    ) = Entity(id = id, state = state, attrs = attrs, lastChanged = lastChanged)

    // -------------------------------------------------------------------------
    // 1. Entity JsonNull & Empty Attribute Safety
    // -------------------------------------------------------------------------

    @Test
    fun entityAccessorsNeverLeakLiteralNullForJsonNullAttributes() {
        val e = entity(
            id = "light.kitchen_pendant",
            state = "on",
            attrs = JsonObject(
                mapOf(
                    "friendly_name" to JsonNull,
                    "effect" to JsonNull,
                    "media_title" to JsonNull,
                    "unit_of_measurement" to JsonNull,
                    "entity_id" to JsonArray(listOf(JsonNull, JsonPrimitive("light.sub_1"))),
                    "brightness" to JsonNull,
                ),
            ),
        )

        assertNotEquals("null", e.name.lowercase())
        assertTrue("Expected fallback friendly name from entity id, got '${e.name}'", e.name.contains("kitchen", ignoreCase = true))
        assertNull(e.str("friendly_name"))
        assertNull(e.str("effect"))
        assertNull(e.str("media_title"))
        assertNull(e.str("unit_of_measurement"))
        assertNull(e.int("brightness"))
        assertNull(e.double("brightness"))
        val ids = e.strings("entity_id")
        assertFalse("JsonNull should be filtered out of strings()", ids.any { it.equals("null", ignoreCase = true) })
        assertEquals(listOf("light.sub_1"), ids)
    }

    // -------------------------------------------------------------------------
    // 2. Climate, Calendar, Weather & Usage Empty / Malformed / Long-Text Tests
    // -------------------------------------------------------------------------

    @Test
    fun climateTimeHelpersHandleEmptyMalformedAndBoundaryValues() {
        assertNull(parseHhmm(""))
        assertNull(parseHhmm("   "))
        assertNull(parseHhmm("not-a-time"))
        assertNull(parseHhmm("25:00"))
        assertNull(parseHhmm("12:99"))
        assertNull(parseHhmm("-1:10"))
        assertEquals(0 to 0, parseHhmm("00:00"))
        assertEquals(23 to 59, parseHhmm("23:59"))

        assertEquals("—", twelve(""))
        assertEquals("invalid", twelve("invalid"))
        assertEquals("99:99", twelve("99:99"))
        assertEquals("12:00am", twelve("00:00"))
        assertEquals("12:30pm", twelve("12:30"))
        assertEquals("7:05pm", twelve("19:05"))
    }

    @Test
    fun calendarParserHandlesEmptyJsonNullMalformedDatesAndLongText() {
        val cal = Cal("calendar.family", long120, Color.Blue)
        assertTrue(parseEvents(cal, JsonNull).isEmpty())
        assertTrue(parseEvents(cal, JsonArray(emptyList())).isEmpty())

        val raw = JsonArray(
            listOf(
                JsonNull,
                JsonObject(emptyMap()),
                JsonObject(mapOf("summary" to JsonNull, "start" to JsonObject(mapOf("date" to JsonPrimitive("bad-date"))))),
                JsonObject(
                    mapOf(
                        "summary" to JsonNull,
                        "location" to JsonNull,
                        "start" to JsonObject(mapOf("date" to JsonPrimitive("2026-12-18"))),
                        "end" to JsonObject(mapOf("date" to JsonPrimitive("2026-12-19"))),
                    ),
                ),
                JsonObject(
                    mapOf(
                        "summary" to JsonPrimitive(long120),
                        "location" to JsonPrimitive(long120),
                        "start" to JsonObject(mapOf("dateTime" to JsonPrimitive("2026-12-18T09:00:00Z"))),
                        "end" to JsonObject(mapOf("dateTime" to JsonPrimitive("2026-12-18T10:30:00Z"))),
                    ),
                ),
            ),
        )
        val parsed = parseEvents(cal, raw)
        assertEquals(2, parsed.size)
        assertEquals("Untitled", parsed[0].summary)
        assertEquals("", parsed[0].location)
        assertEquals(long120, parsed[1].summary)
        assertEquals(long120, parsed[1].location)
    }

    @Test
    fun weatherHelpersHandleEmptyForecastNullAqiAndUnknownConditions() {
        assertEquals("—", Wx.label(null))
        assertEquals("—", Wx.label(""))
        assertEquals("—", Wx.label("unknown"))
        assertEquals("—", Wx.label("unavailable"))
        assertEquals("Partly cloudy", Wx.label("partlycloudy"))

        val nullAqi = Wx.aqi(null)
        assertNotNull(nullAqi)
        assertFalse(nullAqi.first.contains("null", ignoreCase = true))

        val emptyDry = Wx.rainBrief(emptyList(), now = 1_700_000_000_000L, raining = false)
        assertEquals("Forecast unavailable", emptyDry.first)
        assertTrue(emptyDry.third.isEmpty())

        val emptyWet = Wx.rainBrief(emptyList(), now = 1_700_000_000_000L, raining = true)
        assertEquals("Rain now", emptyWet.first)
        assertTrue(emptyWet.third.isEmpty())
    }

    @Test
    fun usageHelpersHandleEmptyAndMalformedJsonWithoutCrashing() {
        val now = ZonedDateTime.of(2026, 12, 17, 14, 0, 0, 0, ZoneOffset.UTC)
        assertFalse(usageLive(null, emptyMap()))
        assertFalse(usageLive(JsonObject(emptyMap()), emptyMap()))
        assertFalse(usageLive(JsonObject(mapOf("start" to JsonNull)), emptyMap()))
        assertFalse(usageLive(JsonObject(mapOf("start" to JsonPrimitive("not-a-timestamp"))), emptyMap()))

        assertTrue(routineTiles(JsonObject(emptyMap()), emptyMap(), null, now, emptySet()).isEmpty())
        assertTrue(rightNowTiles(JsonObject(emptyMap()), emptyMap(), null, now).isEmpty())

        val malformedUsage = buildJsonObject {
            put("start", JsonNull)
            put(
                "routines",
                JsonArray(
                    listOf(
                        JsonNull,
                        JsonObject(mapOf("name" to JsonNull, "id" to JsonNull, "actions" to JsonNull)),
                    ),
                ),
            )
        }
        assertTrue(routineTiles(malformedUsage, emptyMap(), null, now, emptySet()).isEmpty())
    }

    // -------------------------------------------------------------------------
    // 3. Tab Summary Cards, Overview & LightsModel Empty + Long-Text Stress
    // -------------------------------------------------------------------------

    @Test
    fun tabSummariesAndOverviewHandleZeroEntitiesAndLongNamesCleanly() {
        val emptyCfg = AppConfig()
        val emptyClimate = computeClimateSummary(emptyList(), emptyMap(), emptyCfg)
        assertEquals(0, emptyClimate.totalZones)
        assertEquals(0, emptyClimate.activeZones)
        assertNull(emptyClimate.avgInsideTemp)
        assertNull(emptyClimate.warmestZoneName)
        assertNull(emptyClimate.coolestZoneName)

        val emptyLights = computeLightsSummary(emptyList(), emptyMap())
        assertEquals(0, emptyLights.lightsOn)
        assertEquals(0, emptyLights.totalLights)
        assertEquals(0, emptyLights.activeRooms)
        assertNull(emptyLights.avgBrightnessPct)
        assertNull(emptyLights.busiestRoomName)

        val emptyCovers = computeCoversSummary(emptyList())
        assertEquals(0, emptyCovers.totalCovers)
        assertNull(emptyCovers.avgOpenPct)
        assertFalse(emptyCovers.anyOpen)
        assertFalse(emptyCovers.anyClosedOrPartial)

        val emptyDevices = computeDevicesSummary(emptyCfg, emptyMap())
        assertEquals(0, emptyDevices.totalDevices)
        assertEquals(0, emptyDevices.activeDevices)
        assertTrue(emptyDevices.alerts.isEmpty())

        val compactTop = topInfo(emptyMap(), wide = false)
        assertEquals(2, compactTop.size)
        assertEquals("—", compactTop[0])
        assertTrue(compactTop[1].isNotBlank())
        val wideTop = topInfo(emptyMap(), wide = true)
        assertEquals(1, wideTop.size)
        assertTrue(wideTop.none { it.contains("null", ignoreCase = true) || it.contains("NaN") })
        assertEquals(0, LightsModel.averageBrightnessPct(emptyList()))
        assertNull(LightsModel.formatSince(emptyList()))
        assertNull(LightsModel.matchActivePreset(emptyList()))

        // Long-name + unavailable stress
        val longLight = entity(
            id = "light.very_long_room_lamp",
            state = "on",
            attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(long120), "brightness" to JsonPrimitive(255))),
        )
        val unavailClimate = entity(
            id = "climate.very_long_ac",
            state = "unavailable",
            attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(long120), "current_temperature" to JsonNull)),
        )
        val longArea = AreaSummary(
            area = Area("long_room", long120, long120),
            lightsOn = 1,
            lights = 1,
            lightIds = listOf(longLight.id),
            coversOpen = 0,
            covers = 0,
            temp = null,
        )
        val lSum = computeLightsSummary(listOf(longArea), mapOf(longLight.id to longLight))
        assertEquals(1, lSum.lightsOn)
        assertEquals(100, lSum.avgBrightnessPct)
        assertEquals(long120, lSum.busiestRoomName)

        val cSum = computeClimateSummary(listOf(unavailClimate), mapOf(unavailClimate.id to unavailClimate), emptyCfg)
        assertEquals(1, cSum.totalZones)
        assertEquals(0, cSum.activeZones)
        assertNull(cSum.avgInsideTemp)
    }

    // -------------------------------------------------------------------------
    // 4. Doorbell Ring Trigger Detection, Popup Gating & Settings Persistence
    // -------------------------------------------------------------------------

    @Test
    fun doorbellTriggerCandidatesPrioritizeEventsAndExcludeMotionOrBattery() {
        val entities = mapOf(
            "binary_sensor.front_doorbell_motion" to entity(
                "binary_sensor.front_doorbell_motion",
                "on",
                buildJsonObject { put("friendly_name", "Front Doorbell Motion") },
            ),
            "binary_sensor.front_doorbell_person" to entity(
                "binary_sensor.front_doorbell_person",
                "on",
                buildJsonObject { put("friendly_name", "Front Doorbell Person") },
            ),
            "binary_sensor.front_doorbell_battery_low" to entity(
                "binary_sensor.front_doorbell_battery_low",
                "off",
                buildJsonObject { put("friendly_name", "Front Doorbell Battery") },
            ),
            "binary_sensor.front_doorbell_visitor" to entity(
                "binary_sensor.front_doorbell_visitor",
                "off",
                buildJsonObject { put("friendly_name", "Front Doorbell Visitor") },
            ),
            "event.front_doorbell_chime" to entity(
                "event.front_doorbell_chime",
                "2026-12-17T03:00:00Z",
                buildJsonObject { put("friendly_name", "Front Doorbell Chime") },
            ),
            "binary_sensor.entry_button" to entity(
                "binary_sensor.entry_button",
                "off",
                buildJsonObject {
                    put("friendly_name", "Entry Bell")
                    put("device_class", "doorbell")
                },
            ),
        )

        val candidates = EntityResolver.doorbellTriggerCandidates(entities)
        assertEquals(
            listOf("event.front_doorbell_chime", "binary_sensor.entry_button", "binary_sensor.front_doorbell_visitor"),
            candidates.map { it.id },
        )
    }

    @Test
    fun doorbellChimeStateSupportsExplicitAndAutoEventOrBinarySensor() {
        val nowSec = (System.currentTimeMillis() / 1000L).toDouble()
        val chimeEvent = entity("event.front_doorbell_chime", "2026-12-17T03:00:00Z", lastChanged = nowSec - 10.0)
        val binRingOff = entity(
            "binary_sensor.front_doorbell_visitor",
            "off",
            buildJsonObject { put("friendly_name", "Front Doorbell Visitor") },
            lastChanged = nowSec - 8.0,
        )
        val binRingOn = binRingOff.copy(state = "on", lastChanged = nowSec - 5.0)

        // Auto-detects event.* first
        val autoEventSig = EntityResolver.doorbellChimeState(
            AppConfig(),
            mapOf(chimeEvent.id to chimeEvent, binRingOn.id to binRingOn),
        )
        assertEquals("event.front_doorbell_chime|2026-12-17T03:00:00Z|${nowSec - 10.0}", autoEventSig)

        // Falls back to active binary_sensor when no event.* exists
        assertNull(EntityResolver.doorbellChimeState(AppConfig(), mapOf(binRingOff.id to binRingOff)))
        assertEquals(
            "binary_sensor.front_doorbell_visitor|on|${nowSec - 5.0}",
            EntityResolver.doorbellChimeState(AppConfig(), mapOf(binRingOn.id to binRingOn)),
        )

        // Explicit trigger overrides auto-detection
        val explicitCfg = AppConfig(entities = EntityConfig(doorbellTrigger = "binary_sensor.front_doorbell_visitor"))
        assertNull(
            EntityResolver.doorbellChimeState(explicitCfg, mapOf(chimeEvent.id to chimeEvent, binRingOff.id to binRingOff)),
        )
        assertEquals(
            "binary_sensor.front_doorbell_visitor|on|${nowSec - 5.0}",
            EntityResolver.doorbellChimeState(explicitCfg, mapOf(chimeEvent.id to chimeEvent, binRingOn.id to binRingOn)),
        )

        // Ignores unknown/unavailable states
        val unavail = entity("event.front_doorbell_chime", "unavailable", lastChanged = 200.0)
        assertNull(EntityResolver.doorbellChimeState(AppConfig(), mapOf(unavail.id to unavail)))
    }

    @Test
    fun shouldShowDoorbellPopupHonorsDeviceTypeTogglesCameraAndRestrictions() {
        val defaultCfg = AppConfig()
        // Enabled on both tablet and phone by default
        assertTrue(EntityResolver.shouldShowDoorbellPopup(defaultCfg, isTabletMode = true, hasDoorbellCamera = true, isRestricted = false))
        assertTrue(EntityResolver.shouldShowDoorbellPopup(defaultCfg, isTabletMode = false, hasDoorbellCamera = true, isRestricted = false))
        // Blocked without camera or in restricted/kid mode
        assertFalse(EntityResolver.shouldShowDoorbellPopup(defaultCfg, isTabletMode = true, hasDoorbellCamera = false, isRestricted = false))
        assertFalse(EntityResolver.shouldShowDoorbellPopup(defaultCfg, isTabletMode = true, hasDoorbellCamera = true, isRestricted = true))

        // Tablet-only setting disables phones
        val tabletOnlyCfg = AppConfig(entities = EntityConfig(doorbellPopupEnabled = true, doorbellPopupOnPhones = false))
        assertTrue(EntityResolver.shouldShowDoorbellPopup(tabletOnlyCfg, isTabletMode = true, hasDoorbellCamera = true, isRestricted = false))
        assertFalse(EntityResolver.shouldShowDoorbellPopup(tabletOnlyCfg, isTabletMode = false, hasDoorbellCamera = true, isRestricted = false))

        // Master off disables all devices
        val disabledCfg = AppConfig(entities = EntityConfig(doorbellPopupEnabled = false, doorbellPopupOnPhones = true))
        assertFalse(EntityResolver.shouldShowDoorbellPopup(disabledCfg, isTabletMode = true, hasDoorbellCamera = true, isRestricted = false))
        assertFalse(EntityResolver.shouldShowDoorbellPopup(disabledCfg, isTabletMode = false, hasDoorbellCamera = true, isRestricted = false))
    }

    @Test
    fun doorbellEntityConfigJsonBackwardCompatibleAndRoundTrips() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        // Older saved config without the new doorbell keys uses safe defaults
        val legacy = json.decodeFromString<EntityConfig>("""{"doorbellCamera":"camera.front_doorbell"}""")
        assertEquals("camera.front_doorbell", legacy.doorbellCamera)
        assertEquals("", legacy.doorbellTrigger)
        assertTrue(legacy.doorbellPopupEnabled)
        assertTrue(legacy.doorbellPopupOnPhones)
        assertTrue(legacy.doorbellAutoUnmuteOnAnswer)
        assertTrue(legacy.doorbellTwoWayTalk)
        assertTrue(legacy.doorbellRingSound)
        assertEquals(60, legacy.doorbellAutoDismissSec)

        // Custom values round-trip cleanly
        val custom = EntityConfig(
            doorbellCamera = "camera.entry_pro",
            doorbellTrigger = "binary_sensor.entry_ring",
            doorbellPopupEnabled = true,
            doorbellPopupOnPhones = false,
            doorbellAutoUnmuteOnAnswer = false,
            doorbellTwoWayTalk = true,
            doorbellRingSound = false,
            doorbellAutoDismissSec = 120,
        )
        val decoded = json.decodeFromString<EntityConfig>(json.encodeToString(custom))
        assertEquals(custom, decoded)
    }

    // -------------------------------------------------------------------------
    // 5. AC Auto-Off Timer Discovery, Countdown Formatting & Summary Chips
    // -------------------------------------------------------------------------

    @Test
    fun climateAutoOffTimerInfoResolvesActivePausedFallbackAndSummaryChip() {
        val nowMs = java.time.ZonedDateTime.parse("2026-12-17T02:00:00Z").toInstant().toEpochMilli()
        val livingAc = entity(
            id = "climate.living_room_ac",
            state = "cool",
            attrs = buildJsonObject {
                put("friendly_name", "Living Room AC")
                put("temperature", 21.0)
                put("current_temperature", 28.0)
            },
        )
        val livingTimer = entity(
            id = "timer.living_room_ac_auto_off",
            state = "active",
            attrs = buildJsonObject {
                put("finishes_at", "2026-12-17T02:42:15Z")
                put("remaining", "0:42:15")
            },
        )
        val officeAc = entity(
            id = "climate.office_ac",
            state = "cool",
            attrs = buildJsonObject {
                put("friendly_name", "Office AC")
                put("temperature", 21.0)
                put("current_temperature", 28.6)
            },
        )
        val officeTimerPaused = entity(
            id = "timer.office_auto_off",
            state = "paused",
            attrs = buildJsonObject {
                put("remaining", "0:25:00")
            },
        )
        val masterAc = entity(
            id = "climate.master_bedroom_ac",
            state = "cool",
            attrs = buildJsonObject {
                put("friendly_name", "Master Bedroom AC")
                put("temperature", 21.0)
            },
        )
        val masterTimerFallback = entity(
            id = "timer.master_bedroom_ac_timer",
            state = "active",
            attrs = buildJsonObject {
                put("remaining", "1:15:00")
            },
            lastChanged = (nowMs / 1000L - 60L).toDouble(),
        )
        val idleTimer = entity(
            id = "timer.guest_ac_auto_off",
            state = "idle",
        )
        val guestAc = entity(id = "climate.guest_ac", state = "off")

        val entities = listOf(livingAc, livingTimer, officeAc, officeTimerPaused, masterAc, masterTimerFallback, guestAc, idleTimer)
            .associateBy { it.id }

        val livingInfo = ClimateRules.autoOffTimerInfo(livingAc.id, entities, nowMs)
        assertNotNull(livingInfo)
        assertEquals("timer.living_room_ac_auto_off", livingInfo!!.timerId)
        assertEquals(42L * 60L + 15L, livingInfo.remainingSec)
        assertFalse(livingInfo.paused)
        assertEquals("42m 15s", ClimateRules.formatAutoOffRemaining(livingInfo.remainingSec))
        assertEquals("43m", ClimateRules.formatAutoOffShort(livingInfo.remainingSec))

        val officeInfo = ClimateRules.autoOffTimerInfo(officeAc.id, entities, nowMs)
        assertNotNull(officeInfo)
        assertTrue(officeInfo!!.paused)
        assertEquals(25L * 60L, officeInfo.remainingSec)
        assertEquals("25m 00s", ClimateRules.formatAutoOffRemaining(officeInfo.remainingSec))

        val masterInfo = ClimateRules.autoOffTimerInfo(masterAc.id, entities, nowMs)
        assertNotNull(masterInfo)
        assertEquals(74L * 60L, masterInfo!!.remainingSec)
        assertEquals("1h 14m", ClimateRules.formatAutoOffRemaining(masterInfo.remainingSec))

        assertNull(ClimateRules.autoOffTimerInfo(guestAc.id, entities, nowMs))
        assertEquals("38s", ClimateRules.formatAutoOffRemaining(38L))
        assertEquals("<1m", ClimateRules.formatAutoOffShort(38L))
        assertNull(ClimateRules.parseDurationSec("none"))
        assertNull(ClimateRules.parseDurationSec("bad:value"))

        val summary = computeClimateSummary(listOf(livingAc, officeAc, masterAc, guestAc), entities, AppConfig(), nowMs)
        assertEquals(2, summary.activeTimersCount)
        assertEquals("43m", summary.activeChips.first { it.entityId == livingAc.id }.autoOffRemaining)
        assertNull(summary.activeChips.first { it.entityId == officeAc.id }.autoOffRemaining)
        assertEquals("1h 14m", summary.activeChips.first { it.entityId == masterAc.id }.autoOffRemaining)
    }
}
