package com.houseconsole.wear.surfaces

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders
import androidx.wear.protolayout.DeviceParametersBuilders
import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.StateBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.ChipColors
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.houseconsole.wear.WearHouseApp
import com.houseconsole.wear.WearMainActivity
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.wearApp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Interactive Wear OS Quick Hub Tile showing live indoor temperature, home battery/lights,
 * lock/energy status, 1-tap `Lights Off` and `Bedtime` sweeps, and deep links into rooms/energy.
 */
class HouseQuickTileService : TileService() {

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        val app = applicationContext.wearApp
        val clickId = requestParams.currentState.lastClickableId
        val live = app.ha.state.value
        val snap = app.store.currentGlance
        val favPins = com.houseconsole.wear.core.WearFavoritesStore.loadPins(this)
        val favSlots = if (!live.isLockedDown && !snap.isRestricted) {
            com.houseconsole.wear.core.WearFavoritesResolver.resolveSlots(live, favPins)
        } else emptyList()
        val favId = if (clickId.startsWith(ACT_FAV_PREFIX)) clickId.removePrefix(ACT_FAV_PREFIX) else null
        val matchFav = favId?.let { id -> favSlots.firstOrNull { it.entityId == id } }
        return CallbackToFutureAdapter.getFuture { completer ->
            if (clickId == ACT_LIGHTS_OFF || clickId == ACT_BEDTIME || (matchFav != null && !matchFav.requiresHold)) {
                app.scope.launch {
                    val statusMsg = if (matchFav != null) executeFavoriteAction(app, matchFav) else executeTileAction(app, clickId)
                    completer.set(buildTile(app, requestParams.deviceConfiguration, feedback = statusMsg))
                }
            } else {
                completer.set(buildTile(app, requestParams.deviceConfiguration, feedback = null))
            }
            "house_quick_tile_$clickId"
        }
    }

    private suspend fun executeFavoriteAction(app: WearHouseApp, fav: com.houseconsole.wear.core.ResolvedWearFavorite): String {
        val (domain, svc) = when (fav.kind) {
            com.houseconsole.wear.core.FavoriteKind.LIGHT -> "light" to "toggle"
            com.houseconsole.wear.core.FavoriteKind.SWITCH -> "switch" to "toggle"
            com.houseconsole.wear.core.FavoriteKind.SCENE -> "scene" to "turn_on"
            com.houseconsole.wear.core.FavoriteKind.CLIMATE -> "climate" to "toggle"
            com.houseconsole.wear.core.FavoriteKind.LOCK -> return "Open watch to unlock"
            com.houseconsole.wear.core.FavoriteKind.COVER -> return "Open watch to move"
        }
        val res = app.ha.callServiceOrRest(domain, svc, listOf(fav.entityId))
        return if (res.isSuccess) "${fav.label} ✓" else "Offline — open app"
    }

    private suspend fun executeTileAction(app: WearHouseApp, actionId: String): String {
        val live = app.ha.state.value
        val snap = app.store.currentGlance
        if (live.isLockedDown || snap.isRestricted) return "Restricted mode"
        if (!app.store.hasCredentials()) return "Open watch app"

        val rooms = WearDomainResolver.rooms(live.visibleAreas, live.visibleEntities, live.areaOf, live.sharedConfig.entities)
        val litIds = rooms.flatMap { it.lights }.filter { it.isOn }.map { it.id }.distinct()
        return when (actionId) {
            ACT_LIGHTS_OFF -> {
                if (litIds.isEmpty()) "Lights already off"
                else {
                    val res = app.ha.callServiceOrRest("light", "turn_off", litIds)
                    if (res.isSuccess) "Turned off ${litIds.size} lights ✓" else "Offline — open app"
                }
            }
            ACT_BEDTIME -> {
                var ok = true
                if (litIds.isNotEmpty()) {
                    ok = app.ha.callServiceOrRest("light", "turn_off", litIds).isSuccess
                }
                val sec = WearDomainResolver.security(live.visibleEntities, live.sharedConfig.entities)
                val unlocked = sec.locks.filter { it.state != "locked" }.map { it.id }
                if (unlocked.isNotEmpty()) {
                    ok = app.ha.callServiceOrRest("lock", "lock", unlocked).isSuccess && ok
                }
                if (ok) "Bedtime sweep ✓" else "Partial — check app"
            }
            else -> ""
        }
    }

    private fun buildTile(
        app: WearHouseApp,
        deviceParams: DeviceParametersBuilders.DeviceParameters,
        feedback: String?,
    ): TileBuilders.Tile {
        val live = app.ha.state.value
        val snap = app.store.currentGlance

        val tempText = snap.indoorTempC?.let { "${it.roundToInt()}°" }
            ?: snap.weatherTempC?.let { "${it.roundToInt()}°" }
            ?: "—"
        val lightsText = if (snap.lightsTotal > 0) "${snap.lightsOn} lit" else "Home"
        val lockText = when (snap.primaryLockLocked) {
            true -> "Locked"
            false -> "Unlocked"
            null -> lightsText
        }

        fun routeClickable(id: String, route: String?): ModifiersBuilders.Clickable {
            val activityBuilder = ActionBuilders.AndroidActivity.Builder()
                .setPackageName(packageName)
                .setClassName(WearMainActivity::class.java.name)
            if (!route.isNullOrBlank()) {
                activityBuilder.addKeyToExtraMapping(
                    WearMainActivity.EXTRA_ROUTE,
                    ActionBuilders.stringExtra(route),
                )
            }
            return ModifiersBuilders.Clickable.Builder()
                .setId(id)
                .setOnClick(ActionBuilders.LaunchAction.Builder().setAndroidActivity(activityBuilder.build()).build())
                .build()
        }

        fun actionClickable(id: String): ModifiersBuilders.Clickable =
            ModifiersBuilders.Clickable.Builder()
                .setId(id)
                .setOnClick(ActionBuilders.LoadAction.Builder().build())
                .build()

        val metricRow = LayoutElementBuilders.Row.Builder()
            .setWidth(DimensionBuilders.expand())
            .addContent(
                metricPill(
                    label = "TEMP",
                    value = tempText,
                    accentArgb = 0xFF4CC9F0.toInt(),
                    clickable = routeClickable("open_rooms", "rooms"),
                ),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder()
                    .setWidth(DimensionBuilders.dp(6f))
                    .build(),
            )
            .addContent(
                metricPill(
                    label = if (snap.batterySoc != null) "BATTERY" else "LIGHTS",
                    value = snap.batterySoc?.let { "${it.roundToInt()}%" } ?: "${snap.lightsOn}",
                    accentArgb = if (snap.freePower) 0xFF38D39F.toInt() else 0xFFF2B84B.toInt(),
                    clickable = routeClickable("open_energy", if (snap.batterySoc != null) "energy" else "rooms"),
                ),
            )
            .build()

        val actionsRow = LayoutElementBuilders.Row.Builder()
            .setWidth(DimensionBuilders.expand())
            .addContent(
                actionPill(
                    label = "Lights Off",
                    accentArgb = 0xFFF2B84B.toInt(),
                    clickable = if (live.isLockedDown || snap.isRestricted) routeClickable("open_home_restricted", null) else actionClickable(ACT_LIGHTS_OFF),
                ),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder()
                    .setWidth(DimensionBuilders.dp(6f))
                    .build(),
            )
            .addContent(
                actionPill(
                    label = "Bedtime",
                    accentArgb = 0xFF818CF8.toInt(),
                    clickable = if (live.isLockedDown || snap.isRestricted) routeClickable("open_home_restricted_2", null) else actionClickable(ACT_BEDTIME),
                ),
            )
            .build()

        val favPins = com.houseconsole.wear.core.WearFavoritesStore.loadPins(this)
        val resolvedFavs = if (!live.isLockedDown && !snap.isRestricted && favPins.isNotEmpty()) {
            com.houseconsole.wear.core.WearFavoritesResolver.resolveSlots(live, favPins)
        } else emptyList()

        val statusLine = feedback ?: "$lockText · $lightsText"
        val bodyColumn = if (resolvedFavs.size >= 2) {
            val top = resolvedFavs.take(2)
            val bot = resolvedFavs.drop(2).take(2)
            fun favBtn(f: com.houseconsole.wear.core.ResolvedWearFavorite) = actionPill(
                label = f.label.take(11),
                accentArgb = if (f.isActive) 0xFF38D39F.toInt() else 0xFF4CC9F0.toInt(),
                clickable = if (f.requiresHold) routeClickable("fav_open_${f.slotIndex}", null) else actionClickable("$ACT_FAV_PREFIX${f.entityId}"),
            )
            LayoutElementBuilders.Column.Builder()
                .setWidth(DimensionBuilders.expand())
                .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                .addContent(
                    LayoutElementBuilders.Row.Builder().setWidth(DimensionBuilders.expand())
                        .addContent(favBtn(top[0]))
                        .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.dp(6f)).build())
                        .addContent(favBtn(top[1]))
                        .build(),
                )
                .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(6f)).build())
                .apply {
                    if (bot.isNotEmpty()) {
                        addContent(
                            LayoutElementBuilders.Row.Builder().setWidth(DimensionBuilders.expand())
                                .addContent(favBtn(bot[0]))
                                .apply {
                                    if (bot.size > 1) {
                                        addContent(LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.dp(6f)).build())
                                        addContent(favBtn(bot[1]))
                                    }
                                }
                                .build(),
                        )
                        addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(4f)).build())
                    }
                }
                .addContent(
                    Text.Builder(this, statusLine)
                        .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                        .setColor(ColorBuilders.argb(if (feedback != null) 0xFF38D39F.toInt() else 0xFFB5C0CE.toInt()))
                        .setMaxLines(1)
                        .build(),
                )
                .build()
        } else LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(metricRow)
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(5f)).build())
            .addContent(actionsRow)
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(4f)).build())
            .addContent(
                Text.Builder(this, statusLine)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                    .setColor(ColorBuilders.argb(if (feedback != null) 0xFF38D39F.toInt() else 0xFFB5C0CE.toInt()))
                    .setMaxLines(1)
                    .build(),
            )
            .build()

        val primaryLayout = PrimaryLayout.Builder(deviceParams)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(
                Text.Builder(this, snap.homeName.ifBlank { "House Control" })
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(ColorBuilders.argb(0xFF4CC9F0.toInt()))
                    .setMaxLines(1)
                    .build(),
            )
            .setContent(bodyColumn)
            .setPrimaryChipContent(
                CompactChip.Builder(this, "Open Console", routeClickable("open_house_console", null), deviceParams)
                    .setChipColors(
                        ChipColors(
                            ColorBuilders.argb(0xFF1F2A38.toInt()),
                            ColorBuilders.argb(0xFFFFFFFF.toInt()),
                        ),
                    )
                    .build(),
            )
            .build()

        val timeline = TimelineBuilders.Timeline.Builder()
            .addTimelineEntry(
                TimelineBuilders.TimelineEntry.Builder()
                    .setLayout(LayoutElementBuilders.Layout.Builder().setRoot(primaryLayout).build())
                    .build(),
            )
            .build()

        return TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(15 * 60_000L)
            .setState(StateBuilders.State.Builder().build())
            .setTileTimeline(timeline)
            .build()
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        CallbackToFutureAdapter.getFuture { completer ->
            completer.set(
                ResourceBuilders.Resources.Builder()
                    .setVersion(RESOURCES_VERSION)
                    .build(),
            )
            "resources"
        }

    private fun metricPill(
        label: String,
        value: String,
        accentArgb: Int,
        clickable: ModifiersBuilders.Clickable,
    ): LayoutElementBuilders.LayoutElement {
        val col = LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(
                Text.Builder(this, label)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION3)
                    .setColor(ColorBuilders.argb(accentArgb))
                    .setMaxLines(1)
                    .build(),
            )
            .addContent(
                Text.Builder(this, value)
                    .setTypography(Typography.TYPOGRAPHY_TITLE3)
                    .setColor(ColorBuilders.argb(0xFFFFFFFF.toInt()))
                    .setMaxLines(1)
                    .build(),
            )
            .build()

        return LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.weight(1f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(ColorBuilders.argb(0xFF141B24.toInt()))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(14f)).build())
                            .build(),
                    )
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setTop(DimensionBuilders.dp(7f))
                            .setBottom(DimensionBuilders.dp(7f))
                            .setStart(DimensionBuilders.dp(6f))
                            .setEnd(DimensionBuilders.dp(6f))
                            .build(),
                    )
                    .setClickable(clickable)
                    .build(),
            )
            .addContent(col)
            .build()
    }

    private fun actionPill(
        label: String,
        accentArgb: Int,
        clickable: ModifiersBuilders.Clickable,
    ): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.weight(1f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(
                        ModifiersBuilders.Background.Builder()
                            .setColor(ColorBuilders.argb(0xFF1F2A38.toInt()))
                            .setCorner(ModifiersBuilders.Corner.Builder().setRadius(DimensionBuilders.dp(12f)).build())
                            .build(),
                    )
                    .setPadding(
                        ModifiersBuilders.Padding.Builder()
                            .setTop(DimensionBuilders.dp(6f))
                            .setBottom(DimensionBuilders.dp(6f))
                            .setStart(DimensionBuilders.dp(6f))
                            .setEnd(DimensionBuilders.dp(6f))
                            .build(),
                    )
                    .setClickable(clickable)
                    .build(),
            )
            .addContent(
                Text.Builder(this, label)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION2)
                    .setColor(ColorBuilders.argb(accentArgb))
                    .setMaxLines(1)
                    .build(),
            )
            .build()

    private companion object {
        const val RESOURCES_VERSION = "2"
        const val ACT_LIGHTS_OFF = "act_lights_off"
        const val ACT_BEDTIME = "act_bedtime"
        const val ACT_FAV_PREFIX = "act_fav:"
    }
}
