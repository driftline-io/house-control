package com.houseconsole.app

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.houseconsole.app.assistant.BrainLogSync
import com.houseconsole.app.assistant.HomeAdmin
import com.houseconsole.app.assistant.PersonRhythm
import com.houseconsole.app.assistant.VacationLightHistoryState
import com.houseconsole.app.assistant.WeeklyDigest
import com.houseconsole.app.assistant.formatMinute
import com.houseconsole.app.core.ApplianceAnomalyEngine
import com.houseconsole.app.core.CircadianTuckInEngine
import com.houseconsole.app.core.EntityDoctorAdapter
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ui.AssistantSettingsDialog
import com.houseconsole.app.ui.BrainActivityLogDialog
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.FamilyRhythmDialog
import com.houseconsole.app.ui.HomeAdminDialog
import com.houseconsole.app.ui.HomeHealthDialog
import com.houseconsole.app.ui.MediaLibraryDialog
import com.houseconsole.app.ui.SeniorFamilyChatDialog
import com.houseconsole.app.ui.SeniorScheduleDialog
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.TimersAlarmsDialog
import com.houseconsole.app.ui.VacationScheduleDialog
import com.houseconsole.app.ui.WeeklyDigestDialog
import java.time.ZonedDateTime

@Composable
internal fun ConsoleToolDialogsHost(
    env: MainConsoleEnv,
    wallLikeDisplay: Boolean,
    activeTab: Tab,
    ownerSel: String?,
    onOwnerSelChange: (String?) -> Unit,
    onKidModeChange: (Boolean) -> Unit,
    brainOn: Boolean,
    onBrainOnChange: (Boolean) -> Unit,
    vacationHistory: VacationLightHistoryState,
    vacationHistoryRefreshing: Boolean,
    localAlarms: List<LocalAlarm>,
    browseLibraryPlayerId: String?,
    rhythms: List<PersonRhythm>,
    weeklyDigest: WeeklyDigest.Digest?,
    upcomingEvents: List<Event>,
    familyMessages: List<FamilyMessage>,
    openSeniorSchedule: Boolean,
    onDismissSeniorSchedule: () -> Unit,
    openSeniorChat: Boolean,
    onDismissSeniorChat: () -> Unit,
    onPlaySeniorVoice: ((FamilyMessage) -> Unit)? = null,
    playingSeniorMessageId: String? = null,
    onStopSeniorVoice: (() -> Unit)? = null,
    openAssistant: Boolean,
    onOpenAssistant: () -> Unit,
    onDismissAssistant: () -> Unit,
    openBrainLog: Boolean,
    onOpenBrainLog: () -> Unit,
    onDismissBrainLog: () -> Unit,
    openVacationSchedule: Boolean,
    onOpenVacationSchedule: () -> Unit,
    onDismissVacationSchedule: () -> Unit,
    openHealth: Boolean,
    onOpenHealth: () -> Unit,
    onDismissHealth: () -> Unit,
    openTimers: Boolean,
    onDismissTimers: () -> Unit,
    openMediaLibrary: Boolean,
    onDismissMediaLibrary: () -> Unit,
    openRhythm: Boolean,
    onOpenRhythm: () -> Unit,
    onDismissRhythm: () -> Unit,
    openAdmin: Boolean,
    onOpenAdmin: () -> Unit,
    onDismissAdmin: () -> Unit,
    openDigest: Boolean,
    onOpenDigest: () -> Unit,
    onDismissDigest: () -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    val sharedTimers = appConfig.entities.sharedTimers
    if (openSeniorSchedule) {
        SeniorScheduleDialog(homeName = env.homeName, events = upcomingEvents, homeZone = env.homeZone, onClose = onDismissSeniorSchedule)
    }
    if (openSeniorChat) {
        val peoplePairs = remember(entities) {
            EntityResolver.people(entities).map { it.id to it.name }
        }
        SeniorFamilyChatDialog(
            messages = familyMessages,
            homeZone = env.homeZone,
            onSendMessage = if (!env.guestActive) ({ text ->
                runCatching {
                    env.app.ha.sendFamilyMessage(
                        senderPersonId = env.familySenderId,
                        senderName = env.familySenderName,
                        senderDeviceId = env.deviceId,
                        recipientPersonId = FamilyMessaging.FAMILY_GROUP_ID,
                        recipientName = "Family Chat",
                        text = text,
                    )
                }
            }) else null,
            onClose = onDismissSeniorChat,
            selfPersonId = env.familySenderId,
            people = peoplePairs,
            onSendDirectMessage = if (!env.guestActive) ({ peerId, peerName, text ->
                runCatching {
                    env.app.ha.sendFamilyMessage(
                        senderPersonId = env.familySenderId,
                        senderName = env.familySenderName,
                        senderDeviceId = env.deviceId,
                        recipientPersonId = peerId,
                        recipientName = peerName,
                        text = text,
                    )
                }
            }) else null,
            onPlayVoice = onPlaySeniorVoice,
            playingMessageId = playingSeniorMessageId,
            onStopVoice = onStopSeniorVoice,
        )
    }
    val brainStatusText = when {
        env.brainStatus.active -> "● This device is the active house brain"
        env.brainStatus.otherName != null -> "● House brain running on ${env.brainStatus.otherName}"
        env.brainStatus.thisDevice -> "Starting… (another brain may be active)"
        else -> "○ No house brain running — suggestions only appear while the app is open"
    }
    if (openAssistant) {
        val recentBrainCount = remember(env.brainLogs) {
            val cutoff = System.currentTimeMillis() - 86_400_000L
            env.brainLogs.count { it.ts >= cutoff && BrainLogSync.isBrainAction(it) }
        }
        AssistantSettingsDialog(
            people = if (wallLikeDisplay) emptyList() else EntityResolver.people(entities),
            areas = env.areas,
            ownerId = if (wallLikeDisplay) null else ownerSel,
            kidMode = env.kidMode,
            brainEnabled = brainOn,
            brainStatus = brainStatusText,
            notifyPhones = appConfig.entities.notifyPhones,
            rhythmAlerts = appConfig.entities.rhythmAlerts,
            wellbeingAreas = appConfig.entities.wellbeingAreas,
            wellbeingByHour = appConfig.entities.wellbeingByHour,
            preCoolHotTempC = appConfig.entities.preCoolHotTempC,
            circadian = appConfig.entities.circadian,
            vacation = appConfig.entities.vacation,
            autonomy = appConfig.entities.autonomy,
            onOwner = { env.assistant.setOwner(it); onOwnerSelChange(it) },
            onKidMode = { on -> env.assistant.setKidMode(on); onKidModeChange(on) },
            onBrain = { on -> env.assistant.setBrainEnabled(on); onBrainOnChange(on) },
            onNotifyPhones = { env.assistant.setNotifyPhones(it) },
            onRhythmAlerts = { env.assistant.setRhythmAlerts(it) },
            onWellbeing = { ids, h -> env.assistant.setWellbeing(ids, h) },
            onPreCoolHotTemp = { env.assistant.setPreCoolHotTemp(it) },
            onCircadian = { env.assistant.setCircadian(it) },
            onRunTuckIn = if (env.activeAccessPolicy == null && !env.forcedKidMode) ({
                val tuck = CircadianTuckInEngine.buildTuckInPlan(appConfig, entities, env.areas, env.areaOf)
                if (tuck.calls.isNotEmpty()) {
                    env.recordUndo("House Tuck-In (${tuck.calls.size} actions)", tuck.calls.mapNotNull { entities[it.entityId] })
                    env.runHa("House Tuck-In") { env.app.ha.executeServiceCalls(tuck.calls) }
                }
            }) else null,
            onVacation = { env.assistant.setVacation(it) },
            onAutonomy = { key, lv -> env.assistant.setAutonomy(key, lv) },
            onOpenRhythm = onOpenRhythm,
            onOpenAdmin = onOpenAdmin,
            onOpenDigest = onOpenDigest,
            onOpenHealth = onOpenHealth,
            onOpenVacationSchedule = onOpenVacationSchedule,
            onOpenBrainLog = onOpenBrainLog,
            recentBrainCount = recentBrainCount,
            onClose = onDismissAssistant,
        )
    }
    if (openBrainLog) {
        BrainActivityLogDialog(
            entries = env.brainLogs,
            brainStatus = brainStatusText,
            areas = env.areas,
            areaOf = env.areaOf,
            has3d = env.canUse3d,
            currencySymbol = appConfig.entities.tariff.currencySymbol,
            onRefresh = { env.assistant.refreshBrainLog() },
            onUndo = { calls, label -> env.runHa("undo $label") { env.app.ha.executeServiceCalls(calls, recordHabit = false) } },
            onShowIn3d = env.onOpen3d,
            onOpenRules = if (!openAssistant) ({ onDismissBrainLog(); onOpenAssistant() }) else null,
            onClose = onDismissBrainLog,
        )
    }
    if (openVacationSchedule) {
        VacationScheduleDialog(
            config = appConfig,
            vacationConfig = appConfig.entities.vacation,
            vacationSimulating = env.vacationActive,
            history = vacationHistory,
            historyRefreshing = vacationHistoryRefreshing,
            entities = entities,
            areas = env.areas,
            areaOf = env.areaOf,
            homeZone = env.homeZone,
            onUpdateVacation = { env.assistant.setVacation(it) },
            onRefreshHistory = { env.assistant.refreshVacationHistory(force = true) },
            onToggleHaEntity = { id, turnOn ->
                val domain = id.substringBefore('.')
                env.runHa(if (turnOn) "turn on vacation mode" else "turn off vacation mode") {
                    env.app.ha.callService(domain, if (turnOn) "turn_on" else "turn_off", id)
                }
            },
            onOpenSecurity = if (activeTab != Tab.Security) ({ env.onNavigate(Tab.Security) }) else null,
            onDismiss = onDismissVacationSchedule,
        )
    }
    if (openHealth) {
        val healthAnoms = remember(appConfig, entities, env.homeZone) {
            ApplianceAnomalyEngine.detect(appConfig, entities, zoneId = env.homeZone)
        }
        val doctorReport = remember(appConfig.entities, entities, env.areaOf, env.isHaAdmin, env.guestActive, env.forcedKidMode) {
            if (env.isHaAdmin && !env.guestActive && !env.forcedKidMode) {
                EntityDoctorAdapter.scan(appConfig.entities, entities, env.areaOf)
            } else null
        }
        HomeHealthDialog(
            report = env.healthReport,
            anomalies = healthAnoms,
            doctorReport = doctorReport,
            onInstallUpdate = { id -> env.runHa("install update $id") { env.app.ha.callService("update", "install", id) } },
            onSetBatteryType = { id, type -> env.assistant.setBatteryType(id, type) },
            onConfirmApplyPatch = if (env.isHaAdmin && !env.guestActive && !env.forcedKidMode) {
                { patch ->
                    val fixed = EntityDoctorAdapter.applyPatch(appConfig.entities, patch)
                    env.saveAndSyncEntityConfig(fixed)
                }
            } else null,
            onClose = onDismissHealth,
        )
    }
    if (openTimers) {
        TimersAlarmsDialog(
            timers = sharedTimers,
            alarms = localAlarms,
            onStartTimer = { lbl, durSec ->
                val tm = SharedTimer("tm_${System.currentTimeMillis()}", lbl, durSec, System.currentTimeMillis() + durSec * 1000L, createdBy = Build.MODEL)
                env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.dismissed } + tm))
            },
            onPauseResumeTimer = { tid ->
                val now = System.currentTimeMillis()
                val next = sharedTimers.map { tm ->
                    if (tm.id != tid) tm
                    else if (tm.isPaused) tm.copy(endEpochMs = now + tm.pausedRemainingSec * 1000L, pausedRemainingSec = 0)
                    else tm.copy(endEpochMs = 0L, pausedRemainingSec = tm.remainingSec(now).coerceAtLeast(1))
                }
                env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = next))
            },
            onAddMinuteTimer = { tid ->
                val now = System.currentTimeMillis()
                val next = sharedTimers.map { tm ->
                    if (tm.id != tid) tm
                    else if (tm.isPaused) tm.copy(pausedRemainingSec = tm.pausedRemainingSec + 60, durationSec = tm.durationSec + 60)
                    else tm.copy(endEpochMs = maxOf(tm.endEpochMs, now) + 60_000L, durationSec = tm.durationSec + 60, dismissed = false)
                }
                env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = next))
            },
            onDeleteTimer = { tid -> env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.id == tid })) },
            onSaveAlarms = { next -> env.app.kioskPrefs.setAlarms(next) },
            onClose = onDismissTimers,
        )
    }
    if (openMediaLibrary) {
        MediaLibraryDialog(entities = entities, initialPlayerId = browseLibraryPlayerId, ha = env.app.ha, proxyArt = { p -> env.app.ha.proxyImage(p) }, onClose = onDismissMediaLibrary)
    }
    if (openRhythm) {
        FamilyRhythmDialog(
            rhythms = rhythms,
            wake = env.assistant.memory.typicalWake(env.homeZone)?.let { formatMinute(it.minuteOfDay) },
            bed = env.assistant.memory.typicalBedtime(env.homeZone)?.let { formatMinute(it.minuteOfDay) },
            onClose = onDismissRhythm,
        )
    }
    if (openAdmin) {
        HomeAdminDialog(
            tasks = appConfig.entities.maintenanceTasks,
            acHours = env.assistant.acHours(),
            lowBatteries = HomeAdmin.lowBatteries(entities),
            onDone = { env.assistant.markMaintenanceDone(it) },
            onRemove = { env.assistant.removeMaintenanceTask(it) },
            onAdd = { title, days -> env.assistant.addMaintenanceTask(title, days) },
            onClose = onDismissAdmin,
        )
    }
    if (openDigest) {
        val d = weeklyDigest ?: WeeklyDigest.build(env.assistant.logEntries(), emptyList(), ZonedDateTime.now(), appConfig.entities.tariff.currencySymbol)
        WeeklyDigestDialog(d, onDismissDigest)
    }
}
