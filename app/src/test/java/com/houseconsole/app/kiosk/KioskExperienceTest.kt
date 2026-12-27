package com.houseconsole.app.kiosk

import androidx.compose.ui.graphics.Color
import com.houseconsole.app.core.CurveInterpolator
import com.houseconsole.app.core.CurvePoint
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.ui.AlarmEvaluator
import com.houseconsole.app.ui.Cal
import com.houseconsole.app.ui.ClapStateMachine
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.LrcParser
import com.houseconsole.app.ui.classifySecurityEventTag
import com.houseconsole.app.ui.deduplicateSharedEvents
import com.houseconsole.app.ui.formatNotificationTimestamp
import com.houseconsole.app.ui.selectSecurityPerimeterSensors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class KioskExperienceTest {
    private val zone = ZoneId.of("UTC")

    @Test
    fun curveInterpolatorWrapsMidnightAndInterpolatesLinearly() {
        val pts = listOf(CurvePoint(22, 20), CurvePoint(6, 60), CurvePoint(14, 100))
        // Midpoint between 06:00 (60%) and 14:00 (100%) is 10:00 -> 80%
        assertEquals(80, CurveInterpolator.evaluate(pts, 10 * 60))
        // Midpoint across midnight between 22:00 (20%) and 06:00 (60%) is 02:00 -> 40%
        assertEquals(40, CurveInterpolator.evaluate(pts, 2 * 60))
        // Exact point at 22:00 -> 20%
        assertEquals(20, CurveInterpolator.evaluate(pts, 22 * 60))
    }

    @Test
    fun alarmEvaluatorComputesSunriseProgressAndRinging() {
        val alarm = LocalAlarm(
            id = "a1",
            label = "Wake Up",
            hour = 7,
            minute = 0,
            weekdays = listOf(1, 2, 3, 4, 5, 6, 7),
            enabled = true,
            sunriseMinutes = 20,
        )
        // 06:30 -> outside 20m sunrise window
        val tEarly = ZonedDateTime.of(2026, 12, 6, 6, 30, 0, 0, zone)
        assertEquals(0f, AlarmEvaluator.sunriseProgress(listOf(alarm), tEarly), 0.01f)
        assertNull(AlarmEvaluator.activeRingingAlarm(listOf(alarm), tEarly))

        // 06:50 -> halfway through 20m sunrise ramp -> 0.5f
        val tHalf = ZonedDateTime.of(2026, 12, 6, 6, 50, 0, 0, zone)
        assertEquals(0.5f, AlarmEvaluator.sunriseProgress(listOf(alarm), tHalf), 0.02f)

        // 07:00 -> ringing!
        val tRing = ZonedDateTime.of(2026, 12, 6, 7, 0, 0, 0, zone)
        assertEquals("a1", AlarmEvaluator.activeRingingAlarm(listOf(alarm), tRing)?.id)

        // Once stopped (lastFiredKey set for 07:00), does not double-fire that minute
        val stopped = alarm.copy(lastFiredKey = AlarmEvaluator.fireKey(tRing))
        assertNull(AlarmEvaluator.activeRingingAlarm(listOf(stopped), tRing))
    }

    @Test
    fun sharedTimerTracksRemainingPauseAndRinging() {
        val now = 1_700_000_000_000L
        val running = SharedTimer("t1", "Pasta", 300, endEpochMs = now + 90_000L)
        assertEquals(90, running.remainingSec(now))
        assertFalse(running.isRinging(now))

        val finished = running.copy(endEpochMs = now - 5_000L)
        assertEquals(0, finished.remainingSec(now))
        assertTrue(finished.isRinging(now))

        val paused = SharedTimer("t2", "Tea", 180, endEpochMs = 0L, pausedRemainingSec = 45)
        assertTrue(paused.isPaused)
        assertEquals(45, paused.remainingSec(now))
        assertFalse(paused.isRinging(now))
    }

    @Test
    fun faceWakePolicyAndDeviceSlugSanitization() {
        assertTrue(MotionWakeService.shouldWakeForPresence("motion", motionDetected = true, faceDetected = false))
        assertFalse(MotionWakeService.shouldWakeForPresence("face", motionDetected = true, faceDetected = false))
        assertTrue(MotionWakeService.shouldWakeForPresence("face", motionDetected = false, faceDetected = true))
        assertTrue(MotionWakeService.shouldWakeForPresence("motion_or_face", motionDetected = true, faceDetected = false))
        assertEquals("kitchen_wall_tablet", TabletSensorPublisher.sanitizeDeviceSlug("  Kitchen Wall-Tablet! "))
    }

    @Test
    fun lrcParserParsesMultiTimestampAndActiveLine() {
        val raw = """
            [ti:Sample Track]
            [00:05.00]First verse line
            [00:12.50][00:30.00]Chorus line
            [00:20.00]Second verse
        """.trimIndent()
        val lines = LrcParser.parse(raw)
        assertEquals(4, lines.size)
        assertEquals("First verse line", lines[0].text)
        assertEquals(5_000L, lines[0].timeMs)
        assertEquals("Chorus line", lines[1].text)
        assertEquals(12_500L, lines[1].timeMs)
        assertEquals("Chorus line", lines[3].text)
        assertEquals(30_000L, lines[3].timeMs)
        assertEquals(1, LrcParser.activeIndex(lines, 15_000L))
        assertEquals(-1, LrcParser.activeIndex(lines, 2_000L))
    }

    @Test
    fun calendarDeduplicationMergesSharedFamilyEvents() {
        val calA = Cal("calendar.person_a", "Alex", Color.Blue)
        val calB = Cal("calendar.person_b", "Sam", Color.Green)
        val start = ZonedDateTime.of(2026, 12, 6, 18, 0, 0, 0, zone)
        val end = start.plusHours(2)
        val e1 = Event(calA, "Family Dinner", false, start, end, "")
        val e2 = Event(calB, "family dinner ", false, start, end, "Downtown")
        val e3 = Event(calA, "Dentist", false, start.minusHours(4), start.minusHours(3), "")

        val merged = deduplicateSharedEvents(listOf(e1, e2, e3))
        assertEquals(2, merged.size)
        val dinner = merged.first { it.summary.equals("Family Dinner", true) }
        assertEquals(2, dinner.sharedCals.size)
        assertEquals("Downtown", dinner.location)
    }

    @Test
    fun clapStateMachineDetectsSharpDoubleClapAndIgnoresNoise() {
        val sm = ClapStateMachine()
        // Ambient quiet frames
        assertFalse(sm.feed(rms = 400.0, peak = 700.0, nowMs = 1000L))
        // First sharp clap
        assertFalse(sm.feed(rms = 3500.0, peak = 11000.0, nowMs = 1100L))
        // Quiet gap
        assertFalse(sm.feed(rms = 450.0, peak = 800.0, nowMs = 1200L))
        // Second sharp clap 320ms later -> triggers!
        assertTrue(sm.feed(rms = 3800.0, peak = 12000.0, nowMs = 1420L))
        // Immediate third clap inside cooldown -> ignored
        assertFalse(sm.feed(rms = 450.0, peak = 800.0, nowMs = 1500L))
        assertFalse(sm.feed(rms = 3800.0, peak = 12000.0, nowMs = 1750L))
    }

    @Test
    fun notificationTimestampFormatsRelativeAndClock() {
        val now = ZonedDateTime.of(2026, 12, 6, 15, 45, 0, 0, zone)
        val nowMs = now.toInstant().toEpochMilli()
        assertEquals("Just now", formatNotificationTimestamp("2026-12-06T15:44:35+00:00", nowMs, zone))
        val mins = formatNotificationTimestamp("2026-12-06T15:31:00+00:00", nowMs, zone)
        assertNotNull(mins)
        assertTrue(mins!!.startsWith("14m ago · "))
        val hrs = formatNotificationTimestamp("2026-12-06T13:15:00+00:00", nowMs, zone)
        assertNotNull(hrs)
        assertTrue(hrs!!.startsWith("2h ago · "))
        val yest = formatNotificationTimestamp("2026-12-05T22:10:00+00:00", nowMs, zone)
        assertNotNull(yest)
        assertTrue(yest!!.startsWith("Yesterday · "))
    }

    @Test
    fun securityEventClassifierRejectsAppliancesAndMatchesRealCameraDetections() {
        fun e(id: String, name: String, state: String = "on") = com.houseconsole.app.ha.Entity(
            id = id,
            state = state,
            attrs = kotlinx.serialization.json.buildJsonObject {
                put("friendly_name", kotlinx.serialization.json.JsonPrimitive(name))
            },
            lastChanged = 1_700_000_000.0,
        )
        // False positives that must never trigger security alerts
        assertNull(classifySecurityEventTag(e("sensor.hob_plate_1", "Hob Plate 1", "3")))
        assertNull(classifySecurityEventTag(e("binary_sensor.hob_plate_1_hot", "Hob Plate 1 Hot")))
        assertNull(classifySecurityEventTag(e("binary_sensor.carpet_boost", "Carpet Boost")))
        assertNull(classifySecurityEventTag(e("binary_sensor.loading_status", "Loading")))
        assertNull(classifySecurityEventTag(e("person.alex", "Alex", "home")))
        // Real security events
        assertEquals("Person", classifySecurityEventTag(e("binary_sensor.front_camera_person", "Front Camera Person")))
        assertEquals("Vehicle", classifySecurityEventTag(e("binary_sensor.driveway_vehicle", "Driveway Vehicle")))
        assertEquals("Vehicle", classifySecurityEventTag(e("sensor.driveway_license_plate", "Driveway License Plate", "ABC123")))
        assertEquals("Doorbell", classifySecurityEventTag(e("binary_sensor.front_doorbell", "Front Doorbell")))
        assertEquals("Locks", classifySecurityEventTag(e("lock.front_door", "Front Door", "locked")))
    }

    @Test
    fun haSecurityLabelResolvesFromDevicesAndFiltersPerimeterSensors() {
        val labelReg = listOf(
            kotlinx.serialization.json.buildJsonObject {
                put("label_id", kotlinx.serialization.json.JsonPrimitive("sec_lbl"))
                put("name", kotlinx.serialization.json.JsonPrimitive("Security"))
            },
        )
        val devReg = listOf(
            kotlinx.serialization.json.buildJsonObject {
                put("id", kotlinx.serialization.json.JsonPrimitive("dev_front"))
                put("labels", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("sec_lbl"))))
            },
        )
        val entReg = listOf(
            kotlinx.serialization.json.buildJsonObject {
                put("entity_id", kotlinx.serialization.json.JsonPrimitive("binary_sensor.front_door"))
                put("device_id", kotlinx.serialization.json.JsonPrimitive("dev_front"))
                put("labels", kotlinx.serialization.json.JsonArray(emptyList()))
            },
            kotlinx.serialization.json.buildJsonObject {
                put("entity_id", kotlinx.serialization.json.JsonPrimitive("binary_sensor.bedroom_wardrobe_door"))
                put("device_id", kotlinx.serialization.json.JsonPrimitive("dev_other"))
                put("labels", kotlinx.serialization.json.JsonArray(emptyList()))
            },
        )
        val labelsOf = com.houseconsole.app.ha.HaSocket.resolveEntityLabels(labelReg, devReg, entReg)
        assertTrue("security" in (labelsOf["binary_sensor.front_door"].orEmpty()))
        assertFalse("security" in (labelsOf["binary_sensor.bedroom_wardrobe_door"].orEmpty()))

        fun door(id: String, name: String) = com.houseconsole.app.ha.Entity(
            id = id,
            state = "on",
            attrs = kotlinx.serialization.json.buildJsonObject {
                put("friendly_name", kotlinx.serialization.json.JsonPrimitive(name))
                put("device_class", kotlinx.serialization.json.JsonPrimitive("door"))
            },
            lastChanged = 1_700_000_000.0,
        )
        val ents = mapOf(
            "binary_sensor.front_door" to door("binary_sensor.front_door", "Front Door"),
            "binary_sensor.bedroom_wardrobe_door" to door("binary_sensor.bedroom_wardrobe_door", "Bedroom Wardrobe Door"),
            "binary_sensor.washing_machine_door" to door("binary_sensor.washing_machine_door", "Washing Machine Door"),
        )
        val (selected, byLabel) = selectSecurityPerimeterSensors(ents, labelsOf)
        assertTrue(byLabel)
        assertEquals(listOf("binary_sensor.front_door"), selected.map { it.id })
    }

    @Test
    fun ambientSettingsEffectiveModeRespectsDisabledModesAndOffPresenceWake() {
        val allOn = com.houseconsole.app.core.AmbientSettings(mode = "photos")
        assertEquals("photos", allOn.effectiveMode())

        val photosDisabled = allOn.copy(enabledModes = setOf("clock", "weather"))
        assertEquals("clock", photosDisabled.effectiveMode())

        val allOff = allOn.copy(enabledModes = emptySet())
        assertNull(allOff.effectiveMode())

        assertFalse(MotionWakeService.shouldWakeForPresence("off", motionDetected = true, faceDetected = true))
    }

    @Test
    fun dayPlannerPrefersShadeOrWestLabeledBlindsOverAllBlinds() {
        fun blind(id: String, name: String) = com.houseconsole.app.ha.Entity(
            id = id,
            state = "open",
            attrs = kotlinx.serialization.json.buildJsonObject {
                put("friendly_name", kotlinx.serialization.json.JsonPrimitive(name))
                put("current_position", kotlinx.serialization.json.JsonPrimitive(100))
            },
            lastChanged = 1_700_000_000.0,
        )
        val ents = mapOf(
            "cover.living_blind" to blind("cover.living_blind", "Living Blind"),
            "cover.study_blind" to blind("cover.study_blind", "Study Blind"),
        )
        val now = java.time.ZonedDateTime.of(2026, 12, 6, 10, 0, 0, 0, java.time.ZoneOffset.UTC)
        val plan = com.houseconsole.app.assistant.DayPlanner.build(
            now = now,
            entities = ents,
            config = com.houseconsole.app.core.AppConfig(),
            weather = null,
            todayMaxTemp = 32.0,
            memory = com.houseconsole.app.assistant.RoutineMemory(),
            labelsOf = mapOf("cover.living_blind" to setOf("west")),
        )
        val shade = plan?.steps?.firstOrNull { it.id == "shade" }
        assertNotNull(shade)
        assertEquals(listOf("cover.living_blind"), shade!!.calls.map { it.entityId })
    }

    @Test
    fun nightSkyProjectionMatchesLookingUpAstronomyAndHemisphere() {
        val jd = com.houseconsole.core.ha.NightSkyEngine.julianDate(1_796_554_800.0) // 2026-12-06 11:00 UTC
        val lstSouth = com.houseconsole.core.ha.NightSkyEngine.localSiderealDegrees(jd, 151.21)
        val polarisSouth = com.houseconsole.core.ha.NightSkyEngine.equatorialToHorizontal(2.5303, 89.2641, lstSouth, -33.87)
        assertTrue("Polaris must be below horizon in southern hemisphere", polarisSouth.altDeg < -30.0)

        val lstNorth = com.houseconsole.core.ha.NightSkyEngine.localSiderealDegrees(jd, -0.12)
        val polarisNorth = com.houseconsole.core.ha.NightSkyEngine.equatorialToHorizontal(2.5303, 89.2641, lstNorth, 51.51)
        assertTrue("Polaris must be ~51° up in northern hemisphere", polarisNorth.altDeg in 49.0..54.0)

        // Looking-up sky chart orientation: N top, E left, S bottom, W right
        val north = com.houseconsole.core.ha.NightSkyEngine.projectLookingUp(45.0, 0.0, 500f, 500f, 300f)
        val east = com.houseconsole.core.ha.NightSkyEngine.projectLookingUp(45.0, 90.0, 500f, 500f, 300f)
        val south = com.houseconsole.core.ha.NightSkyEngine.projectLookingUp(45.0, 180.0, 500f, 500f, 300f)
        val west = com.houseconsole.core.ha.NightSkyEngine.projectLookingUp(45.0, 270.0, 500f, 500f, 300f)
        assertTrue(north.y < 500f)
        assertTrue(east.x < 500f)
        assertTrue(south.y > 500f)
        assertTrue(west.x > 500f)

        val planets = com.houseconsole.core.ha.NightSkyEngine.planetPositions(jd)
        assertEquals(5, planets.size)
        planets.forEach { p ->
            assertTrue(p.raHours in 0.0..24.0)
            assertTrue(p.decDeg in -90.0..90.0)
        }
        val moon = com.houseconsole.core.ha.NightSkyEngine.moonPosition(jd)
        assertTrue(moon.raHours in 0.0..24.0)
        assertTrue(moon.phaseName.isNotBlank())
    }

    @Test
    fun nightSkyLabelSchedulerRotatesSlowlyWithoutClumpingOrOverlap() {
        val jd = com.houseconsole.core.ha.NightSkyEngine.julianDate(1_796_554_800.0)
        val lst = com.houseconsole.core.ha.NightSkyEngine.localSiderealDegrees(jd, 151.21)
        val canvasW = 1080f
        val canvasH = 2200f
        val density = 3f
        val cx = canvasW / 2f
        val cy = 860f
        val skyR = 470f

        val bodies = com.houseconsole.core.ha.NightSkyEngine.BRIGHT_STARS.mapNotNull { s ->
            val hz = com.houseconsole.core.ha.NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lst, -33.87)
            if (hz.altDeg <= 0.5) return@mapNotNull null
            val pt = com.houseconsole.core.ha.NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
            com.houseconsole.core.ha.NightSkyEngine.ProjectedBody(
                id = "star:${s.name}",
                name = s.name,
                subtitle = s.constellation,
                x = pt.x,
                y = pt.y,
                altDeg = hz.altDeg,
                azDeg = hz.azDeg,
                mag = s.mag,
                tintArgb = s.tintArgb,
            )
        }
        assertTrue("Expected plenty of visible catalog stars overhead", bodies.size >= 25)

        val excluded = listOf(
            com.houseconsole.core.ha.NightSkyEngine.SkyRect(0f, 0f, canvasW, 132f),
            com.houseconsole.core.ha.NightSkyEngine.SkyRect(0f, canvasH - 546f, canvasW, canvasH),
        )
        val scheduler = com.houseconsole.core.ha.NightSkyEngine.SkyLabelScheduler()
        val seenNames = mutableSetOf<String>()
        val minRequiredStarSep = maxOf(skyR * 0.44f, 118f * density) - 1f

        for (sec in 0..90) {
            val t = 1_000_000L + sec * 1_000L
            val active = scheduler.update(t, bodies, cx, cy, skyR, canvasW, canvasH, density, maxVisible = 4, excludedRects = excluded)
            assertTrue("Must never flood with all names at once (got ${active.size})", active.size <= 4)
            active.forEach { lbl ->
                seenNames += lbl.name
                assertTrue("Label ${lbl.name} must stay within screen bounds", lbl.rect.insideBounds(canvasW, canvasH, 16f * density - 1f))
                excluded.forEach { ex ->
                    assertFalse("Label ${lbl.name} overlapped excluded UI", lbl.rect.intersects(ex, pad = 6f * density))
                }
            }
            for (i in active.indices) {
                for (j in i + 1 until active.size) {
                    val a = active[i]
                    val b = active[j]
                    assertFalse("Labels ${a.name} and ${b.name} overlapped!", a.rect.intersects(b.rect, pad = 12f * density))
                    val dist = kotlin.math.hypot((a.starX - b.starX).toDouble(), (a.starY - b.starY).toDouble()).toFloat()
                    assertTrue("Stars ${a.name} & ${b.name} clumped too close ($dist < $minRequiredStarSep)", dist >= minRequiredStarSep)
                }
            }
        }
        assertTrue("Expected scheduler to slowly rotate through at least 10 distinct stars over 90s (saw ${seenNames.size})", seenNames.size >= 10)
    }
}
