package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ClimateIntelligence
import com.houseconsole.app.core.ClimateOverride
import com.houseconsole.app.core.ClimateOverrideScheduler
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.SharedHomeConfig
import com.houseconsole.app.ha.CommandReceipt
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.ui.RECEIPT_TRAY_AUTO_HIDE_MS
import com.houseconsole.app.ui.shouldShowReceiptTray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoOffAndLocalNetworkFixTest {

    @Test
    fun withSharedHomeConfig_preservesActiveLocalOverridesAndDropsExpired() {
        val nowMs = System.currentTimeMillis()
        val localActive = ClimateOverride(
            entityId = "climate.living_room",
            zoneName = "Living Room",
            kind = ClimateIntelligence.KIND_AUTO_OFF,
            label = "Auto-Off",
            targetMode = "cool",
            restoreMode = "off",
            startedAtMs = nowMs - 60_000L,
            untilMs = nowMs + 3_600_000L,
        )
        val localNewer = ClimateOverride(
            entityId = "climate.bedroom",
            zoneName = "Bedroom",
            kind = ClimateIntelligence.KIND_AUTO_OFF,
            label = "Auto-Off",
            targetMode = "cool",
            restoreMode = "off",
            startedAtMs = nowMs - 10_000L,
            untilMs = nowMs + 7_200_000L,
        )
        val localExpired = ClimateOverride(
            entityId = "climate.office",
            zoneName = "Office",
            kind = ClimateIntelligence.KIND_AUTO_OFF,
            label = "Auto-Off",
            targetMode = "cool",
            restoreMode = "off",
            startedAtMs = nowMs - 4_000_000L,
            untilMs = nowMs - 1_000L,
        )
        val remoteOlder = localNewer.copy(
            startedAtMs = nowMs - 300_000L,
            untilMs = nowMs + 1_800_000L,
        )
        val remoteOnly = ClimateOverride(
            entityId = "climate.kitchen",
            zoneName = "Kitchen",
            kind = ClimateIntelligence.KIND_ECO,
            label = "Eco",
            targetMode = "cool",
            restoreMode = "off",
            startedAtMs = nowMs - 30_000L,
            untilMs = nowMs + 3_600_000L,
        )

        val current = AppConfig(
            entities = EntityConfig(climateOverrides = listOf(localActive, localNewer, localExpired)),
        )
        val shared = SharedHomeConfig(
            version = 1,
            updatedAt = nowMs,
            homeName = "Oakridge House",
            entities = EntityConfig(climateOverrides = listOf(remoteOlder, remoteOnly)),
        )

        val merged = current.withSharedHomeConfig(shared).entities.climateOverrides.associateBy { it.entityId }
        assertEquals(3, merged.size)
        assertEquals(localActive.untilMs, merged["climate.living_room"]?.untilMs)
        assertEquals(localNewer.untilMs, merged["climate.bedroom"]?.untilMs)
        assertEquals(remoteOnly.untilMs, merged["climate.kitchen"]?.untilMs)
        assertFalse(merged.containsKey("climate.office"))
    }

    @Test
    fun mergeActiveOverrides_keepsRemoteWhenRemoteIsNewer() {
        val nowMs = 1_000_000_000L
        val localOlder = ClimateOverride(
            entityId = "climate.lounge",
            zoneName = "Lounge",
            kind = ClimateIntelligence.KIND_AUTO_OFF,
            startedAtMs = nowMs - 120_000L,
            untilMs = nowMs + 1_800_000L,
        )
        val remoteNewer = localOlder.copy(
            startedAtMs = nowMs - 30_000L,
            untilMs = nowMs + 3_600_000L,
        )
        val merged = ClimateOverrideScheduler.mergeActiveOverrides(listOf(localOlder), listOf(remoteNewer), nowMs)
        assertEquals(1, merged.size)
        assertEquals(remoteNewer.untilMs, merged.first().untilMs)
    }

    @Test
    fun localNetworkPermissionHelper_usesApi37PermissionAndAllowsLegacySdk() {
        assertEquals("android.permission.ACCESS_LOCAL_NETWORK", Endpoints.PERMISSION_ACCESS_LOCAL_NETWORK)
        // On JVM unit tests Build.VERSION.SDK_INT is 0 (< 37) so legacy behavior returns true.
        assertTrue(Endpoints.hasLocalNetworkPermission(null))
    }

    @Test
    fun shouldShowReceiptTray_autoHidesConfirmedOnlyAfterTimeout() {
        val nowMs = 100_000L
        val freshConfirmed = CommandReceipt(
            id = "1",
            entityId = "light.hall",
            domain = "light",
            service = "turn_on",
            label = "Hall light",
            status = ReceiptStatus.CONFIRMED,
            timestampMs = nowMs - 2_000L,
        )
        val oldConfirmed = freshConfirmed.copy(id = "2", timestampMs = nowMs - RECEIPT_TRAY_AUTO_HIDE_MS)
        val oldWaiting = oldConfirmed.copy(id = "3", status = ReceiptStatus.WAITING)
        val oldFailed = oldConfirmed.copy(id = "4", status = ReceiptStatus.FAILED)

        assertFalse(shouldShowReceiptTray(emptyList(), expanded = false, nowMs = nowMs))
        assertTrue(shouldShowReceiptTray(listOf(freshConfirmed), expanded = false, nowMs = nowMs))
        assertFalse(shouldShowReceiptTray(listOf(oldConfirmed), expanded = false, nowMs = nowMs))
        assertTrue(shouldShowReceiptTray(listOf(oldConfirmed), expanded = true, nowMs = nowMs))
        assertTrue(shouldShowReceiptTray(listOf(oldWaiting), expanded = false, nowMs = nowMs))
        assertTrue(shouldShowReceiptTray(listOf(oldFailed), expanded = false, nowMs = nowMs))
    }
}
