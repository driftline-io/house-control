package com.houseconsole.app.family

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.FamilyAlertRule
import com.houseconsole.app.core.FamilyLocatorConfig
import com.houseconsole.app.core.FamilyPlace
import com.houseconsole.app.ha.Entity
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

class FamilyLocatorCoreTest {

    private fun entity(
        id: String,
        state: String,
        attrs: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        lastChanged: Double = 1_800_000_000.0,
    ) = Entity(id, state, JsonObject(attrs), lastChanged)

    @Test
    fun resolvePlacePrefersTightestMatchingRadius() {
        val places = listOf(
            ResolvedPlace("zone.suburb", "Suburb", -37.8136, 144.9631, 1500.0, "map-marker", true),
            ResolvedPlace("zone.home", "Home", -37.8136, 144.9631, 120.0, "home", true),
        )
        val hit = FamilyLocatorCore.resolvePlaceName(-37.8137, 144.9632, places)
        assertNotNull(hit)
        assertEquals("Home", hit?.name)

        val outerHit = FamilyLocatorCore.resolvePlaceName(-37.8190, 144.9631, places)
        assertEquals("Suburb", outerHit?.name)

        val outside = FamilyLocatorCore.resolvePlaceName(-37.9000, 145.1000, places)
        assertNull(outside)
    }

    @Test
    fun classifyMotionAndPhoneHealthDistinguishesDeadVsNoSignal() {
        val now = 1_800_000_000.0

        val (driving, _) = FamilyLocatorCore.classifyMotionAndHealth(
            lastUpdatedSec = now - 30.0,
            nowSec = now,
            batteryPct = 74,
            isCharging = false,
            accuracyM = 10.0,
            speedKmh = 62.0,
            inHomeZone = false,
        )
        assertEquals(MotionState.DRIVING, driving)

        val (walking, _) = FamilyLocatorCore.classifyMotionAndHealth(
            lastUpdatedSec = now - 20.0,
            nowSec = now,
            batteryPct = 55,
            isCharging = false,
            accuracyM = 10.0,
            speedKmh = 5.0,
            inHomeZone = false,
        )
        assertEquals(MotionState.WALKING, walking)

        // Stale away fix with <= 8% battery -> Phone dead
        val (dead, deadReason) = FamilyLocatorCore.classifyMotionAndHealth(
            lastUpdatedSec = now - 7200.0,
            nowSec = now,
            batteryPct = 4,
            isCharging = false,
            accuracyM = 12.0,
            speedKmh = 0.0,
            inHomeZone = false,
        )
        assertEquals(MotionState.PHONE_DEAD, dead)
        assertTrue(deadReason.orEmpty().contains("battery", ignoreCase = true))

        // Stale away fix with healthy battery -> No signal
        val (noSig, sigReason) = FamilyLocatorCore.classifyMotionAndHealth(
            lastUpdatedSec = now - 7200.0,
            nowSec = now,
            batteryPct = 68,
            isCharging = false,
            accuracyM = 12.0,
            speedKmh = 0.0,
            inHomeZone = false,
        )
        assertEquals(MotionState.NO_SIGNAL, noSig)
        assertTrue(sigReason.orEmpty().contains("signal", ignoreCase = true))

        // Stationary at home does not trigger false "No signal" even if phone hasn't moved for hours
        val (atHome, _) = FamilyLocatorCore.classifyMotionAndHealth(
            lastUpdatedSec = now - 7200.0,
            nowSec = now,
            batteryPct = 80,
            isCharging = true,
            accuracyM = 10.0,
            speedKmh = 0.0,
            inHomeZone = true,
        )
        assertEquals(MotionState.STATIONARY, atHome)
    }

