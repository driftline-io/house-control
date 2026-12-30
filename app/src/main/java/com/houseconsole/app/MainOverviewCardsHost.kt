package com.houseconsole.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.houseconsole.app.assistant.Autonomy
import com.houseconsole.app.assistant.DayPlan
import com.houseconsole.app.assistant.FeedAction
import com.houseconsole.app.assistant.FeedItem
import com.houseconsole.app.assistant.OneButtonSuggestion
import com.houseconsole.app.core.ActiveLifeEventMode
import com.houseconsole.app.core.ApplianceClaim
import com.houseconsole.app.core.CircadianTuckInEngine
import com.houseconsole.app.core.DayPlanApproval
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.core.HouseIntelligence
import com.houseconsole.app.core.HomeProfile
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.PredictiveActionEngine
import com.houseconsole.app.core.PredictiveActionStore
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.SavedScene
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.SnapshotScrapbook
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.positioning.DetectedRoom
import com.houseconsole.app.ui.ActivePromisesStrip
import com.houseconsole.app.ui.AgendaCard
import com.houseconsole.app.ui.AirCard
import com.houseconsole.app.ui.BedtimeCard
import com.houseconsole.app.ui.BroadcastHistoryEntry
import com.houseconsole.app.ui.CareHomeGlanceStrip
import com.houseconsole.app.ui.ConsoleSettings
import com.houseconsole.app.ui.EditableOverviewSlot
import com.houseconsole.app.ui.FamilyNotesCard
import com.houseconsole.app.ui.FamilyPresenceCard
import com.houseconsole.app.ui.FullLine
import com.houseconsole.app.ui.GentlePulseAndHeirloomCard
import com.houseconsole.app.ui.IntercomCard
import com.houseconsole.app.ui.IntercomPlaybackEngine
import com.houseconsole.app.ui.IntercomTarget
import com.houseconsole.app.ui.KidRoutineCard
import com.houseconsole.app.ui.KitchenFridgeBoardCard
import com.houseconsole.app.ui.LifeEventModesCard
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.NowFeedCard
import com.houseconsole.app.ui.NowPlaying
import com.houseconsole.app.ui.OneButtonCard
import com.houseconsole.app.ui.OverviewCardDef
import com.houseconsole.app.ui.OverviewLayout
import com.houseconsole.app.ui.OverviewLayoutStore
import com.houseconsole.app.ui.ParkingCard
import com.houseconsole.app.ui.PassTheBatonCard
import com.houseconsole.app.ui.PersistentNotificationsCard
import com.houseconsole.app.ui.PetGuardianCard
import com.houseconsole.app.ui.PinnedFavoritesStrip
import com.houseconsole.app.ui.PowerCard
import com.houseconsole.app.ui.PredictiveActionBar
import com.houseconsole.app.ui.RecordedVoiceClip
import com.houseconsole.app.ui.RightNow
import com.houseconsole.app.ui.ScenesCard
import com.houseconsole.app.ui.SecurityCard
import com.houseconsole.app.ui.SharedApplianceQueueCard
import com.houseconsole.app.ui.SnapshotScrapbookCard
import com.houseconsole.app.ui.SuggestedCard
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.ThermalAdvice
import com.houseconsole.app.ui.ThermalAdviceCard
import com.houseconsole.app.ui.TodaysPlanCard
import com.houseconsole.app.ui.VehicleCard
import com.houseconsole.app.ui.WcCard
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.WeeklyPaybackReceiptCard
import com.houseconsole.app.ui.WhileYouWereOutCard
import com.houseconsole.app.ui.clockMinute
import com.houseconsole.app.ui.reorderOverviewKeys
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZonedDateTime

internal data class CaptureMoodReq(
    val scopeLabel: String,
    val areaId: String?,
    val candidates: List<Entity>,
    val existing: SavedScene? = null,
)

