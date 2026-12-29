package com.houseconsole.app.assistant

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.MaintenanceTask
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class AssistantTest {

    private val zone = ZoneId.of("UTC")
    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap()), lastChangedSec: Double = 1000.0) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = lastChangedSec)

    private fun person(state: String) = ent("person.alex", state, buildJsonObject {
        put("friendly_name", "Alex"); put("source", "device_tracker.alex_phone")
    })

    /** Builds 10 weekdays of history: leaves ~8:10, home ~15:40. */
    private fun memoryWithSchoolRoutine(today: LocalDate): RoutineMemory {
        val events = mutableListOf<PresenceEvent>()
        var d = today.minusDays(1)
        var added = 0
        while (added < 10) {
            if (!isWeekend(d)) {
                val leave = d.atTime(8, 5 + added % 3 * 5).atZone(zone).toInstant().toEpochMilli()
                val home = d.atTime(15, 35 + added % 3 * 5).atZone(zone).toInstant().toEpochMilli()
                events += PresenceEvent(leave, false)
                events += PresenceEvent(home, true)
                added++
            }
            d = d.minusDays(1)
        }
        return RoutineMemory(MemoryState(presence = mapOf("person.alex" to events.sortedBy { it.ts })))
    }

    @Test
    fun routineMemoryLearnsTypicalArrivalAndDeparture() {
        val today = LocalDate.of(2026, 12, 8) // Tuesday
        val mem = memoryWithSchoolRoutine(today)
        val arrive = mem.typicalArrival("person.alex", weekend = false, zone = zone, today = today)
        val leave = mem.typicalDeparture("person.alex", weekend = false, zone = zone, today = today)
        assertNotNull(arrive)
        assertNotNull(leave)
        assertTrue(arrive!!.minuteOfDay in (15 * 60 + 35)..(15 * 60 + 45))
        assertTrue(leave!!.minuteOfDay in (8 * 60 + 5)..(8 * 60 + 15))
        assertEquals(10, arrive.samples)
    }

    @Test
    fun routineMemoryObservesLiveArrivalAndWake() {
        val mem = RoutineMemory()
        val t0 = ZonedDateTime.of(2026, 12, 8, 6, 30, 0, 0, zone).toInstant().toEpochMilli()
        val prev = mapOf("person.alex" to person("not_home"), "light.kitchen" to ent("light.kitchen", "off"))
        val cur = mapOf("person.alex" to person("home"), "light.kitchen" to ent("light.kitchen", "on"))
        mem.observe(prev, cur, mapOf("light.kitchen" to "kitchen"), t0, zone)
        assertEquals(1, mem.state.presence["person.alex"]?.size)
        assertTrue(mem.state.wakeByDate.containsKey("2026-12-08"))
        assertEquals(t0, mem.lastAreaActivity("kitchen"))
    }

    @Test
    fun familyRhythmFlagsLateArrivalButNotOwner() {
        val today = LocalDate.of(2026, 12, 8)
        val mem = memoryWithSchoolRoutine(today)
        val leftToday = today.atTime(8, 10).atZone(zone).toInstant().toEpochMilli()
        mem.state = mem.state.copy(presence = mem.state.presence.mapValues { (_, v) -> v + PresenceEvent(leftToday, false) })
        val ents = mapOf(
            "person.alex" to ent("person.alex", "not_home", buildJsonObject {
                put("friendly_name", "Alex"); put("source", "device_tracker.alex_phone")
                put("device_trackers", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("device_tracker.alex_phone"))))
            }),
            "device_tracker.alex_phone" to ent("device_tracker.alex_phone", "not_home", buildJsonObject { put("source_type", "gps") }),
        )
        val late = ZonedDateTime.of(2026, 12, 8, 16, 45, 0, 0, zone)
        val rhythms = FamilyRhythm.build(mem, ents, late)
        assertEquals("late", rhythms.first().status)
        val items = FamilyRhythm.deviations(rhythms, late, ownerPersonId = null)
        assertEquals(1, items.size)
        assertTrue(items.first().actions.any { it.handler?.startsWith("message_person:mobile_app_alex_phone") == true })
        assertTrue(FamilyRhythm.deviations(rhythms, late, ownerPersonId = "person.alex").isEmpty())

        val onTime = ZonedDateTime.of(2026, 12, 8, 15, 30, 0, 0, zone)
        assertEquals("on_track", FamilyRhythm.build(mem, ents, onTime).first().status)
    }

    @Test
    fun habitPredictorSuggestsHabitualActionAndSkipsWhenAlreadyDone() {
        val hp = HabitPredictor()
        // Turned the porch light on around 18:30 for the past 6 weekdays
        var d = LocalDate.of(2026, 12, 7)
        var n = 0
        while (n < 6) {
            if (!isWeekend(d)) {
                val ts = d.atTime(18, 25 + n).atZone(zone).toInstant().toEpochMilli()
                hp.record("light", "turn_on", "light.porch", JsonObject(emptyMap()), ts, zone, "front", true)
                n++
            }
            d = d.minusDays(1)
        }
        val now = ZonedDateTime.of(2026, 12, 8, 18, 30, 0, 0, zone)
        val off = mapOf("light.porch" to ent("light.porch", "off", buildJsonObject { put("friendly_name", "Porch") }))
        val s = hp.predict(now, off, null, true)
        assertNotNull(s)
        assertEquals("Porch on", s!!.label)
        val on = mapOf("light.porch" to ent("light.porch", "on", buildJsonObject { put("friendly_name", "Porch") }))
        assertNull(hp.predict(now, on, null, true))
        // Far from the usual time → nothing
        assertNull(hp.predict(now.withHour(9), off, null, true))
        // Dismissed ("Not now") → cleared immediately for both habit & rule candidates
        assertNull(hp.predict(now, off, null, true, dismissedKeys = setOf(s.key)))
        val rule = OneButtonSuggestion("rule:goodnight", "Goodnight", "weather-night", emptyList(), 1.7, "Bedtime")
        assertEquals("rule:goodnight", hp.predict(now, off, null, true, ruleCandidates = listOf(rule), dismissedKeys = setOf(s.key))?.key)
        assertNull(hp.predict(now, off, null, true, ruleCandidates = listOf(rule), dismissedKeys = setOf(s.key, "rule:goodnight")))
    }

    @Test
    fun habitPredictorCollapsesBurstsRequiresMultipleDaysAndNeverSuggestsOpposite() {
        // 1. Single-day burst (e.g. dimming 6% -> 1% -> off on one night) must NEVER become a habit
        val singleDay = HabitPredictor()
        val yesterday = LocalDate.of(2026, 12, 7)
        val dim6 = yesterday.atTime(20, 59, 0).atZone(zone).toInstant().toEpochMilli()
        val dim1 = yesterday.atTime(21, 0, 0).atZone(zone).toInstant().toEpochMilli()
        val offTs = yesterday.atTime(21, 3, 0).atZone(zone).toInstant().toEpochMilli()
        singleDay.record("light", "turn_on", "light.bedroom", buildJsonObject { put("brightness_pct", 6) }, dim6, zone, "bed", true)
        singleDay.record("light", "turn_on", "light.bedroom", buildJsonObject { put("brightness_pct", 1) }, dim1, zone, "bed", true)
        singleDay.record("light", "turn_off", "light.bedroom", JsonObject(emptyMap()), offTs, zone, "bed", true)
        val now = ZonedDateTime.of(2026, 12, 8, 21, 10, 0, 0, zone)
        val lightOff = mapOf("light.bedroom" to ent("light.bedroom", "off", buildJsonObject { put("friendly_name", "Bedroom") }))
        assertNull(singleDay.predict(now, lightOff, null, true))

        // 2. Dominant bedtime habit is turning OFF (5 nights); turning ON happened 3 nights slightly earlier.
        //    When the light is ALREADY off at 21:10, we must NOT fall back to suggesting turning it ON!
        val multiDay = HabitPredictor()
        var d = LocalDate.of(2026, 12, 7)
        repeat(5) { idx ->
            val onTs = d.atTime(20, 15).atZone(zone).toInstant().toEpochMilli()
            val turnOffTs = d.atTime(21, 5).atZone(zone).toInstant().toEpochMilli()
            if (idx < 3) multiDay.record("light", "turn_on", "light.bedroom", JsonObject(emptyMap()), onTs, zone, "bed", true)
            multiDay.record("light", "turn_off", "light.bedroom", JsonObject(emptyMap()), turnOffTs, zone, "bed", true)
            d = d.minusDays(1)
        }
        assertNull(multiDay.predict(now, lightOff, null, true))
        // When the light is STILL ON at 21:10, it correctly suggests turning it OFF!
        val lightOn = mapOf("light.bedroom" to ent("light.bedroom", "on", buildJsonObject { put("friendly_name", "Bedroom") }))
        assertEquals("Bedroom off", multiDay.predict(now, lightOn, null, true)?.label)
    }

    @Test
    fun summarizeOneButtonActionsListsExactLightsAndOtherSweepDevices() {
        val ents = mapOf(
            "light.kitchen" to ent("light.kitchen", "on", buildJsonObject { put("friendly_name", "Kitchen") }),
            "light.dining" to ent("light.dining", "on", buildJsonObject { put("friendly_name", "Dining Room") }),
            "light.hallway" to ent("light.hallway", "on", buildJsonObject { put("friendly_name", "Hallway") }),
            "light.deck" to ent("light.deck", "on", buildJsonObject { put("friendly_name", "Deck") }),
            "lock.front" to ent("lock.front", "unlocked", buildJsonObject { put("friendly_name", "Front Door") }),
        )
        val calls = listOf(
            com.houseconsole.app.core.ServiceCallSpec("light", "turn_off", "light.kitchen"),
            com.houseconsole.app.core.ServiceCallSpec("light", "turn_off", "light.dining"),
            com.houseconsole.app.core.ServiceCallSpec("light", "turn_off", "light.hallway"),
            com.houseconsole.app.core.ServiceCallSpec("light", "turn_off", "light.deck"),
            com.houseconsole.app.core.ServiceCallSpec("lock", "lock", "lock.front"),
        )
        val (summary, details) = summarizeOneButtonActions(calls, ents)
        assertEquals("Turns off Kitchen, Dining Room, Hallway +1 more · Locks Front Door", summary)
        assertEquals(
            listOf("Turn off Kitchen", "Turn off Dining Room", "Turn off Hallway", "Turn off Deck", "Lock Front Door"),
            details,
        )
    }

    @Test
    fun feedRankerSnoozesNotUsefulKindsAndOffersAutonomy() {
        val now = 10L * 86_400_000L
        val a = FeedItem("a", FeedKind.MAINTENANCE, "Filters", "", "", 30, "wrench")
        val b = FeedItem("b", FeedKind.OVERSIGHT, "Skylight open", "", "", 70, "x",
            actions = listOf(FeedAction("Close", listOf(com.houseconsole.app.core.ServiceCallSpec("cover", "close_cover", "cover.sky")), "ac_skylight_close")))
        var st = FeedbackState()
        assertEquals(listOf("b", "a"), FeedRanker.rank(listOf(a, b), st, emptyMap(), now).map { it.id })

        st = FeedRanker.withNotUseful(st, FeedKind.MAINTENANCE, "a", now)
        val a2 = a.copy(id = "a2")
        assertTrue(FeedRanker.rank(listOf(a2), st, emptyMap(), now + 1000).isEmpty())
        assertEquals(1, FeedRanker.rank(listOf(a2), st, emptyMap(), now + 4 * 86_400_000L).size)

        repeat(3) { i -> st = FeedRanker.withAccept(st, "ac_skylight_close", now + i) }
        assertEquals("ac_skylight_close", FeedRanker.rank(listOf(b), st, emptyMap(), now + 10).first().autonomyOffer)
        assertNull(FeedRanker.rank(listOf(b), st, mapOf("ac_skylight_close" to Autonomy.AUTO), now + 10).first().autonomyOffer)

        // Kid mode hides adult-only kinds; oversight dismissals expire after 12h
        assertTrue(FeedRanker.rank(listOf(b), FeedbackState(), emptyMap(), now, kidMode = true).isEmpty())
        val dismissed = FeedRanker.withDismiss(FeedbackState(), "b", now)
        assertTrue(FeedRanker.rank(listOf(b), dismissed, emptyMap(), now + 1000).isEmpty())
        assertEquals(1, FeedRanker.rank(listOf(b), dismissed, emptyMap(), now + 13 * 3_600_000L).size)

        // Acknowledging ("Got it" / X) a severe weather alert stays hidden for the full 24h day
        // WITHOUT snoozing the SEVERE_WEATHER category or penalizing future weather alerts.
        val stormToday = FeedItem("severe_storm:2026-12-14", FeedKind.SEVERE_WEATHER, "Storm Guard", "", "", 85, "weather-lightning-rainy", "warn")
        val stormTomorrow = stormToday.copy(id = "severe_storm:2026-12-15")
        val acked = FeedRanker.withDismiss(FeedbackState(), stormToday.id, now)
        assertTrue(acked.notUseful.isEmpty())
        assertTrue(FeedRanker.rank(listOf(stormToday), acked, emptyMap(), now + 20 * 3_600_000L).isEmpty())
        assertEquals(1, FeedRanker.rank(listOf(stormTomorrow), acked, emptyMap(), now + 20 * 3_600_000L).size)
    }

    @Test
    fun dayPlannerProposesPrecoolShadeAndBedtimeOnHotDay() {
        val today = LocalDate.of(2026, 12, 8)
        val mem = memoryWithSchoolRoutine(today)
        val ents = mapOf(
            "person.alex" to person("not_home"),
            "climate.living_ac" to ent("climate.living_ac", "off", buildJsonObject { put("friendly_name", "Living AC") }),
            "cover.west_blind" to ent("cover.west_blind", "open", buildJsonObject { put("current_position", 100); put("friendly_name", "West Blind") }),
            "sensor.energy_production_today" to ent("sensor.energy_production_today", "25"),
        )
        val morning = ZonedDateTime.of(2026, 12, 8, 7, 0, 0, 0, zone)
        val plan = DayPlanner.build(morning, ents, AppConfig(), null, todayMaxTemp = 34.0, memory = mem)
        assertNotNull(plan)
        val ids = plan!!.steps.map { it.id }
        assertTrue("precool" in ids)
        assertTrue("shade" in ids)
        assertTrue("bedtime" in ids)
        assertTrue("solar_window" in ids)
        assertEquals(11 * 60, plan.steps.first { it.id == "precool" }.timeMinute) // strong solar → 11am
        assertEquals(plan.steps.sortedBy { it.timeMinute }, plan.steps)

        val cold = DayPlanner.build(morning, ents, AppConfig(), null, todayMaxTemp = 12.0, memory = mem)!!
        assertTrue(cold.steps.any { it.id == "preheat" && it.timeMinute in (15 * 60)..(15 * 60 + 20) })

        val fEnts = ents + mapOf(
            "climate.living_ac" to ent("climate.living_ac", "off", buildJsonObject {
                put("friendly_name", "Living AC")
                put("temperature_unit", "°F")
            }),
        )
        val hotF = DayPlanner.build(morning, fEnts, AppConfig(), null, todayMaxTemp = 95.0, memory = mem, haIsFahrenheit = true)!!
        val coolFTemp = hotF.steps.first { it.id == "precool" }.calls.first().data["temperature"]!!.toString().toDouble()
        assertEquals(73.0, coolFTemp, 0.1)
        val coldF = DayPlanner.build(morning, fEnts, AppConfig(), null, todayMaxTemp = 50.0, memory = mem, haIsFahrenheit = true)!!
        val heatFTemp = coldF.steps.first { it.id == "preheat" }.calls.first().data["temperature"]!!.toString().toDouble()
        assertEquals(70.0, heatFTemp, 0.1)
    }

    @Test
    fun homeAdminFlagsDueByTimeAndRuntime() {
        val now = 100L * 86_400_000L
        val tasks = listOf(
            MaintenanceTask("ac_filter", "Clean AC filters", intervalDays = 90, lastDoneMs = now - 20L * 86_400_000L, runtimeHours = 300, acHoursAtDone = 100.0),
            MaintenanceTask("pool", "Pool", intervalDays = 7, lastDoneMs = now - 9L * 86_400_000L),
            MaintenanceTask("gutters", "Gutters", intervalDays = 180, lastDoneMs = now - 10L * 86_400_000L),
        )
        val due = HomeAdmin.dueTasks(tasks, now, acHours = 450.0).map { it.task.id }
        assertTrue("ac_filter" in due) // 350 AC hours since done
        assertTrue("pool" in due)
        assertFalse("gutters" in due)
        val low = HomeAdmin.lowBatteries(mapOf(
            "sensor.hall_motion_battery" to ent("sensor.hall_motion_battery", "9", buildJsonObject { put("device_class", "battery"); put("unit_of_measurement", "%") }),
            "sensor.phone_battery" to ent("sensor.phone_battery", "5", buildJsonObject { put("device_class", "battery"); put("unit_of_measurement", "%") }),
        ))
        assertEquals(listOf("sensor.hall_motion_battery"), low.map { it.id })
    }

    @Test
    fun comfortRefereeDetectsThermostatTugOfWar() {
        val ref = ComfortReferee()
        val base = 1_000_000L
        listOf(21.0, 25.0, 21.5, 24.5, 22.0).forEachIndexed { i, temp -> ref.record("climate.living_ac", base + i * 10 * 60_000L, temp) }
        val ents = mapOf("climate.living_ac" to ent("climate.living_ac", "cool", buildJsonObject { put("friendly_name", "Living AC"); put("temperature", 22.0) }))
        val items = ref.detect(ents, base + 50 * 60_000L)
        assertEquals(1, items.size)
        assertTrue(items.first().actions.first().label.contains("23"))
    }

    @Test
    fun weeklyDigestSummarisesWeekAndWindow() {
        val sun = ZonedDateTime.of(2026, 12, 13, 18, 0, 0, 0, zone)
        assertTrue(WeeklyDigest.isWindow(sun))
        assertFalse(WeeklyDigest.isWindow(sun.minusDays(2)))
        val ms = sun.toInstant().toEpochMilli()
        val log = listOf(
            AssistantLogEntry(ms - 86_400_000L, "auto", "Closed skylights"),
            AssistantLogEntry(ms - 2 * 86_400_000L, "plan", "Pre-cool Living AC", savedDollars = 1.2),
            AssistantLogEntry(ms - 3 * 86_400_000L, "anomaly", "Garage open late"),
            AssistantLogEntry(ms - 30 * 86_400_000L, "auto", "Old"),
        )
        val d = WeeklyDigest.build(log, listOf(sun.plusDays(1).withHour(9) to "Dentist"), sun)
        assertEquals(2, d.handled)
        assertEquals(1.2, d.savings, 0.001)
        assertTrue(d.headline.contains("saved"))
        assertEquals(1, d.weekAhead.size)
        assertEquals("digest:2026-12-13", d.id)
    }

    @Test
    fun autonomyNeverCoversUnlockingOrEmergencies() {
        assertFalse(Autonomy.isEligible("unlock_door"))
        assertFalse(Autonomy.isEligible(null))
        assertTrue(Autonomy.isEligible("storm_secure"))
        // shared config default round-trips
        assertTrue(EntityConfig().autonomy.isEmpty())
        assertTrue(EntityConfig().notifyPhones)
    }

    @Test
    fun brainLogSyncRoundTripsMergesAndDescribesCalls() {
        val nowMs = 1_765_800_000_000L
        val oldTs = nowMs - 48 * 3_600_000L
        val remote = listOf(
            AssistantLogEntry(
                ts = oldTs,
                kind = "auto",
                title = "Close skylight · Living AC open",
                id = "auto1",
                reason = "Skylight was open while Living AC ran.",
                actions = listOf("Close Living Skylight"),
                entityIds = listOf("cover.living_skylight"),
                areaName = "Living",
                device = "Wall Tablet",
                autonomous = true,
                undo = listOf(CallSpec("cover", "open_cover", "cover.living_skylight")),
            ),
            AssistantLogEntry(
                ts = nowMs - 60_000L,
                kind = "plan",
                title = "Pre-cool Living AC",
                savedDollars = 1.4,
                id = "plan1",
                reason = "On free solar · ready before the 34° peak.",
                actions = listOf("Set Living AC → cool 23°C"),
                entityIds = listOf("climate.living_ac"),
                areaName = "Living",
                device = "Wall Tablet",
                autonomous = true,
                undo = listOf(CallSpec("climate", "turn_off", "climate.living_ac")),
            ),
        )
        val local = listOf(
            // Same id with sparser metadata should NOT overwrite richer remote entry
            AssistantLogEntry(ts = nowMs - 60_000L, kind = "plan", title = "Pre-cool Living AC", id = "plan1"),
            AssistantLogEntry(
                ts = nowMs,
                kind = "flow",
                title = "Flow: Porch at sunset",
                id = "flow1",
                reason = "Flow rule triggered: at sunset → turn on Porch Light.",
                actions = listOf("Turn on Porch Light"),
                entityIds = listOf("light.porch"),
                autonomous = true,
            ),
        )

        val merged = BrainLogSync.mergeLogs(local, remote)
        assertEquals(3, merged.size)
        val planEntry = merged.first { it.id == "plan1" }
        assertTrue(planEntry.reason.contains("free solar"))
        assertEquals(1, planEntry.undo.size)

        val doc = BrainLogSync.buildLovelaceDoc(merged, updatedAt = nowMs)
        val parsed = BrainLogSync.parseFromLovelaceDoc(doc)
        assertEquals(3, parsed.size)
        // Old (>24h) entry has undo pruned in remote payload; recent entry preserves undo
        assertTrue(parsed.first { it.id == "auto1" }.undo.isEmpty())
        assertEquals(1, parsed.first { it.id == "plan1" }.undo.size)

        // Backwards compatibility with legacy 4-field AssistantLogEntry JSON
        val legacyJson = """{"ts":1765800000000,"kind":"auto","title":"Legacy entry","savedDollars":0.5}"""
        val legacy = BrainLogSync.syncJson.decodeFromString<AssistantLogEntry>(legacyJson)
        assertEquals("Legacy entry", legacy.title)
        assertEquals("", legacy.reason)
        assertTrue(BrainLogSync.isBrainAction(legacy))

        // Service call descriptions
        val ents = mapOf(
            "light.living" to ent("light.living", "on", buildJsonObject { put("friendly_name", "Living Ceiling") }),
            "climate.living_ac" to ent("climate.living_ac", "cool", buildJsonObject { put("friendly_name", "Living AC") }),
            "cover.west" to ent("cover.west", "open", buildJsonObject { put("friendly_name", "West Blind") }),
        )
        val descs = BrainLogSync.describeServiceCalls(
            listOf(
                com.houseconsole.app.core.ServiceCallSpec(
                    "light", "turn_on", "light.living",
                    buildJsonObject { put("color_temp_kelvin", 2700); put("brightness", 153) },
                ),
                com.houseconsole.app.core.ServiceCallSpec(
                    "climate", "set_temperature", "climate.living_ac",
                    buildJsonObject { put("hvac_mode", "cool"); put("temperature", 23.0) },
                ),
                com.houseconsole.app.core.ServiceCallSpec(
                    "cover", "set_cover_position", "cover.west",
                    buildJsonObject { put("position", 20) },
                ),
            ),
            ents,
        )
        assertEquals(listOf("Living Ceiling → 2700K · 60%", "Set Living AC → cool 23°C", "Set West Blind → 20%"), descs)
    }

    @Test
    fun energySchedulerProvidesWhyReadyReason() {
        val now = ZonedDateTime.of(2026, 12, 15, 13, 0, 0, 0, zone)
        val ents = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon"),
            "sensor.solar_power" to ent("sensor.solar_power", "5.2", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.house_load" to ent("sensor.house_load", "1.4", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.battery_soc" to ent("sensor.battery_soc", "88"),
            "switch.pool_pump" to ent("switch.pool_pump", "off", buildJsonObject { put("friendly_name", "Pool Pump") }),
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                pvPower = "sensor.solar_power",
                loadPower = "sensor.house_load",
                batterySoc = "sensor.battery_soc",
            ),
        )
        val job = com.houseconsole.app.core.EnergyAutoJob(
            id = "j1", label = "Pool Pump", entityId = "switch.pool_pump", mode = "solar_surplus", minSolarSurplusKw = 2.0,
        )
        val eval = EnergyScheduler.evaluate(listOf(job), ents, cfg, now).single()
        assertTrue(eval.readyNow)
        assertTrue(eval.whyReady.contains("Solar surplus"))
        assertTrue(eval.whyReady.contains("3.8 kW"))
    }
}