    @Test
    fun extractGpsTrackConvertsMetersPerSecAndFiltersInaccurateFixes() {
        val raw = listOf(
            JsonObject(
                mapOf(
                    "lu" to JsonPrimitive(1_800_000_000.0),
                    "a" to JsonObject(
                        mapOf(
                            "latitude" to JsonPrimitive(-37.8100),
                            "longitude" to JsonPrimitive(144.9600),
                            "speed" to JsonPrimitive(25.0), // 25 m/s = 90 km/h (HA Companion App)
                            "gps_accuracy" to JsonPrimitive(12.0),
                        ),
                    ),
                ),
            ),
            JsonObject(
                mapOf(
                    "lu" to JsonPrimitive(1_800_000_010.0),
                    "a" to JsonObject(
                        mapOf(
                            "latitude" to JsonPrimitive(-37.8110),
                            "longitude" to JsonPrimitive(144.9610),
                            "velocity" to JsonPrimitive(72.0), // km/h velocity attribute
                            "gps_accuracy" to JsonPrimitive(15.0),
                        ),
                    ),
                ),
            ),
            JsonObject(
                mapOf(
                    "lu" to JsonPrimitive(1_800_000_020.0),
                    "a" to JsonObject(
                        mapOf(
                            "latitude" to JsonPrimitive(-37.8200),
                            "longitude" to JsonPrimitive(144.9700),
                            "gps_accuracy" to JsonPrimitive(900.0), // Cell-tower outlier -> dropped
                        ),
                    ),
                ),
            ),
        )
        val pts = FamilyLocatorCore.extractGpsTrackFromHaHistory(raw)
        assertEquals(2, pts.size)
        assertEquals(90.0, pts[0].speedKmh ?: 0.0, 0.2)
        assertEquals(72.0, pts[1].speedKmh ?: 0.0, 0.2)
    }

    @Test
    fun detectsCompletedDriveAndScoresSpeedingHardBrakeAndRapidAccel() {
        val base = 1_800_000_000.0
        val pts = mutableListOf<GpsPoint>()
        // Initial stop at start (10 minutes)
        pts += GpsPoint(-37.8100, 144.9600, base - 600, speedKmh = 0.0, accuracyM = 8.0)
        pts += GpsPoint(-37.8100, 144.9600, base, speedKmh = 0.0, accuracyM = 8.0)

        // Rapid acceleration (> 300m away from start stop): 10 -> 55 km/h over 2.5s (~0.51g)
        pts += GpsPoint(-37.8130, 144.9600, base + 20.0, speedKmh = 10.0, accuracyM = 8.0)
        pts += GpsPoint(-37.8136, 144.9600, base + 22.5, speedKmh = 55.0, accuracyM = 8.0)

        // Sustained speeding > 105 km/h for 15s
        var lat = -37.8160
        for (i in 0..5) {
            lat -= 0.0011
            pts += GpsPoint(lat, 144.9600, base + 40.0 + i * 3.0, speedKmh = 118.0, accuracyM = 8.0)
        }

        // Hard braking (> 300m before final stop): 85 -> 15 km/h over 3.0s (~0.66g)
        pts += GpsPoint(lat - 0.0012, 144.9600, base + 65.0, speedKmh = 85.0, accuracyM = 8.0)
        pts += GpsPoint(lat - 0.0018, 144.9600, base + 68.0, speedKmh = 15.0, accuracyM = 8.0)

        // Final stop for 10 minutes (> 350m past braking point)
        val stopLat = lat - 0.0055
        pts += GpsPoint(stopLat, 144.9600, base + 95.0, speedKmh = 0.0, accuracyM = 8.0)
        pts += GpsPoint(stopLat, 144.9600, base + 695.0, speedKmh = 0.0, accuracyM = 8.0)

        val trips = FamilyLocatorCore.detectTrips(
            points = pts,
            nowSec = base + 1200.0,
            speedingThresholdKmh = 105.0,
        )
        assertEquals(1, trips.size)
        val trip = trips.first()
        assertTrue(trip.isDrive)
        assertFalse(trip.isLive)
        assertTrue(trip.distanceKm > 0.8)
        assertTrue(trip.events.any { it.kind == DrivingEventKind.SPEEDING })
        assertTrue(trip.events.any { it.kind == DrivingEventKind.HARD_BRAKE })
        assertTrue(trip.events.any { it.kind == DrivingEventKind.RAPID_ACCEL })

        val report = FamilyLocatorCore.buildWeeklyDrivingReport(
            trips = trips,
            nowMs = ((base + 1200.0) * 1000.0).toLong(),
            zone = ZoneId.of("UTC"),
        )
        assertEquals(4, report.weeks.size)
        assertEquals(1, report.weeks.last().drives)
        assertEquals(1, report.weeks.last().speeding)
        assertEquals(1, report.weeks.last().hardBrake)
        assertEquals(1, report.weeks.last().rapidAccel)
    }

