package com.houseconsole.app.widget

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.ui.areaSummaries
import kotlinx.coroutines.launch

/**
 * Android Quick Settings Tiles (pull-down notification shade controls):
 *  - [OneButtonTileService]: Runs your live predicted One Button action in 1 tap.
 *  - [AllLightsOffTileService]: Shows how many room lights are on and turns them all off.
 *  - [BedtimeSweepTileService]: One-tap Lock Up & All Off from the shade.
 *
 * Security: All tiles require device unlock (`unlockAndRun`) when the screen is locked and
 * respect active per-user access policies, child mode, and Guest Mode.
 */
private fun TileService.runWhenUnlocked(block: () -> Unit) {
    if (isLocked) unlockAndRun(block) else block()
}

class OneButtonTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    private fun isTileRestricted(app: HouseApp?): Boolean =
        app == null ||
            com.houseconsole.app.ui.GuestModePrefs.load(this).active ||
            app.ha.isRestrictedOrChildSession()

    override fun onClick() {
        super.onClick()
        runWhenUnlocked {
            val app = applicationContext as? HouseApp ?: return@runWhenUnlocked
            if (isTileRestricted(app)) {
                refreshTile()
                return@runWhenUnlocked
            }
            qsTile?.apply {
                state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= 29) subtitle = "Running…"
                updateTile()
            }
            app.scope.launch {
                runCatching { app.assistant.runStoredOneButton() }
                refreshTile()
            }
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = applicationContext as? HouseApp
        if (app == null || isTileRestricted(app)) {
            tile.label = "One Button"
            if (Build.VERSION.SDK_INT >= 29) tile.subtitle = "Restricted"
            tile.state = Tile.STATE_UNAVAILABLE
            tile.updateTile()
            return
        }
        val lbl = runCatching { app.assistant.storedOneButtonLabel() }.getOrNull()
        tile.label = lbl?.take(22) ?: "One Button"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (lbl != null) "Tap to run" else "No habit yet"
        }
        tile.state = if (lbl != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}

class AllLightsOffTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        runWhenUnlocked {
            val app = applicationContext as? HouseApp ?: return@runWhenUnlocked
            if (com.houseconsole.app.ui.GuestModePrefs.load(this).active || app.ha.isRestrictedOrChildSession()) {
                refreshTile()
                return@runWhenUnlocked
            }
            val entities = app.ha.accessibleEntities()
            val areas = app.ha.accessibleAreas()
            val litIds = areaSummaries(entities, areas, app.ha.areaOf.value)
                .flatMap { it.lightIds }
                .distinct()
                .filter { entities[it]?.on == true }
            if (litIds.isNotEmpty()) {
                app.scope.launch {
                    runCatching { app.ha.callService("light", "turn_off", litIds) }
                    refreshTile()
                }
            }
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= 29) subtitle = "All off"
                updateTile()
            }
        }
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = (applicationContext as? HouseApp)?.takeUnless {
            com.houseconsole.app.ui.GuestModePrefs.load(this).active ||
                it.ha.isRestrictedOrChildSession()
        }
        val restricted = app == null
        val entities = app?.ha?.accessibleEntities() ?: emptyMap()
        val litCount = if (app != null) {
            areaSummaries(entities, app.ha.accessibleAreas(), app.ha.areaOf.value).sumOf { it.lightsOn }
        } else 0
        tile.label = "Lights Off"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (restricted) "Restricted" else if (litCount > 0) "$litCount on" else "All off"
        }
        tile.state = if (restricted) Tile.STATE_UNAVAILABLE else if (litCount > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}

class BedtimeSweepTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val app = applicationContext as? HouseApp
        val restricted = app == null ||
            com.houseconsole.app.ui.GuestModePrefs.load(this).active ||
            app.ha.isRestrictedOrChildSession()
        qsTile?.apply {
            label = "Bedtime"
            if (Build.VERSION.SDK_INT >= 29) subtitle = if (restricted) "Restricted" else "Lock up & all off"
            state = if (restricted) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        runWhenUnlocked {
            val app = applicationContext as? HouseApp ?: return@runWhenUnlocked
            if (com.houseconsole.app.ui.GuestModePrefs.load(this).active || app.ha.isRestrictedOrChildSession()) return@runWhenUnlocked
            qsTile?.apply {
                state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= 29) subtitle = "Locking up…"
                updateTile()
            }
            app.scope.launch {
                val entities = app.ha.accessibleEntities()
                val cfg = app.config.current
                var anyFailed = false
                val litIds = areaSummaries(entities, app.ha.accessibleAreas(), app.ha.areaOf.value)
                    .flatMap { it.lightIds }.distinct().filter { entities[it]?.on == true }
                if (litIds.isNotEmpty() && runCatching { app.ha.callService("light", "turn_off", litIds) }.isFailure) anyFailed = true
                val unlocked = entities.values.filter { it.domain == "lock" && !EntityResolver.isEvEntity(cfg, it.id) && it.state != "locked" }.map { it.id }
                if (unlocked.isNotEmpty() && runCatching { app.ha.callService("lock", "lock", unlocked) }.isFailure) anyFailed = true
                val openCovers = entities.values.filter { it.domain == "cover" && !EntityResolver.isEvEntity(cfg, it.id) && it.state in setOf("open", "opening") }.map { it.id }
                if (openCovers.isNotEmpty() && runCatching { app.ha.callService("cover", "close_cover", openCovers) }.isFailure) anyFailed = true
                qsTile?.apply {
                    state = Tile.STATE_INACTIVE
                    if (Build.VERSION.SDK_INT >= 29) {
                        subtitle = if (anyFailed) "Failed — check locks" else "Locked & off"
                    }
                    updateTile()
                }
            }
        }
    }
}
