package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoleAccessControlTest {

    @Test
    fun schemaV2AndOverviewNeverEscalateAcrossDevices() {
        val overviewOnly = AccessPolicyRule(
            userId = "u_home",
            enabled = true,
            allowedTabs = listOf("Overview"),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "lock.front", domain = "lock", areaId = "hall"),
                overviewOnly,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "camera.porch", domain = "camera", areaId = "hall"),
                overviewOnly,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "switch.boiler", domain = "switch", areaId = "hall"),
                overviewOnly,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "lock.ev_doors", domain = "lock", areaId = "garage", isEv = true),
                AccessPolicyRule(userId = "u_rooms", enabled = true, allowedTabs = listOf("Rooms")),
            ),
        )

        val v2LightsOnly = AccessPolicyRule(
            userId = "u_v2",
            enabled = true,
            allowedTabs = emptyList(),
            allowedSubViews = listOf(SpaceMigration.SUBVIEW_LIGHTS),
            schemaVersion = 2,
        )
        assertEquals(setOf(SpaceMigration.SUBVIEW_LIGHTS), RoleAccessControl.allowedSubViews(v2LightsOnly))
        assertTrue(RoleAccessControl.isTabOrRouteAllowed("Areas", v2LightsOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("Security", v2LightsOnly))
        assertTrue(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "light.kitchen", domain = "light", areaId = "kitchen"),
                v2LightsOnly,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "cover.garage", domain = "cover", areaId = "garage"),
                v2LightsOnly,
            ),
        )

        val expired = RoleAccessControl.resolveActivePolicy(
            userId = "u_guest",
            userName = "Guest",
            isAdmin = false,
            policies = listOf(
                AccessPolicyRule(userId = "u_guest", enabled = true, allowedTabs = listOf("Lights"), expiresAtMs = 1_000L),
            ),
            nowMs = 2_000L,
        )
        assertNotNull(expired)
        assertTrue(RoleAccessControl.isExpiredPolicy(expired, nowMs = 2_000L))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("Areas", expired))
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "light.kitchen", domain = "light", areaId = "kitchen"),
                expired,
            ),
        )

        val climateOnly = AccessPolicyRule(
            userId = "u_clim",
            enabled = true,
            allowedTabs = listOf("Climate"),
        )
        assertEquals(setOf(SpaceMigration.SPACE_ROOMS), RoleAccessControl.allowedSpaces(climateOnly))
        assertEquals(setOf(SpaceMigration.SUBVIEW_CLIMATE), RoleAccessControl.allowedSubViews(climateOnly))
        assertTrue(RoleAccessControl.isTabOrRouteAllowed("Areas", climateOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("lights", climateOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("covers", climateOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("weather", climateOnly))

        val weatherOnly = AccessPolicyRule(
            userId = "u_wx",
            enabled = true,
            allowedTabs = listOf("Weather"),
        )
        assertEquals(setOf(SpaceMigration.SPACE_WEATHER), RoleAccessControl.allowedSpaces(weatherOnly))
        assertEquals(setOf(SpaceMigration.SUBVIEW_WEATHER), RoleAccessControl.allowedSubViews(weatherOnly))

        val preUpgradeV2Both = AccessPolicyRule(
            userId = "u_v2_both",
            enabled = true,
            allowedTabs = listOf("Climate"),
            allowedSubViews = listOf(SpaceMigration.SUBVIEW_CLIMATE, SpaceMigration.SUBVIEW_WEATHER),
            schemaVersion = 2,
        )
        assertEquals(setOf(SpaceMigration.SUBVIEW_CLIMATE, SpaceMigration.SUBVIEW_WEATHER), RoleAccessControl.allowedSubViews(preUpgradeV2Both))
        assertEquals(setOf(SpaceMigration.SPACE_ROOMS, SpaceMigration.SPACE_WEATHER), RoleAccessControl.allowedSpaces(preUpgradeV2Both))

        val preUpgradeV2Weather = AccessPolicyRule(
            userId = "u_v2_wx",
            enabled = true,
            allowedTabs = listOf("Climate"),
            allowedSubViews = listOf(SpaceMigration.SUBVIEW_WEATHER),
            schemaVersion = 2,
        )
        assertEquals(setOf(SpaceMigration.SUBVIEW_WEATHER), RoleAccessControl.allowedSubViews(preUpgradeV2Weather))
        assertEquals(setOf(SpaceMigration.SPACE_WEATHER), RoleAccessControl.allowedSpaces(preUpgradeV2Weather))

        val carsOnly = AccessPolicyRule(
            userId = "u_cars",
            enabled = true,
            allowedTabs = listOf("Cars"),
        )
        assertEquals(setOf(SpaceMigration.SPACE_CARS), RoleAccessControl.allowedSpaces(carsOnly))
        assertEquals(setOf(SpaceMigration.SUBVIEW_CARS), RoleAccessControl.allowedSubViews(carsOnly))
        assertTrue(RoleAccessControl.isTabOrRouteAllowed("Cars", carsOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("Energy", carsOnly))

        val energyOnly = AccessPolicyRule(
            userId = "u_energy",
            enabled = true,
            allowedTabs = listOf("Energy"),
        )
        assertEquals(setOf(SpaceMigration.SPACE_ENERGY), RoleAccessControl.allowedSpaces(energyOnly))
        assertEquals(setOf(SpaceMigration.SUBVIEW_ENERGY), RoleAccessControl.allowedSubViews(energyOnly))
        assertFalse(RoleAccessControl.isTabOrRouteAllowed("Cars", energyOnly))

        val preUpgradeEnergyBoth = AccessPolicyRule(
            userId = "u_v2_en_both",
            enabled = true,
            allowedTabs = listOf("Energy"),
            allowedSubViews = listOf(SpaceMigration.SUBVIEW_ENERGY, SpaceMigration.SUBVIEW_CARS),
            schemaVersion = 2,
        )
        assertEquals(setOf(SpaceMigration.SUBVIEW_ENERGY, SpaceMigration.SUBVIEW_CARS), RoleAccessControl.allowedSubViews(preUpgradeEnergyBoth))
        assertEquals(setOf(SpaceMigration.SPACE_ENERGY, SpaceMigration.SPACE_CARS), RoleAccessControl.allowedSpaces(preUpgradeEnergyBoth))

        val preUpgradeEnergyCarsOnly = AccessPolicyRule(
            userId = "u_v2_en_cars",
            enabled = true,
            allowedTabs = listOf("Energy"),
            allowedSubViews = listOf(SpaceMigration.SUBVIEW_CARS),
            schemaVersion = 2,
        )
        assertEquals(setOf(SpaceMigration.SUBVIEW_CARS), RoleAccessControl.allowedSubViews(preUpgradeEnergyCarsOnly))
        assertEquals(setOf(SpaceMigration.SPACE_CARS), RoleAccessControl.allowedSpaces(preUpgradeEnergyCarsOnly))

        // Unassigned EV security entities must require BOTH Security and Cars (never bypass security check).
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "lock.ev_doors", domain = "lock", areaId = null, isEv = true),
                carsOnly,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "camera.ev_dashcam", domain = "camera", areaId = null, isEv = true),
                carsOnly,
            ),
        )
        val carsAndSecurity = AccessPolicyRule(
            userId = "u_cars_sec",
            enabled = true,
            allowedTabs = listOf("Cars", "Security"),
        )
        assertTrue(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "lock.ev_doors", domain = "lock", areaId = null, isEv = true),
                carsAndSecurity,
            ),
        )
        assertFalse(
            RoleAccessControl.isEntityAllowed(
                AccessEntityInfo(id = "camera.ev_dashcam", domain = "camera", areaId = null, isEv = true),
                carsAndSecurity,
                isRestrictedChild = true,
            ),
        )
    }
}
