package com.houseconsole.app.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MenuOrderAndAmbientTest {

    private val zone = ZoneId.of("Australia/Sydney")
    private val calA = Cal("calendar.family", "Family", Color(0xFF2563EB))
    private val calB = Cal("calendar.work", "Work", Color(0xFF10B981))

    private fun timed(
        summary: String,
        startHour: Int,
        startMin: Int,
        endHour: Int,
        endMin: Int,
        day: Int = 7,
        cal: Cal = calA,
    ) = Event(
        cal = cal,
        summary = summary,
        allDay = false,
        start = ZonedDateTime.of(2026, 12, day, startHour, startMin, 0, 0, zone),
        end = ZonedDateTime.of(2026, 12, day, endHour, endMin, 0, 0, zone),
        location = "",
    )

    private fun allDay(summary: String, day: Int = 7, cal: Cal = calA) = Event(
        cal = cal,
        summary = summary,
        allDay = true,
        start = ZonedDateTime.of(2026, 12, day, 0, 0, 0, 0, zone),
        end = ZonedDateTime.of(2026, 12, day + 1, 0, 0, 0, 0, zone),
        location = "",
    )

    @Test
    fun menuOrderDefaultsNormalizesAndRoundTrips() {
        assertEquals(8, Tab.entries.size)
        assertEquals(Tab.entries.toList(), parseTabOrder(null))
        assertEquals(Tab.entries.toList(), parseTabOrder(""))

        val custom = listOf(Tab.Weather, Tab.Areas, Tab.Devices, Tab.Overview)
        val raw = serializeTabOrder(custom)
        val parsed = parseTabOrder(raw)
        assertEquals(Tab.entries.size, parsed.size)
        assertEquals(custom, parsed.take(4))
        assertEquals(Tab.entries.toSet(), parsed.toSet())
    }

    @Test
    fun menuOrderMigratesLegacy15TabsAndIgnoresUnknown() {
        val parsed = parseTabOrder("Devices,NotATab,Devices,Lights")
        assertEquals(listOf(Tab.Devices, Tab.Areas), parsed.take(2))
        assertEquals(Tab.entries.size, parsed.size)

        val migratedClimWx = parseTabOrder("Climate,Weather,Overview")
        assertEquals(listOf(Tab.Areas, Tab.Weather, Tab.Overview), migratedClimWx.take(3))
        assertEquals(Tab.entries.size, migratedClimWx.size)

        val migratedCarsEnergy = parseTabOrder("Cars,Energy,Overview")
        assertEquals(listOf(Tab.Cars, Tab.Energy, Tab.Overview), migratedCarsEnergy.take(3))
        assertEquals(Tab.entries.size, migratedCarsEnergy.size)
    }

    @Test
    fun hiddenTabsRoundTripAndNeverHideOverview() {
        assertEquals(emptySet<Tab>(), parseHiddenTabs(null))
        assertEquals(emptySet<Tab>(), parseHiddenTabs(""))

        val raw = serializeHiddenTabs(setOf(Tab.Overview, Tab.Energy, Tab.Weather, Tab.Devices))
        val parsed = parseHiddenTabs(raw)
        assertEquals(setOf(Tab.Energy, Tab.Weather, Tab.Devices), parsed)

        val visible = visibleTabsFor(Tab.entries.toList(), setOf(Tab.Overview, Tab.Energy, Tab.Weather))
        assertEquals(true, Tab.Overview in visible)
        assertEquals(false, Tab.Energy in visible)
        assertEquals(false, Tab.Weather in visible)
        assertEquals(Tab.entries.size - 2, visible.size)

        // Legacy partial hide (e.g. hiding Covers alone, Climate alone, or Cars alone) must NOT hide merged Rooms, Weather, or Energy Spaces
        assertTrue(Tab.Areas !in parseHiddenTabs("Covers"))
        assertTrue(Tab.Areas !in parseHiddenTabs("Climate"))
        assertTrue(Tab.Weather !in parseHiddenTabs("Climate"))
        assertTrue(Tab.Cars in parseHiddenTabs("Cars"))
        assertTrue(Tab.Energy !in parseHiddenTabs("Cars"))
        assertTrue(Tab.Cars !in parseHiddenTabs("Energy"))
    }

    @Test
    fun ambientEventsShowsUpToThreeWithinTwoHours() {
        val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)
        val events = listOf(
            timed("Past event", 12, 0, 13, 0),
            timed("School pickup", 15, 0, 15, 30),
            timed("Soccer", 16, 30, 17, 30),
            timed("Dinner", 19, 0, 20, 0),
            timed("Late movie", 20, 30, 22, 0),
        )
        val picked = selectAmbientUpcomingEvents(events, now)
        assertEquals(listOf("School pickup", "Soccer", "Dinner"), picked.map { it.summary })
    }

    @Test
    fun ambientEventsStopsClusterWhenGapExceedsTwoHours() {
        val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)
        val events = listOf(
            timed("Dentist", 15, 0, 15, 30),
            timed("Evening drinks", 18, 0, 19, 0), // 2h30m after Dentist ends
            timed("Dinner", 19, 30, 20, 30),
        )
        val picked = selectAmbientUpcomingEvents(events, now)
        assertEquals(listOf("Dentist"), picked.map { it.summary })
    }

    @Test
    fun ambientEventsHandlesOverlappingAndDeduplicatesShared() {
        val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)
        val events = listOf(
            timed("Family BBQ", 15, 0, 18, 0, cal = calA),
            timed("Family BBQ", 15, 0, 18, 0, cal = calB), // duplicate across calendars
            timed("Cake", 16, 0, 16, 30, cal = calA),
            timed("Fireworks", 19, 30, 20, 0, cal = calA), // 1.5h after BBQ ends (even though 3h after Cake)
        )
        val picked = selectAmbientUpcomingEvents(events, now)
        assertEquals(listOf("Family BBQ", "Cake", "Fireworks"), picked.map { it.summary })
    }

    @Test
    fun ambientEventsFallsBackToSameDayAllDayEventsCappedAtThree() {
        val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)
        val events = listOf(
            allDay("B day", day = 7),
            allDay("A day", day = 7),
            allDay("C day", day = 7),
            allDay("D day", day = 7),
            allDay("Tomorrow event", day = 8),
        )
        val picked = selectAmbientUpcomingEvents(events, now)
        assertEquals(listOf("A day", "B day", "C day"), picked.map { it.summary })
    }

    @Test
    fun ambientModePoolSwitchesBetweenDayAndNight() {
        val enabled = setOf("clock", "weather", "night_sky")
        assertEquals(listOf("clock", "weather"), ambientModesForTimeOfDay(enabled, isNight = false))
        assertEquals(listOf("clock", "night_sky"), ambientModesForTimeOfDay(enabled, isNight = true))

        // Rotating away from current mode flips cleanly within the active day/night pair
        assertEquals("weather", pickRandomAmbientMode(enabled, isNight = false, excludeMode = "clock"))
        assertEquals("clock", pickRandomAmbientMode(enabled, isNight = false, excludeMode = "weather"))
        assertEquals("night_sky", pickRandomAmbientMode(enabled, isNight = true, excludeMode = "clock"))
        assertEquals("clock", pickRandomAmbientMode(enabled, isNight = true, excludeMode = "night_sky"))

        // Random picks over many trials stay strictly within the day/night pool
        val rng = kotlin.random.Random(42)
        val dayPicks = (1..40).map { pickRandomAmbientMode(enabled, isNight = false, random = rng) }.toSet()
        val nightPicks = (1..40).map { pickRandomAmbientMode(enabled, isNight = true, random = rng) }.toSet()
        assertEquals(setOf("clock", "weather"), dayPicks)
        assertEquals(setOf("clock", "night_sky"), nightPicks)
    }

    @Test
    fun ambientModePoolIncludesEnergyDayAndNightWhenAvailable() {
        val enabled = setOf("clock", "weather", "night_sky", "energy")
        assertEquals(listOf("clock", "weather", "energy"), ambientModesForTimeOfDay(enabled, isNight = false, includeEnergy = true))
        assertEquals(listOf("clock", "night_sky", "energy"), ambientModesForTimeOfDay(enabled, isNight = true, includeEnergy = true))
        assertEquals(listOf("clock", "weather"), ambientModesForTimeOfDay(enabled, isNight = false, includeEnergy = false))
        assertEquals(listOf("clock", "night_sky"), ambientModesForTimeOfDay(enabled, isNight = true, includeEnergy = false))
    }

    @Test
    fun ambientTransitionDirectionFollowsDisplayStripOrder() {
        assertEquals(1, ambientTransitionDirection("clock", "photos"))
        assertEquals(1, ambientTransitionDirection("clock", "weather"))
        assertEquals(1, ambientTransitionDirection("weather", "night_sky"))
        assertEquals(1, ambientTransitionDirection("night_sky", "energy"))
        assertEquals(1, ambientTransitionDirection("energy", "now_playing"))
        assertEquals(-1, ambientTransitionDirection("energy", "night_sky"))
        assertEquals(-1, ambientTransitionDirection("night_sky", "weather"))
        assertEquals(-1, ambientTransitionDirection("weather", "clock"))
        assertEquals(-1, ambientTransitionDirection("now_playing", "clock"))
    }

    @Test
    fun ambientEnergyFlowsDecomposeSolarBatteryGridAndEvCleanly() {
        // 1. Sunny surplus: solar feeds home, charges battery, exports remainder
        val sunny = computeAmbientEnergyFlows(
            solarKw = 6.0,
            loadKw = 2.0,
            batteryKw = 2.5,
            importKw = 0.0,
            exportKw = 1.5,
            carKw = 0.0,
        )
        assertEquals(2.0, sunny.solarToHome, 0.001)
        assertEquals(2.5, sunny.solarToBattery, 0.001)
        assertEquals(1.5, sunny.solarToGrid, 0.001)
        assertEquals(0.0, sunny.batteryToHome, 0.001)
        assertEquals(0.0, sunny.gridToHome, 0.001)

        // 2. Nighttime discharge + grid assist + EV load
        val night = computeAmbientEnergyFlows(
            solarKw = 0.0,
            loadKw = 5.0,
            batteryKw = -3.0,
            importKw = 2.0,
            exportKw = 0.0,
            carKw = 3.5,
        )
        assertEquals(0.0, night.solarToHome, 0.001)
        assertEquals(3.0, night.batteryToHome, 0.001)
        assertEquals(2.0, night.gridToHome, 0.001)
        assertEquals(3.5, night.homeToEv, 0.001)

        // 3. Free Power window: grid supplies remainder of home load + charges battery
        val freePower = computeAmbientEnergyFlows(
            solarKw = 0.5,
            loadKw = 1.5,
            batteryKw = 5.0,
            importKw = 6.0,
            exportKw = 0.0,
            carKw = 0.0,
        )
        assertEquals(0.5, freePower.solarToHome, 0.001)
        assertEquals(1.0, freePower.gridToHome, 0.001)
        assertEquals(5.0, freePower.gridToBattery, 0.001)
        assertEquals(0.0, freePower.solarToBattery, 0.001)
    }

    @Test
    fun ambientHeroMetricsKeepClockLargeAndConsistentAcrossDevices() {
        val phone = computeAmbientHeroMetrics(wide = false, screenHeightDp = 915f)
        assertEquals(86f, phone.timeFontSp, 0.01f)
        assertEquals(17.5f, phone.dateFontSp, 0.01f)
        assertTrue(phone.topPaddingDp in 44f..72f)
        assertTrue(phone.bottomReserveDp >= 70f)

        val tablet = computeAmbientHeroMetrics(wide = true, screenHeightDp = 680f)
        assertEquals(96f, tablet.timeFontSp, 0.01f)
        assertTrue(tablet.timeFontSp > phone.timeFontSp)
        assertTrue(tablet.topPaddingDp in 36f..56f)

        val tallTablet = computeAmbientHeroMetrics(wide = true, screenHeightDp = 800f)
        assertEquals(112f, tallTablet.timeFontSp, 0.01f)
        assertTrue(tallTablet.timeFontSp > tablet.timeFontSp)
        assertTrue(tallTablet.topPaddingDp in 48f..68f)
    }

    @Test
    fun cardinalPortOffsetsLandExactlyAt12_3_6_9OClock() {
        val c = androidx.compose.ui.geometry.Offset(200f, 300f)
        val r = 50f
        assertEquals(androidx.compose.ui.geometry.Offset(200f, 250f), cardinalPortOffset(c, r, CardinalPort.TOP_12))
        assertEquals(androidx.compose.ui.geometry.Offset(250f, 300f), cardinalPortOffset(c, r, CardinalPort.RIGHT_3))
        assertEquals(androidx.compose.ui.geometry.Offset(200f, 350f), cardinalPortOffset(c, r, CardinalPort.BOTTOM_6))
        assertEquals(androidx.compose.ui.geometry.Offset(150f, 300f), cardinalPortOffset(c, r, CardinalPort.LEFT_9))
    }

    @Test
    fun calendarScrollsToNowOnlyOnTodayAndToFirstItemOnOtherDays() {
        val today = java.time.LocalDate.of(2026, 12, 7)
        val tomorrow = today.plusDays(1)
        val yesterday = today.minusDays(1)

        // Today at 18:30 (1110 min, 13.5h after 5am): scrolls to ~now minus 140dp
        val todayDp = calendarTimelineScrollDp(
            days = listOf(today),
            today = today,
            nowMinutesOfDay = 18 * 60 + 30,
            earliestEventStartMin = 9 * 60f,
            hourDpValue = 58f,
        )
        assertEquals(13.5f * 58f - 140f, todayDp, 0.01f)

        // Tomorrow with first event at 9:00am (540 min = 4h after 5am): scrolls to first item (4 * 58 - 28)
        val tomorrowDp = calendarTimelineScrollDp(
            days = listOf(tomorrow),
            today = today,
            nowMinutesOfDay = 18 * 60 + 30,
            earliestEventStartMin = 9 * 60f,
            hourDpValue = 58f,
        )
        assertEquals(4f * 58f - 28f, tomorrowDp, 0.01f)

        // Yesterday with first event at 13:00 (780 min = 8h after 5am): scrolls to first item (8 * 58 - 28)
        val yesterdayDp = calendarTimelineScrollDp(
            days = listOf(yesterday),
            today = today,
            nowMinutesOfDay = 18 * 60 + 30,
            earliestEventStartMin = 13 * 60f,
            hourDpValue = 58f,
        )
        assertEquals(8f * 58f - 28f, yesterdayDp, 0.01f)

        // Tomorrow with no timed events: scrolls to top (0dp)
        val emptyTomorrowDp = calendarTimelineScrollDp(
            days = listOf(tomorrow),
            today = today,
            nowMinutesOfDay = 18 * 60 + 30,
            earliestEventStartMin = null,
            hourDpValue = 58f,
        )
        assertEquals(0f, emptyTomorrowDp, 0.01f)
    }
}
