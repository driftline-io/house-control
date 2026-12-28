package com.houseconsole.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.houseconsole.app.assistant.DayPlan
import com.houseconsole.app.assistant.FeedAction
import com.houseconsole.app.assistant.FeedItem
import com.houseconsole.app.assistant.OneButtonSuggestion
import com.houseconsole.app.core.ActiveLifeEventMode
import com.houseconsole.app.core.ChoreSlipstreamEngine
import com.houseconsole.app.core.EmpathyPulseEngine
import com.houseconsole.app.core.EnergyNow
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseIntelligence
import com.houseconsole.app.core.HomeProfile
import com.houseconsole.app.core.HouseRunwayEngine
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.MorningWhisperEngine
import com.houseconsole.app.core.PredictiveActionEngine
import com.houseconsole.app.core.PredictiveActionStore
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.SavedScene
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.SnapshotScrapbook
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.positioning.DetectedRoom
import com.houseconsole.app.ui.ActiveTimerStrip
import com.houseconsole.app.ui.AttentionStrip
import com.houseconsole.app.ui.BroadcastHistoryEntry
import com.houseconsole.app.ui.ConsoleSettings
import com.houseconsole.app.ui.DEFAULT_OVERVIEW_CARDS
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.FullLine
import com.houseconsole.app.ui.HomeHeroHeader
import com.houseconsole.app.ui.IntercomPlaybackEngine
import com.houseconsole.app.ui.IntercomTarget
import com.houseconsole.app.ui.LocalBottomDockClearance
import com.houseconsole.app.ui.LocalWc
import com.houseconsole.app.ui.MdiIcon
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.MouldDismissStore
import com.houseconsole.app.ui.OverviewEditBar
import com.houseconsole.app.ui.OverviewLayout
import com.houseconsole.app.ui.OverviewLayoutStore
import com.houseconsole.app.ui.RecordedVoiceClip
import com.houseconsole.app.ui.RenterSafetyAlertBanner
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.TodaysHighlightsCard
import com.houseconsole.app.ui.UndoAction
import com.houseconsole.app.ui.VacationModeBanner
import com.houseconsole.app.ui.WallMomentStrip
import com.houseconsole.app.ui.WcType
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.calmFamilyOverviewLayout
import com.houseconsole.app.ui.clockMinute
import com.houseconsole.app.ui.discoverScenesAndScripts
import com.houseconsole.app.ui.hasAirQualityData
import com.houseconsole.app.ui.hasEnergyData
import com.houseconsole.app.ui.isBedtimeNow
import com.houseconsole.app.ui.rainWarning
import com.houseconsole.app.ui.rise
import com.houseconsole.app.ui.solarThermalAdvice
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZonedDateTime

private val DEFAULT_OVERVIEW_CARDS_BY_KEY = DEFAULT_OVERVIEW_CARDS.associateBy { it.key }

