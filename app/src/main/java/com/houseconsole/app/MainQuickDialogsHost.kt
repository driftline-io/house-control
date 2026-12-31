package com.houseconsole.app

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import com.houseconsole.app.assistant.FeedItem
import com.houseconsole.app.assistant.OneButtonSuggestion
import com.houseconsole.app.core.CompoundConciergeEngine
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.AddOverviewCardSheet
import com.houseconsole.app.ui.AlarmPanelDialog
import com.houseconsole.app.ui.CreatePromiseDialog
import com.houseconsole.app.ui.DoorbellQuickReplyEditorDialog
import com.houseconsole.app.ui.EntityHistoryDialog
import com.houseconsole.app.ui.MenuOrderDialog
import com.houseconsole.app.ui.NavMenuOrderStore
import com.houseconsole.app.ui.OverviewCustomizeDialog
import com.houseconsole.app.ui.OverviewLayout
import com.houseconsole.app.ui.OverviewLayoutStore
import com.houseconsole.app.ui.QuickSearchDialog
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.discoverScenesAndScripts
import com.houseconsole.app.ui.hasAirQualityData
import com.houseconsole.app.ui.hasEnergyData
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Composable
internal fun ConsoleQuickDialogsHost(
    env: MainConsoleEnv,
    gemmaSearchReady: Boolean,
    careHomeGlances: List<HousingModesEngine.CareHomeGlance>,
    haNotifications: List<HaSocket.HaNotification>,
    nowFeed: List<FeedItem>,
    oneButton: OneButtonSuggestion?,
    scrapbookEntries: List<ScrapbookEntry>,
    overviewLayout: OverviewLayout,
    overviewLayoutStore: OverviewLayoutStore,
    onOverviewLayoutChange: (OverviewLayout) -> Unit,
    navTabOrder: List<Tab>,
    navHiddenTabs: Set<Tab>,
    navMenuOrderStore: NavMenuOrderStore,
    onNavMenuChange: (List<Tab>, Set<Tab>) -> Unit,
    openAlarm: Boolean,
    onDismissAlarm: () -> Unit,
    openSearch: Boolean,
    onDismissSearch: () -> Unit,
    openHistory: Entity?,
    onDismissHistory: () -> Unit,
    openCustomizeOverview: Boolean,
    onDismissCustomizeOverview: () -> Unit,
    openAddOverviewCard: Boolean,
    onDismissAddOverviewCard: () -> Unit,
    openCustomizeMenu: Boolean,
    onDismissCustomizeMenu: () -> Unit,
    openDoorbellSettings: Boolean,
    onDismissDoorbellSettings: () -> Unit,
    openPromiseDialog: Boolean,
    promisePreselect: Entity?,
    onDismissPromiseDialog: () -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    if (openAlarm) {
        val alarm = EntityResolver.primaryAlarm(entities)
        androidx.compose.runtime.LaunchedEffect(alarm == null) {
            if (alarm == null) onDismissAlarm()
        }
        alarm?.let { target ->
            AlarmPanelDialog(
                alarm = target,
                onAction = { svc, code ->
                    env.runHa("alarm $svc") {
                        val data = if (!code.isNullOrBlank()) JsonObject(mapOf("code" to JsonPrimitive(code))) else JsonObject(emptyMap())
                        env.app.ha.callService("alarm_control_panel", svc, target.id, data)
                    }
                },
                onClose = onDismissAlarm,
            )
        }
    }
    if (openSearch) {
        val unlockedOps = env.activeAccessPolicy == null && !env.forcedKidMode && !env.guestActive
        val voiceCfg = appConfig.entities.voiceSatellite
        val detectedRoomAreaId = env.app.positioning.detectedRoom.collectAsStateWithLifecycle().value?.areaId
        QuickSearchDialog(
            areas = env.summaries,
            entities = entities,
            onOpenArea = env.onNavigateToArea,
            onToggleEntity = { e ->
                env.runHa("toggle ${e.name}") {
                    if (e.domain == "lock") env.app.ha.callService("lock", if (e.state == "locked") "unlock" else "lock", e.id)
                    else env.app.ha.callService(e.domain, "toggle", e.id)
                }
            },
            onTriggerSceneOrScript = { e -> env.cmd.triggerSceneOrScriptWithUndo(e, entities, env.areaOf) },
            onOpenClimate = env.onOpenClimate,
            onOpenCover = env.onOpenCover,
            onOpenMedia = env.onOpenMedia,
            onOpenVacuum = env.onOpenVacuum,
            onOpenCamera = env.onOpenCamera,
            onOpenHistory = env.onOpenHistory,
            onAskAssist = if (unlockedOps) ({ prompt -> env.app.ha.runAssist(prompt) }) else null,
            onAskGemma = if (gemmaSearchReady && unlockedOps) ({ prompt ->
                env.app.gemma.askHouseWithAi(prompt, entities, env.areas, env.areaOf, appConfig)
            }) else null,
            onAskSmartRoute = if (unlockedOps) ({ prompt ->
                com.houseconsole.app.assistant.ProviderWaterfallRouter.askHouseWithWaterfall(
                    query = prompt,
                    voiceCfg = voiceCfg,
                    ha = env.app.ha,
                    gemma = env.app.gemma,
                    entities = entities,
                    areas = env.areas,
                    areaOf = env.areaOf,
                    config = appConfig,
                    opsUnlocked = unlockedOps,
                )
            }) else null,
            onSpeakReply = { text, onDone ->
                env.scope.launch {
                    com.houseconsole.app.assistant.ProviderWaterfallRouter.speakReplyWithWaterfall(
                        text = text,
                        voiceCfg = voiceCfg,
                        ha = env.app.ha,
                        entities = entities,
                        config = appConfig,
                        intercomPlayer = env.intercomPlayer,
                        opsUnlocked = unlockedOps,
                        quietSuppressed = env.quietHoursActive,
                        onDone = onDone,
                    )
                }
            },
            voiceCfg = voiceCfg,
            quietHoursActive = env.quietHoursActive,
            onRunAiAction = { call -> env.runHa(call.entityId) { env.app.ha.executeServiceCalls(listOf(call)) } },
            areaOf = env.areaOf,
            detectedAreaId = detectedRoomAreaId,
            onRunCompoundPlan = if (unlockedOps) ({ plan -> env.cmd.executeCompoundPlan(plan, entities) }) else null,
            onSaveCompoundAsFlow = if (unlockedOps) ({ plan ->
                val firstDirect = plan.steps.singleOrNull()
                val targetCall = when (firstDirect) {
                    is CompoundConciergeEngine.ConciergeStep.DirectServiceStep -> firstDirect.calls.firstOrNull()
                    is CompoundConciergeEngine.ConciergeStep.MoodPaintStep -> firstDirect.calls.firstOrNull()
                    is CompoundConciergeEngine.ConciergeStep.ClimateOverrideStep -> ServiceCallSpec("climate", "turn_on", firstDirect.entityId)
                    else -> null
                }
                if (plan.steps.size != 1 || targetCall == null) {
                    env.onActionError("Multi-step or unsupported plans can't be saved as a single flow.")
                } else {
                    val actionKind = when (targetCall.service) {
                        "turn_off" -> "turn_off"; "close_cover" -> "close_cover"; "open_cover" -> "open_cover"
                        "set_temperature", "set_hvac_mode" -> "set_climate"; else -> "turn_on"
                    }
                    env.assistant.saveFlow(
                        HouseFlow("compound_${System.currentTimeMillis()}", plan.rawQuery.trim().replaceFirstChar { it.uppercase() }.take(48), true, "anyone_home", actionKind, targetCall.entityId),
                        mirrorToHa = false,
                    )
                }
            }) else null,
            onClose = onDismissSearch,
        )
    }
    openHistory?.let { ent ->
        EntityHistoryDialog(entity = ent, loadHistory = { ids, a, b -> env.app.ha.history(ids, a, b) }, onClose = onDismissHistory)
    }
    if (openCustomizeOverview) {
        val activeKeysNow = remember(entities, appConfig, env.vacationActive, careHomeGlances, env.canUse3d, haNotifications, nowFeed, oneButton, scrapbookEntries) {
            val onVac = EntityResolver.vacationStatus(appConfig, entities, simulatorActive = env.vacationActive).active
            buildSet {
                if (!onVac) add("predictive_actions")
                add("favorites"); add("right_now"); add("notes"); add("broadcast"); add("life_modes"); add("fridge_board")
                if (careHomeGlances.isNotEmpty() && !env.forcedKidMode) add("care_home")
                if (env.canUse3d) add("house_3d")
                if (entities.values.any { it.domain == "media_player" && it.state == "playing" }) add("now_playing")
                if (EntityResolver.people(entities).isNotEmpty()) add("presence")
                if (discoverScenesAndScripts(entities).isNotEmpty() || appConfig.entities.savedScenes.isNotEmpty()) add("scenes")
                if (EntityResolver.calendars(entities).isNotEmpty()) add("agenda")
                if (hasEnergyData(entities)) add("power")
                if (EntityResolver.activeVehicles(appConfig, entities).isNotEmpty()) add("vehicle")
                if (hasAirQualityData(entities)) add("air")
                if (EntityResolver.primaryLock(appConfig, entities) != null || EntityResolver.cameras(entities).isNotEmpty()) add("security")
                if (scrapbookEntries.isNotEmpty()) add("snapshots")
                if (haNotifications.isNotEmpty()) add("notifications")
                if (!onVac && nowFeed.isNotEmpty()) add("now_feed")
                if (!onVac && oneButton != null) add("one_button")
                if (appConfig.entities.batons.batons.isNotEmpty()) add("pass_baton")
                if (appConfig.entities.petGuardian.enabled) add("pet_guardian")
                if (appConfig.entities.kidRoutines.isNotEmpty()) add("kid_routines")
                if (appConfig.entities.sharedLiving.enabled) add("shared_appliances")
            }
        }
        OverviewCustomizeDialog(
            initial = overviewLayout,
            activeKeys = activeKeysNow,
            showAwayToggle = true,
            onSave = { updated -> onOverviewLayoutChange(updated); overviewLayoutStore.save(updated) },
            onClose = onDismissCustomizeOverview,
        )
    }
    if (openAddOverviewCard) {
        AddOverviewCardSheet(
            layout = overviewLayout,
            onToggleVisible = { cardKey ->
                val nextHidden = if (cardKey in overviewLayout.hidden) overviewLayout.hidden - cardKey else overviewLayout.hidden + cardKey
                val next = overviewLayout.copy(hidden = nextHidden)
                onOverviewLayoutChange(next); overviewLayoutStore.save(next)
            },
            onReset = { val next = OverviewLayout(); onOverviewLayoutChange(next); overviewLayoutStore.save(next) },
            onClose = onDismissAddOverviewCard,
        )
    }
    if (openCustomizeMenu) {
        MenuOrderDialog(
            initial = navTabOrder,
            initialHidden = navHiddenTabs,
            onSave = { updatedOrder, updatedHidden ->
                navMenuOrderStore.save(updatedOrder); navMenuOrderStore.saveHidden(updatedHidden)
                onNavMenuChange(updatedOrder, updatedHidden)
            },
            onClose = onDismissCustomizeMenu,
        )
    }
    if (openDoorbellSettings) {
        DoorbellQuickReplyEditorDialog(
            initialConfig = appConfig.entities,
            entities = entities,
            onSave = env.saveAndSyncEntityConfig,
            onClose = onDismissDoorbellSettings,
        )
    }
    if (openPromiseDialog) {
        CreatePromiseDialog(
            preselected = promisePreselect,
            entities = entities,
            onSave = { p -> env.saveAndSyncEntityConfig(appConfig.entities.copy(promises = appConfig.entities.promises + p)) },
            onClose = onDismissPromiseDialog,
        )
    }
}
