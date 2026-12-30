package com.houseconsole.app.ui

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class TabSortTest {

    private fun entity(id: String, name: String, state: String = "off", lastChanged: Double = 0.0) =
        Entity(
            id = id,
            state = state,
            attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(name))),
            lastChanged = lastChanged,
        )

    @Test
    fun prefDefaultsToRecentAndRoundTrips() {
        assertEquals(TabSortMode.RECENT, TabSortMode.fromPref(null))
        assertEquals(TabSortMode.RECENT, TabSortMode.fromPref("unknown"))
        assertEquals(TabSortMode.RECENT, TabSortMode.fromPref("recent"))
        assertEquals(TabSortMode.ALPHA, TabSortMode.fromPref("alpha"))
        assertEquals(TabSortMode.ALPHA, TabSortMode.RECENT.next())
        assertEquals(TabSortMode.RECENT, TabSortMode.ALPHA.next())
    }

    @Test
    fun recentSortOrdersByNewestFirstWithAlphaTieBreak() {
        val items = listOf(
            entity("cover.z", "Zebra Blind", lastChanged = 100.0),
            entity("cover.b", "Bedroom Blind", lastChanged = 500.0),
            entity("cover.a", "Attic Blind", lastChanged = 100.0),
            entity("cover.m", "Master Blind", lastChanged = 900.0),
        )
        val sorted = sortByMode(items, TabSortMode.RECENT, { it.name }, { effectiveLastUsedSec(it, emptyMap()) })
        assertEquals(
            listOf("cover.m", "cover.b", "cover.a", "cover.z"),
            sorted.map { it.id },
        )
    }

    @Test
    fun alphaSortOrdersCaseInsensitivelyIgnoringRecency() {
        val items = listOf(
            entity("climate.z", "Study AC", lastChanged = 9000.0),
            entity("climate.a", "attic AC", lastChanged = 10.0),
            entity("climate.m", "Master AC", lastChanged = 5000.0),
        )
        val sorted = sortByMode(items, TabSortMode.ALPHA, { it.name }, { effectiveLastUsedSec(it, emptyMap()) })
        assertEquals(
            listOf("climate.a", "climate.m", "climate.z"),
            sorted.map { it.id },
        )
    }

    @Test
    fun localTouchPromotesEntityOverOlderHaLastChanged() {
        val a = entity("climate.living", "Living Room", lastChanged = 1000.0)
        val b = entity("climate.study", "Study", lastChanged = 500.0)
        val touches = mapOf("climate.study" to 2000.0)

        val sorted = sortByMode(listOf(a, b), TabSortMode.RECENT, { it.name }, { effectiveLastUsedSec(it, touches) })
        assertEquals(listOf("climate.study", "climate.living"), sorted.map { it.id })
    }

    @Test
    fun newerHaLastChangedBeatsOlderLocalTouch() {
        val a = entity("climate.living", "Living Room", lastChanged = 3000.0)
        val touches = mapOf("climate.living" to 1500.0)
        assertEquals(3000.0, effectiveLastUsedSec(a, touches), 0.001)
    }

    @Test
    fun groupRecencyIgnoresIdlePowerJitterButIncludesActivePower() {
        val entitiesIdle = mapOf(
            "switch.washer" to entity("switch.washer", "Washer", state = "off", lastChanged = 100.0),
            "sensor.washer_power" to entity("sensor.washer_power", "Washer Power", state = "0.4", lastChanged = 9999.0),
        )
        assertEquals(
            100.0,
            effectiveGroupLastUsedSec(
                entityIds = listOf("switch.washer"),
                entities = entitiesIdle,
                localTouches = emptyMap(),
                activePowerIds = listOf("sensor.washer_power"),
            ),
            0.001,
        )

        val entitiesActive = mapOf(
            "switch.washer" to entity("switch.washer", "Washer", state = "on", lastChanged = 100.0),
            "sensor.washer_power" to entity("sensor.washer_power", "Washer Power", state = "420.0", lastChanged = 9999.0),
        )
        assertEquals(
            9999.0,
            effectiveGroupLastUsedSec(
                entityIds = listOf("switch.washer"),
                entities = entitiesActive,
                localTouches = emptyMap(),
                activePowerIds = listOf("sensor.washer_power"),
            ),
            0.001,
        )
    }

    @Test
    fun historyIgnoresUnavailableReconnectBurstsAndPutsRealMostRecentFirst() {
        fun pt(state: String, lu: Double, attrs: Map<String, JsonPrimitive> = emptyMap()) =
            JsonObject(
                buildMap {
                    put("s", JsonPrimitive(state))
                    put("lu", JsonPrimitive(lu))
                    if (attrs.isNotEmpty()) put("a", JsonObject(attrs))
                },
            )

        val history = mapOf(
            // Office blind: never really moved, only dropped unavailable -> closed on reconnect at t=9000.278
            "cover.office" to listOf(
                pt("closed", 1000.0),
                pt("unavailable", 9000.228),
                pt("closed", 9000.278),
            ),
            // Living room blind: genuinely opened at t=5000, later had 1ms teardown glitch + unavailable -> open at t=9000.269
            "cover.living" to listOf(
                pt("closed", 1000.0),
                pt("opening", 4980.0),
                pt("open", 5000.0),
                pt("closed", 9000.220),
                pt("unavailable", 9000.221),
                pt("open", 9000.269),
            ),
            // Bedroom blind: genuinely opened earlier at t=3000, also reconnected at t=9000.273
            "cover.bedroom" to listOf(
                pt("closed", 1000.0),
                pt("open", 3000.0),
                pt("unavailable", 9000.223),
                pt("open", 9000.273),
            ),
        )
        val ids = listOf("cover.office", "cover.living", "cover.bedroom")
        val realTimes = extractRealLastUsedFromHistory(ids, history)
        assertEquals(0.0, realTimes["cover.office"]!!, 0.001)
        assertEquals(5000.0, realTimes["cover.living"]!!, 0.001)
        assertEquals(3000.0, realTimes["cover.bedroom"]!!, 0.001)

        // Even though raw entity.lastChanged has Office newest (9000.278 > 9000.273 > 9000.269),
        // Recent sort must put Living Room FIRST, then Bedroom, then Office!
        val covers = listOf(
            entity("cover.office", "Office Blinds", "closed", lastChanged = 9000.278),
            entity("cover.bedroom", "Bedroom Blinds", "open", lastChanged = 9000.273),
            entity("cover.living", "Living Room Blinds", "open", lastChanged = 9000.269),
        )
        val sorted = sortByMode(
            covers,
            TabSortMode.RECENT,
            { it.name },
            { effectiveLastUsedSec(it, emptyMap(), realTimes) },
        )
        assertEquals(
            listOf("cover.living", "cover.bedroom", "cover.office"),
            sorted.map { it.id },
        )
    }

    @Test
    fun historyDetectsClimateTargetTempChangeEvenWhenStateStaysSame() {
        fun pt(state: String, lu: Double, temp: Double) = JsonObject(
            mapOf(
                "s" to JsonPrimitive(state),
                "lu" to JsonPrimitive(lu),
                "a" to JsonObject(mapOf("temperature" to JsonPrimitive(temp))),
            ),
        )
        val history = mapOf(
            "climate.living" to listOf(
                pt("cool", 1000.0, 22.0),
                pt("cool", 4500.0, 20.5),
            ),
        )
        val realTimes = extractRealLastUsedFromHistory(listOf("climate.living"), history)
        assertEquals(4500.0, realTimes["climate.living"]!!, 0.001)
    }

    @Test
    fun delayedOrderHelpersDetectPureReordersAndKeepLiveItemStateInPlace() {
        org.junit.Assert.assertTrue(isPureReorder(listOf("a", "b", "c"), listOf("c", "a", "b")))
        org.junit.Assert.assertFalse(isPureReorder(listOf("a", "b", "c"), listOf("a", "b", "c")))
        org.junit.Assert.assertFalse(isPureReorder(emptyList(), listOf("a", "b")))
        org.junit.Assert.assertFalse(isPureReorder(listOf("a", "b"), listOf("a", "b", "c")))
        org.junit.Assert.assertFalse(isPureReorder(listOf("a", "b"), listOf("a", "d")))

        // Turning "c" on updates its state immediately while holding its old index in committed order
        val updatedItems = listOf(
            entity("c", "Study", state = "on"),
            entity("a", "Bedroom", state = "off"),
            entity("b", "Kitchen", state = "off"),
        )
        val held = applyKeyOrder(updatedItems, listOf("a", "b", "c")) { it.id }
        assertEquals(listOf("a", "b", "c"), held.map { it.id })
        assertEquals("on", held.last().state) // live state updated immediately in-place!

        // Newly added item "d" appends cleanly; removed item "b" drops cleanly
        val modifiedItems = listOf(
            entity("c", "Study", state = "on"),
            entity("a", "Bedroom", state = "off"),
            entity("d", "Office", state = "off"),
        )
        val reconciled = applyKeyOrder(modifiedItems, listOf("a", "b", "c")) { it.id }
        assertEquals(listOf("a", "c", "d"), reconciled.map { it.id })
    }

    @Test
    fun sortLightRoomsAndLightsRespectModeAndFilters() {
        val kitchen = AreaSummary(Area("kitchen", "Kitchen", "Ground"), lightsOn = 1, lights = 2, lightIds = listOf("light.k_b", "light.k_a"), coversOpen = 0, covers = 0, temp = null)
        val attic = AreaSummary(Area("attic", "Attic", "Upstairs"), lightsOn = 0, lights = 1, lightIds = listOf("light.attic"), coversOpen = 0, covers = 0, temp = null)
        val bedroom = AreaSummary(Area("bedroom", "Bedroom", "Upstairs"), lightsOn = 1, lights = 1, lightIds = listOf("light.bed"), coversOpen = 0, covers = 0, temp = null)
        val entities = mapOf(
            "light.k_a" to entity("light.k_a", "Pendant", state = "on", lastChanged = 100.0),
            "light.k_b" to entity("light.k_b", "Bench", state = "off", lastChanged = 500.0),
            "light.attic" to entity("light.attic", "Attic Bulb", state = "off", lastChanged = 900.0),
            "light.bed" to entity("light.bed", "Lamp", state = "on", lastChanged = 200.0),
        )
        val localTouches = mapOf("light.k_a" to 1200.0)
        val historyTimes = mapOf("light.bed" to 1500.0, "light.attic" to 300.0, "light.k_b" to 400.0)
        val rooms = listOf(kitchen, attic, bedroom)

        assertEquals(
            listOf("bedroom", "kitchen", "attic"),
            sortLightRooms(rooms, "all", TabSortMode.RECENT, entities, localTouches, historyTimes).map { it.area.id },
        )
        assertEquals(
            listOf("attic", "bedroom", "kitchen"),
            sortLightRooms(rooms, "all", TabSortMode.ALPHA, entities, localTouches, historyTimes).map { it.area.id },
        )
        assertEquals(
            listOf("bedroom", "kitchen"),
            sortLightRooms(rooms, "on", TabSortMode.RECENT, entities, localTouches, historyTimes).map { it.area.id },
        )
        assertEquals(
            listOf("attic", "bedroom"),
            sortLightRooms(rooms, "Upstairs", TabSortMode.ALPHA, entities, localTouches, historyTimes).map { it.area.id },
        )

        // Tie-break in RECENT mode falls back to A–Z
        val tied = sortLightRooms(listOf(kitchen, attic), "all", TabSortMode.RECENT, entities, emptyMap(), mapOf("light.k_a" to 0.0, "light.k_b" to 0.0, "light.attic" to 0.0))
        assertEquals(listOf("attic", "kitchen"), tied.map { it.area.id })

        // Individual room lights sort by RECENT or A–Z
        assertEquals(
            listOf("light.k_a", "light.k_b"),
            sortRoomLights(kitchen.lightIds, entities, TabSortMode.RECENT, localTouches, historyTimes).map { it.id },
        )
        assertEquals(
            listOf("light.k_b", "light.k_a"),
            sortRoomLights(kitchen.lightIds, entities, TabSortMode.ALPHA, localTouches, historyTimes).map { it.id },
        )
    }

    @Test
    fun historyDetectsLightBrightnessChangesAndIgnoresReconnectBlips() {
        fun pt(state: String, lu: Double, bri: Int? = null) = JsonObject(
            buildMap {
                put("s", JsonPrimitive(state))
                put("lu", JsonPrimitive(lu))
                if (bri != null) put("a", JsonObject(mapOf("brightness" to JsonPrimitive(bri))))
            },
        )
        val history = mapOf(
            "light.kitchen" to listOf(
                pt("on", 1000.0, bri = 100),
                pt("on", 2000.0, bri = 105), // delta 5 < 8, ignored
                pt("on", 3000.0, bri = 160), // delta 55 >= 8, counted
                pt("unavailable", 4000.0),
                pt("on", 4001.0, bri = 160), // reconnect blip, ignored
            ),
        )
        val realTimes = extractRealLastUsedFromHistory(listOf("light.kitchen"), history)
        assertEquals(3000.0, realTimes["light.kitchen"]!!, 0.001)
    }

    @Test
    fun artworkSampleSizePreservesVehicleResolution() {
        assertEquals(4, computeArtworkSampleSize(1344, 756, 640))
        assertEquals(1, computeArtworkSampleSize(1344, 756, 2048))
        assertEquals(2, computeArtworkSampleSize(4032, 3024, 2048))
        assertEquals(1, computeArtworkSampleSize(0, 0, 2048))
    }
}
