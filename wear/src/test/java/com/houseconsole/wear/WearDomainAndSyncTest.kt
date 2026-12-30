package com.houseconsole.wear

import com.houseconsole.wear.core.SensitiveActionPolicy
import com.houseconsole.wear.core.WearAccessControl
import com.houseconsole.wear.core.WearArea
import com.houseconsole.wear.core.WearCredentialPayload
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.core.WearEntity
import com.houseconsole.wear.core.WearFavoritePin
import com.houseconsole.wear.core.WearFavoritesResolver
import com.houseconsole.wear.core.WearHaUser
import com.houseconsole.wear.core.WearLiveState
import com.houseconsole.wear.core.WearPersonRole
import com.houseconsole.wear.core.WearSharedEntityConfig
import com.houseconsole.wear.core.WearSharedEvConfig
import com.houseconsole.wear.core.WearSharedFamilyLocatorConfig
import com.houseconsole.wear.core.WearSharedTimer
import com.houseconsole.wear.core.WearUrlPolicy
import com.houseconsole.wear.core.WearUserAccessPolicy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearDomainAndSyncTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun urlPolicyDistinguishesLanAndRemoteAndNormalizesHttps() {
        assertTrue(WearUrlPolicy.isLocalAddress("http://192.168.1.50:8123"))
        assertTrue(WearUrlPolicy.isLocalAddress("http://homeassistant.local:8123"))
        assertFalse(WearUrlPolicy.isLocalAddress("http://100.64.10.2:8123"))
        assertTrue(WearUrlPolicy.isLocalAddress("http://[fd12:3456::1]:8123"))
        assertTrue(WearUrlPolicy.isLocalAddress("http://[fe80::1]:8123"))
        assertFalse(WearUrlPolicy.isLocalAddress("https://home.example.com"))
        assertFalse(WearUrlPolicy.isLocalAddress("http://home.example.com"))
        assertFalse(WearUrlPolicy.isLocalAddress("http://fc-edge.example.com:8123"))
        assertFalse(WearUrlPolicy.isLocalAddress("http://fd-remote.example.net:8123"))

        assertEquals("https://home.example.com", WearUrlPolicy.normalizeUrl("home.example.com/", defaultHttps = true))
        assertEquals("http://192.168.1.50:8123", WearUrlPolicy.normalizeUrl("192.168.1.50:8123/", defaultHttps = true))
    }

    @Test
    fun credentialPayloadRoundTripsSyncAndSignOutWipe() {
        val sync = WearCredentialPayload(
            homeName = "Oakridge House",
            haLocalUrl = "http://192.168.1.50:8123",
            haRemoteUrl = "https://home.example.com",
            authMode = "token",
            llatToken = "sample-token-xyz",
            issuedAtMs = 1_700_000_000_000L,
            signedOut = false,
        )
        val decoded = json.decodeFromString<WearCredentialPayload>(json.encodeToString(sync))
        assertEquals(sync, decoded)

        val wipe = WearCredentialPayload(issuedAtMs = 1_700_000_001_000L, signedOut = true)
        val decodedWipe = json.decodeFromString<WearCredentialPayload>(json.encodeToString(wipe))
        assertTrue(decodedWipe.signedOut)
        assertEquals("", decodedWipe.llatToken)
    }

    @Test
    fun sensitiveActionPolicyEnforcesHoldToConfirmAndRestrictions() {
        assertTrue(SensitiveActionPolicy.requiresHoldToConfirm("lock", "unlock", "lock.front_door", "Front Door"))
        assertFalse(SensitiveActionPolicy.requiresHoldToConfirm("lock", "lock", "lock.front_door", "Front Door"))

        assertTrue(SensitiveActionPolicy.requiresHoldToConfirm("alarm_control_panel", "alarm_disarm", "alarm_control_panel.home"))
        assertFalse(SensitiveActionPolicy.requiresHoldToConfirm("alarm_control_panel", "alarm_arm_home", "alarm_control_panel.home"))

        assertTrue(SensitiveActionPolicy.requiresHoldToConfirm("cover", "open_cover", "cover.garage_door", "Garage Door", "garage"))
        assertFalse(SensitiveActionPolicy.requiresHoldToConfirm("cover", "close_cover", "cover.garage_door", "Garage Door", "garage"))
        assertFalse(SensitiveActionPolicy.requiresHoldToConfirm("cover", "open_cover", "cover.bedroom_blind", "Bedroom Blind", "blind"))

        assertTrue(SensitiveActionPolicy.requiresHoldToConfirm("button", "press", "button.ev_frunk", "Frunk"))
        assertTrue(SensitiveActionPolicy.requiresHoldToConfirm("cover", "toggle", "cover.ev_trunk", "Trunk"))
        assertFalse(SensitiveActionPolicy.requiresHoldToConfirm("light", "turn_on", "light.kitchen", "Kitchen"))

        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("lock", "unlock", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("cover", "open_cover", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("cover", "set_cover_position", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("cover", "toggle", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("scene", "turn_on", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("button", "press", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("remote", "send_command", isRestricted = true))
        assertTrue(SensitiveActionPolicy.isBlockedForRestrictedSession("switch", "turn_on", isRestricted = true, explicitlyAllowed = false))
        assertFalse(SensitiveActionPolicy.isBlockedForRestrictedSession("switch", "turn_on", isRestricted = true, explicitlyAllowed = true))
        assertFalse(SensitiveActionPolicy.isBlockedForRestrictedSession("light", "turn_on", isRestricted = true))
        assertFalse(SensitiveActionPolicy.isBlockedForRestrictedSession("lock", "unlock", isRestricted = false))

        val expired = WearUserAccessPolicy(
            userId = "guest-1",
            displayName = "Weekend Guest",
            enabled = true,
            allowedAreaIds = listOf("living"),
            hideExactGps = true,
            expiresAtMs = 1_000L,
        )
        val locked = WearAccessControl.resolveActivePolicy("guest-1", "Weekend Guest", isAdmin = false, policies = listOf(expired), nowMs = 2_000L)
        assertNotNull(locked)
        assertTrue(WearAccessControl.isExpiredPolicy(locked, nowMs = 2_000L))
        assertTrue(WearAccessControl.filterAreas(listOf(WearArea("living", "Living")), locked).isEmpty())
    }

    @Test
    fun accessControlEnforcesChildLabelsAndPerUserAreaPolicies() {
        val policy = WearUserAccessPolicy(
            userId = "u-kid",
            displayName = "Kid",
            enabled = true,
            allowedTabs = listOf("Areas", "Family"),
            allowedAreaIds = listOf("kid_room"),
            allowedEntitiesByArea = mapOf("kid_room" to listOf("light.kid_lamp")),
        )
        // Admins always bypass restrictions
        assertNull(WearAccessControl.resolveActivePolicy("u-kid", "Kid", isAdmin = true, policies = listOf(policy)))
        assertNotNull(WearAccessControl.resolveActivePolicy("u-kid", "Kid", isAdmin = false, policies = listOf(policy)))

        val areas = listOf(WearArea("kid_room", "Kid Room"), WearArea("master", "Master"))
        assertEquals(listOf("kid_room"), WearAccessControl.filterAreas(areas, policy).map { it.id })

        val entities = mapOf(
            "light.kid_lamp" to WearEntity("light.kid_lamp", "on"),
            "light.kid_ceiling" to WearEntity("light.kid_ceiling", "off"),
            "light.master_lamp" to WearEntity("light.master_lamp", "on"),
            "lock.front_door" to WearEntity("lock.front_door", "locked"),
            "person.alex" to WearEntity("person.alex", "home", buildJsonObject { put("source", "device_tracker.alex_phone") }),
        )
        val areaOf = mapOf(
            "light.kid_lamp" to "kid_room",
            "light.kid_ceiling" to "kid_room",
            "light.master_lamp" to "master",
        )
        val filtered = WearAccessControl.filterEntities(entities, areaOf, policy)
        assertTrue("light.kid_lamp" in filtered)
        assertFalse("light.kid_ceiling" in filtered)
        assertFalse("light.master_lamp" in filtered)
        assertFalse("lock.front_door" in filtered)
        assertTrue("person.alex" in filtered)

        val roleChild = WearAccessControl.resolvePersonRole(
            "person.kid",
            mapOf("person.kid" to setOf("child")),
            entities,
        )
        val roleAdult = WearAccessControl.resolvePersonRole(
            "person.alex",
            mapOf("device_tracker.alex_phone" to setOf("adult")),
            entities,
        )
        assertEquals(WearPersonRole.CHILD, roleChild)
        assertEquals(WearPersonRole.ADULT, roleAdult)
    }

    @Test
    fun domainResolverBuildsEvEnergySecurityFamilyAndPausedMasking() {
        val nowMs = 1_700_000_000_000L
        val cfg = WearSharedEntityConfig(
            pvPower = "sensor.solar_power",
            loadPower = "sensor.load_power",
            batteryPower = "sensor.bat_power",
            batterySoc = "sensor.bat_soc",
            gridExportPower = "sensor.grid_export",
            evs = listOf(
                WearSharedEvConfig(
                    name = "Model Y",
                    prefix = "model_y",
                    batteryLevel = "sensor.model_y_battery",
                    range = "sensor.model_y_range",
                    charging = "binary_sensor.model_y_charging",
                    power = "sensor.model_y_charger_power",
                    lock = "lock.model_y_doors",
                    climate = "climate.model_y_hvac",
                ),
            ),
            sharedTimers = listOf(
                WearSharedTimer("t1", "Pasta", endEpochMs = nowMs + 185_000L, durationSec = 300),
            ),
            familyLocator = WearSharedFamilyLocatorConfig(
                pausedMembers = mapOf("person.sam" to nowMs + 600_000L),
            ),
        )
        val entities = mapOf(
            "sensor.solar_power" to WearEntity("sensor.solar_power", "4800", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.load_power" to WearEntity("sensor.load_power", "1200", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.bat_power" to WearEntity("sensor.bat_power", "2400", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.bat_soc" to WearEntity("sensor.bat_soc", "88"),
            "sensor.grid_export" to WearEntity("sensor.grid_export", "1200", buildJsonObject { put("unit_of_measurement", "W") }),
            "sensor.model_y_battery" to WearEntity("sensor.model_y_battery", "76"),
            "sensor.model_y_range" to WearEntity("sensor.model_y_range", "340"),
            "binary_sensor.model_y_charging" to WearEntity("binary_sensor.model_y_charging", "on"),
            "sensor.model_y_charger_power" to WearEntity("sensor.model_y_charger_power", "7.2", buildJsonObject { put("unit_of_measurement", "kW") }),
            "lock.model_y_doors" to WearEntity("lock.model_y_doors", "locked"),
            "climate.model_y_hvac" to WearEntity("climate.model_y_hvac", "off"),
            "button.model_y_frunk" to WearEntity("button.model_y_frunk", "unknown"),
            "cover.model_y_trunk" to WearEntity("cover.model_y_trunk", "closed"),
            "button.model_y_wake" to WearEntity("button.model_y_wake", "unknown"),
            "lock.front_door" to WearEntity("lock.front_door", "locked", buildJsonObject { put("friendly_name", "Front Door") }),
            "binary_sensor.back_door" to WearEntity("binary_sensor.back_door", "on", buildJsonObject { put("device_class", "door"); put("friendly_name", "Back Door") }),
            "person.alex" to WearEntity("person.alex", "home", buildJsonObject { put("friendly_name", "Alex"); put("source", "device_tracker.alex_phone") }),
            "device_tracker.alex_phone" to WearEntity("device_tracker.alex_phone", "home", buildJsonObject { put("battery_level", 91) }),
            "person.sam" to WearEntity("person.sam", "Office", buildJsonObject { put("friendly_name", "Sam"); put("source", "device_tracker.sam_phone") }),
            "device_tracker.sam_phone" to WearEntity("device_tracker.sam_phone", "Office", buildJsonObject { put("battery_level", 54) }),
        )

        val energy = WearDomainResolver.energy(entities, cfg)
        assertEquals(4.8, energy.solarKw!!, 0.01)
        assertEquals(1.2, energy.loadKw!!, 0.01)
        assertEquals(88.0, energy.batterySoc!!, 0.01)
        assertTrue(energy.freePower)
        assertEquals("Charging", energy.batteryStateLabel)

        val evs = WearDomainResolver.vehicles(entities, cfg)
        assertEquals(1, evs.size)
        val ev = evs.first()
        assertEquals("Charging", ev.stateLabel)
        assertEquals(76.0, ev.batteryPct!!, 0.01)
        assertEquals("button.model_y_frunk", ev.frunkEntityId)
        assertEquals("cover.model_y_trunk", ev.trunkEntityId)
        assertEquals("button.model_y_wake", ev.wakeEntityId)

        val sec = WearDomainResolver.security(entities, cfg)
        assertEquals(1, sec.locks.size)
        assertTrue(sec.allLocked)
        assertEquals(1, sec.openDoorsWindows.size)

        val fam = WearDomainResolver.family(entities, cfg, nowMs = nowMs)
        assertEquals(2, fam.size)
        val alex = fam.first { it.id == "person.alex" }
        val sam = fam.first { it.id == "person.sam" }
        assertTrue(alex.isHome)
        assertEquals(91, alex.batteryPct)
        assertTrue(sam.isPaused)
        assertEquals("Location paused", sam.locationLabel)

        val timers = WearDomainResolver.timers(entities, cfg, nowMs = nowMs)
        assertEquals(1, timers.size)
        assertEquals("3m 5s", timers.first().remainingText)
    }

    @Test
    fun wearEntityAndDomainResolverHandleEmptyJsonNullAndLongNamesSafely() {
        val long120 = "Super Extraordinarily Long Watch Tile Entity Friendly Name For Small 192dp Round Wear OS Screens 12345678901234567890"
        val nullEntity = WearEntity(
            id = "light.hallway_lamp",
            state = "on",
            attrs = kotlinx.serialization.json.JsonObject(
                mapOf(
                    "friendly_name" to kotlinx.serialization.json.JsonNull,
                    "unit_of_measurement" to kotlinx.serialization.json.JsonNull,
                    "brightness" to kotlinx.serialization.json.JsonNull,
                ),
            ),
        )
        assertFalse("WearEntity.name must not leak 'null'", nullEntity.name.equals("null", ignoreCase = true))
        assertNull(nullEntity.str("friendly_name"))
        assertNull(nullEntity.dbl("brightness"))

        val emptyCfg = WearSharedEntityConfig()
        val emptyEnergy = WearDomainResolver.energy(emptyMap(), emptyCfg)
        assertNull(emptyEnergy.solarKw)
        assertNull(emptyEnergy.loadKw)
        assertNull(emptyEnergy.batterySoc)
        assertTrue(WearDomainResolver.vehicles(emptyMap(), emptyCfg).isEmpty())
        assertTrue(WearDomainResolver.family(emptyMap(), emptyCfg, nowMs = 1_700_000_000_000L).isEmpty())
        assertTrue(WearDomainResolver.timers(emptyMap(), emptyCfg, nowMs = 1_700_000_000_000L).isEmpty())

        val longMap = mapOf(
            "light.long" to WearEntity("light.long", "on", buildJsonObject { put("friendly_name", long120) }),
        )
        assertEquals(long120, longMap["light.long"]!!.name)
    }

    @Test
    fun wearTabOnlyPolicyAndChildModeBlockLocksAndCameras() {
        val tabOnly = WearUserAccessPolicy(
            userId = "u-guest",
            displayName = "Roommate",
            enabled = true,
            allowedTabs = listOf("Family", "Calendar"),
        )
        val ents = mapOf(
            "lock.front_door" to WearEntity("lock.front_door", "locked"),
            "camera.porch" to WearEntity("camera.porch", "idle"),
            "light.kitchen" to WearEntity("light.kitchen", "on"),
            "person.jordan" to WearEntity("person.jordan", "home"),
        )
        val filtered = WearAccessControl.filterEntities(ents, mapOf("light.kitchen" to "kitchen"), tabOnly, isRestrictedChild = false)
        assertFalse("lock.front_door" in filtered)
        assertFalse("camera.porch" in filtered)
        assertFalse("light.kitchen" in filtered)
        assertTrue("person.jordan" in filtered)

        val childFiltered = WearAccessControl.filterEntities(ents, mapOf("light.kitchen" to "kitchen"), policy = null, isRestrictedChild = true)
        assertFalse("lock.front_door" in childFiltered)
        assertFalse("camera.porch" in childFiltered)
        assertTrue("light.kitchen" in childFiltered)
    }

    @Test
    fun wearAdultPolicyPermitsAllowedTabsWhileChildIsLockedDown() {
        val adultPolicy = WearUserAccessPolicy(
            userId = "u-adult",
            displayName = "Parent",
            enabled = true,
            allowedTabs = listOf("Energy", "Family"),
        )
        val adultState = com.houseconsole.wear.core.WearLiveState(
            currentUser = com.houseconsole.wear.core.WearHaUser("u-adult", "Parent", isAdmin = false, isOwner = false),
            activePolicy = adultPolicy,
            personRole = WearPersonRole.ADULT,
            policyReady = true,
        )
        assertFalse(adultState.isLockedDown)
        assertTrue(adultState.isRestricted)
        assertTrue(WearAccessControl.isTabAllowed("Energy", adultState.activePolicy))
        assertFalse(WearAccessControl.isTabAllowed("Security", adultState.activePolicy))

        val childState = com.houseconsole.wear.core.WearLiveState(
            currentUser = com.houseconsole.wear.core.WearHaUser("u-kid", "Kid", isAdmin = false, isOwner = false),
            activePolicy = null,
            personRole = WearPersonRole.CHILD,
            policyReady = true,
        )
        assertTrue(childState.forcedKidMode)
        assertTrue(childState.isLockedDown)

        val decodedCfg = json.decodeFromString<WearSharedEntityConfig>(
            """{"sharedTimers":[{"id":"t9","label":"Tea","endEpochMs":1765000200000,"durationSec":240}]}""",
        )
        assertEquals(1765000200000L, decodedCfg.sharedTimers.single().endEpochMs)

        // Schema v2 allowedSubViews fails closed even when allowedTabs is empty
        val v2LightsOnly = WearUserAccessPolicy(
            userId = "u-v2",
            enabled = true,
            allowedTabs = emptyList(),
            allowedSubViews = listOf("lights"),
            schemaVersion = 2,
        )
        assertTrue(WearAccessControl.isTabAllowed("Areas", v2LightsOnly))
        assertFalse(WearAccessControl.isTabAllowed("Energy", v2LightsOnly))
        assertFalse(WearAccessControl.isTabAllowed("Security", v2LightsOnly))
        assertFalse(WearAccessControl.isTabAllowed("Vehicles", v2LightsOnly))

        val overviewOnly = WearUserAccessPolicy(
            userId = "u-home",
            enabled = true,
            allowedTabs = listOf("Overview"),
        )
        val homeEnts = mapOf(
            "light.hall" to WearEntity("light.hall", "on"),
            "lock.front" to WearEntity("lock.front", "locked"),
            "switch.boiler" to WearEntity("switch.boiler", "off"),
        )
        val homeFiltered = WearAccessControl.filterEntities(
            homeEnts,
            mapOf("light.hall" to "hall", "switch.boiler" to "hall"),
            overviewOnly,
        )
        assertFalse("light.hall" in homeFiltered)
        assertFalse("lock.front" in homeFiltered)
        assertFalse("switch.boiler" in homeFiltered)
    }

    @Test
    fun wearFavoritesResolverHonorsPinsLockHoldAndRestrictions() {
        val liveAdmin = WearLiveState(
            currentUser = WearHaUser("u1", "Admin", isAdmin = true, isOwner = true),
            policyReady = true,
            visibleEntities = mapOf(
                "light.kitchen" to WearEntity("light.kitchen", "on"),
                "lock.front" to WearEntity("lock.front", "locked"),
                "climate.living" to WearEntity("climate.living", "cool"),
                "scene.movie" to WearEntity("scene.movie", "scening"),
                "switch.fan" to WearEntity("switch.fan", "off"),
            ),
        )
        val autoSlots = WearFavoritesResolver.resolveSlots(liveAdmin, emptyList())
        assertEquals(4, autoSlots.size)
        assertTrue(autoSlots.first { it.entityId == "lock.front" }.requiresHold)
        assertFalse(autoSlots.first { it.entityId == "light.kitchen" }.requiresHold)

        val pinned = WearFavoritesResolver.resolveSlots(
            liveAdmin,
            listOf(WearFavoritePin("switch.fan", "Ceiling Fan"), WearFavoritePin("scene.movie")),
        )
        assertEquals("Ceiling Fan", pinned[0].label)
        assertEquals("scene.movie", pinned[1].entityId)

        val restricted = liveAdmin.copy(
            currentUser = WearHaUser("u2", "Guest", isAdmin = false, isOwner = false),
            activePolicy = WearUserAccessPolicy(userId = "u2", enabled = true, allowedTabs = listOf("Areas")),
        )
        val guestSlots = WearFavoritesResolver.resolveSlots(restricted, listOf(WearFavoritePin("lock.front")))
        assertFalse(guestSlots.any { it.entityId == "lock.front" })

        val kid = liveAdmin.copy(
            currentUser = WearHaUser("u3", "Kid", isAdmin = false, isOwner = false),
            personRole = WearPersonRole.CHILD,
            policyReady = true,
        )
        assertTrue(WearFavoritesResolver.resolveSlots(kid, emptyList()).isEmpty())
    }
}