@Composable
internal fun OverviewSpaceHost(
    env: MainConsoleEnv,
    consoleSettings: ConsoleSettings,
    onSaveConsoleSettings: (ConsoleSettings) -> Unit,
    upcomingEvents: List<Event>,
    weatherFacts: WeatherFacts?,
    topWeatherTemp: Double?,
    dayPlan: DayPlan?,
    executedSteps: Set<String>,
    nowFeed: List<FeedItem>,
    oneButton: OneButtonSuggestion?,
    detectedRoom: DetectedRoom?,
    posEnabled: Boolean,
    autoMorphRoom: Boolean,
    predictiveStore: PredictiveActionStore,
    predictiveLearning: Map<String, PredictiveActionEngine.ActionLearningEntry>,
    onPredictiveLearningChange: (Map<String, PredictiveActionEngine.ActionLearningEntry>) -> Unit,
    careHomeGlances: List<HousingModesEngine.CareHomeGlance>,
    onRefreshCareHomes: () -> Unit,
    onSwitchHomeProfile: (HomeProfile) -> Unit,
    fridgeTodoEntity: Entity?,
    fridgeTodoItems: List<String>,
    onFridgeTodoItemsChange: (List<String>) -> Unit,
    onRefreshFridgeTodos: () -> Unit,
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
    pendingUndo: UndoAction?,
    onClearPendingUndo: () -> Unit,
    overviewLayout: OverviewLayout,
    overviewLayoutStore: OverviewLayoutStore,
    onOverviewLayoutChange: (OverviewLayout) -> Unit,
    overviewEditMode: Boolean,
    onOverviewEditModeChange: (Boolean) -> Unit,
    onSweepReceipt: (SafetyAndTruthHelpers.SweepReceipt) -> Unit,
    onRunFeedAction: (FeedItem, FeedAction) -> Unit,
    onToggleBatonStatus: (HouseholdLivingEngine.BatonStatus) -> Unit,
    onQuickActivateLifeMode: (String) -> Unit,
    onEndLifeEventMode: (ActiveLifeEventMode) -> Unit,
    onOpenStormSheet: () -> Unit,
    onOpenPreFlight: () -> Unit,
    onOpenHomeSwitcher: () -> Unit,
    onOpenGuestPack: () -> Unit,
    onOpenCustomizeOverview: () -> Unit,
    onOpenAddOverviewCard: () -> Unit,
    onOpenVacationSchedule: () -> Unit,
    onOpenTimers: () -> Unit,
    onOpenBatonsDialog: () -> Unit,
    onOpenAlarm: () -> Unit,
    onOpenCameraWall: () -> Unit,
    onOpenPromiseDialog: () -> Unit,
    onCaptureMoodReq: (CaptureMoodReq) -> Unit,
    onManageMood: (SavedScene) -> Unit,
) {
    val entities = env.entities
    val areas = env.areas
    val areaOf = env.areaOf
    val appConfig = env.appConfig
    val homeZone = env.homeZone
    val unitPrefs = env.unitPrefs
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val livingNowMs = clockMinute()
    val activeBrainState = if (env.useHaBrain) env.haBrainState else null
    val batonStatuses = remember(appConfig, entities, homeZone, activeBrainState, livingNowMs / 60_000L) {
        HouseholdLivingEngine.evaluateBatons(config = appConfig, entities = entities, nowMs = livingNowMs, zone = homeZone, haBrainState = activeBrainState)
    }
    var runwayDismissedKey by remember { mutableStateOf("") }
    val nextTimedEvent = remember(upcomingEvents, livingNowMs) {
        upcomingEvents.firstOrNull { !it.allDay && it.start.toInstant().toEpochMilli() > livingNowMs }
    }
    val runwayPlan = remember(nextTimedEvent, entities, appConfig, livingNowMs, homeZone) {
        val evObj = nextTimedEvent ?: return@remember null
        val en = EnergyNow(entities, appConfig)
        HouseRunwayEngine.evaluate(
            HouseRunwayEngine.RunwayInput(
                eventTitle = evObj.summary,
                eventStartMs = evObj.start.toInstant().toEpochMilli(),
                weatherCondition = EntityResolver.currentWeatherCondition(appConfig, entities),
                ev = en.primaryEv,
                nowMs = livingNowMs,
                homeZone = homeZone,
            ),
        )
    }
    var dismissedSlipIds by remember { mutableStateOf(emptySet<String>()) }
    val slipstreamCues = remember(batonStatuses, fridgeTodoEntity?.state, appConfig.entities.lifeEventModes, livingNowMs, homeZone, dismissedSlipIds, entities) {
        val overdueBaton = batonStatuses.firstOrNull { it.isOverdue && !it.isDone }?.baton?.title
        val openShop = fridgeTodoEntity?.state?.toIntOrNull() ?: 0
        val muted = LifeEventModesEngine.mutedAreaIds(appConfig, livingNowMs)
        val anyPlayerPaused = entities.values.any { it.domain == "media_player" && it.state == "paused" }
        val nowSec = livingNowMs / 1000.0
        val recentArrival = entities.values.any {
            it.domain == "person" && it.state.equals("home", ignoreCase = true) && (nowSec - it.lastChanged) in 0.0..1200.0
        }
        ChoreSlipstreamEngine.evaluate(
            ChoreSlipstreamEngine.SlipstreamInput(
                movieJustPaused = anyPlayerPaused, justArrivedHome = recentArrival,
                overdueEveningBatonLabel = overdueBaton, openShoppingCount = openShop,
                mutedAreaIds = muted, nowMs = livingNowMs, homeZone = homeZone,
            ),
        ).filterNot { it.id in dismissedSlipIds }
    }
    var empathyApplied by remember { mutableStateOf(false) }
    var empathyDismissed by remember { mutableStateOf(false) }
    val empathyPlan = remember(appConfig.entities.lifeEventModes, livingNowMs, homeZone) {
        val sickActive = LifeEventModesEngine.activeModes(appConfig, livingNowMs).any { it.kind == LifeEventModesEngine.KIND_SICK_DAY }
        EmpathyPulseEngine.evaluate(EmpathyPulseEngine.EmpathyInput(sickOrRestDayActive = sickActive, nowMs = livingNowMs, homeZone = homeZone))
    }
    val safetyPlugAlerts = remember(appConfig, entities, livingNowMs / 60_000L) {
        HousingModesEngine.evaluateSafetyPlugs(appConfig, entities, livingNowMs)
    }
    val petStatus = remember(appConfig, entities, areas, areaOf) {
        HouseholdLivingEngine.evaluatePetGuardian(appConfig, entities, areas, areaOf)
    }
    val kidRoutines = remember(appConfig, entities, weatherFacts, env.haUser?.id, homeZone, livingNowMs / 60_000L) {
        val rainSoon = rainWarning(weatherFacts, entities) != null
        HouseholdLivingEngine.evaluateKidRoutines(
            routines = appConfig.entities.kidRoutines, entities = entities, rainSoon = rainSoon,
            outsideTempC = topWeatherTemp, currentUserId = env.haUser?.id, nowMs = livingNowMs, zone = homeZone,
        ).filter { it.isActiveWindow || it.doneCount > 0 || env.forcedKidMode }
    }
    val sharedAppliances = remember(appConfig, entities, activeBrainState, livingNowMs / 60_000L) {
        HousingModesEngine.evaluateSharedAppliances(config = appConfig, entities = entities, nowMs = livingNowMs, haBrainState = activeBrainState)
    }
    val mouldDismissRev = MouldDismissStore.revision
    val attnCtx = LocalContext.current
    val showAttention = remember(entities, areas, areaOf, mouldDismissRev, unitPrefs) {
        com.houseconsole.app.ui.hasAttention(entities, areas, areaOf, attnCtx, unitPrefs = unitPrefs)
    }
    val showBedtime = isBedtimeNow()
    val activeVehicles = remember(appConfig, entities) { EntityResolver.activeVehicles(appConfig, entities) }
    val parkingId = remember(appConfig, entities) { EntityResolver.parkingWatchId(appConfig, entities) }
    val primaryLock = remember(appConfig, entities) { EntityResolver.primaryLock(appConfig, entities) }
    val showSecurity = remember(appConfig, entities, primaryLock) {
        primaryLock != null || EntityResolver.primaryAlarm(entities) != null || EntityResolver.cameras(entities).isNotEmpty()
    }
    val showCalendars = remember(entities) { EntityResolver.calendars(entities).isNotEmpty() }
    val showPower = remember(entities) { hasEnergyData(entities) }
    val showAir = remember(entities) { hasAirQualityData(entities) }
    val showNowPlaying = remember(entities) { entities.values.any { it.domain == "media_player" && it.state == "playing" } }
    val lightsOnCount = remember(env.summaries) { env.summaries.sumOf { it.lightsOn } }
    val lightsTotalCount = remember(env.summaries) { env.summaries.sumOf { it.lights } }
    val predictedActions = remember(appConfig, entities, areas, areaOf, detectedRoom?.areaId, predictiveLearning, homeZone, livingNowMs / 60_000L) {
        PredictiveActionEngine.evaluate(
            config = appConfig, entities = entities, areas = areas, areaOf = areaOf,
            currentAreaId = detectedRoom?.areaId, learning = predictiveLearning, nowMs = livingNowMs, zoneId = homeZone,
        )
    }
    val activeLifeModes = remember(appConfig.entities.lifeEventModes, livingNowMs / 60_000L) { LifeEventModesEngine.activeModes(appConfig, livingNowMs) }
    val stormSurvivalStatus = remember(appConfig, entities, livingNowMs / 60_000L) { LifeEventModesEngine.evaluateStormSurvival(appConfig, entities, livingNowMs) }
    var morningDismissedDate by remember { mutableStateOf("") }
    val nowZonedOverview = remember(livingNowMs / 60_000L, homeZone) { Instant.ofEpochMilli(livingNowMs).atZone(homeZone) }
    val todayMorningKey = nowZonedOverview.toLocalDate().toString()
    val calMorningTitles = remember(entities) { EntityResolver.calendars(entities).mapNotNull { it.str("message")?.takeIf { m -> m.isNotBlank() } } }
    val morningBrief = remember(appConfig, entities, areas, areaOf, calMorningTitles, nowZonedOverview, env.forcedKidMode, env.guestActive) {
        if (env.forcedKidMode || env.guestActive) null
        else MorningWhisperEngine.evaluate(config = appConfig, entities = entities, areas = areas, areaOf = areaOf, calendarSummaries = calMorningTitles, now = nowZonedOverview, unitPrefs = unitPrefs)
    }
    val wallMoments = remember(entities, appConfig, livingNowMs / 60_000L, homeZone) {
        HouseholdDFeatures.evaluateWallMoments(entities, appConfig, livingNowMs, nowZonedOverview.hour)
    }
    val dockClearance = LocalBottomDockClearance.current
    androidx.activity.compose.BackHandler(overviewEditMode) { onOverviewEditModeChange(false) }
    val gridState = rememberLazyStaggeredGridState()
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Adaptive(if (env.wide) 360.dp else 2000.dp),
        state = gridState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp + navBottom + dockClearance),
        verticalItemSpacing = 14.dp,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (showAttention) item(key = "overview_attention", span = FullLine) {
            AttentionStrip(
                entities = entities, areas = areas, areaOf = areaOf,
                onOpenSecurity = { env.onNavigate(Tab.Security) }, onOpenArea = env.onNavigateToArea,
                onLockDoor = { lockId -> env.runHa("lock door") { env.app.ha.callService("lock", "lock", lockId) } },
                onMitigateMould = { risk, preferDry -> env.cmd.mitigateMouldRisk(risk, preferDry) },
            )
        }
        val vacationActiveNow = EntityResolver.vacationStatus(config = appConfig, entities = entities, simulatorActive = env.vacationActive).active
        if (vacationActiveNow) {
            item(key = "overview_vacation_mode", span = FullLine) {
                val status = EntityResolver.vacationStatus(config = appConfig, entities = entities, simulatorActive = env.vacationActive, nowSec = clockMinute() / 1000.0)
                val canTurnOff = status.toggleEntityId != null || status.simulatorEnabled
                VacationModeBanner(
                    status = status,
                    onTurnOff = if (canTurnOff) ({
                        status.toggleEntityId?.let { id -> env.runHa("turn off ${status.title.lowercase()}") { env.app.ha.callService(id.substringBefore('.'), "turn_off", id) } }
                        if (status.simulatorEnabled) env.assistant.setVacation(appConfig.entities.vacation.copy(enabled = false))
                    }) else null,
                    onOpenSchedule = onOpenVacationSchedule, onOpenSecurity = { env.onNavigate(Tab.Security) },
                )
            }
        }
        if (posEnabled && detectedRoom != null && !env.forcedKidMode) {
            val matchedSummary = env.summaries.firstOrNull {
                (detectedRoom.areaId != null && it.area.id == detectedRoom.areaId) ||
                    it.area.name.equals(detectedRoom.roomName, ignoreCase = true) ||
                    it.area.id.equals(detectedRoom.roomName, ignoreCase = true)
            }
            if (matchedSummary != null) {
                item(key = "overview_follow_me_room", span = FullLine) {
                    val tc = LocalWc.current
                    Row(
                        Modifier.rise().fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tc.accent.copy(alpha = 0.11f))
                            .border(1.dp, tc.accent.copy(alpha = 0.30f), RoundedCornerShape(16.dp))
                            .clickable { env.onNavigateToArea(matchedSummary.area.id) }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MdiIcon("crosshairs-gps", tc.accent, Modifier.size(18.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Near ${matchedSummary.area.name}", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = tc.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${(detectedRoom.confidence * 100).toInt()}% confidence · Follow-Me active", style = WcType.bodySm, color = tc.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(
                            if (autoMorphRoom) "Pause Auto" else "Open Room",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = tc.onAccent, maxLines = 1, softWrap = false,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(tc.accent).clickable {
                                if (autoMorphRoom) env.app.positioning.setAutoMorphRoom(false) else env.onNavigateToArea(matchedSummary.area.id)
                            }.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        if (wallMoments.isNotEmpty()) item(key = "overview_wall_moments", span = FullLine) { WallMomentStrip(wallMoments) }
        if (appConfig.entities.sharedTimers.any { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }) {
            item(key = "overview_active_timers", span = FullLine) {
                ActiveTimerStrip(
                    timers = appConfig.entities.sharedTimers, onOpenTimers = onOpenTimers,
                    onDismissTimer = { tid -> env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = appConfig.entities.sharedTimers.filterNot { it.id == tid })) },
                )
            }
        }
        val activeMorning = morningBrief?.takeIf { morningDismissedDate != todayMorningKey }
        val activeRunway = runwayPlan?.takeIf { "${nextTimedEvent?.summary}_${nextTimedEvent?.start}" != runwayDismissedKey }
        val activeEmpathy = empathyPlan?.takeIf { !empathyDismissed }
        if (activeMorning != null || activeRunway != null || slipstreamCues.isNotEmpty() || activeEmpathy != null) {
            item(key = "overview_todays_highlights", span = FullLine) {
                TodaysHighlightsCard(
                    todayKey = todayMorningKey, isTablet = env.isTabletMode, morningBrief = activeMorning,
                    runwayPlan = activeRunway, slipstreamCues = slipstreamCues, empathyPlan = activeEmpathy, empathyApplied = empathyApplied,
                    onListenMorning = { intercomPlayer.speakText(it) }, onDismissMorning = { morningDismissedDate = todayMorningKey },
                    onPrepRunway = {
                        appConfig.entities.resolvedEvs().firstOrNull()?.climate?.takeIf { it.isNotBlank() }?.let { evClim ->
                            env.runHa("Pre-condition EV") { env.app.ha.callService("climate", "turn_on", evClim) }
                        }
                        runwayDismissedKey = "${nextTimedEvent?.summary}_${nextTimedEvent?.start}"
                    },
                    onDismissRunway = { runwayDismissedKey = "${nextTimedEvent?.summary}_${nextTimedEvent?.start}" },
                    onTriggerSlipstream = { cue ->
                        val aid = cue.targetAreaId ?: return@TodaysHighlightsCard
                        val roomLights = entities.values.filter { areaOf[it.id] == aid && it.domain == "light" && it.available }
                        if (roomLights.isNotEmpty()) {
                            val payload = LightDynamics.withTransition(buildJsonObject { put("brightness_pct", JsonPrimitive(cue.cueGlowPct)); put("color_temp_kelvin", JsonPrimitive(cue.cueKelvin)) }, 3)
                            env.runHa("Slipstream path") { env.app.ha.callService("light", "turn_on", roomLights.map { it.id }, payload) }
                        }
                    },
                    onDismissSlipstream = { cid -> dismissedSlipIds = dismissedSlipIds + cid },
                    onApplyEmpathy = {
                        val lit = entities.values.filter { it.domain == "light" && it.on && it.available && it.attrs["entity_id"] == null }
                        if (lit.isNotEmpty()) {
                            env.recordUndo("Rested mode lighting", lit)
                            val payload = LightDynamics.withTransition(
                                buildJsonObject {
                                    put("brightness_pct", JsonPrimitive(activeEmpathy?.pathwayDimPct ?: 35))
                                    put("color_temp_kelvin", JsonPrimitive(activeEmpathy?.pathwayKelvin ?: 2700))
                                },
                                activeEmpathy?.fadeSec ?: 3,
                            )
                            env.runHa("Rested mode") { env.app.ha.callService("light", "turn_on", lit.map { it.id }, payload) }
                        }
                        empathyApplied = true
                    },
                    onUndoEmpathy = {
                        empathyApplied = false
                        pendingUndo?.let { u ->
                            val restore = SceneSnapshotter.buildRestoreCalls(u.states)
                            if (restore.isNotEmpty()) env.runHa("Undo rested mode") { env.app.ha.executeServiceCalls(restore) }
                            onClearPendingUndo()
                        }
                    },
                    onDismissEmpathy = { empathyDismissed = true },
                )
            }
        }
        if (safetyPlugAlerts.isNotEmpty()) {
            item(key = "overview_safety_plugs", span = FullLine) {
                RenterSafetyAlertBanner(alerts = safetyPlugAlerts) { al -> env.runHa("turn off ${al.displayName}") { env.app.ha.executeServiceCalls(listOf(al.shutoffCall)) } }
            }
        }
        item(key = "overview_hero_header", span = FullLine) {
            HomeHeroHeader(
                entities = entities, lightsOn = lightsOnCount, lightsTotal = lightsTotalCount,
                alert = rainWarning(weatherFacts, entities), onGo = env.onNavigate,
                onRun = { calls -> env.runHa("home action") { calls.forEach { (d, sv, data) -> env.app.ha.service(d, sv, data) } } },
                onOpenPreFlight = if (env.activeAccessPolicy == null && !env.forcedKidMode) onOpenPreFlight else null,
                onOpenHomeSwitcher = if (!env.forcedKidMode) onOpenHomeSwitcher else null,
                onOpenGuestPack = if (!env.forcedKidMode) onOpenGuestPack else null,
                onCustomizeOverview = if (!env.forcedKidMode) ({ onOverviewEditModeChange(!overviewEditMode) }) else null,
            )
        }
        val nowZoned = ZonedDateTime.now(homeZone)
        val planApproval = appConfig.entities.dayPlanApproval
        val planToday = dayPlan?.takeIf { it.dateIso == nowZoned.toLocalDate().toString() }
        val planTodayApproval = planToday != null && planApproval.dateIso == planToday.dateIso
        val planSkipped = planTodayApproval && planApproval.skipped
        val planDisabled = if (planTodayApproval) planApproval.disabledStepIds.toSet() else emptySet()
        val nowMinuteOfDay = nowZoned.hour * 60 + nowZoned.minute
        val remainingPlanSteps = planToday?.steps?.count { s ->
            s.id !in planDisabled && "${planToday.dateIso}:${s.id}" !in executedSteps && nowMinuteOfDay <= s.timeMinute + 20
        } ?: 0
        val baseKeys = overviewLayout.visibleKeys()
        val (contextKeys, contextBadgeLabel) = if (!overviewEditMode && overviewLayout.autoReorderWhenAway) {
            HouseIntelligence.smartContextOrder(baseKeys = baseKeys, entities = entities, hourOfDay = nowZoned.hour)
        } else baseKeys to null
        if (overviewEditMode && !env.forcedKidMode) {
            item(key = "overview_edit_bar", span = FullLine) {
                OverviewEditBar(
                    contextLabel = contextBadgeLabel, autoContextEnabled = overviewLayout.autoReorderWhenAway, hiddenCount = overviewLayout.hidden.size,
                    onToggleAutoContext = { val next = overviewLayout.copy(autoReorderWhenAway = !overviewLayout.autoReorderWhenAway); onOverviewLayoutChange(next); overviewLayoutStore.save(next) },
                    onAddCard = onOpenAddOverviewCard, onOpenListEditor = onOpenCustomizeOverview,
                    onApplyCalmPreset = { val calm = calmFamilyOverviewLayout(); onOverviewLayoutChange(calm); overviewLayoutStore.save(calm); onOverviewEditModeChange(false) },
                    onDone = { onOverviewEditModeChange(false) },
                )
            }
        }
        overviewGridCardItems(
            env = env, consoleSettings = consoleSettings, onSaveConsoleSettings = onSaveConsoleSettings, weatherFacts = weatherFacts,
            nowFeed = nowFeed, oneButton = oneButton, vacationActiveNow = vacationActiveNow, detectedRoom = detectedRoom,
            livingNowMs = livingNowMs, nowZoned = nowZoned, planToday = planToday, planApproval = planApproval,
            planSkipped = planSkipped, remainingPlanSteps = remainingPlanSteps, executedSteps = executedSteps,
            predictedActions = predictedActions, predictiveStore = predictiveStore, onPredictiveLearningChange = onPredictiveLearningChange,
            activeLifeModes = activeLifeModes, stormSurvivalStatus = stormSurvivalStatus, careHomeGlances = careHomeGlances,
            onRefreshCareHomes = onRefreshCareHomes, onSwitchHomeProfile = onSwitchHomeProfile,
            fridgeTodoEntity = fridgeTodoEntity, fridgeTodoItems = fridgeTodoItems, onFridgeTodoItemsChange = onFridgeTodoItemsChange,
            onRefreshFridgeTodos = onRefreshFridgeTodos, petStatus = petStatus, kidRoutines = kidRoutines, batonStatuses = batonStatuses,
            sharedAppliances = sharedAppliances, haNotifications = haNotifications, onDismissHaNotification = onDismissHaNotification,
            scrapbook = scrapbook, scrapbookEntries = scrapbookEntries, broadcastHistory = broadcastHistory, intercomPlayer = intercomPlayer,
            onRebroadcastHistory = onRebroadcastHistory, onSendIntercomText = onSendIntercomText, onSendIntercomVoice = onSendIntercomVoice,
            media = media, showNowPlaying = showNowPlaying,
            showPresence = EntityResolver.people(entities).isNotEmpty(),
            showScenes = discoverScenesAndScripts(entities).isNotEmpty() || appConfig.entities.savedScenes.isNotEmpty() || entities.values.any { it.domain == "light" && it.available },
            thermalAdvice = solarThermalAdvice(weatherFacts, entities, unitPrefs), showBedtime = showBedtime, showCalendars = showCalendars,
            showPower = showPower, activeVehicles = activeVehicles, parkingId = parkingId, showParking = parkingId != null,
            showAir = showAir, primaryLock = primaryLock, showSecurity = showSecurity, lightsOnCount = lightsOnCount,
            lightsTotalCount = lightsTotalCount, contextKeys = contextKeys, defsByKey = DEFAULT_OVERVIEW_CARDS_BY_KEY,
            overviewLayout = overviewLayout, overviewLayoutStore = overviewLayoutStore, onOverviewLayoutChange = onOverviewLayoutChange,
            overviewEditMode = overviewEditMode, onSweepReceipt = onSweepReceipt, onRunFeedAction = onRunFeedAction,
            onToggleBatonStatus = onToggleBatonStatus, onQuickActivateLifeMode = onQuickActivateLifeMode,
            onEndLifeEventMode = onEndLifeEventMode, onOpenStormSheet = onOpenStormSheet, onOpenBatonsDialog = onOpenBatonsDialog,
            onOpenAlarm = onOpenAlarm, onOpenCameraWall = onOpenCameraWall, onOpenPromiseDialog = onOpenPromiseDialog,
            onCaptureMoodReq = onCaptureMoodReq, onManageMood = onManageMood,
        )
    }
}