internal fun LazyStaggeredGridScope.overviewGridCardItems(
    env: MainConsoleEnv,
    consoleSettings: ConsoleSettings,
    onSaveConsoleSettings: (ConsoleSettings) -> Unit,
    weatherFacts: WeatherFacts?,
    nowFeed: List<FeedItem>,
    oneButton: OneButtonSuggestion?,
    vacationActiveNow: Boolean,
    detectedRoom: DetectedRoom?,
    livingNowMs: Long,
    nowZoned: ZonedDateTime,
    planToday: DayPlan?,
    planApproval: DayPlanApproval,
    planSkipped: Boolean,
    remainingPlanSteps: Int,
    executedSteps: Set<String>,
    predictedActions: List<PredictiveActionEngine.PredictedAction>,
    predictiveStore: PredictiveActionStore,
    onPredictiveLearningChange: (Map<String, PredictiveActionEngine.ActionLearningEntry>) -> Unit,
    activeLifeModes: List<ActiveLifeEventMode>,
    stormSurvivalStatus: LifeEventModesEngine.StormSurvivalStatus,
    careHomeGlances: List<HousingModesEngine.CareHomeGlance>,
    onRefreshCareHomes: () -> Unit,
    onSwitchHomeProfile: (HomeProfile) -> Unit,
    fridgeTodoEntity: Entity?,
    fridgeTodoItems: List<String>,
    onFridgeTodoItemsChange: (List<String>) -> Unit,
    onRefreshFridgeTodos: () -> Unit,
    petStatus: HouseholdLivingEngine.PetGuardianStatus?,
    kidRoutines: List<HouseholdLivingEngine.KidRoutineStatus>,
    batonStatuses: List<HouseholdLivingEngine.BatonStatus>,
    sharedAppliances: List<HousingModesEngine.SharedApplianceSlot>,
    haNotifications: List<HaSocket.HaNotification>,
    onDismissHaNotification: (String) -> Unit,
    scrapbook: SnapshotScrapbook,
    scrapbookEntries: List<ScrapbookEntry>,
    broadcastHistory: List<BroadcastHistoryEntry>,
    intercomPlayer: IntercomPlaybackEngine,
    onRebroadcastHistory: suspend (IntercomTarget, BroadcastHistoryEntry) -> String,
    onSendIntercomText: suspend (IntercomTarget, String) -> String,
    onSendIntercomVoice: suspend (IntercomTarget, RecordedVoiceClip) -> String,
    media: MediaActions,
    showNowPlaying: Boolean,
    showPresence: Boolean,
    showScenes: Boolean,
    thermalAdvice: ThermalAdvice?,
    showBedtime: Boolean,
    showCalendars: Boolean,
    showPower: Boolean,
    activeVehicles: List<EvConfig>,
    parkingId: String?,
    showParking: Boolean,
    showAir: Boolean,
    primaryLock: Entity?,
    showSecurity: Boolean,
    lightsOnCount: Int,
    lightsTotalCount: Int,
    contextKeys: List<String>,
    defsByKey: Map<String, OverviewCardDef>,
    overviewLayout: OverviewLayout,
    overviewLayoutStore: OverviewLayoutStore,
    onOverviewLayoutChange: (OverviewLayout) -> Unit,
    overviewEditMode: Boolean,
    onSweepReceipt: (SafetyAndTruthHelpers.SweepReceipt) -> Unit,
    onRunFeedAction: (FeedItem, FeedAction) -> Unit,
    onToggleBatonStatus: (HouseholdLivingEngine.BatonStatus) -> Unit,
    onQuickActivateLifeMode: (String) -> Unit,
    onEndLifeEventMode: (ActiveLifeEventMode) -> Unit,
    onOpenStormSheet: () -> Unit,
    onOpenBatonsDialog: () -> Unit,
    onOpenAlarm: () -> Unit,
    onOpenCameraWall: () -> Unit,
    onOpenPromiseDialog: () -> Unit,
    onCaptureMoodReq: (CaptureMoodReq) -> Unit,
    onManageMood: (SavedScene) -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    val areaOf = env.areaOf
    fun overviewSlot(cardKey: String, itemKey: String = "overview_$cardKey", body: @Composable () -> Unit) {
        val span = if (overviewLayout.isWide(cardKey)) FullLine else null
        item(key = itemKey, span = span) {
            val orderedNow = overviewLayout.orderedKeys()
            val visOrder = contextKeys.filter { it !in overviewLayout.hidden }
            val visIdx = visOrder.indexOf(cardKey)
            val ordIdx = orderedNow.indexOf(cardKey)
            EditableOverviewSlot(
                title = defsByKey[cardKey]?.label ?: cardKey,
                editMode = overviewEditMode,
                wideScreen = env.wide,
                isWideCard = overviewLayout.isWide(cardKey),
                canMoveUp = visIdx > 0 && ordIdx > 0,
                canMoveDown = visIdx >= 0 && visIdx < visOrder.lastIndex && ordIdx < orderedNow.lastIndex,
                onMoveUp = {
                    if (visIdx > 0) {
                        val nextOrder = reorderOverviewKeys(orderedNow, ordIdx, orderedNow.indexOf(visOrder[visIdx - 1]))
                        val next = overviewLayout.copy(order = nextOrder)
                        onOverviewLayoutChange(next); overviewLayoutStore.save(next)
                    }
                },
                onMoveDown = {
                    if (visIdx >= 0 && visIdx < visOrder.lastIndex) {
                        val nextOrder = reorderOverviewKeys(orderedNow, ordIdx, orderedNow.indexOf(visOrder[visIdx + 1]))
                        val next = overviewLayout.copy(order = nextOrder)
                        onOverviewLayoutChange(next); overviewLayoutStore.save(next)
                    }
                },
                onToggleWide = {
                    val nextWide = if (overviewLayout.isWide(cardKey)) overviewLayout.wideCards - cardKey else overviewLayout.wideCards + cardKey
                    val next = overviewLayout.copy(wideCards = nextWide)
                    onOverviewLayoutChange(next); overviewLayoutStore.save(next)
                },
                onHide = {
                    val next = overviewLayout.copy(hidden = overviewLayout.hidden + cardKey)
                    onOverviewLayoutChange(next); overviewLayoutStore.save(next)
                },
                content = body,
            )
        }
    }
    val predEntityOverlap = predictedActions.flatMap { it.affectedEntityIds }.toSet()
    contextKeys.forEach { cardKey ->
        when (cardKey) {
            "predictive_actions" -> if (!vacationActiveNow && predictedActions.isNotEmpty() && !env.forcedKidMode) {
                overviewSlot("predictive_actions") {
                    PredictiveActionBar(
                        actions = predictedActions,
                        onRun = { act ->
                            onPredictiveLearningChange(predictiveStore.recordTap(act.id))
                            val affected = act.affectedEntityIds.mapNotNull { entities[it] }
                            if (affected.isNotEmpty()) env.recordUndo(act.undoLabel, affected)
                            env.runHa(act.title) { env.app.ha.executeServiceCalls(act.calls) }
                        },
                        onDismiss = { act -> onPredictiveLearningChange(predictiveStore.recordDismiss(act.id)) },
                    )
                }
            }
            "life_modes" -> if (!env.forcedKidMode && env.activeAccessPolicy == null) {
                overviewSlot("life_modes") {
                    LifeEventModesCard(
                        activeModes = activeLifeModes, stormStatus = stormSurvivalStatus, nowMs = livingNowMs,
                        onQuickActivate = { kind -> if (kind == LifeEventModesEngine.KIND_STORM_OUTAGE) onOpenStormSheet() else onQuickActivateLifeMode(kind) },
                        onEndMode = onEndLifeEventMode, onOpenStormSheet = onOpenStormSheet,
                    )
                }
            }
            "fridge_board" -> if (!env.forcedKidMode) {
                overviewSlot("fridge_board") {
                    val allTodoLists = remember(entities) { entities.values.filter { it.domain == "todo" && it.available }.sortedBy { it.name.lowercase() } }
                    KitchenFridgeBoardCard(
                        board = appConfig.entities.fridgeBoard, shoppingTodo = fridgeTodoEntity, shoppingItems = fridgeTodoItems,
                        authorName = env.familySenderName, todoCandidates = allTodoLists,
                        onSelectTodoList = { nextTodoId -> env.saveAndSyncEntityConfig(appConfig.entities.copy(fridgeBoard = appConfig.entities.fridgeBoard.copy(todoEntityId = nextTodoId))) },
                        onAddSketch = { sketch ->
                            val cur = appConfig.entities.fridgeBoard
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(fridgeBoard = cur.copy(sketches = (listOf(sketch) + cur.sketches).take(8))))
                        },
                        onDeleteSketch = { sid ->
                            val cur = appConfig.entities.fridgeBoard
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(fridgeBoard = cur.copy(sketches = cur.sketches.filterNot { it.id == sid })))
                        },
                        onAddShoppingItem = { text ->
                            val tid = fridgeTodoEntity?.id
                            if (tid != null) {
                                onFridgeTodoItemsChange(fridgeTodoItems + text)
                                env.runHa("add shopping item") { env.app.ha.callService("todo", "add_item", tid, buildJsonObject { put("item", text) }); delay(500L); onRefreshFridgeTodos() }
                            }
                        },
                        onCompleteShoppingItem = { itemText ->
                            val tid = fridgeTodoEntity?.id
                            if (tid != null) {
                                onFridgeTodoItemsChange(fridgeTodoItems.filterNot { it == itemText })
                                env.runHa("complete shopping item") { env.app.ha.callService("todo", "update_item", tid, buildJsonObject { put("item", itemText); put("status", "completed") }); delay(500L); onRefreshFridgeTodos() }
                            }
                        },
                        onSaveMeal = { entry ->
                            val cur = appConfig.entities.fridgeBoard
                            val nextMeals = cur.meals.filterNot { it.dayOfWeek == entry.dayOfWeek } + if (entry.title.isNotBlank()) listOf(entry) else emptyList()
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(fridgeBoard = cur.copy(meals = nextMeals.sortedBy { it.dayOfWeek })))
                        },
                    )
                }
            }
            "care_home" -> if (careHomeGlances.isNotEmpty() && !env.forcedKidMode) {
                overviewSlot("care_home") {
                    CareHomeGlanceStrip(glances = careHomeGlances, onRefresh = onRefreshCareHomes, onSwitchHome = { pid -> appConfig.savedHomes.firstOrNull { it.id == pid }?.let(onSwitchHomeProfile) })
                }
            }
            "pet_guardian" -> if (petStatus != null && (petStatus.armed || petStatus.alertState != HouseholdLivingEngine.PetAlertState.SAFE)) {
                overviewSlot("pet_guardian") {
                    PetGuardianCard(
                        status = petStatus,
                        onRecover = { if (petStatus.recoveryCalls.isNotEmpty()) env.runHa(petStatus.recoveryLabel ?: "Pet comfort") { env.app.ha.executeServiceCalls(petStatus.recoveryCalls) } },
                        onToggleManualArm = { val cur = appConfig.entities.petGuardian; env.saveAndSyncEntityConfig(appConfig.entities.copy(petGuardian = cur.copy(manualArmed = !cur.manualArmed))) },
                        onPeekCamera = if (petStatus.cameraEntityId != null) ({ cid -> env.onOpenCamera(cid, entities[cid]?.name ?: "Pet Camera") }) else null,
                    )
                }
            }
            "kid_routines" -> kidRoutines.forEach { kr ->
                overviewSlot("kid_routines", itemKey = "overview_kid_${kr.routine.id}") {
                    KidRoutineCard(
                        status = kr,
                        onToggleStep = { stepId ->
                            val todayIso = LocalDate.now(env.homeZone).toString()
                            val nextList = appConfig.entities.kidRoutines.map { r -> if (r.id == kr.routine.id) HouseholdLivingEngine.toggleKidStep(r, stepId, todayIso) else r }
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(kidRoutines = nextList))
                        },
                        onTriggerReward = kr.routine.rewardEntityId.takeIf { it.isNotBlank() }?.let { rid -> { env.runHa("kid reward") { env.app.ha.callService(rid.substringBefore('.'), "turn_on", rid) } } },
                    )
                }
            }
            "pass_baton" -> if (batonStatuses.isNotEmpty()) {
                overviewSlot("pass_baton") {
                    PassTheBatonCard(
                        statuses = batonStatuses, nudgesSnoozedUntilMs = appConfig.entities.batons.nudgesSnoozedUntilMs, nowMs = livingNowMs,
                        onToggleBaton = onToggleBatonStatus,
                        onSnoozeNudges = { env.saveAndSyncEntityConfig(appConfig.entities.copy(batons = appConfig.entities.batons.copy(nudgesSnoozedUntilMs = System.currentTimeMillis() + 3_600_000L))) },
                        onManage = if (!env.forcedKidMode) onOpenBatonsDialog else null,
                    )
                }
            }
            "shared_appliances" -> if (sharedAppliances.isNotEmpty()) {
                overviewSlot("shared_appliances") {
                    SharedApplianceQueueCard(
                        slots = sharedAppliances, selfName = env.familySenderName,
                        onClaim = { eid, name, asNext ->
                            val curClaims = appConfig.entities.sharedLiving.applianceClaims
                            val existing = curClaims.firstOrNull { it.entityId == eid }
                            val nextClaim = if (asNext) (existing ?: ApplianceClaim(entityId = eid, applianceName = name)).copy(nextInQueue = env.familySenderName)
                            else ApplianceClaim(entityId = eid, applianceName = name, claimedBy = env.familySenderName, claimedAtMs = System.currentTimeMillis(), nextInQueue = existing?.nextInQueue?.takeIf { it != env.familySenderName }.orEmpty())
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedLiving = appConfig.entities.sharedLiving.copy(applianceClaims = curClaims.filterNot { it.entityId == eid } + nextClaim)))
                            SafetyAndTruthHelpers.relayApplianceClaimToHaBrain(env.scope, env.app.ha, env.useHaBrain, asNext, eid, name, env.familySenderName)
                        },
                        onNudge = { slot ->
                            val msg = "Friendly nudge for ${slot.claimedBy.ifBlank { "everyone" }}: ${slot.name} (${slot.stateLabel}) is ready to unload!"
                            env.scope.launch { runCatching { env.app.ha.sendFamilyMessage(env.familySenderId, env.familySenderName, env.deviceId, FamilyMessaging.FAMILY_GROUP_ID, "Family Chat", msg) } }
                        },
                    )
                }
            }
            "day_plan" -> if (!vacationActiveNow && planToday != null && !planSkipped && remainingPlanSteps > 0) {
                overviewSlot("day_plan") {
                    TodaysPlanCard(
                        plan = planToday, approval = planApproval, executed = executedSteps, autonomy = appConfig.entities.autonomy,
                        kidMode = env.kidMode || env.forcedKidMode, nowMinute = nowZoned.hour * 60 + nowZoned.minute,
                        brainRunning = env.brainStatus.active || env.brainStatus.otherName != null, currency = appConfig.entities.tariff.currencySymbol,
                        onApprove = { env.assistant.approvePlan(it) }, onToggle = { env.assistant.toggleStep(it) },
                    )
                }
            }
            "one_button" -> if (!vacationActiveNow) oneButton?.takeUnless { ob ->
                predEntityOverlap.isNotEmpty() && ob.calls.all { it.entityId in predEntityOverlap }
            }?.let { ob ->
                overviewSlot("one_button") {
                    OneButtonCard(s = ob, onRun = { env.recordUndo(ob.label, ob.calls.mapNotNull { entities[it.entityId] }); env.runHa(ob.label) { env.app.ha.executeServiceCalls(ob.calls) } }, onDismiss = { env.assistant.dismissOneButton(ob) })
                }
            }
            "now_feed" -> if (!vacationActiveNow && nowFeed.isNotEmpty()) {
                overviewSlot("now_feed") {
                    NowFeedCard(
                        items = nowFeed, kidMode = env.kidMode || env.forcedKidMode, onAction = onRunFeedAction,
                        onDismiss = { env.assistant.dismiss(it) }, onNotUseful = { env.assistant.notUseful(it) },
                        onGrant = { env.assistant.setAutonomy(it, Autonomy.AUTO) }, onDecline = { env.assistant.declineOffer(it) },
                    )
                }
            }
            "promises" -> if (appConfig.entities.promises.isNotEmpty() || appConfig.entities.roomHolds.any { it.untilMs > System.currentTimeMillis() }) {
                overviewSlot("promises") {
                    ActivePromisesStrip(
                        promises = appConfig.entities.promises, roomHolds = appConfig.entities.roomHolds, nowMs = clockMinute(),
                        onCancelPromise = { pid -> env.saveAndSyncEntityConfig(appConfig.entities.copy(promises = appConfig.entities.promises.filterNot { it.id == pid })) },
                        onResumeRoomHold = { hold ->
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(roomHolds = appConfig.entities.roomHolds.filterNot { it.areaId == hold.areaId }))
                            env.runHa("resume ${hold.areaName}") { env.app.ha.callService("automation", "turn_on", hold.automationIds) }
                        },
                        onCreateNew = onOpenPromiseDialog,
                    )
                }
            }
            "notifications" -> if (haNotifications.isNotEmpty()) {
                overviewSlot("notifications") {
                    PersistentNotificationsCard(haNotifications) { nid -> onDismissHaNotification(nid); env.runHa("dismiss notification") { env.app.ha.dismissNotification(nid) } }
                }
            }
            "favorites" -> overviewSlot("favorites") {
                PinnedFavoritesStrip(
                    pinnedIds = appConfig.entities.pinnedFavorites, entities = entities, onToggle = env.toggle,
                    onRunSceneOrScript = { env.cmd.triggerSceneOrScriptWithUndo(it, entities, areaOf) },
                    onToggleLock = { l -> val lockNow = l.state != "locked"; env.runHa(if (lockNow) "lock" else "unlock") { env.app.ha.callService("lock", if (lockNow) "lock" else "unlock", l.id) } },
                    onOpenClimate = env.onOpenClimate, onOpenCover = env.onOpenCover,
                    onOpenCamera = { name, id -> env.onOpenCamera(id, name) },
                    onSavePinned = { nextPinned -> env.saveAndSyncEntityConfig(appConfig.entities.copy(pinnedFavorites = nextPinned)) },
                )
            }
            "house_3d" -> Unit
            "now_playing" -> if (showNowPlaying) overviewSlot("now_playing") {
                val playingId = entities.values.filter { it.domain == "media_player" && it.state == "playing" }.maxByOrNull { it.lastChanged }?.id
                NowPlaying(entities, { p -> env.app.ha.proxyImage(p) }, onTogglePlay = { if (playingId != null) media.call(playingId, "media_play_pause") }) {
                    if (playingId != null) env.onOpenMedia(playingId) else env.onNavigateToSpaceKey("media")
                }
            }
            "presence" -> if (showPresence) overviewSlot("presence") {
                FamilyPresenceCard(entities = entities, onOpenFamily = { env.onNavigate(Tab.Family) }, onOpenHistory = env.onOpenHistory)
            }
            "scenes" -> if (showScenes) overviewSlot("scenes") {
                ScenesCard(
                    entities = entities, savedScenes = appConfig.entities.savedScenes,
                    onRunSavedScene = { env.cmd.applySavedMood(it, entities) }, onManageSavedScene = onManageMood,
                    onCaptureMood = {
                        val cands = entities.values.filter { it.domain in SceneSnapshotter.MOOD_DOMAINS && it.available }
                        onCaptureMoodReq(CaptureMoodReq(env.homeName, null, cands))
                    },
                    onTrigger = { env.cmd.triggerSceneOrScriptWithUndo(it, entities, areaOf) },
                )
            }
            "thermal_advice" -> if (!vacationActiveNow && thermalAdvice != null && thermalAdvice.actionable && thermalAdvice.run.isNotEmpty()) {
                overviewSlot("thermal_advice") { ThermalAdviceCard(thermalAdvice) { calls -> env.runHa("thermal advice") { calls.forEach { (d, sv, data) -> env.app.ha.service(d, sv, data) } } } }
            }
            "suggested" -> if (!vacationActiveNow && consoleSettings.rightNow) overviewSlot("suggested") {
                SuggestedCard(entities, weatherFacts, consoleSettings.resetAt, consoleSettings.hidden, { p -> env.app.ha.local(p) }, { calls -> env.runHa("suggested action") { calls.forEach { (d, sv, data) -> env.app.ha.service(d, sv, data) } } }, areaOf = areaOf) { id ->
                    onSaveConsoleSettings(consoleSettings.copy(hidden = consoleSettings.hidden + id))
                }
            }
            "right_now" -> overviewSlot("right_now") {
                RightNow(
                    entities = entities, lightsOn = lightsOnCount, lightsTotal = lightsTotalCount,
                    onLights = { env.onNavigateToSpaceKey("lights") }, onClimate = { env.onNavigateToSpaceKey("climate") },
                    onMedia = { env.onNavigateToSpaceKey("media") }, onSecurity = { if (env.app.ha.isTabAllowedNow(Tab.Security)) env.onNavigate(Tab.Security) },
                )
            }
            "bedtime" -> if (!vacationActiveNow && showBedtime) overviewSlot("bedtime") {
                val allLightIds = env.summaries.flatMap { it.lightIds }
                BedtimeCard(
                    entities = entities, lightIds = allLightIds,
                    onSweep = {
                        val (affected, calls) = HouseIntelligence.buildHouseSweepCalls(entities, appConfig, allLightIds)
                        if (calls.isNotEmpty()) {
                            env.recordUndo("Goodnight (${calls.size} actions)", affected)
                            env.scope.launch { onSweepReceipt(SafetyAndTruthHelpers.executeSweepWithReceipt(env.app.ha, "Goodnight", entities, calls, zoneId = env.homeZone)) }
                        }
                    },
                    onTuckIn = if (env.activeAccessPolicy == null && !env.forcedKidMode) ({
                        val tuck = CircadianTuckInEngine.buildTuckInPlan(appConfig, entities, env.areas, areaOf)
                        if (tuck.calls.isNotEmpty()) {
                            env.recordUndo("House Tuck-In (${tuck.calls.size} actions)", tuck.calls.mapNotNull { entities[it.entityId] })
                            env.runHa("House Tuck-In") { env.app.ha.executeServiceCalls(tuck.calls) }
                        }
                    }) else null,
                    onGo = env.onNavigate,
                    onGoSpaceKey = env.onNavigateToSpaceKey,
                )
            }
            "agenda" -> if (showCalendars) overviewSlot("agenda") { AgendaCard(env.rest, env.online, entities) { env.onNavigateToSpaceKey("calendar") } }
            "power" -> if (showPower) overviewSlot("power") {
                PowerCard(entities, env.online) { ids, a, b, period -> env.app.ha.statistics(ids, a, b, period) }
            }
            "payback_receipt" -> if (showPower) overviewSlot("payback_receipt") {
                WeeklyPaybackReceiptCard(entities, appConfig) { env.onNavigateToSpaceKey("energy") }
            }
            "vehicle" -> activeVehicles.forEachIndexed { idx, ev -> overviewSlot("vehicle", itemKey = "overview_vehicle_$idx") { VehicleCard(entities, ev) { env.onNavigateToSpaceKey("cars") } } }
            "parking" -> if (showParking) overviewSlot("parking") {
                val pid = parkingId ?: return@overviewSlot
                ParkingCard(entities) { env.runHa("parking watch") { env.app.ha.callService("input_boolean", "toggle", pid) } }
            }
            "air" -> if (showAir) overviewSlot("air") {
                Box(Modifier.clickable {
                    val aqiEnt = appConfig.entities.aqiEntity.takeIf { it.isNotBlank() }?.let { entities[it] }
                        ?: entities.values.firstOrNull { it.str("device_class") == "aqi" && it.state.toDoubleOrNull() != null }
                    if (aqiEnt != null) env.onOpenHistory(aqiEnt)
                }) { AirCard(entities) }
            }
            "security" -> if (showSecurity) overviewSlot("security") {
                SecurityCard(
                    entities,
                    onLockToggle = { lock -> primaryLock?.let { l -> env.runHa(if (lock) "lock" else "unlock") { env.app.ha.callService("lock", if (lock) "lock" else "unlock", l.id) } } },
                    onAlarmClick = onOpenAlarm, onCameraWall = onOpenCameraWall, liveCameraIds = consoleSettings.liveOverviewCameraIds,
                    ha = env.app.ha, still = { e -> env.app.ha.cameraStill(e) }, onExplainEntity = env.onExplainEntity,
                ) { id, name -> env.onOpenCamera(id, name) }
            }
            "snapshots" -> if (scrapbookEntries.isNotEmpty()) overviewSlot("snapshots") {
                SnapshotScrapbookCard(entries = scrapbookEntries, fileOf = { scrapbook.fileOf(it) }, onOpenCameras = onOpenCameraWall)
            }
            "notes" -> overviewSlot("notes") {
                FamilyNotesCard(
                    notes = appConfig.entities.familyNotes, people = EntityResolver.people(entities), authorName = env.senderName,
                    onAddNote = { n -> env.saveAndSyncEntityConfig(appConfig.entities.copy(familyNotes = listOf(n) + appConfig.entities.familyNotes)) },
                    onDeleteNote = { nid -> env.saveAndSyncEntityConfig(appConfig.entities.copy(familyNotes = appConfig.entities.familyNotes.filterNot { it.id == nid })) },
                )
            }
            "while_you_were_out" -> overviewSlot("while_you_were_out") {
                WhileYouWereOutCard(entities, env.brainLogs, env.onExplainEntity)
            }
            "care_heirloom" -> overviewSlot("care_heirloom") {
                GentlePulseAndHeirloomCard(entities) {
                    val spks = entities.values.filter { it.domain == "media_player" && it.available }.map { it.id }.take(2)
                    if (spks.isNotEmpty()) env.runHa("Dinner Bell") { env.app.ha.service("tts", "speak", kotlinx.serialization.json.JsonObject(mapOf("message" to kotlinx.serialization.json.JsonPrimitive("Dinner is ready."), "media_player_entity_id" to kotlinx.serialization.json.JsonPrimitive(spks.first())))) }
                }
            }
            "broadcast" -> overviewSlot("broadcast") {
                val occTargets = HouseholdMagic.resolveOccupiedTargets(entities, appConfig, env.areas, areaOf, detectedRoom?.areaId, platformOf = env.platformOf, deviceOf = env.deviceOf, fusedPresence = env.haBrainState?.presenceState)
                IntercomCard(
                    entities = entities, occupiedRoomNames = occTargets.areaNames, platformOf = env.platformOf, deviceOf = env.deviceOf, areaOf = areaOf,
                    selfPersonId = env.familySenderId, allowFamilyTargets = !env.guestActive, history = broadcastHistory,
                    onPlayHistoryClip = { entry ->
                        val mid = entry.mediaContentId
                        if (!mid.isNullOrBlank()) {
                            env.scope.launch {
                                val url = env.app.ha.resolveTrustedIntercomMediaUrl(mid)
                                if (!url.isNullOrBlank()) intercomPlayer.playAudioUrl(url, key = entry.id, withChime = false)
                            }
                        }
                    },
                    onRebroadcastHistory = onRebroadcastHistory, onSendText = onSendIntercomText, onSendVoice = onSendIntercomVoice,
                )
            }
        }
    }
}
