package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.visibleTabsFor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserAccessControlTest {

    private fun entity(
        id: String,
        state: String = "on",
        name: String = id.substringAfter('.').replace('_', ' '),
        extra: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
    ) = Entity(
        id = id,
        state = state,
        attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(name)) + extra),
        lastChanged = 1_800_000_000.0,
    )

    @Test
    fun adminAlwaysBypassesAccessPolicies() {
        val policy = UserAccessPolicy(
            userId = "u_admin",
            displayName = "Parent",
            enabled = true,
            allowedTabs = listOf("Areas"),
            allowedAreaIds = listOf("bedroom_1"),
        )
        assertNull(
            UserAccessControl.resolveActivePolicy(
                userId = "u_admin",
                userName = "Parent",
                isAdmin = true,
                policies = listOf(policy),
            ),
        )
    }

    @Test
    fun enforcesChildTabsAreasAndPerAreaDeviceAllowlist() {
        val policy = UserAccessPolicy(
            userId = "u_maya",
            displayName = "Maya",
            enabled = true,
            allowedTabs = listOf("Areas", "Calendar", "Family"),
            allowedAreaIds = listOf("maya_room"),
            allowedEntitiesByArea = mapOf(
                "maya_room" to listOf("light.maya_lamp", "climate.maya_ac"),
            ),
        )

        val resolved = UserAccessControl.resolveActivePolicy(
            userId = "u_maya",
            userName = "Maya",
            isAdmin = false,
            policies = listOf(policy),
        )
        assertNotNull(resolved)

        // Navigation Spaces & hidden Overview (Areas + Calendar + Family -> Areas & Family Spaces)
        assertEquals(setOf(Tab.Areas, Tab.Family), UserAccessControl.allowedTabs(resolved))
        assertFalse(UserAccessControl.isTabAllowed(Tab.Overview, resolved))
        assertFalse(UserAccessControl.isTabAllowed(Tab.Energy, resolved))
        assertTrue(UserAccessControl.isTabAllowed(Tab.Areas, resolved))
        assertTrue(UserAccessControl.isSubViewAllowed("calendar", resolved))
        assertTrue(UserAccessControl.isTabAllowed(Tab.Family, resolved))
        assertEquals(Tab.Areas, UserAccessControl.fallbackTab(resolved))

        val disallowedTabs = Tab.entries.filterNot { UserAccessControl.isTabAllowed(it, resolved) }.toSet()
        val visibleNav = visibleTabsFor(emptyList(), disallowedTabs, allowHideOverview = true)
        assertEquals(setOf(Tab.Areas, Tab.Family), visibleNav.toSet())
        assertEquals(2, visibleNav.size)
        assertFalse(Tab.Overview in visibleNav)

        // Area filtering
        val areas = listOf(
            Area("maya_room", "Maya's Room", null),
            Area("sister_room", "Sister's Room", null),
            Area("living", "Living Room", null),
        )
        val filteredAreas = UserAccessControl.filterAreas(areas, resolved)
        assertEquals(listOf("maya_room"), filteredAreas.map { it.id })

        // Entity filtering: allowed devices in Maya's room vs blocked device in Maya's room vs sister's room vs house locks vs shared family/calendar
        val entities = listOf(
            entity("light.maya_lamp", "on", "Desk Lamp"),
            entity("climate.maya_ac", "cool", "Maya AC"),
            entity("switch.maya_heater", "off", "Heater Plug"),
            entity("light.sister_lamp", "on", "Sister Lamp"),
            entity("cover.sister_blind", "open", "Sister Blind"),
            entity("lock.front_door", "locked", "Front Door"),
            entity("camera.driveway", "idle", "Driveway Camera"),
            entity("person.parent", "home", "Parent", extra = mapOf("source" to JsonPrimitive("device_tracker.parent_phone"))),
            entity("zone.home", "1", "Home"),
            entity("calendar.family", "off", "Family Calendar"),
            entity("weather.forecast_home", "sunny", "Weather"),
            entity("device_tracker.parent_phone", "home", "Parent Phone"),
            entity("device_tracker.unifi_nas", "home", "UniFi NAS"),
            entity("sensor.house_console_phone_location", "stationary", "Phone Locator"),
            entity("sensor.outdoor_temp", "24", "Outdoor Temp"),
        ).associateBy { it.id }

        val areaOf = mapOf(
            "light.maya_lamp" to "maya_room",
            "climate.maya_ac" to "maya_room",
            "switch.maya_heater" to "maya_room",
            "light.sister_lamp" to "sister_room",
            "cover.sister_blind" to "sister_room",
        )

        val visible = UserAccessControl.filterEntities(entities, areaOf, resolved)
        assertTrue("light.maya_lamp" in visible)
        assertTrue("climate.maya_ac" in visible)
        assertFalse("switch.maya_heater" in visible) // excluded by per-area device allowlist
        assertFalse("light.sister_lamp" in visible)  // disallowed area
        assertFalse("cover.sister_blind" in visible) // disallowed area
        assertFalse("lock.front_door" in visible)    // unassigned controllable device blocked
        assertFalse("camera.driveway" in visible)    // unassigned camera blocked

        // Shared household data for Family / Calendar / Weather stays accessible
        assertTrue("person.parent" in visible)
        assertTrue("zone.home" in visible)
        assertTrue("calendar.family" in visible)
        assertTrue("weather.forecast_home" in visible)
        assertTrue("device_tracker.parent_phone" in visible)
        assertFalse("device_tracker.unifi_nas" in visible)
        assertTrue("sensor.house_console_phone_location" in visible)
        assertTrue("sensor.outdoor_temp" in visible)

        assertEquals("3 tabs · 1 area · 2 devices", UserAccessControl.summarize(resolved))
    }

    @Test
    fun roomOnlyWithoutDeviceAllowlistAllowsAllDevicesInThatRoom() {
        val policy = UserAccessPolicy(
            userId = "u_kid",
            displayName = "Kid",
            enabled = true,
            allowedAreaIds = listOf("kid_room"),
        )
        val entities = mapOf(
            "light.kid_ceiling" to entity("light.kid_ceiling"),
            "switch.kid_fan" to entity("switch.kid_fan"),
            "light.office" to entity("light.office"),
        )
        val areaOf = mapOf(
            "light.kid_ceiling" to "kid_room",
            "switch.kid_fan" to "kid_room",
            "light.office" to "office",
        )
        val visible = UserAccessControl.filterEntities(entities, areaOf, policy)
        assertEquals(setOf("light.kid_ceiling", "switch.kid_fan"), visible.keys)
        assertEquals("All tabs · 1 area", UserAccessControl.summarize(policy))
    }

    @Test
    fun disabledPolicyAndAccountDiscoveryWorkCleanly() {
        val disabled = UserAccessPolicy(
            userId = "u_maya",
            displayName = "Maya",
            enabled = false,
            allowedTabs = listOf("Areas"),
        )
        assertNull(UserAccessControl.resolveActivePolicy("u_maya", "Maya", false, listOf(disabled)))
        assertEquals("Full access", UserAccessControl.summarize(disabled))

        val accounts = UserAccessControl.discoverAccounts(
            haAccounts = listOf(
                HaSocket.HaAccount(id = "u_admin", name = "Admin", isAdmin = true, isOwner = true, isActive = true),
                HaSocket.HaAccount(id = "u_maya", name = "Maya", isAdmin = false, isOwner = false, isActive = true),
                HaSocket.HaAccount(id = "u_inactive", name = "Old", isAdmin = false, isOwner = false, isActive = false),
            ),
            entities = mapOf(
                "person.maya" to entity("person.maya", "home", "Maya", mapOf("user_id" to JsonPrimitive("u_maya"))),
                "person.guest" to entity("person.guest", "away", "Guest", mapOf("user_id" to JsonPrimitive("u_guest"))),
            ),
            existingPolicies = listOf(disabled),
        )
        // Inactive accounts excluded; non-admins sorted first, then admins
        assertEquals(listOf("u_guest", "u_maya", "u_admin"), accounts.map { it.userId })
        assertEquals("Maya", accounts.first { it.userId == "u_maya" }.personName)
    }

    @Test
    fun haLabelsControlAdultChildRoleAndLocationPauseWithoutLocalBypass() {
        val labelReg = listOf(
            JsonObject(mapOf("label_id" to JsonPrimitive("lbl_adult"), "name" to JsonPrimitive("Adult"))),
            JsonObject(mapOf("label_id" to JsonPrimitive("lbl_child"), "name" to JsonPrimitive("Child"))),
        )
        // Compact list_for_display payload (accessible to non-admin HA accounts!)
        val displayEnts = listOf(
            JsonObject(
                mapOf(
                    "ei" to JsonPrimitive("person.partner"),
                    "lb" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("lbl_adult"))),
                ),
            ),
            JsonObject(
                mapOf(
                    "ei" to JsonPrimitive("person.maya"),
                    "lb" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("lbl_child"))),
                ),
            ),
            JsonObject(
                mapOf(
                    "ei" to JsonPrimitive("device_tracker.dad_phone"),
                    "lb" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("parent"))),
                ),
            ),
        )
        val labelsOf = HaSocket.resolveEntityLabels(labelReg, emptyList(), displayEnts)
        assertTrue("adult" in labelsOf["person.partner"].orEmpty())
        assertTrue("child" in labelsOf["person.maya"].orEmpty())

        val entities = mapOf(
            "person.partner" to entity("person.partner", "home", "Partner"),
            "person.maya" to entity("person.maya", "home", "Maya"),
            "person.dad" to entity("person.dad", "home", "Dad", mapOf("source" to JsonPrimitive("device_tracker.dad_phone"))),
            "person.untagged" to entity("person.untagged", "home", "Untagged"),
        )

        val partnerRole = UserAccessControl.resolvePersonRole("person.partner", labelsOf, entities)
        val mayaRole = UserAccessControl.resolvePersonRole("person.maya", labelsOf, entities)
        val dadRole = UserAccessControl.resolvePersonRole("person.dad", labelsOf, entities)
        val untaggedRole = UserAccessControl.resolvePersonRole("person.untagged", labelsOf, entities)

        assertEquals(PersonRole.ADULT, partnerRole)
        assertEquals(PersonRole.CHILD, mayaRole)
        assertEquals(PersonRole.ADULT, dadRole) // inherited from linked source tracker label
        assertEquals(PersonRole.UNSPECIFIED, untaggedRole)

        // Non-admin tagged 'adult' -> allowed to pause; non-admin tagged 'child' -> blocked + forced Kid Mode
        assertTrue(UserAccessControl.canPauseLocation(isAdmin = false, personRole = partnerRole))
        assertFalse(UserAccessControl.canPauseLocation(isAdmin = false, personRole = mayaRole))
        assertFalse(UserAccessControl.canPauseLocation(isAdmin = true, personRole = mayaRole)) // 'child' label wins even over admin
        assertTrue(UserAccessControl.isForcedKidMode(mayaRole))
        assertFalse(UserAccessControl.isForcedKidMode(partnerRole))

        // Untagged non-admin partner -> allowed to pause; only 'child'-tagged accounts are blocked
        assertTrue(UserAccessControl.canPauseLocation(isAdmin = false, personRole = untaggedRole))
        assertTrue(UserAccessControl.canPauseLocation(isAdmin = true, personRole = untaggedRole))
    }

    @Test
    fun tabOnlyPolicyBlocksUnrelatedControllableDevicesAndLocks() {
        val tabOnly = UserAccessPolicy(
            userId = "u_roommate",
            displayName = "Roommate",
            enabled = true,
            allowedTabs = listOf("Family", "Calendar"),
        )
        val entities = mapOf(
            "lock.front_door" to entity("lock.front_door", "locked", "Front Door"),
            "camera.driveway" to entity("camera.driveway", "idle", "Driveway"),
            "light.kitchen" to entity("light.kitchen", "on", "Kitchen Light"),
            "sensor.solar_power" to entity("sensor.solar_power", "4200", "Solar Power", mapOf("device_class" to JsonPrimitive("power"))),
            "person.jordan" to entity("person.jordan", "home", "Jordan"),
            "calendar.family" to entity("calendar.family", "off", "Calendar"),
        )
        val areaOf = mapOf("light.kitchen" to "kitchen", "lock.front_door" to "entry")
        val visible = UserAccessControl.filterEntities(entities, areaOf, tabOnly)
        assertFalse("lock.front_door" in visible)
        assertFalse("camera.driveway" in visible)
        assertFalse("light.kitchen" in visible)
        assertFalse("sensor.solar_power" in visible)
        assertTrue("person.jordan" in visible)
        assertTrue("calendar.family" in visible)
    }

    @Test
    fun legacySpaceMigrationNeverEscalatesOrFailsOpen() {
        val lightsOnly = UserAccessPolicy(
            userId = "u_lights",
            enabled = true,
            allowedTabs = listOf("Lights"),
        )
        assertEquals(setOf(Tab.Areas), UserAccessControl.allowedTabs(lightsOnly))
        assertEquals(setOf("lights"), UserAccessControl.allowedSubViews(lightsOnly))
        assertFalse(UserAccessControl.isSubViewAllowed("covers", lightsOnly))
        val ents = mapOf(
            "light.hall" to entity("light.hall"),
            "cover.garage" to entity("cover.garage", "closed", "Garage", mapOf("device_class" to JsonPrimitive("garage"))),
            "lock.front" to entity("lock.front", "locked"),
            "camera.porch" to entity("camera.porch", "idle"),
        )
        val filteredLights = UserAccessControl.filterEntities(ents, emptyMap(), lightsOnly)
        assertTrue("light.hall" in filteredLights)
        assertFalse("cover.garage" in filteredLights)
        assertFalse("lock.front" in filteredLights)
        assertFalse("camera.porch" in filteredLights)

        val netOnly = UserAccessPolicy(
            userId = "u_net",
            enabled = true,
            allowedTabs = listOf("Network"),
        )
        assertEquals(setOf(Tab.Security), UserAccessControl.allowedTabs(netOnly))
        assertEquals(setOf("network"), UserAccessControl.allowedSubViews(netOnly))
        val filteredNet = UserAccessControl.filterEntities(ents, emptyMap(), netOnly)
        assertFalse("lock.front" in filteredNet)
        assertFalse("camera.porch" in filteredNet)

        val unknown = UserAccessPolicy(
            userId = "u_unknown",
            enabled = true,
            allowedTabs = listOf("FutureSpace99"),
        )
        assertEquals(setOf(Tab.Overview), UserAccessControl.allowedTabs(unknown))
        assertEquals(emptySet<String>(), UserAccessControl.allowedSubViews(unknown))
        assertTrue(UserAccessControl.filterEntities(ents, emptyMap(), unknown).isEmpty())

        // Overview / Home-only grant must NOT escalate to locks, cameras, EVs, or wildcard controllable domains
        Endpoints.setTestConfig(AppConfig(entities = EntityConfig(evPrefix = "tesla")))
        try {
            val overviewOnly = UserAccessPolicy(
                userId = "u_overview",
                enabled = true,
                allowedTabs = listOf("Overview"),
            )
            val homeEnts = mapOf(
                "light.hall" to entity("light.hall"),
                "switch.boiler" to entity("switch.boiler"),
                "lock.front" to entity("lock.front", "locked"),
                "camera.porch" to entity("camera.porch", "idle"),
                "lock.tesla_door" to entity("lock.tesla_door", "locked"),
            )
            val filteredOverview = UserAccessControl.filterEntities(homeEnts, mapOf("light.hall" to "hall", "switch.boiler" to "hall"), overviewOnly)
            assertFalse("light.hall" in filteredOverview)
            assertFalse("switch.boiler" in filteredOverview)
            assertFalse("lock.front" in filteredOverview)
            assertFalse("camera.porch" in filteredOverview)
            assertFalse("lock.tesla_door" in filteredOverview)

            // Rooms-only grant must NOT escalate to locks, cameras, switches, or EVs
            val roomsOnly = UserAccessPolicy(
                userId = "u_rooms",
                enabled = true,
                allowedTabs = listOf("Rooms"),
            )
            val filteredRooms = UserAccessControl.filterEntities(
                homeEnts,
                mapOf("light.hall" to "hall", "switch.boiler" to "hall", "lock.front" to "hall", "lock.tesla_door" to "garage"),
                roomsOnly,
            )
            assertTrue("light.hall" in filteredRooms)
            assertFalse("switch.boiler" in filteredRooms)
            assertFalse("lock.front" in filteredRooms)
            assertFalse("lock.tesla_door" in filteredRooms)

            val climateOnly = UserAccessPolicy(
                userId = "u_climate",
                enabled = true,
                allowedTabs = listOf("Climate"),
            )
            assertEquals(setOf(Tab.Areas), UserAccessControl.allowedTabs(climateOnly))
            assertEquals(setOf("climate"), UserAccessControl.allowedSubViews(climateOnly))
            assertFalse(UserAccessControl.isSubViewAllowed("lights", climateOnly))
            assertFalse(UserAccessControl.isSubViewAllowed("covers", climateOnly))
            assertFalse(UserAccessControl.isSubViewAllowed("weather", climateOnly))

            val weatherOnly = UserAccessPolicy(
                userId = "u_weather",
                enabled = true,
                allowedTabs = listOf("Weather"),
            )
            assertEquals(setOf(Tab.Weather), UserAccessControl.allowedTabs(weatherOnly))
            assertEquals(setOf("weather"), UserAccessControl.allowedSubViews(weatherOnly))

            val carsOnly = UserAccessPolicy(
                userId = "u_cars",
                enabled = true,
                allowedTabs = listOf("Cars"),
            )
            assertEquals(setOf(Tab.Cars), UserAccessControl.allowedTabs(carsOnly))
            assertEquals(setOf("cars"), UserAccessControl.allowedSubViews(carsOnly))

            val energyOnly = UserAccessPolicy(
                userId = "u_energy",
                enabled = true,
                allowedTabs = listOf("Energy"),
            )
            assertEquals(setOf(Tab.Energy), UserAccessControl.allowedTabs(energyOnly))
            assertFalse(Tab.Cars in UserAccessControl.allowedTabs(energyOnly))

            val preUpgradeEnergyBoth = UserAccessPolicy(
                userId = "u_v2_en_both",
                enabled = true,
                allowedTabs = listOf("Energy"),
                allowedSubViews = listOf("energy", "cars"),
                schemaVersion = 2,
            )
            assertEquals(setOf(Tab.Energy, Tab.Cars), UserAccessControl.allowedTabs(preUpgradeEnergyBoth))
        } finally {
            Endpoints.setTestConfig(null)
        }
    }
}
