package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class PredictiveActionEngineTest {

    private val utc = ZoneOffset.UTC
    private val areas = listOf(
        Area("kitchen", "Kitchen", floor = null),
        Area("living", "Living Room", floor = null),
        Area("entry", "Entryway", floor = null),
        Area("study", "Study", floor = null),
    )

    private fun ent(
        id: String,
        state: String,
        attrs: JsonObject = JsonObject(emptyMap()),
        lastChanged: Double = 0.0,
    ) = Entity(id, state, attrs, lastChanged)

    private fun ms(year: Int = 2026, month: Int = 12, day: Int = 23, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, utc).toInstant().toEpochMilli()

    @Test
    fun emptyEntitiesAndVacationModeReturnNoPredictions() {
        assertTrue(PredictiveActionEngine.evaluate(AppConfig(), emptyMap(), areas, emptyMap()).isEmpty())

        val vacEntities = mapOf(
            "input_boolean.vacation_mode" to ent("input_boolean.vacation_mode", "on"),
            "switch.espresso" to ent("switch.espresso", "off"),
        )
        val vacCfg = AppConfig(entities = EntityConfig(vacationModeEntity = "input_boolean.vacation_mode"))
        assertTrue(
            PredictiveActionEngine.evaluate(
                config = vacCfg,
                entities = vacEntities,
                areas = areas,
                areaOf = emptyMap(),
                nowMs = ms(hour = 8),
                zoneId = utc,
            ).isEmpty(),
        )
    }

    @Test
    fun morningCoffeeAndBlindsScoreHigherInKitchen() {
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon", buildJsonObject { put("elevation", 15.0) }),
            "switch.espresso_machine" to ent("switch.espresso_machine", "off", buildJsonObject { put("friendly_name", "Espresso") }),
            "cover.living_blind" to ent("cover.living_blind", "closed", buildJsonObject { put("device_class", "blind"); put("current_position", 0) }),
            "light.study_lamp" to ent("light.study_lamp", "off"),
        )
        val areaOf = mapOf("switch.espresso_machine" to "kitchen", "cover.living_blind" to "living", "light.study_lamp" to "study")
        val actions = PredictiveActionEngine.evaluate(
            config = AppConfig(),
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            currentAreaId = "kitchen",
            nowMs = ms(hour = 8),
            zoneId = utc,
        )
        assertEquals("pred_morning_coffee", actions.first().id)
        assertEquals("You're in the kitchen", actions.first().subtitle)
        assertTrue(actions.any { it.id == "pred_morning_blinds" })
    }

    @Test
    fun movieNightDimAndDuskBlindsTriggerAfterSunset() {
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "below_horizon", buildJsonObject { put("elevation", -8.0) }),
            "media_player.living_tv" to ent("media_player.living_tv", "playing", buildJsonObject { put("device_class", "tv"); put("friendly_name", "Living TV") }),
            "light.living_ceiling" to ent("light.living_ceiling", "on", buildJsonObject { put("brightness", 220) }),
            "cover.living_blind" to ent("cover.living_blind", "open", buildJsonObject { put("device_class", "blind"); put("current_position", 85) }),
        )
        val areaOf = mapOf(
            "media_player.living_tv" to "living",
            "light.living_ceiling" to "living",
            "cover.living_blind" to "living",
        )
        val actions = PredictiveActionEngine.evaluate(
            config = AppConfig(),
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            nowMs = ms(hour = 20),
            zoneId = utc,
        )
        val movie = actions.firstOrNull { it.id == "pred_movie_dim" }
        assertTrue(movie != null)
        assertEquals("Dim Living Room · Blinds", movie!!.title)
        assertTrue(actions.any { it.id == "pred_dusk_blinds" })
    }

    @Test
    fun recentArrivalAndRoomContextAndBedtimeSweepWork() {
        val nowLate = ms(hour = 23, minute = 15)
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "below_horizon", buildJsonObject { put("elevation", -20.0) }),
            "person.jordan" to ent("person.jordan", "home", buildJsonObject { put("friendly_name", "Jordan"); put("source", "device_tracker.jordan_phone") }, lastChanged = (nowLate - 120_000L) / 1000.0),
            "light.entry_pendant" to ent("light.entry_pendant", "off"),
            "light.study_desk" to ent("light.study_desk", "off"),
            "light.kitchen_strip" to ent("light.kitchen_strip", "on"),
            "lock.front_door" to ent("lock.front_door", "unlocked"),
        )
        val areaOf = mapOf("light.entry_pendant" to "entry", "light.study_desk" to "study", "light.kitchen_strip" to "kitchen")
        val late = PredictiveActionEngine.evaluate(
            config = AppConfig(),
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            currentAreaId = "study",
            nowMs = nowLate,
            zoneId = utc,
            maxCount = 4,
        )
        assertEquals("Quiet Pathway Glow", late.first { it.id == "pred_arrival_welcome" }.title)
        assertTrue(late.any { it.id == "pred_room_on_study" })
        assertTrue(late.any { it.id == "pred_bedtime_sweep" })

        val nowDay = ms(hour = 13)
        val dayEntities = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon", buildJsonObject { put("elevation", 50.0) }),
            "light.study_desk" to ent("light.study_desk", "on"),
            "fan.office" to ent("fan.office", "off", buildJsonObject { put("friendly_name", "Office Fan") }),
        )
        val day = PredictiveActionEngine.evaluate(
            config = AppConfig(),
            entities = dayEntities,
            areas = areas,
            areaOf = mapOf("light.study_desk" to "study"),
            currentAreaId = "study",
            recencyTouches = mapOf("fan.office" to nowDay - 10_000L),
            nowMs = nowDay,
            zoneId = utc,
        )
        assertTrue(day.any { it.id == "pred_room_off_study" })
        assertTrue(day.any { it.id == "pred_recent_fan.office" })
    }

    @Test
    fun learningCooldownsAndTapBoostsReorderAndSuppressCandidates() {
        val now = ms(hour = 8)
        val entities = mapOf(
            "sun.sun" to ent("sun.sun", "above_horizon", buildJsonObject { put("elevation", 12.0) }),
            "switch.espresso" to ent("switch.espresso", "off", buildJsonObject { put("friendly_name", "Espresso") }),
            "cover.blind" to ent("cover.blind", "closed", buildJsonObject { put("device_class", "blind"); put("current_position", 0) }),
        )
        val dismissedOnce = mapOf(
            "pred_morning_coffee" to PredictiveActionEngine.ActionLearningEntry(
                id = "pred_morning_coffee",
                dismissCount = 1,
                lastDismissMs = now - 60 * 60_000L,
            ),
        )
        val afterDismiss = PredictiveActionEngine.evaluate(AppConfig(), entities, areas, emptyMap(), learning = dismissedOnce, nowMs = now, zoneId = utc)
        assertFalse(afterDismiss.any { it.id == "pred_morning_coffee" })

        val dismissedTwice = mapOf(
            "pred_morning_coffee" to PredictiveActionEngine.ActionLearningEntry(
                id = "pred_morning_coffee",
                dismissCount = 2,
                lastDismissMs = now - 5 * 3_600_000L,
            ),
        )
        val stillHidden = PredictiveActionEngine.evaluate(AppConfig(), entities, areas, emptyMap(), learning = dismissedTwice, nowMs = now, zoneId = utc)
        assertFalse(stillHidden.any { it.id == "pred_morning_coffee" })

        val boostedBlinds = mapOf(
            "pred_morning_blinds" to PredictiveActionEngine.ActionLearningEntry(
                id = "pred_morning_blinds",
                tapCount = 6,
                lastTapHourMask = 1 shl 8,
            ),
        )
        val reordered = PredictiveActionEngine.evaluate(AppConfig(), entities, areas, emptyMap(), learning = boostedBlinds, nowMs = now, zoneId = utc, maxCount = 1)
        assertEquals(1, reordered.size)
        assertEquals("pred_morning_blinds", reordered.first().id)
    }
}