    @Test
    fun smartAlertEvaluatorTriggersArriveLeaveAndSpeedingWithDedupe() {
        val eval = SmartAlertEvaluator()
        val zone = ZoneId.of("UTC")
        val nowMs = ZonedDateTime.of(2026, 12, 14, 9, 5, 0, 0, zone).toInstant().toEpochMilli() // Monday 09:05

        val rules = listOf(
            FamilyAlertRule(id = "r_arrive", personEntityId = "person.alex", kind = "arrive", placeName = "School", weekdays = listOf(1, 2, 3, 4, 5)),
            FamilyAlertRule(id = "r_leave", personEntityId = "person.alex", kind = "leave", placeName = "Home"),
            FamilyAlertRule(id = "r_speed", personEntityId = "person.sam", kind = "speeding"),
        )

        fun member(id: String, name: String, place: String?, speed: Double?) = FamilyMemberStatus(
            personId = id,
            trackerId = "device_tracker.$id",
            name = name,
            initials = name.take(1),
            accentHex = "#3B82F6",
            picturePath = null,
            lat = -37.8136,
            lon = 144.9631,
            accuracyM = 10.0,
            placeName = place,
            inHomeZone = place == "Home",
            motionState = if ((speed ?: 0.0) > 15.0) MotionState.DRIVING else MotionState.STATIONARY,
            speedKmh = speed,
            bearingDeg = null,
            batteryPct = 80,
            isCharging = false,
            lastUpdatedSec = nowMs / 1000.0,
            straightDistanceHomeKm = if (place == "Home") 0.0 else 4.2,
            healthIssue = null,
        )

        // First call establishes baseline (does not spuriously fire)
        val first = eval.evaluate(rules, listOf(member("person.alex", "Alex", "Home", 0.0), member("person.sam", "Sam", null, 80.0)), 105.0, false, nowMs, zone)
        assertTrue(first.isEmpty())

        // Alex leaves Home and arrives at School; Sam speeds at 118 km/h
        val second = eval.evaluate(
            rules,
            listOf(member("person.alex", "Alex", "School", 0.0), member("person.sam", "Sam", null, 118.0)),
            105.0,
            false,
            nowMs + 60_000L,
            zone,
        )
        assertEquals(3, second.size)
        assertTrue(second.any { it.ruleId == "r_arrive" })
        assertTrue(second.any { it.ruleId == "r_leave" })
        assertTrue(second.any { it.ruleId == "r_speed" })

        // Immediate repeat call is deduplicated
        val third = eval.evaluate(
            rules,
            listOf(member("person.alex", "Alex", "School", 0.0), member("person.sam", "Sam", null, 120.0)),
            105.0,
            false,
            nowMs + 90_000L,
            zone,
        )
        assertTrue(third.isEmpty())
    }

    @Test
    fun buildFamilyMembersMergesEntitiesAndCustomPlaces() {
        val now = 1_800_000_000.0
        val cfg = AppConfig(
            entities = EntityConfig(
                familyLocator = FamilyLocatorConfig(
                    places = listOf(FamilyPlace("p1", "Work", -37.8150, 144.9650, 150.0, "briefcase")),
                ),
            ),
        )
        val entities = mapOf(
            "zone.home" to entity(
                "zone.home",
                "0",
                mapOf(
                    "friendly_name" to JsonPrimitive("Home"),
                    "latitude" to JsonPrimitive(-37.8100),
                    "longitude" to JsonPrimitive(144.9600),
                    "radius" to JsonPrimitive(100.0),
                ),
            ),
            "person.alex" to entity(
                "person.alex",
                "not_home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex"),
                    "source" to JsonPrimitive("device_tracker.alex_phone"),
                    "latitude" to JsonPrimitive(-37.8150),
                    "longitude" to JsonPrimitive(144.9650),
                ),
                lastChanged = now - 45.0,
            ),
            "device_tracker.alex_phone" to entity(
                "device_tracker.alex_phone",
                "not_home",
                mapOf(
                    "latitude" to JsonPrimitive(-37.8150),
                    "longitude" to JsonPrimitive(144.9650),
                    "gps_accuracy" to JsonPrimitive(12.0),
                    "speed" to JsonPrimitive(0.0),
                    "battery_level" to JsonPrimitive(84),
                ),
                lastChanged = now - 30.0,
            ),
        )

        val members = FamilyLocatorCore.buildFamilyMembers(cfg, entities, now)
        assertEquals(1, members.size)
        val alex = members.first()
        assertEquals("Alex", alex.name)
        assertEquals("Work", alex.placeName)
        assertEquals(84, alex.batteryPct)
        assertFalse(alex.inHomeZone)
    }

    @Test
    fun buildFamilyMembersDiscoversNativeTrackerAndStandaloneGps() {
        val now = 1_800_000_000.0
        val cfg = AppConfig()
        val entities = mapOf(
            "zone.home" to entity(
                "zone.home",
                "0",
                mapOf(
                    "friendly_name" to JsonPrimitive("Home"),
                    "latitude" to JsonPrimitive(-37.8100),
                    "longitude" to JsonPrimitive(144.9600),
                    "radius" to JsonPrimitive(100.0),
                ),
            ),
            "sensor.house_console_pixel_10_location" to entity(
                "sensor.house_console_pixel_10_location",
                "stationary",
                mapOf(
                    "friendly_name" to JsonPrimitive("Pixel 10 Locator"),
                    "latitude" to JsonPrimitive(-37.8101),
                    "longitude" to JsonPrimitive(144.9601),
                    "gps_accuracy" to JsonPrimitive(12),
                    "battery_level" to JsonPrimitive(83),
                    "updated_epoch" to JsonPrimitive(now - 10.0),
                ),
                lastChanged = now - 10.0,
            ),
            "device_tracker.partner_phone" to entity(
                "device_tracker.partner_phone",
                "not_home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Partner Phone"),
                    "source_type" to JsonPrimitive("gps"),
                    "latitude" to JsonPrimitive(-37.8250),
                    "longitude" to JsonPrimitive(144.9800),
                    "speed" to JsonPrimitive(12.0),
                    "battery_level" to JsonPrimitive(61),
                ),
                lastChanged = now - 20.0,
            ),
        )

        val members = FamilyLocatorCore.buildFamilyMembers(cfg, entities, now)
        assertEquals(2, members.size)
        val names = members.map { it.name }.toSet()
        assertTrue("Pixel 10" in names)
        assertTrue("Partner Phone" in names)
        val local = members.first { it.name == "Pixel 10" }
        assertTrue(local.inHomeZone)
        assertEquals(83, local.batteryPct)

        // Also verifies immediate local fallback before HA echo
        val localOnly = FamilyLocatorCore.buildFamilyMembers(
            cfg,
            mapOf("zone.home" to entities["zone.home"]!!),
            now,
            localTracker = LocalTrackerStatus(
                enabled = true,
                running = true,
                deviceSlug = "demo_phone",
                lastFix = GpsPoint(-37.8101, 144.9601, now - 5.0, speedKmh = 0.0, accuracyM = 10.0, batteryPct = 90),
            ),
        )
        assertEquals(1, localOnly.size)
        assertEquals("Demo Phone", localOnly.first().name)
        assertTrue(localOnly.first().inHomeZone)
    }

    @Test
    fun adultTimedLocationPauseHidesCoordinatesSuppressesAlertsAndAutoResumes() {
        val nowSec = 1_800_000_000.0
        val nowMs = (nowSec * 1000.0).toLong()
        val pauseUntilMs = nowMs + 3_600_000L // 1 hour from now

        val entities = mapOf(
            "zone.home" to entity(
                "zone.home",
                "0",
                mapOf(
                    "friendly_name" to JsonPrimitive("Home"),
                    "latitude" to JsonPrimitive(-37.8100),
                    "longitude" to JsonPrimitive(144.9600),
                    "radius" to JsonPrimitive(100.0),
                ),
            ),
            "person.alex" to entity(
                "person.alex",
                "not_home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex"),
                    "user_id" to JsonPrimitive("uid_alex"),
                    "source" to JsonPrimitive("device_tracker.alex_phone"),
                    "latitude" to JsonPrimitive(-37.8250),
                    "longitude" to JsonPrimitive(144.9800),
                ),
                lastChanged = nowSec - 15.0,
            ),
            "device_tracker.alex_phone" to entity(
                "device_tracker.alex_phone",
                "not_home",
                mapOf(
                    "latitude" to JsonPrimitive(-37.8250),
                    "longitude" to JsonPrimitive(144.9800),
                    "speed" to JsonPrimitive(33.0), // ~119 km/h
                    "battery_level" to JsonPrimitive(78),
                ),
                lastChanged = nowSec - 15.0,
            ),
        )

        // Resolves signed-in adult's person entity by user_id and display name fallback
        assertEquals("person.alex", FamilyLocatorCore.resolveSelfMemberId("uid_alex", "Other", entities))
        assertEquals("person.alex", FamilyLocatorCore.resolveSelfMemberId(null, "Alex", entities))

        // While paused via synced pausedMembers, coordinates & place are hidden and state is PAUSED
        val pausedCfg = AppConfig(
            entities = EntityConfig(
                familyLocator = FamilyLocatorConfig(pausedMembers = mapOf("person.alex" to pauseUntilMs)),
            ),
        )
        val pausedMembers = FamilyLocatorCore.buildFamilyMembers(pausedCfg, entities, nowSec)
        assertEquals(1, pausedMembers.size)
        val alexPaused = pausedMembers.first()
        assertTrue(alexPaused.isPaused)
        assertEquals(MotionState.PAUSED, alexPaused.motionState)
        assertEquals(pauseUntilMs, alexPaused.pausedUntilMs)
        assertNull(alexPaused.lat)
        assertNull(alexPaused.lon)
        assertNull(alexPaused.placeName)
        assertNull(alexPaused.speedKmh)
        assertNull(alexPaused.straightDistanceHomeKm)

        // SmartAlertEvaluator must not trigger speeding or leave/arrive alerts while paused
        val eval = SmartAlertEvaluator()
        val rules = listOf(FamilyAlertRule(id = "r1", personEntityId = "person.alex", kind = "speeding"))
        assertTrue(eval.evaluate(rules, pausedMembers, 105.0, false, nowMs, ZoneId.of("UTC")).isEmpty())
        assertTrue(eval.evaluate(rules, pausedMembers, 105.0, false, nowMs + 60_000L, ZoneId.of("UTC")).isEmpty())

        // After timer expires, location automatically resumes without manual action
        val resumeNow = nowSec + 3601.0
        val freshEntities = entities.mapValues { (_, e) -> e.copy(lastChanged = resumeNow - 10.0) }
        val afterExpiry = FamilyLocatorCore.buildFamilyMembers(pausedCfg, freshEntities, resumeNow)
        val alexResumed = afterExpiry.first()
        assertFalse(alexResumed.isPaused)
        assertNotNull(alexResumed.lat)
        assertNotNull(alexResumed.lon)
        assertEquals(MotionState.DRIVING, alexResumed.motionState)

        // Non-admin sensor-level pause (paused_until_ms + person_id on House Console sensor) also masks linked person
        val sensorPausedEntities = entities + (
            "sensor.house_console_alex_pixel_location" to entity(
                "sensor.house_console_alex_pixel_location",
                "paused",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex Pixel Locator"),
                    "paused_until_ms" to JsonPrimitive(pauseUntilMs),
                    "person_id" to JsonPrimitive("person.alex"),
                ),
                lastChanged = nowSec - 5.0,
            )
            )
        val viaSensor = FamilyLocatorCore.buildFamilyMembers(AppConfig(), sensorPausedEntities, nowSec)
        assertEquals(1, viaSensor.size)
        assertTrue(viaSensor.first().isPaused)
        assertNull(viaSensor.first().lat)
    }

    @Test
    fun deduplicatesTwoPeopleWithSamePhoneModelAndLegacyBuiltInTracker() {
        val nowSec = 1_765_000_000.0
        val entities = mapOf(
            "zone.home" to entity(
                "zone.home",
                "zoning",
                mapOf("friendly_name" to JsonPrimitive("Home"), "latitude" to JsonPrimitive(-33.8688), "longitude" to JsonPrimitive(151.2093), "radius" to JsonPrimitive(100.0)),
            ),
            "person.alex" to entity(
                "person.alex",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex"),
                    "source" to JsonPrimitive("device_tracker.pixel_10_3"),
                    "device_trackers" to JsonArray(listOf(JsonPrimitive("device_tracker.pixel_10_3"))),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                ),
                lastChanged = nowSec - 60.0,
            ),
            "person.sam" to entity(
                "person.sam",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Sam"),
                    "source" to JsonPrimitive("device_tracker.pixel_10_2"),
                    "device_trackers" to JsonArray(listOf(JsonPrimitive("device_tracker.pixel_10_2"))),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                ),
                lastChanged = nowSec - 120.0,
            ),
            "device_tracker.pixel_10_3" to entity(
                "device_tracker.pixel_10_3",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex Pixel 10"),
                    "source_type" to JsonPrimitive("gps"),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                ),
                lastChanged = nowSec - 60.0,
            ),
            "device_tracker.pixel_10_2" to entity(
                "device_tracker.pixel_10_2",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Pixel 10"),
                    "source_type" to JsonPrimitive("gps"),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                ),
                lastChanged = nowSec - 120.0,
            ),
            // Two distinct battery sensors for the two identical Pixel 10 models
            "sensor.pixel_10_battery_level" to entity(
                "sensor.pixel_10_battery_level",
                "54",
                mapOf("friendly_name" to JsonPrimitive("Pixel 10 Battery level"), "device_class" to JsonPrimitive("battery")),
            ),
            "sensor.pixel_10_battery_level_2" to entity(
                "sensor.pixel_10_battery_level_2",
                "68",
                mapOf("friendly_name" to JsonPrimitive("Alex Pixel 10 Battery level"), "device_class" to JsonPrimitive("battery")),
            ),
            // Legacy unlinked House Console sensor using bare model slug (must NOT create a 3rd duplicate card)
            "sensor.house_console_pixel_10_location" to entity(
                "sensor.house_console_pixel_10_location",
                "stationary",
                mapOf(
                    "friendly_name" to JsonPrimitive("Pixel 10 Locator"),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                    "battery_level" to JsonPrimitive(70),
                ),
                lastChanged = nowSec - 900.0,
            ),
            // User-qualified linked House Console sensor for Alex (fuses into person.alex)
            "sensor.house_console_alex_pixel_10_location" to entity(
                "sensor.house_console_alex_pixel_10_location",
                "stationary",
                mapOf(
                    "friendly_name" to JsonPrimitive("Alex Pixel 10 Locator"),
                    "person_id" to JsonPrimitive("person.alex"),
                    "latitude" to JsonPrimitive(-33.8688),
                    "longitude" to JsonPrimitive(151.2093),
                    "battery_level" to JsonPrimitive(69),
                    "updated_epoch" to JsonPrimitive(nowSec - 10.0),
                ),
                lastChanged = nowSec - 10.0,
            ),
        )

        val members = FamilyLocatorCore.buildFamilyMembers(
            config = AppConfig(),
            entities = entities,
            nowSec = nowSec,
            includeHidden = true,
            localTracker = LocalTrackerStatus(
                enabled = true,
                deviceSlug = "alex_pixel_10",
                linkedPersonId = "person.alex",
                lastFix = GpsPoint(-33.8688, 151.2093, nowSec - 5.0, batteryPct = 69),
            ),
        )

        assertEquals(2, members.size)
        val alex = members.first { it.personId == "person.alex" }
        val sam = members.first { it.personId == "person.sam" }
        assertEquals("Alex", alex.name)
        assertEquals("Sam", sam.name)
        assertEquals(69, alex.batteryPct) // Fresher native sensor for Alex fused cleanly
        assertEquals(54, sam.batteryPct)  // Sam gets her own Pixel 10 battery (54%), not Alex's!

        // Ensure HA entity-registry dashboard hiding does not strip person.* entities
        assertFalse("person" in com.houseconsole.app.ha.HaSocket.HIDDEN_DISPLAY_DOMAINS)
    }

    @Test
    fun buildFamilyMembersMergesNonAdminHouseConsoleTrackerWithoutSensorIntoPerson() {
        val nowSec = 1_800_000_000.0
        val entities = mapOf(
            "person.jordan" to entity(
                "person.jordan",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Jordan"),
                    "user_id" to JsonPrimitive("u_jordan"),
                    "source" to JsonPrimitive("device_tracker.pixel_10_2"),
                    "device_trackers" to JsonArray(listOf(JsonPrimitive("device_tracker.pixel_10_2"))),
                    "latitude" to JsonPrimitive(-33.868),
                    "longitude" to JsonPrimitive(151.209),
                ),
                lastChanged = nowSec - 600.0,
            ),
            "device_tracker.pixel_10_2" to entity(
                "device_tracker.pixel_10_2",
                "home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Pixel 10"),
                    "source_type" to JsonPrimitive("gps"),
                    "latitude" to JsonPrimitive(-33.868),
                    "longitude" to JsonPrimitive(151.209),
                    "battery_level" to JsonPrimitive(52),
                ),
                lastChanged = nowSec - 600.0,
            ),
            // Non-admin phone created device_tracker.house_console_jordan_pixel_10 with no companion sensor.*
            "device_tracker.house_console_jordan_pixel_10" to entity(
                "device_tracker.house_console_jordan_pixel_10",
                "not_home",
                mapOf(
                    "friendly_name" to JsonPrimitive("Jordan Pixel 10"),
                    "source_type" to JsonPrimitive("gps"),
                    "latitude" to JsonPrimitive(-33.872),
                    "longitude" to JsonPrimitive(151.215),
                    "battery_level" to JsonPrimitive(64),
                    "updated_epoch" to JsonPrimitive(nowSec - 30.0),
                ),
                lastChanged = nowSec - 30.0,
            ),
        )
        val members = FamilyLocatorCore.buildFamilyMembers(
            config = AppConfig(),
            entities = entities,
            nowSec = nowSec,
        )
        assertEquals(1, members.size)
        val jordan = members.single()
        assertEquals("person.jordan", jordan.personId)
        assertEquals("device_tracker.pixel_10_2", jordan.trackerId)
        assertEquals(-33.872, jordan.lat!!, 0.0001)
        assertEquals(151.215, jordan.lon!!, 0.0001)
        assertEquals(64, jordan.batteryPct)
    }
}
