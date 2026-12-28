package com.houseconsole.app.assistant

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.CircadianConfig
import com.houseconsole.app.core.EnergyAutoJob
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.HouseIntelligence
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.LiveProgressNotifier
import com.houseconsole.app.core.MaintenanceTask
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.IntercomDeviceIdentity
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.widget.HouseStatusWidgetProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.coroutines.resume

/**
 * The always-on household brain. It runs inside the app process on every device (so suggestions are
 * live wherever the app is open), and on the device designated as the **House Brain** (typically the
 * always-on wall tablet, kept alive by [BrainService]) it also:
 *  - executes actions the family has trusted it with (the autonomy ladder) and approved plan steps,
 *  - pushes important alerts to every family phone via Home Assistant's mobile_app notify services,
 *  - publishes a heartbeat (`sensor.house_console_brain`) so other devices know a brain is running.
 */
class AssistantEngine(private val app: HouseApp) {

    data class BrainStatus(
        val thisDevice: Boolean = false,
        val active: Boolean = false,
        val otherName: String? = null,
        val lastBeatMs: Long? = null,
    )

    companion object {
        private const val TAG = "AssistantEngine"
        const val BRAIN_ENTITY = "sensor.house_console_brain"
        private const val DAY = 86_400_000L
        private const val ONE_BUTTON_DISMISS_MS = 4 * 3_600_000L
        private const val ONE_BUTTON_DISMISS_PREFIX = "one_button:"
    }

    private val prefs = app.getSharedPreferences("assistant", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    /** Always evaluate schedules & Vacation replay in Home Assistant's home timezone (not travel timezone). */
    private val zone: ZoneId get() = app.ha.homeZone.value
    private val deviceId by lazy { IntercomDeviceIdentity.deviceId(app) }

    private val memoryFile = File(app.filesDir, "assistant_memory.json")
    private val habitsFile = File(app.filesDir, "assistant_habits.json")
    private val logFile = File(app.filesDir, "assistant_log.json")
    private val vacationHistoryFile = File(app.filesDir, "vacation_light_history.json")

    val memory = RoutineMemory(readFile(memoryFile) { json.decodeFromString(MemoryState.serializer(), it) } ?: MemoryState())
    val habits = HabitPredictor(readFile(habitsFile) { json.decodeFromString(HabitState.serializer(), it) } ?: HabitState())
    private val referee = ComfortReferee()
    private val arrivalTracker = HouseholdMagic.ArrivalTracker()
    private val plugTracker = HouseholdMagic.SmartPlugCycleTracker()
    private val movieChoreoTracker = com.houseconsole.app.core.ChoreographyEngine.MovieChoreographyTracker()
    private val flowEngine = FlowEngine()
    val circadianEngine = CircadianEngine()
    private val vacationSimulator = VacationSimulator().apply {
        restoreSimulatedOn(prefs.getStringSet("vac_sim_on", emptySet()).orEmpty())
    }
    val lightScheduleRuntime = com.houseconsole.app.core.LightScheduleRuntime(app.ha, app.scope) { upd ->
        saveShared { cur -> cur.copy(lightSchedules = cur.lightSchedules.map { if (it.id == upd.id) upd else it }) }
    }
    private val overrideExpiryMutex = kotlinx.coroutines.sync.Mutex()
    private val firedOverrideKeys = com.houseconsole.app.kiosk.BoundedKeySet(maxSize = 512)
    private val log: MutableList<AssistantLogEntry> =
        (readFile(logFile) { json.decodeFromString(ListSerializer(AssistantLogEntry.serializer()), it) } ?: emptyList()).toMutableList()

    val logs = MutableStateFlow<List<AssistantLogEntry>>(synchronized(log) { log.toList() })
    val feed = MutableStateFlow<List<FeedItem>>(emptyList()); val oneButton = MutableStateFlow<OneButtonSuggestion?>(null)
    val plan = MutableStateFlow<DayPlan?>(null); val weatherFacts = MutableStateFlow<WeatherFacts?>(null)
    val events = MutableStateFlow<List<Event>>(emptyList()); val rhythm = MutableStateFlow<List<PersonRhythm>>(emptyList())
    val digest = MutableStateFlow<WeeklyDigest.Digest?>(null); val brain = MutableStateFlow(BrainStatus())
    val healthReport = MutableStateFlow(HomeHealthScanner.HealthReport()); val vacationActive = MutableStateFlow(false)
    val vacationHistory = MutableStateFlow(readFile(vacationHistoryFile) { json.decodeFromString(VacationLightHistoryState.serializer(), it) } ?: VacationLightHistoryState())
    val vacationHistoryRefreshing = MutableStateFlow(false); val energyJobEvals = MutableStateFlow<List<EnergyScheduler.JobEvaluation>>(emptyList())
    val feedback = MutableStateFlow(prefs.getString("feedback", null)?.let { runCatching { json.decodeFromString(FeedbackState.serializer(), it) }.getOrNull() } ?: FeedbackState())
    val executedSteps = MutableStateFlow<Set<String>>(prefs.getStringSet("plan_exec", emptySet())?.toSet() ?: emptySet())
    val plugCycles = MutableStateFlow<List<HouseholdMagic.PlugApplianceCycle>>(emptyList())

    fun clearLocalData() {
        synchronized(log) { log.clear() }; logs.value = emptyList(); feed.value = emptyList(); oneButton.value = null; plan.value = null; weatherFacts.value = null
        events.value = emptyList(); rhythm.value = emptyList(); digest.value = null; executedSteps.value = emptySet(); plugCycles.value = emptyList(); recentAuto.value = emptyList()
        autoDone.clear(); notified.clear(); loggedIds.clear(); brainCalls.clear(); firedOverrideKeys.clear(); homeAddresses = emptyList(); homeAddrCoordKey = null
        prefs.edit().clear().apply()
        listOf(memoryFile, habitsFile, logFile, vacationHistoryFile).forEach { runCatching { it.delete() } }
    }
    val recentAuto = MutableStateFlow<List<AutoDoneRecord>>(emptyList())
    val acHoursFlow = MutableStateFlow(0.0)

    private var started = false
    private var todayMaxTemp: Double? = null
    private var weekAhead: List<Pair<ZonedDateTime, String>> = emptyList()
    private val brainCalls = ArrayDeque<Pair<Long, String>>()
    private val autoDone: MutableMap<String, Long> = prefs.getString("auto_done", null)
        ?.let { runCatching { json.decodeFromString(MapSerializer(String.serializer(), Long.serializer()), it) }.getOrNull() }?.toMutableMap() ?: mutableMapOf()
    private val notified: MutableMap<String, Long> = prefs.getString("notified", null)
        ?.let { runCatching { json.decodeFromString(MapSerializer(String.serializer(), Long.serializer()), it) }.getOrNull() }?.toMutableMap() ?: mutableMapOf()
    private val loggedIds = mutableSetOf<String>()
    private val brainLogSyncLock = Any()
    private var brainLogSyncJob: kotlinx.coroutines.Job? = null
    private var lastBeatMs = 0L
    private var lastTickMs = 0L
    private var lastSaveMs = 0L
    @Volatile private var cachedSleepMetrics: List<HouseholdMagic.OvernightRoomMetrics>? = null
    @Volatile private var cachedSleepMetricsAtMs = 0L
    @Volatile private var cachedScrapbookEntries: List<Pair<Long, String>> = emptyList()
    @Volatile private var cachedScrapbookAtMs = 0L
    @Volatile private var lastVacationHistoryAttemptMs = 0L
    @Volatile private var lastVacationEveryoneAway: Boolean? = null
    @Volatile private var lastHaVacationActive: Boolean? = null
    @Volatile private var lastVacAutoSyncSig: String = prefs.getString("vac_auto_sync_sig", null).orEmpty()
    @Volatile private var lastVacAutoSyncAttemptMs: Long = 0L
    private var acMinutes = prefs.getFloat("ac_minutes", 0f).toDouble()
    @Volatile private var homeAddrCoordKey: String? = prefs.getString("home_addr_key", null)
    @Volatile private var homeAddresses: List<String> = prefs.getStringSet("home_addr_vals", emptySet())?.toList().orEmpty()
    private var geocodingCoordKey: String? = null

    /* ------------------------------------------------------------------ */
    /* DEVICE SETTINGS                                                    */
    /* ------------------------------------------------------------------ */

    fun brainEnabled(): Boolean = prefs.getBoolean(
        "brain_enabled",
        app.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false),
    )

    fun setBrainEnabled(on: Boolean) {
        prefs.edit().putBoolean("brain_enabled", on).apply()
        BrainService.sync(app)
        refresh()
    }

    fun ownerPersonId(): String? = prefs.getString("owner", null)?.takeIf { it.isNotBlank() }
    fun setOwner(personId: String?) { prefs.edit().putString("owner", personId ?: "").apply(); refresh() }
    fun kidMode(): Boolean = prefs.getString("role", "adult") == "kid"
    fun setKidMode(on: Boolean) { prefs.edit().putString("role", if (on) "kid" else "adult").apply(); refresh() }

    fun acHours(): Double = acHoursFlow.value
    fun logEntries(): List<AssistantLogEntry> = synchronized(log) { log.toList() }

    /** Refreshes the synced House Brain activity log from Home Assistant on demand. */
    fun refreshBrainLog() {
        app.scope.launch(Dispatchers.IO) {
            runCatching { app.ha.loadBrainLog() }
        }
    }

    /** Public hook for external House Brain actions (e.g. due Promises, expired Room Holds). */
    fun recordAction(
        kind: String,
        title: String,
        reason: String,
        dedupeId: String,
        actions: List<String> = emptyList(),
        entityIds: List<String> = emptyList(),
        areaName: String = "",
        savedDollars: Double = 0.0,
        autonomous: Boolean = true,
        undo: List<CallSpec> = emptyList(),
        mirrorLogbook: Boolean = false,
    ) {
        addLog(
            kind = kind,
            title = title,
            saved = savedDollars,
            dedupeId = dedupeId,
            reason = reason,
            actions = actions,
            entityIds = entityIds,
            areaName = areaName,
            autonomous = autonomous,
            undo = undo,
            mirrorLogbook = mirrorLogbook,
        )
    }

    /* ------------------------------------------------------------------ */
    /* LIFECYCLE                                                          */
    /* ------------------------------------------------------------------ */

    fun start() {
        if (started) return; started = true
        app.scope.launch(serial) { observeEntities() }
        app.scope.launch(serial) { observeCalls() }
        app.scope.launch(serial) { observeRemoteBrainLog() }
        app.scope.launch(serial) { weatherLoop() }
        app.scope.launch(serial) { eventsLoop() }
        app.scope.launch(serial) {
            delay(4_000)
            while (true) {
                val active = shouldRunBackgroundWork()
                if (active) runCatching { tick() }.onFailure { Log.w(TAG, "tick failed: ${it.message}", it) }
                delay(if (active) 30_000 else 60_000)
            }
        }
    }

    private suspend fun observeRemoteBrainLog() {
        app.ha.remoteBrainLog.collect { remote ->
            if (remote.isEmpty()) return@collect
            val snapshot = synchronized(log) {
                val merged = BrainLogSync.mergeLogs(local = log, remote = remote, maxKeep = 3000)
                if (merged == log) return@collect
                log.clear(); log.addAll(merged)
                merged.forEach { e -> if (e.id.isNotBlank()) loggedIds.add(e.id) }
                merged
            }
            logs.value = snapshot
            runCatching { logFile.writeText(json.encodeToString(ListSerializer(AssistantLogEntry.serializer()), snapshot)) }
        }
    }

    fun refresh() { app.scope.launch(serial) { runCatching { tick() } } }
    fun onForegroundChanged(foreground: Boolean) { if (foreground) refresh() }
    private fun shouldRunBackgroundWork(): Boolean = com.houseconsole.app.kiosk.BackgroundLoopPolicy.shouldRunAssistantTick(app.isWallModeActive(), brainEnabled(), app.isUiForeground)

    private fun visibleEntities(): Map<String, Entity> {
        val raw = app.ha.accessibleEntities()
        val hidden = app.ha.hiddenIds.value
        return if (hidden.isEmpty()) raw else raw.filter { (id, e) -> id !in hidden || e.domain !in HaSocket.HIDDEN_DISPLAY_DOMAINS }
    }

    private suspend fun observeEntities() {
        var prev = emptyMap<String, Entity>()
        app.ha.entities.collect { cur ->
            val now = System.currentTimeMillis()
            memory.observe(prev, cur, app.ha.areaOf.value, now, zone)
            referee.observe(prev, cur, now, recentBrainEntityIds(now))
            cur.values.forEach { e -> if (e.domain == "light") lightScheduleRuntime.onEntityStateTransition(e, prev[e.id], now) }
            prev = cur
        }
    }

    private suspend fun observeCalls() {
        app.ha.serviceCalls.collect { ev ->
            lightScheduleRuntime.onOutgoingLightService(ev.domain, ev.service, ev.entityIds, ev.data.keys)
            if (isBrainCall(ev)) return@collect
            val ents = app.ha.entities.value; val owner = ownerPersonId(); val home = owner?.let { ents[it]?.state.equals("home", true) } ?: true
            val room = runCatching { app.positioning.detectedRoom.value?.areaId }.getOrNull()
            ev.entityIds.forEach { id -> habits.record(ev.domain, ev.service, id, ev.data, ev.ts, zone, room ?: app.ha.areaOf.value[id], home) }
        }
    }

    private suspend fun weatherLoop() {
        var lastDaily = 0L
        while (true) {
            val online = app.ha.link.value == HaSocket.Link.Online && shouldRunBackgroundWork()
            val wid = EntityResolver.weatherId(app.config.current, app.ha.entities.value)
            if (online && wid != null) {
                runCatching {
                    weatherFacts.value = com.houseconsole.app.ui.fetchWeatherFacts({ app.ha.forecast(wid, "hourly") }, { ids, a, b -> app.ha.history(ids, a, b) })
                }
                if (System.currentTimeMillis() - lastDaily > 3_600_000L) {
                    runCatching {
                        val today = ZonedDateTime.now(zone).toLocalDate()
                        val daily = app.ha.forecast(wid, "daily")
                        todayMaxTemp = daily.firstOrNull { o ->
                            val dt = (o["datetime"] as? JsonPrimitive)?.content ?: return@firstOrNull false
                            runCatching { java.time.OffsetDateTime.parse(dt).atZoneSameInstant(zone).toLocalDate() == today }.getOrDefault(false)
                        }?.let { (it["temperature"] as? JsonPrimitive)?.doubleOrNull } ?: daily.firstOrNull()?.let { (it["temperature"] as? JsonPrimitive)?.doubleOrNull }
                        lastDaily = System.currentTimeMillis()
                    }
                }
                delay(10 * 60_000L)
            } else delay(20_000L)
        }
    }

    private suspend fun eventsLoop() {
        var lastAhead = 0L
        while (true) {
            val online = app.ha.link.value == HaSocket.Link.Online && shouldRunBackgroundWork()
            val cals = com.houseconsole.app.ui.discoveredCalendars(app.ha.entities.value)
            if (online && cals.isNotEmpty()) {
                val start = ZonedDateTime.now(zone).truncatedTo(ChronoUnit.DAYS)
                runCatching { com.houseconsole.app.ui.loadEvents(cals, start, start.plusDays(2)) { p -> app.ha.rest(p) } }
                    .onSuccess { events.value = it }
                val now = ZonedDateTime.now(zone)
                if (WeeklyDigest.isWindow(now) && System.currentTimeMillis() - lastAhead > 3_600_000L) {
                    runCatching { com.houseconsole.app.ui.loadEvents(cals, now, now.plusDays(7)) { p -> app.ha.rest(p) } }
                        .onSuccess { evs -> weekAhead = evs.map { it.start to it.summary }; lastAhead = System.currentTimeMillis() }
                }
                delay(5 * 60_000L)
            } else delay(30_000L)
        }
    }

    /* ------------------------------------------------------------------ */
    /* THE TICK                                                           */
    /* ------------------------------------------------------------------ */

    private suspend fun tick() {
        val ents = visibleEntities()
        if (ents.isEmpty()) return
        val cfg = app.config.current
        val ec = cfg.entities
        val areas = app.ha.accessibleAreas()
        val areaOf = app.ha.areaOf.value
        val online = app.ha.link.value == HaSocket.Link.Online
        val isAdminSession = app.ha.isAdmin.value && !app.ha.isRestrictedOrChildSession()
        val now = ZonedDateTime.now(zone)
        val nowMs = now.toInstant().toEpochMilli()
        val elapsedMin = if (lastTickMs == 0L) 0.0 else ((nowMs - lastTickMs) / 60_000.0).coerceIn(0.0, 2.0)
        lastTickMs = nowMs

        // Brain status (from our own setting + other devices' heartbeats)
        val beat = ents[BRAIN_ENTITY]
        val beatTs = beat?.state?.toLongOrNull()
        val beatDevice = beat?.str("device_id")
        val otherActive = beatTs != null && beatDevice != null && beatDevice != deviceId && nowMs - beatTs < 4 * 60_000L
        val thisBrain = brainEnabled()
        val active = thisBrain && !otherActive
        val brainSomewhere = active || otherActive
        brain.value = BrainStatus(thisBrain, active, if (otherActive) beat.str("device") else null, beatTs)

        // Bootstrap routine memory from HA history (twice a day)
        if (online && nowMs - memory.state.bootstrappedAt > 12 * 3_600_000L) bootstrapMemory(ents, nowMs)
        // Refresh 30-day lighting habit history for Vacation Mode (every 6h, on first online tick, or if home timezone changed)
        val vh = vacationHistory.value
        val vhZoneMismatch = vh.zoneId != zone.id
        val vhStale = vh.refreshedAtMs == 0L || vhZoneMismatch || nowMs - vh.refreshedAtMs > 6 * 3_600_000L
        if (online && vhStale && (vhZoneMismatch || nowMs - lastVacationHistoryAttemptMs > 5 * 60_000L)) {
            refreshVacationHistory(force = vhZoneMismatch)
        }
        if (online && !app.ha.isRestrictedOrChildSession()) {
            app.scope.launch { evaluateExpiredClimateOverrides(nowMs) }
        }
        ensureHomeAddresses(ents)

        // AC run-hours for the filter reminder (counted by the brain, or locally when no brain exists)
        if ((active || !brainSomewhere) && HomeAdmin.isAcRunning(ents, cfg)) acMinutes += elapsedMin
        val brainAcHours = if (otherActive) (beat.attrs["ac_hours"] as? JsonPrimitive)?.doubleOrNull else null
        acHoursFlow.value = brainAcHours ?: (acMinutes / 60.0)

        // Seed default maintenance tasks once per household
        if (online && !ec.maintenanceSeeded) {
            val defaults = HomeAdmin.defaultTasks(ents, cfg, nowMs, acHoursFlow.value)
            saveShared { cur -> cur.copy(maintenanceTasks = (cur.maintenanceTasks + defaults).distinctBy { it.id }, maintenanceSeeded = true) }
        }

        // Executed plan steps from the brain heartbeat
        val beatExecuted = (beat?.str("executed"))?.let { runCatching { json.decodeFromString(ListSerializer(String.serializer()), it) }.getOrNull() }.orEmpty()
        val todayIso = now.toLocalDate().toString()
        executedSteps.value = (executedSteps.value.filter { it.startsWith(todayIso) } + beatExecuted.filter { it.startsWith(todayIso) }).toSet()
        val beatAuto = if (otherActive) beat.str("recent_auto")?.let { runCatching { json.decodeFromString(ListSerializer(AutoDoneRecord.serializer()), it) }.getOrNull() }.orEmpty() else emptyList()
        if (beatAuto.isNotEmpty()) recentAuto.value = (recentAuto.value + beatAuto).distinctBy { it.id }.filter { nowMs - it.ts < 30 * 60_000L }

        // Appliance power signatures, vacation state & sleep metrics
        val vacEntNow = EntityResolver.vacationModeEntity(cfg, ents)
        val haVacOnNow = vacEntNow != null && EntityResolver.isVacationModeEntityActive(vacEntNow)
        val haVacAutoOnNow = ents[VacationAutomationSync.AUTOMATION_ENTITY_ID]?.on == true
        val vacSimRunning = vacationSimulator.isSimulating(ec.vacation, ents, nowMs, haVacationActive = haVacOnNow || haVacAutoOnNow)
        vacationActive.value = vacSimRunning
        val isOnVacation = EntityResolver.vacationStatus(cfg, ents, simulatorActive = vacSimRunning).active
        val cycles = plugTracker.update(ents, cfg, nowMs)
            .filterNot { com.houseconsole.app.core.HouseholdDFeatures.shouldSuppressApplianceAlert(it.entityId, cfg.entities.sharedLiving.applianceClaims, nowMs) }
        plugCycles.value = cycles
        if (!isOnVacation) {
            HouseholdMagic.BedroomSleepCoach.recordOvernightSample(app, ents, areas, areaOf, now)
        }

        HouseholdMagic.detectEmergency(ents, cfg, areas, areaOf)?.let { em ->
            val lastNotified = notified[em.id] ?: 0L
            val isLifeSafety = em.kind in setOf("fire", "gas", "alarm", "safety")
            if (em.id !in notified || (isLifeSafety && nowMs - lastNotified >= 60_000L)) {
                LiveProgressNotifier.postAlert(app, "${em.title}${em.areaName?.let { " · $it" }.orEmpty()}", em.detail)
                val pushed = if (active) notifyFamily(em.id, em.title, em.detail, ents, cfg, force = true) else 0
                notified[em.id] = nowMs
                if (lastNotified == 0L) {
                    val actionDesc = if (!active) "Displayed emergency alert" else if (pushed > 0) "Alerted wall screen & pushed to $pushed family phone(s)" else "Alerted wall screen (no phone notify succeeded)"
                    addLog("emergency", "${em.title}${em.areaName?.let { " in $it" }.orEmpty()}", 0.0, em.id, em.detail, listOf(actionDesc), areaName = em.areaName.orEmpty(), autonomous = active, mirrorLogbook = active)
                }
            }
        }

        // Today's plan (suppressed while Vacation Mode is active)
        val labelsOf = app.ha.labelsOf.value
        if (isOnVacation) {
            plan.value = null
        } else {
            val built = DayPlanner.build(now, ents, cfg, weatherFacts.value, todayMaxTemp, memory, labelsOf)
            val cached = plan.value
            plan.value = when {
                built == null -> cached?.takeIf { it.dateIso == todayIso }
                cached != null && cached.dateIso == built.dateIso -> {
                    val ids = built.steps.map { it.id }.toSet()
                    built.copy(steps = (cached.steps.filter { it.id !in ids } + built.steps).sortedBy { it.timeMinute })
                }
                else -> built
            }
        }

        // Family rhythm
        val rhythms = FamilyRhythm.build(memory, ents, now)
        rhythm.value = rhythms

        // Digest
        val dig = if (WeeklyDigest.isWindow(now)) WeeklyDigest.build(logEntries(), weekAhead, now, ec.tariff.currencySymbol) else null
        digest.value = dig

        // Build + rank the Now feed (suppressed while Vacation Mode is active; urgent emergencies still fire above)
        val items = if (isOnVacation) emptyList() else buildFeed(ents, cfg, areas, areaOf, now, rhythms, cycles, dig)
        val mergedDismissed = buildMap<String, Long> {
            putAll(feedback.value.dismissed)
            ec.acknowledgedAlerts.forEach { (id, ts) ->
                val cur = this[id]
                if (cur == null || ts > cur) put(id, ts)
            }
        }
        val effectiveFeedback = feedback.value.copy(dismissed = mergedDismissed)
        val ranked = if (isOnVacation) emptyList() else FeedRanker.rank(items, effectiveFeedback, ec.autonomy, nowMs, kidMode() || app.ha.isRestrictedOrChildSession())
        feed.value = ranked

        // Log first sightings of anomalies & finished appliances (for the weekly digest + brain log)
        items.filter { it.kind == FeedKind.SENTINEL }.forEach { item ->
            addLog(
                kind = "anomaly",
                title = item.title,
                saved = 0.0,
                dedupeId = item.id,
                reason = listOf(item.detail, item.why).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                autonomous = false,
            )
        }
        cycles.filter { it.finished }.forEach { c ->
            addLog(
                kind = "appliance",
                title = "${c.name} finished",
                saved = 0.0,
                dedupeId = "plug:${c.entityId}:${c.finishedAtMs}",
                reason = "Detected from smart plug power signature (running → idle).",
                entityIds = listOf(c.entityId),
                areaName = resolveAreasLabel(listOf(c.entityId), areaOf, areas),
                autonomous = false,
            )
        }

        // The One Button (suppressed while Vacation Mode is active)
        val lightIds = com.houseconsole.app.ui.areaSummaries(ents, areas, areaOf).flatMap { it.lightIds }
        if (isOnVacation) {
            oneButton.value = null
        } else {
            updateOneButton(ents, cfg, now, lightIds)
        }

        // Notifications for important items (skip already-acknowledged alerts)
        items.filter { it.notify && !FeedRanker.isDismissed(it, effectiveFeedback, nowMs) }.forEach { item ->
            if (active) {
                val sentCount = notifyFamily(item.id, item.title, item.detail, ents, cfg)
                if (sentCount > 0) {
                    addLog(
                        kind = "notify",
                        title = "Notified phones: ${item.title}",
                        saved = 0.0,
                        dedupeId = "notify:${item.id}",
                        reason = listOf(item.detail, item.why).filter { it.isNotBlank() }.distinct().joinToString(" · "),
                        actions = listOf("Sent push alert to $sentCount family phone${if (sentCount == 1) "" else "s"}"),
                        autonomous = true,
                    )
                }
            } else if (!brainSomewhere && item.id !in notified) {
                LiveProgressNotifier.postAlert(app, item.title, item.detail)
                notified[item.id] = nowMs
            }
        }

        // Home health scan & energy scheduler evaluation
        val health = HomeHealthScanner.scan(ents, areas, areaOf, ec.batteryTypes, nowMs)
        healthReport.value = health
        val jobEvals = EnergyScheduler.evaluate(ec.energyAutoJobs, ents, cfg, now)
        energyJobEvals.value = jobEvals

        // House Brain duties: trusted autonomy + approved plan steps + flows + circadian + vacation + energy auto-run + heartbeat
        // Strictly gated to unrestricted Home Assistant admin sessions so non-admin/child/guest devices never execute household automations.
        if (online && isAdminSession && (active || !brainSomewhere)) {
            if (active && !isOnVacation) {
                runAutonomy(items, ents, cfg, areas, areaOf, nowMs)
                runPlan(ents, cfg, areas, areaOf, now, lightIds)
                if (ec.choreography.movieDimEnabled) {
                    val movieStep = movieChoreoTracker.step(
                        config = cfg,
                        entities = ents,
                        areas = areas,
                        areaOf = areaOf,
                        nowMs = nowMs,
                        zoneId = zone,
                    )
                    if (movieStep != null && movieStep.calls.isNotEmpty()) {
                        runCatching { app.ha.executeServiceCalls(movieStep.calls) }
                        addLog(
                            kind = "movie_choreography",
                            title = movieStep.actionTitle,
                            saved = 0.0,
                            dedupeId = "movie_choreo:${movieStep.actionTitle}:${nowMs / 60_000L}",
                            reason = "Automatic theater choreography while watching TV after dusk.",
                            actions = listOf(movieStep.actionTitle),
                            entityIds = movieStep.calls.map { it.entityId }.distinct(),
                            autonomous = true,
                            mirrorLogbook = true,
                        )
                    }
                } else {
                    movieChoreoTracker.reset()
                }
            }
            // Visual / natural-language flows (prune expired 3-day Ghost Automation trials automatically)
            val expiredFlows = ec.flows.filter { it.expiresAtMs > 0L && nowMs >= it.expiresAtMs }
            if (expiredFlows.isNotEmpty()) {
                val kept = ec.flows.filterNot { it.expiresAtMs > 0L && nowMs >= it.expiresAtMs }
                saveShared { cur -> cur.copy(flows = kept) }
            }
            val firedFlows = flowEngine.evaluate(ec.flows, ents, cfg, now)
            if (firedFlows.isNotEmpty()) {
                val firedIds = mutableSetOf<String>()
                for (f in firedFlows) {
                    val undo = if (f.calls.isNotEmpty()) runCatching { executeTracked(f.calls, ents) }.getOrDefault(emptyList()) else emptyList()
                    if (f.notifyMessage != null) {
                        if (active) notifyFamily("flow:${f.flow.id}:$nowMs", f.flow.name, f.notifyMessage, ents, cfg, force = true)
                        else LiveProgressNotifier.postAlert(app, f.flow.name, f.notifyMessage)
                    }
                    val callDescs = buildList {
                        addAll(BrainLogSync.describeServiceCalls(f.calls, ents))
                        if (f.notifyMessage != null) add("Notify: \"${f.notifyMessage}\"")
                    }
                    val eids = (f.calls.map { it.entityId } + listOfNotNull(f.flow.triggerEntityId.takeIf { it.isNotBlank() })).distinct()
                    addLog(
                        kind = "flow",
                        title = "Flow: ${f.flow.name}",
                        saved = 0.0,
                        dedupeId = "flow:${f.flow.id}:${nowMs / 60_000L}",
                        reason = "Flow rule triggered: ${NaturalFlowParser.describe(f.flow, ents)}.",
                        actions = callDescs,
                        entityIds = eids,
                        areaName = resolveAreasLabel(eids, areaOf, areas),
                        autonomous = true,
                        undo = undo.map { CallSpec.from(it) },
                        mirrorLogbook = true,
                    )
                    firedIds += f.flow.id
                }
                saveShared { cur ->
                    cur.copy(flows = cur.flows.map { if (it.id in firedIds) it.copy(lastTriggeredMs = nowMs) else it })
                }
            }
            // Adaptive circadian lighting
            val circBatch = circadianEngine.computeCallsDetailed(ec.circadian, ents, areaOf, nowMs)
            if (circBatch.calls.isNotEmpty()) {
                val undo = runCatching { executeTracked(circBatch.calls, ents) }.getOrDefault(emptyList())
                val eids = circBatch.calls.map { it.entityId }.distinct()
                val roomLabel = resolveAreasLabel(eids, areaOf, areas)
                val sunPhase = when {
                    circBatch.sunElevation < -4.0 -> "night / below horizon"
                    circBatch.sunElevation < 10.0 -> "low sun / twilight"
                    else -> "daytime sun"
                }
                val briPart = if (ec.circadian.adjustBrightness) " · ${circBatch.targetBriPct}%" else ""
                addLog(
                    kind = "circadian",
                    title = "Circadian: ${circBatch.calls.size} light${if (circBatch.calls.size == 1) "" else "s"} → ${circBatch.targetKelvin}K$briPart",
                    saved = 0.0,
                    dedupeId = "circ:${roomLabel}:${circBatch.targetKelvin / 200}:${circBatch.targetBriPct / 10}:${nowMs / 900_000L}",
                    reason = "Sun at ${String.format(Locale.US, "%.1f", circBatch.sunElevation)}° ($sunPhase) along ${ec.circadian.minKelvin}K–${ec.circadian.maxKelvin}K circadian curve.",
                    actions = BrainLogSync.describeServiceCalls(circBatch.calls, ents),
                    entityIds = eids,
                    areaName = roomLabel,
                    autonomous = true,
                    undo = undo.map { CallSpec.from(it) },
                    mirrorLogbook = false,
                )
            }
            // Auto-return from Vacation Mode when household arrives back home or turns HA vacation_mode off
            val famPeople = EntityResolver.people(ents)
            if (famPeople.isNotEmpty()) {
                val everyoneAwayNow = famPeople.none { it.state.equals("home", ignoreCase = true) }
                val vacEnt = EntityResolver.vacationModeEntity(cfg, ents)
                val haVacOn = vacEnt != null && EntityResolver.isVacationModeEntityActive(vacEnt)
                val returnedHome = lastVacationEveryoneAway == true && !everyoneAwayNow
                val haVacTurnedOff = lastHaVacationActive == true && !haVacOn
                lastVacationEveryoneAway = everyoneAwayNow
                lastHaVacationActive = haVacOn

                if (returnedHome && (haVacOn || ec.vacation.enabled)) {
                    val homeNames = famPeople.filter { it.state.equals("home", ignoreCase = true) }.joinToString(" & ") { it.name }.ifBlank { "Someone" }
                    val actionsTaken = mutableListOf<String>()
                    if (haVacOn && vacEnt.domain in setOf("input_boolean", "switch")) {
                        runCatching { app.ha.callService(vacEnt.domain, "turn_off", vacEnt.id) }
                        actionsTaken += "Turn off ${vacEnt.name}"
                    }
                    if (ec.vacation.enabled) {
                        saveShared { it.copy(vacation = it.vacation.copy(enabled = false)) }
                        actionsTaken += "Disable Vacation presence simulator"
                    }
                    if (ents[VacationAutomationSync.AUTOMATION_ENTITY_ID]?.on == true) {
                        runCatching { app.ha.callService("automation", "turn_off", VacationAutomationSync.AUTOMATION_ENTITY_ID) }
                        lastVacAutoSyncSig = ""
                        prefs.edit().remove("vac_auto_sync_sig").apply()
                        actionsTaken += "Pause native HA Vacation Lights automation"
                    }
                    addLog(
                        kind = "vacation",
                        title = "Vacation Mode turned off automatically",
                        saved = 0.0,
                        dedupeId = "vac_return:${nowMs / 600_000L}",
                        reason = "$homeNames returned home while Vacation Mode was active.",
                        actions = actionsTaken,
                        entityIds = listOfNotNull(vacEnt?.id),
                        autonomous = true,
                        mirrorLogbook = true,
                    )
                    if (active) notifyFamily("vac_return:${nowMs / 600_000L}", "Welcome home", "Vacation Mode has been turned off automatically.", ents, cfg)
                } else if (haVacTurnedOff && ec.vacation.enabled) {
                    saveShared { it.copy(vacation = it.vacation.copy(enabled = false)) }
                    addLog(
                        kind = "vacation",
                        title = "Vacation simulator synced off",
                        saved = 0.0,
                        dedupeId = "vac_sync_off:${nowMs / 60_000L}",
                        reason = "Home Assistant Vacation Mode (${vacEnt?.name ?: "entity"}) was turned off.",
                        actions = listOf("Disable Vacation presence simulator"),
                        entityIds = listOfNotNull(vacEnt?.id),
                        autonomous = true,
                    )
                }
            }
            // Native Home Assistant Vacation Lights automation sync:
            // Refreshes the daily learned schedule in HA before the evening window (and pre-stages
            // tomorrow's schedule after window end), so HA runs every light natively in home time
            // and repeats yesterday's schedule automatically if House Brain goes offline.
            val vacEntSync = EntityResolver.vacationModeEntity(cfg, ents)
            val haVacOnSync = vacEntSync != null && EntityResolver.isVacationModeEntityActive(vacEntSync)
            val vacationWanted = ec.vacation.enabled || haVacOnSync || vacSimRunning
            var haAutoSyncedThisTick = false
            val haAutoEntity = ents[VacationAutomationSync.AUTOMATION_ENTITY_ID]

            if (vacationWanted) {
                val targetDate = VacationAutomationSync.targetScheduleDate(ec.vacation, now)
                val preview = VacationSimulator.previewSchedule(
                    cfg = ec.vacation,
                    entities = ents,
                    areaOf = areaOf,
                    areas = areas,
                    date = targetDate,
                    now = now,
                    simulatingNow = vacSimRunning,
                    history = vacationHistory.value,
                )
                val syncPlan = VacationAutomationSync.buildSyncPlan(preview, vacEntSync, now)
                if (syncPlan != null) {
                    val needSave = syncPlan.signature != lastVacAutoSyncSig || haAutoEntity == null
                    val needEnable = haAutoEntity == null || !haAutoEntity.on
                    if ((needSave || needEnable) && nowMs - lastVacAutoSyncAttemptMs >= 60_000L) {
                        lastVacAutoSyncAttemptMs = nowMs
                        val ok = runCatching {
                            if (needSave) {
                                app.ha.saveAutomation(VacationAutomationSync.AUTOMATION_ID, syncPlan.payload)
                            }
                            if (needEnable || needSave) {
                                runCatching {
                                    app.ha.callService("automation", "turn_on", VacationAutomationSync.AUTOMATION_ENTITY_ID)
                                }
                            }
                        }.onFailure {
                            Log.w(TAG, "HA vacation automation sync failed: ${it.message}")
                        }.isSuccess
                        if (ok) {
                            haAutoSyncedThisTick = true
                            lastVacAutoSyncSig = syncPlan.signature
                            prefs.edit()
                                .putString("vac_auto_sync_sig", syncPlan.signature)
                                .putString("vac_auto_sync_date", syncPlan.targetDateIso)
                                .apply()
                            if (needSave) {
                                addLog(
                                    kind = "vacation",
                                    title = "Synced Vacation schedule to Home Assistant",
                                    saved = 0.0,
                                    dedupeId = "vac_auto_sync:${syncPlan.targetDateIso}:${syncPlan.signature.hashCode()}",
                                    reason = "${syncPlan.summary}. Runs natively in HA and repeats daily if House Brain is offline.",
                                    actions = listOf("Update ${VacationAutomationSync.ALIAS} (${syncPlan.scheduledLightIds.size} lights)"),
                                    entityIds = listOf(VacationAutomationSync.AUTOMATION_ENTITY_ID),
                                    autonomous = true,
                                    mirrorLogbook = true,
                                )
                            }
                            // Catch up lights already inside an active evening slot when syncing mid-evening
                            val everyoneAwayNow = EntityResolver.people(ents).let { p ->
                                p.isNotEmpty() && p.none { it.state.equals("home", ignoreCase = true) }
                            }
                            if (everyoneAwayNow && syncPlan.activeNowTurnOnIds.isNotEmpty()) {
                                val catchUpCalls = syncPlan.activeNowTurnOnIds
                                    .filter { ents[it]?.on != true }
                                    .map { ServiceCallSpec("light", "turn_on", it) }
                                if (catchUpCalls.isNotEmpty()) {
                                    runCatching { executeTracked(catchUpCalls, ents) }
                                }
                            }
                        }
                    }
                }
            } else if (haAutoEntity?.on == true && nowMs - lastVacAutoSyncAttemptMs >= 15_000L) {
                lastVacAutoSyncAttemptMs = nowMs
                runCatching { app.ha.callService("automation", "turn_off", VacationAutomationSync.AUTOMATION_ENTITY_ID) }
                lastVacAutoSyncSig = ""
                prefs.edit().remove("vac_auto_sync_sig").apply()
            }

            // Fallback in-app Vacation presence simulator: only fires lights directly if native HA automation
            // is unavailable or paused (prevents double-firing while keeping a rock-solid fallback).
            if (vacationWanted) lightScheduleRuntime.captureVacationBaseline(ents.values.filter { it.domain == "light" }.map { it.id }, ents)
            val nativeHaHandling = haAutoSyncedThisTick || haAutoEntity?.on == true
            val vacRes = if (!nativeHaHandling) vacationSimulator.evaluateDetailed(ec.vacation, ents, areaOf, now, vacationHistory.value, haVacationActive = haVacOnSync) else null
            if (vacRes != null && vacRes.calls.isNotEmpty()) {
                prefs.edit().putStringSet("vac_sim_on", vacationSimulator.currentSimulatedOn()).apply()
                val undo = runCatching { executeTracked(vacRes.calls, ents) }.getOrDefault(emptyList())
                val onCnt = vacRes.calls.count { it.service == "turn_on" }; val offCnt = vacRes.calls.count { it.service == "turn_off" }
                val summaryTitle = when { vacRes.calls.size == 1 -> "Vacation: ${BrainLogSync.describeServiceCalls(vacRes.calls, ents).first()}"; onCnt > 0 && offCnt > 0 -> "Vacation lights: $onCnt on, $offCnt off"; onCnt > 0 -> "Vacation: turned on $onCnt light${if (onCnt == 1) "" else "s"}"; else -> "Vacation: turned off $offCnt light${if (offCnt == 1) "" else "s"}" }
                val eids = vacRes.calls.map { it.entityId }.distinct()
                addLog(kind = "vacation", title = summaryTitle, saved = 0.0, dedupeId = "vac:${eids.sorted().joinToString(",")}:${nowMs / 300_000L}", reason = vacRes.reason.ifBlank { "Replaying lived-in evening lighting schedule while everyone is away." }, actions = BrainLogSync.describeServiceCalls(vacRes.calls, ents), entityIds = eids, areaName = resolveAreasLabel(eids, areaOf, areas), autonomous = true, undo = undo.map { CallSpec.from(it) }, mirrorLogbook = true)
            } else if (nativeHaHandling && vacationSimulator.currentSimulatedOn().isNotEmpty()) {
                vacationSimulator.restoreSimulatedOn(emptySet()); prefs.edit().remove("vac_sim_on").apply()
            }
            // Energy Auto-Run Scheduler ("Run when free / solar surplus")
            val readyJobs = jobEvals.filter { it.readyNow }
            if (readyJobs.isNotEmpty()) {
                val ranIds = mutableSetOf<String>()
                for (ev in readyJobs) {
                    val j = ev.job
                    val callList = listOf(ServiceCallSpec(j.domain, j.service, j.entityId))
                    val undo = runCatching { executeTracked(callList, ents) }.getOrDefault(emptyList())
                    val reason = ev.whyReady.ifBlank { "Energy auto-run condition met (${j.mode.replace('_', ' ')})." }
                    addLog(
                        kind = "energy",
                        title = "Auto-started ${j.label}",
                        saved = 0.0,
                        dedupeId = "ejob:${j.id}:${nowMs / 3_600_000L}",
                        reason = reason,
                        actions = BrainLogSync.describeServiceCalls(callList, ents),
                        entityIds = listOf(j.entityId),
                        areaName = resolveAreasLabel(listOf(j.entityId), areaOf, areas),
                        autonomous = true,
                        undo = undo.map { CallSpec.from(it) },
                        mirrorLogbook = true,
                    )
                    if (active) notifyFamily("ejob:${j.id}:$nowMs", "Started ${j.label}", reason, ents, cfg)
                    else LiveProgressNotifier.postAlert(app, "Started ${j.label}", reason)
                    ranIds += j.id
                }
                saveShared { cur ->
                    cur.copy(
                        energyAutoJobs = cur.energyAutoJobs.map { j ->
                            if (j.id in ranIds) j.copy(lastRunMs = nowMs, armed = if (j.oneShot) false else j.armed) else j
                        },
                    )
                }
            }
            if (!nativeHaHandling) runCatching {
                lightScheduleRuntime.evaluateTick(ec.lightSchedules, ents, areas, areaOf, now, useHaBrain = app.ha.haBrainActive.value && cfg.preferHaBrain)
            }
            if (active && nowMs - lastBeatMs >= 120_000L) heartbeat(nowMs)
            // Sweep any relayed non-admin family messages so they persist into synced family chat promptly
            runCatching { app.ha.ingestRelayedFamilyMessages() }
        }

        if (nowMs - lastSaveMs >= 5 * 60_000L) persist(nowMs)
    }

    /* ------------------------------------------------------------------ */
    /* FEED ASSEMBLY                                                      */
    /* ------------------------------------------------------------------ */

    private fun autonomyKeyFor(alertId: String, label: String): String? = when {
        alertId.startsWith("ac_open:") -> "ac_open_off"
        alertId.startsWith("ac_skylight:") -> if (label.startsWith("Close")) "ac_skylight_close" else null
        alertId == "away_sweep" -> "away_sweep"
        alertId.startsWith("sun_glare:") -> "sun_glare_lower"
        alertId.startsWith("followme_unused:") -> if (label.startsWith("Set back")) "followme_setback" else "followme_off"
        alertId.startsWith("anomaly_garage:") -> "garage_close_night"
        alertId.startsWith("severe_storm") -> "storm_secure"
        alertId.startsWith("severe_heat") -> "heat_precool"
        alertId.startsWith("severe_smoke") -> "smoke_seal"
        else -> null
    }

    private fun whyFor(alertId: String): String = when {
        alertId.startsWith("ac_open:") -> "The AC has been running 10+ minutes while an exterior door or window in the same room is open."
        alertId.startsWith("ac_skylight:") -> "A skylight is open while air-conditioning is running, letting conditioned air escape."
        alertId == "away_sweep" -> "Everyone has been away for 10+ minutes but things were left on or unlocked."
        alertId.startsWith("laundry_wet") -> "The washer finished 40+ minutes ago and the door hasn't been opened."
        alertId.startsWith("sun_glare:") -> "Strong afternoon sun with several blinds wide open adds heat before the evening peak."
        alertId.startsWith("followme_unused:") -> "No motion or presence in this room for 100+ minutes while its AC keeps running."
        alertId.startsWith("anomaly_fridge") -> "This fridge/freezer has drawn unusually high power for 30+ minutes — often a door left ajar."
        alertId.startsWith("anomaly_oven") -> "The oven/cooktop has been on 2h+ with no kitchen activity."
        alertId.startsWith("anomaly_garage") -> "The garage is open late at night."
        alertId.startsWith("anomaly_water") -> "Water has been flowing continuously overnight."
        alertId.startsWith("anomaly_night_load") -> "House load is unusually high overnight with no EV or battery charging."
        else -> "Spotted by the house's oversight rules."
    }

    private fun buildFeed(
        ents: Map<String, Entity>,
        cfg: AppConfig,
        areas: List<com.houseconsole.app.ha.Area>,
        areaOf: Map<String, String>,
        now: ZonedDateTime,
        rhythms: List<PersonRhythm>,
        cycles: List<HouseholdMagic.PlugApplianceCycle>,
        dig: WeeklyDigest.Digest?,
    ): List<FeedItem> {
        val ec = cfg.entities
        val nowMs = now.toInstant().toEpochMilli()
        val wx = weatherFacts.value
        val room = runCatching { app.positioning.detectedRoom.value?.areaId }.getOrNull()
        val out = mutableListOf<FeedItem>()

        // Wellbeing + family rhythm
        out += FamilyRhythm.wellbeing(ents, cfg, areas, areaOf, memory, now)
        if (ec.rhythmAlerts) out += FamilyRhythm.deviations(rhythms, now, ownerPersonId())

        // Severe weather
        HouseholdMagic.detectSevereWeather(ents, cfg, wx, now)?.let { sw ->
            out += FeedItem(
                id = sw.id, kind = FeedKind.SEVERE_WEATHER, title = sw.title, detail = sw.detail,
                why = "From live air quality, weather warnings, wind and today's forecast temperature.",
                priority = 85, icon = when (sw.kind) { "smoke" -> "weather-hazy"; "storm" -> "weather-lightning-rainy"; else -> "weather-sunny-alert" },
                severity = "warn",
                actions = sw.actions.map { FeedAction(it.label, it.calls, autonomyKeyFor(sw.id, it.label)) },
                notify = true,
            )
        }

        // Arrival choreography
        arrivalTracker.evaluate(ents, cfg, areaOf, now)?.let { ap ->
            out += FeedItem(
                id = ap.id, kind = FeedKind.ARRIVAL, title = "${ap.personName} is almost home", detail = ap.summary,
                why = "${ap.personName}'s phone is getting closer to home (~${ap.etaMinutes} min away).",
                priority = 75, icon = "home-import-outline", severity = "good",
                actions = listOfNotNull(
                    if (ap.prepareCalls.isNotEmpty()) FeedAction("Prepare home", ap.prepareCalls) else null,
                    ap.unlockCall?.let { FeedAction("Unlock ${ap.lockName ?: "door"}", listOf(it)) },
                ),
            )
        }

        // Oversights, sentinel anomalies, follow-me cooling
        val oversights = HouseIntelligence.detectOversights(ents, cfg, wx, areaOf, nowMs = nowMs, labelsOf = app.ha.labelsOf.value, zone = zone) +
            HouseholdMagic.detectAnomalies(ents, cfg, areaOf, now) +
            HouseholdMagic.detectUnusedClimateZones(ents, cfg, areas, areaOf, room)
        oversights.forEach { a ->
            val kind = when {
                a.id.startsWith("anomaly_") -> FeedKind.SENTINEL
                a.id.startsWith("followme") -> FeedKind.FOLLOW_ME
                else -> FeedKind.OVERSIGHT
            }
            out += FeedItem(
                id = a.id, kind = kind, title = a.title, detail = a.detail, why = whyFor(a.id),
                priority = when (kind) { FeedKind.SENTINEL -> 80; FeedKind.FOLLOW_ME -> 50; else -> 70 },
                icon = when (a.icon) { "ac_open" -> "air-conditioner"; "away_on" -> "home-export-outline"; "laundry" -> "washing-machine"; "sun_glare" -> "weather-sunny"; "follow_me" -> "walk"; else -> "alert-circle-outline" },
                severity = if (a.severity == "warn") "warn" else "info",
                actions = a.actions.map { FeedAction(it.label, it.calls, autonomyKeyFor(a.id, it.label)) },
                notify = kind == FeedKind.SENTINEL && a.severity == "warn",
            )
        }

        // Leaving soon (only when the event has a real destination away from the house)
        HouseIntelligence.leavingSoonBrief(
            events = events.value,
            entities = ents,
            config = cfg,
            weather = wx,
            now = now,
            homeAddresses = homeAddresses,
            areaNames = areas.map { it.name },
        )?.let { lb ->
            out += FeedItem(
                id = "leaving:${now.toLocalDate()}:${lb.eventTitle}", kind = FeedKind.LEAVING,
                title = "Leaving soon · ${lb.eventTitle}", detail = (listOf("In ${lb.startsInMinutes} min") + lb.highlights).joinToString(" · "),
                why = "“${lb.eventTitle}” at ${lb.location} starts in ${lb.startsInMinutes} min; the house checked the car, weather and openings for you.",
                priority = 72, icon = "car-clock",
                actions = lb.actions.map { FeedAction(it.label, it.calls) },
            )
        }

        // Smart-plug appliance cycles that just finished
        cycles.filter { it.finished }.forEach { c ->
            out += FeedItem(
                id = "plug:${c.entityId}:${c.finishedAtMs}", kind = FeedKind.APPLIANCE, title = "${c.name} finished",
                detail = "Cycle complete — ready to unload.", why = "Detected from the smart plug's power signature (running → idle).",
                priority = 55, icon = c.icon, severity = "good",
                actions = listOf(FeedAction("Got it", handler = "plug_ack:${c.entityId}")),
                notify = true,
            )
        }

        // Comfort referee
        out += referee.detect(ents, nowMs)

        // Daily brief / evening wrap
        val lightIds = com.houseconsole.app.ui.areaSummaries(ents, areas, areaOf).flatMap { it.lightIds }
        HouseholdMagic.buildDailyBrief(events.value, ents, cfg, wx, lightIds, now)?.let { b ->
            out += FeedItem(
                id = b.id, kind = FeedKind.BRIEF, title = b.headline,
                detail = (listOfNotNull(b.binOrDeliveryNote) + b.bullets).joinToString("\n"),
                why = "Your ${if (b.isEvening) "evening wrap" else "morning brief"}: calendar, weather, energy and security in one glance.",
                priority = 40, icon = if (b.isEvening) "weather-night" else "weather-sunset-up", severity = "good",
                actions = listOfNotNull(b.actionLabel?.let { FeedAction(it, b.actionCalls, "evening_sweep") }),
            )
        }

        // Sleep coach (cached in memory; refreshed asynchronously on IO every 5 min)
        if (nowMs - cachedSleepMetricsAtMs >= 5 * 60_000L) {
            cachedSleepMetricsAtMs = nowMs
            app.scope.launch(Dispatchers.IO) {
                runCatching { cachedSleepMetrics = HouseholdMagic.BedroomSleepCoach.loadMetrics(app) }
            }
        }
        cachedSleepMetrics?.let { sleepMetrics ->
            HouseholdMagic.BedroomSleepCoach.evaluateMorningReport(sleepMetrics, now)?.let { r ->
                out += FeedItem(
                    id = r.id, kind = FeedKind.SLEEP, title = r.headline, detail = r.advice + if (r.stats.isNotEmpty()) "\n" + r.stats.joinToString(" · ") else "",
                    why = "Tracked overnight CO₂, temperature and humidity in the bedroom.", priority = 35, icon = "bed",
                )
            }
        }

        // Home admin: due maintenance + low device batteries
        HomeAdmin.dueTasks(ec.maintenanceTasks, nowMs, acHoursFlow.value).take(2).forEach { d ->
            out += FeedItem(
                id = "maint:${d.task.id}:${d.task.lastDoneMs}", kind = FeedKind.MAINTENANCE,
                title = d.task.title, detail = if (d.overdueDays > 0) "${d.reason} · ${d.overdueDays} days overdue" else d.reason,
                why = "Every ${d.task.intervalDays} days${if (d.task.runtimeHours > 0) " or ${d.task.runtimeHours} AC hours" else ""}. Tracked by the Home Admin brain.",
                priority = 30, icon = d.task.icon,
                actions = listOf(FeedAction("Mark done", handler = "maintenance_done:${d.task.id}"), FeedAction("Home admin", handler = "open:admin")),
            )
        }
        val low = HomeAdmin.lowBatteries(ents)
        if (low.isNotEmpty()) {
            out += FeedItem(
                id = "battery:${now.toLocalDate()}:${low.size}", kind = FeedKind.BATTERY,
                title = "${low.size} device battery${if (low.size == 1) "" else " batteries"} low",
                detail = low.take(4).joinToString(", ") { "${it.name.replace(Regex("(?i)\\s*battery( level)?"), "")} ${if (it.domain == "sensor") "${it.state}%" else ""}".trim() } +
                    if (low.size > 4) " +${low.size - 4} more" else "",
                why = "Battery-powered sensors at or below 15%. Replace them before they go offline.",
                priority = 32, icon = "battery-alert-variant-outline",
                actions = listOf(FeedAction("Home admin", handler = "open:admin")),
            )
        }

        // Weekly digest & on this day
        dig?.let { d ->
            out += FeedItem(
                id = d.id, kind = FeedKind.DIGEST, title = d.headline, detail = d.lines.take(2).joinToString(" · "),
                why = "Your weekly summary of what the house did for the family, plus the week ahead.",
                priority = 38, icon = "newspaper-variant-outline", severity = "good",
                actions = listOf(FeedAction("Read digest", handler = "open:digest")),
                notify = now.hour in 17..19,
            )
        }
        if (nowMs - cachedScrapbookAtMs >= 5 * 60_000L) {
            cachedScrapbookAtMs = nowMs
            app.scope.launch(Dispatchers.IO) {
                runCatching {
                    cachedScrapbookEntries = com.houseconsole.app.core.SnapshotScrapbook(app).list()
                        .map { it.timestampMs to "${it.label} · ${it.cameraName}" }
                }
            }
        }
        WeeklyDigest.onThisDay(cachedScrapbookEntries, logEntries(), now)?.let { out += it }

        // Things the house handled automatically (with undo + brain log link)
        recentAuto.value.filter { nowMs - it.ts < 30 * 60_000L }.forEach { r ->
            val ago = ((nowMs - r.ts) / 60_000L).coerceAtLeast(0)
            out += FeedItem(
                id = "auto:${r.id}", kind = FeedKind.AUTO_DONE, title = "Done: ${r.title}",
                detail = if (r.reason.isNotBlank()) "Handled ${ago}m ago · ${r.reason}" else "Handled ${ago}m ago — you trusted the house with this.",
                why = r.reason.ifBlank { "You let the house handle this automatically. Change it in Settings → Assistant." },
                priority = 60, icon = "check-decagram", severity = "good",
                actions = buildList {
                    if (r.undo.isNotEmpty()) add(FeedAction("Undo", r.undo.map { it.toSpec() }))
                    add(FeedAction("Brain log", handler = "open:brain_log"))
                },
            )
        }

        return out
    }

    /* ------------------------------------------------------------------ */
    /* ONE BUTTON                                                         */
    /* ------------------------------------------------------------------ */

    private fun updateOneButton(ents: Map<String, Entity>, cfg: AppConfig, now: ZonedDateTime, lightIds: List<String>) {
        val rules = mutableListOf<OneButtonSuggestion>()
        val minute = now.hour * 60 + now.minute
        val bedtime = memory.typicalBedtime(zone)?.minuteOfDay ?: (22 * 60)
        val nearBed = minute >= (bedtime - 60).coerceAtLeast(20 * 60) || minute < 90
        if (nearBed && lightIds.any { ents[it]?.on == true }) {
            val (_, calls) = HouseIntelligence.buildHouseSweepCalls(ents, cfg, lightIds)
            if (calls.isNotEmpty()) {
                val (summary, details) = summarizeOneButtonActions(calls, ents)
                rules += OneButtonSuggestion("rule:goodnight", "Goodnight", "weather-night", calls, 1.7, summary, details)
            }
        }
        val owner = ownerPersonId()
        val home = owner?.let { ents[it]?.state.equals("home", true) } ?: true
        val room = runCatching { app.positioning.detectedRoom.value?.areaId }.getOrNull()
        val nowMs = now.toInstant().toEpochMilli()
        val dismissedKeys = feedback.value.dismissed.entries
            .filter { (k, ts) -> k.startsWith(ONE_BUTTON_DISMISS_PREFIX) && nowMs - ts < ONE_BUTTON_DISMISS_MS }
            .map { (k, _) -> k.removePrefix(ONE_BUTTON_DISMISS_PREFIX) }
            .toSet()
        val best = habits.predict(now, ents, room, home, rules, dismissedKeys)
        val prev = oneButton.value
        oneButton.value = best
        if (prev?.key != best?.key || prev?.label != best?.label) {
            val stored = best?.let { StoredOneButton(it.label, it.calls.map { c -> CallSpec.from(c) }) }
            prefs.edit().putString("one_button", stored?.let { json.encodeToString(StoredOneButton.serializer(), it) }).apply()
            runCatching { HouseStatusWidgetProvider.updateAll(app) }
        }
    }

    /* ------------------------------------------------------------------ */
    /* BRAIN DUTIES                                                       */
    /* ------------------------------------------------------------------ */

    private suspend fun runAutonomy(
        items: List<FeedItem>,
        ents: Map<String, Entity>,
        cfg: AppConfig,
        areas: List<com.houseconsole.app.ha.Area>,
        areaOf: Map<String, String>,
        nowMs: Long,
    ) {
        autoDone.entries.removeAll { nowMs - it.value > 2 * DAY }
        var budget = 6 - autoDone.values.count { nowMs - it < 3_600_000L }
        for (item in items) {
            if (budget <= 0) break
            val act = item.actions.firstOrNull { a ->
                Autonomy.isEligible(a.autonomyKey) && (cfg.entities.autonomy[a.autonomyKey] ?: 0) >= Autonomy.AUTO && a.calls.isNotEmpty()
            } ?: continue
            val autoId = "${item.id}|${act.autonomyKey}"
            if (autoId in autoDone) continue
            val level = cfg.entities.autonomy[act.autonomyKey] ?: Autonomy.AUTO
            val undo = executeTracked(act.calls, ents)
            autoDone[autoId] = nowMs
            budget--
            val title = "${act.label} · ${item.title}"
            val ruleLabel = Autonomy.ELIGIBLE[act.autonomyKey] ?: act.autonomyKey.orEmpty()
            val reason = buildList {
                if (item.detail.isNotBlank()) add(item.detail)
                if (item.why.isNotBlank() && item.why != item.detail) add(item.why)
                add("Trusted rule: $ruleLabel (${Autonomy.label(level)}).")
            }.joinToString(" · ")
            val undoSpecs = undo.map { CallSpec.from(it) }
            val rec = AutoDoneRecord(autoId, title, nowMs, undoSpecs, reason)
            recentAuto.value = (recentAuto.value + rec).filter { nowMs - it.ts < 30 * 60_000L }.takeLast(4)
            val eids = act.calls.map { it.entityId }.distinct()
            addLog(
                kind = "auto",
                title = title,
                saved = 0.0,
                dedupeId = autoId,
                reason = reason,
                actions = BrainLogSync.describeServiceCalls(act.calls, ents),
                entityIds = eids,
                areaName = resolveAreasLabel(eids, areaOf, areas),
                autonomous = true,
                undo = undoSpecs,
                mirrorLogbook = true,
            )
            if (level == Autonomy.AUTO) notifyFamily("auto:$autoId", "The house: ${act.label}", item.title, ents, cfg)
            prefs.edit().putString("auto_done", json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), autoDone)).apply()
        }
    }

    private suspend fun runPlan(
        ents: Map<String, Entity>,
        cfg: AppConfig,
        areas: List<com.houseconsole.app.ha.Area>,
        areaOf: Map<String, String>,
        now: ZonedDateTime,
        lightIds: List<String>,
    ) {
        val p = plan.value ?: return
        if (p.dateIso != now.toLocalDate().toString()) return
        val ap = cfg.entities.dayPlanApproval
        val approvalToday = ap.dateIso == p.dateIso
        val nowMin = now.hour * 60 + now.minute
        val nowMs = now.toInstant().toEpochMilli()
        for (s in p.steps) {
            val trusted = (cfg.entities.autonomy[s.autonomyKey] ?: 0) >= Autonomy.AUTO
            val approved = approvalToday && ap.approved && !ap.skipped && s.id !in ap.disabledStepIds
            val vetoed = approvalToday && (ap.skipped || s.id in ap.disabledStepIds)
            if (!(approved || (trusted && !vetoed))) continue
            val key = "${p.dateIso}:${s.id}"
            if (key in executedSteps.value) continue
            if (nowMin !in s.timeMinute..(s.timeMinute + 20)) continue
            val respectKey = s.autonomyKey.orEmpty()
            if (respectKey.isNotBlank() && com.houseconsole.app.core.LenaSafetiesRuntime.isRuleSuppressed(respectKey, nowMs)) {
                com.houseconsole.app.core.LenaSafetiesRuntime.recordKeptQuiet(respectKey, s.title, "respect_manual_undo_14d", "Paused 14 days after manual undo.", nowMs)
                continue
            }
            var executedCalls: List<ServiceCallSpec> = emptyList()
            var undoSpecs: List<CallSpec> = emptyList()
            val actionDescs = mutableListOf<String>()
            when {
                s.reminderOnly -> {
                    val sent = notifyFamily("plan:$key", s.title, s.note, ents, cfg, force = true)
                    actionDescs += if (sent > 0) "Sent reminder to $sent family phone${if (sent == 1) "" else "s"}" else "Scheduled reminder"
                }
                s.dynamic == "sweep" -> {
                    val (_, calls) = HouseIntelligence.buildHouseSweepCalls(ents, cfg, lightIds)
                    executedCalls = calls
                    if (calls.isNotEmpty()) {
                        undoSpecs = executeTracked(calls, ents).map { CallSpec.from(it) }
                        actionDescs += BrainLogSync.describeServiceCalls(calls, ents)
                    } else {
                        actionDescs += "House already locked & lights off"
                    }
                }
                else -> {
                    executedCalls = s.calls
                    if (s.calls.isNotEmpty()) {
                        undoSpecs = executeTracked(s.calls, ents).map { CallSpec.from(it) }
                        actionDescs += BrainLogSync.describeServiceCalls(s.calls, ents)
                    }
                }
            }
            val authBasis = if (approved) {
                val by = ap.approvedBy.takeIf { it.isNotBlank() }?.let { " by $it" }.orEmpty()
                "Today's approved plan$by"
            } else {
                val lv = cfg.entities.autonomy[s.autonomyKey] ?: Autonomy.AUTO
                "Trusted autonomy (${Autonomy.label(lv)})"
            }
            val reason = "${s.note} · Scheduled for ${formatMinute(s.timeMinute)} ($authBasis)."
            if (undoSpecs.isNotEmpty()) {
                val rec = AutoDoneRecord("plan:$key", s.title, nowMs, undoSpecs, reason)
                recentAuto.value = (recentAuto.value + rec).filter { nowMs - it.ts < 30 * 60_000L }.takeLast(4)
            }
            val eids = executedCalls.map { it.entityId }.distinct()
            executedSteps.value = executedSteps.value + key
            prefs.edit().putStringSet("plan_exec", executedSteps.value.filter { it.startsWith(p.dateIso) }.toSet()).apply()
            addLog(
                kind = "plan",
                title = s.title,
                saved = s.savingDollars,
                dedupeId = key,
                reason = reason,
                actions = actionDescs,
                entityIds = eids,
                areaName = resolveAreasLabel(eids, areaOf, areas),
                autonomous = true,
                undo = undoSpecs,
                mirrorLogbook = true,
            )
        }
    }

    /** Runs calls as the brain (excluded from habit learning) and returns calls that would undo them. */
    private suspend fun executeTracked(calls: List<ServiceCallSpec>, ents: Map<String, Entity>): List<ServiceCallSpec> {
        val affected = calls.mapNotNull { ents[it.entityId] }.distinctBy { it.id }
        val undo = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll(affected))
        val now = System.currentTimeMillis()
        calls.forEach { brainCalls.addLast(now to "${it.domain}.${it.service}|${it.entityId}") }
        while (brainCalls.size > 200) brainCalls.removeFirst()
        calls.filter { it.domain == "climate" }.forEach { c -> (c.data["temperature"] as? JsonPrimitive)?.doubleOrNull?.let { referee.record(c.entityId, now, it) } }
        app.ha.executeServiceCalls(calls)
        return undo
    }

    private fun isBrainCall(ev: HaSocket.ServiceCallEvent): Boolean = ev.entityIds.any { id ->
        val key = "${ev.domain}.${ev.service}|$id"
        brainCalls.any { (ts, k) -> k == key && ev.ts - ts in -2_000L..15_000L }
    }

    private fun recentBrainEntityIds(nowMs: Long): Set<String> =
        brainCalls.filter { nowMs - it.first < 90_000L }.map { it.second.substringAfter('|') }.toSet()

    private suspend fun notifyFamily(id: String, title: String, message: String, ents: Map<String, Entity>, cfg: AppConfig, force: Boolean = false): Int {
        if (!cfg.entities.notifyPhones && !force) return 0
        val nowMs = System.currentTimeMillis()
        val isEmergency = force || id.startsWith("emergency")
        if (id in notified && !isEmergency) return 0
        notified[id] = nowMs
        notified.entries.removeAll { nowMs - it.value > 3 * DAY }
        prefs.edit().putString("notified", json.encodeToString(MapSerializer(String.serializer(), Long.serializer()), notified)).apply()
        val services = EntityResolver.people(ents).mapNotNull { FamilyRhythm.notifyServiceFor(it, ents) }.distinct()
        var sent = 0
        services.forEach { svc ->
            runCatching {
                app.ha.service("notify", svc, buildJsonObject {
                    put("title", title)
                    put("message", message)
                    put("data", com.houseconsole.app.core.SafetyAndTruthHelpers.emergencyPushData(id, isEmergency))
                })
                sent++
            }
        }
        return sent
    }

    private suspend fun heartbeat(nowMs: Long) {
        lastBeatMs = nowMs
        if (!app.ha.isAdmin.value) return
        runCatching {
            val todayIso = ZonedDateTime.now(zone).toLocalDate().toString()
            app.ha.setState(BRAIN_ENTITY, nowMs.toString(), buildJsonObject {
                put("friendly_name", "House Console Brain")
                put("icon", "mdi:brain")
                put("device_id", deviceId)
                put("device", Build.MODEL ?: "Tablet")
                put("executed", json.encodeToString(ListSerializer(String.serializer()), executedSteps.value.filter { it.startsWith(todayIso) }))
                put("recent_auto", json.encodeToString(ListSerializer(AutoDoneRecord.serializer()), recentAuto.value))
                put("ac_hours", Math.round(acMinutes / 6.0) / 10.0)
            })
        }.onFailure { Log.w(TAG, "heartbeat failed: ${it.message}") }
    }

    private suspend fun bootstrapMemory(ents: Map<String, Entity>, nowMs: Long) {
        val people = EntityResolver.people(ents)
        if (people.isEmpty()) { memory.state = memory.state.copy(bootstrappedAt = nowMs); return }
        runCatching {
            val hist = app.ha.history(people.map { it.id }, nowMs - 21 * DAY, nowMs)
            people.forEach { p -> hist[p.id]?.let { memory.ingestHistory(p.id, p.name, it, nowMs) } }
        }.onFailure { Log.w(TAG, "history bootstrap failed: ${it.message}") }
        memory.state = memory.state.copy(bootstrappedAt = nowMs)
    }

    /**
     * Pulls up to 30 days of Home Assistant lighting + occupancy history (compact minimal response)
     * and updates the rolling 6-week local cache used by [VacationSimulator].
     */
    fun refreshVacationHistory(force: Boolean = false) {
        if (app.ha.link.value != HaSocket.Link.Online) return
        val nowMs = System.currentTimeMillis()
        if (!force && vacationHistory.value.refreshedAtMs > 0L && nowMs - vacationHistory.value.refreshedAtMs < 30 * 60_000L) return
        if (!vacationHistoryRefreshing.compareAndSet(false, true)) return
        lastVacationHistoryAttemptMs = nowMs

        app.scope.launch(Dispatchers.IO) {
            try {
                val ents = visibleEntities()
                val cfg = app.config.current
                val areaOf = app.ha.areaOf.value
                val lightIds = VacationSimulator
                    .candidateLightsByArea(VacationConfig(), ents, areaOf, ignoreAreaFilter = true)
                    .flatMap { it.second }
                    .map { it.id }
                    .distinct()
                if (lightIds.isEmpty()) return@launch

                val personIds = EntityResolver.people(ents).map { it.id }
                val vacModeId = EntityResolver.vacationModeEntity(cfg, ents)?.id
                val startMs = nowMs - 30L * DAY

                val lightHist = LinkedHashMap<String, List<kotlinx.serialization.json.JsonObject>>()
                for (chunk in lightIds.chunked(35)) {
                    val res = app.ha.history(
                        ids = chunk,
                        startMs = startMs,
                        endMs = nowMs,
                        significantChangesOnly = true,
                        minimalResponse = true,
                        noAttributes = true,
                        timeoutMs = 30_000L,
                    )
                    lightHist.putAll(res)
                }

                val metaIds = buildList {
                    addAll(personIds)
                    vacModeId?.let { add(it) }
                }.distinct()
                val metaHist = if (metaIds.isNotEmpty()) {
                    runCatching {
                        app.ha.history(
                            ids = metaIds,
                            startMs = startMs,
                            endMs = nowMs,
                            significantChangesOnly = true,
                            minimalResponse = true,
                            noAttributes = true,
                            timeoutMs = 20_000L,
                        )
                    }.getOrDefault(emptyMap())
                } else emptyMap()

                val personHist = personIds.mapNotNull { id -> metaHist[id]?.let { id to it } }.toMap()
                val vacHist = vacModeId?.let { metaHist[it] }.orEmpty()

                val updated = VacationSimulator.ingestHistory(
                    existing = vacationHistory.value,
                    lightHistory = lightHist,
                    personHistory = personHist,
                    vacationModeHistory = vacHist,
                    nowMs = nowMs,
                    zone = zone,
                )
                vacationHistory.value = updated
                runCatching {
                    vacationHistoryFile.writeText(
                        json.encodeToString(VacationLightHistoryState.serializer(), updated),
                    )
                }
                // Re-evaluate immediately so newly learned history updates HA's daily Vacation automation
                refresh()
            } catch (e: Exception) {
                Log.w(TAG, "vacation light history refresh failed: ${e.message}")
            } finally {
                vacationHistoryRefreshing.value = false
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* USER ACTIONS (from the UI)                                         */
    /* ------------------------------------------------------------------ */

    private fun saveFeedback(next: FeedbackState) {
        feedback.value = next
        prefs.edit().putString("feedback", json.encodeToString(FeedbackState.serializer(), next)).apply()
    }

    fun dismiss(item: FeedItem) {
        val now = System.currentTimeMillis()
        saveFeedback(FeedRanker.withDismiss(feedback.value, item.id, now))
        feed.value = feed.value.filterNot { it.id == item.id }
        // Sync acknowledgment across household devices without penalizing the category
        saveShared { cur ->
            val pruned = (cur.acknowledgedAlerts + (item.id to now))
                .filterValues { now - it < 2 * 86_400_000L }
            cur.copy(acknowledgedAlerts = pruned)
        }
    }

    /** Clears the current "For you, right now" suggestion for 4 hours (persisted across refreshes/restarts). */
    fun dismissOneButton(s: OneButtonSuggestion) {
        saveFeedback(FeedRanker.withDismiss(feedback.value, "$ONE_BUTTON_DISMISS_PREFIX${s.key}", System.currentTimeMillis()))
        if (oneButton.value?.key == s.key) {
            oneButton.value = null
            prefs.edit().remove("one_button").apply()
            runCatching { HouseStatusWidgetProvider.updateAll(app) }
        }
        refresh()
    }

    fun notUseful(item: FeedItem) {
        saveFeedback(FeedRanker.withNotUseful(feedback.value, item.kind, item.id, System.currentTimeMillis()))
        feed.value = feed.value.filterNot { it.kind == item.kind && item.priority < 90 }
    }

    fun accepted(item: FeedItem, action: FeedAction) {
        val now = System.currentTimeMillis()
        saveFeedback(FeedRanker.withAccept(feedback.value, action.autonomyKey, now))
        if (action.calls.isNotEmpty()) {
            val ents = visibleEntities()
            val eids = action.calls.map { it.entityId }.distinct()
            addLog(
                kind = "accepted",
                title = "${action.label} · ${item.title}",
                saved = 0.0,
                dedupeId = "acc:${item.id}:${action.label}:$now",
                reason = "Accepted suggestion: ${item.why.ifBlank { item.detail }}",
                actions = BrainLogSync.describeServiceCalls(action.calls, ents),
                entityIds = eids,
                areaName = resolveAreasLabel(eids, app.ha.areaOf.value, app.ha.accessibleAreas()),
                autonomous = false,
            )
        }
        refresh()
    }

    fun setAutonomy(key: String, level: Int) {
        saveShared { it.copy(autonomy = if (level <= 0) it.autonomy - key else it.autonomy + (key to level)) }
        refresh()
    }

    fun declineOffer(key: String) = saveFeedback(FeedRanker.withDeclinedOffer(feedback.value, key, System.currentTimeMillis()))

    fun approvePlan(approved: Boolean) {
        val p = plan.value ?: return
        val cur = app.config.current.entities.dayPlanApproval
        val disabled = if (cur.dateIso == p.dateIso) cur.disabledStepIds else emptyList()
        saveShared { it.copy(dayPlanApproval = com.houseconsole.app.core.DayPlanApproval(p.dateIso, approved = approved, skipped = !approved, disabledStepIds = disabled, approvedBy = Build.MODEL ?: "")) }
        if (approved) {
            addLog(
                kind = "accepted",
                title = "Approved today's plan (${p.steps.size} steps)",
                saved = 0.0,
                dedupeId = "plan_ok:${p.dateIso}",
                reason = "Approved scheduled steps for ${p.headline}.",
                actions = p.steps.filter { it.id !in disabled }.map { "${formatMinute(it.timeMinute)} · ${it.title}" },
                autonomous = false,
            )
        }
        refresh()
    }

    fun toggleStep(stepId: String) {
        val p = plan.value ?: return
        val cur = app.config.current.entities.dayPlanApproval
        val base = if (cur.dateIso == p.dateIso) cur else com.houseconsole.app.core.DayPlanApproval(p.dateIso)
        val next = if (stepId in base.disabledStepIds) base.disabledStepIds - stepId else base.disabledStepIds + stepId
        saveShared { it.copy(dayPlanApproval = base.copy(disabledStepIds = next)) }
    }

    fun ackPlug(entityId: String) {
        plugTracker.dismiss(entityId)
        plugCycles.value = plugCycles.value.filterNot { it.entityId == entityId }
        feed.value = feed.value.filterNot { it.id.startsWith("plug:$entityId:") }
    }

    fun markMaintenanceDone(id: String) {
        val now = System.currentTimeMillis()
        val hours = acHoursFlow.value
        val taskTitle = app.config.current.entities.maintenanceTasks.firstOrNull { it.id == id }?.title ?: id
        saveShared { ec -> ec.copy(maintenanceTasks = ec.maintenanceTasks.map { if (it.id == id) it.copy(lastDoneMs = now, acHoursAtDone = hours) else it }) }
        addLog(
            kind = "accepted",
            title = "Maintenance done: $taskTitle",
            saved = 0.0,
            dedupeId = "maint_done:$id:$now",
            reason = "Marked complete in Home Admin.",
            autonomous = false,
        )
        refresh()
    }

    fun addMaintenanceTask(title: String, intervalDays: Int) {
        val t = MaintenanceTask("custom_${System.currentTimeMillis()}", title.trim(), "wrench", intervalDays, System.currentTimeMillis())
        saveShared { it.copy(maintenanceTasks = it.maintenanceTasks + t) }
    }

    fun removeMaintenanceTask(id: String) = saveShared { it.copy(maintenanceTasks = it.maintenanceTasks.filterNot { t -> t.id == id }) }

    fun setWellbeing(areaIds: List<String>, byHour: Int) = saveShared { it.copy(wellbeingAreas = areaIds, wellbeingByHour = byHour) }
    fun setRhythmAlerts(on: Boolean) = saveShared { it.copy(rhythmAlerts = on) }
    fun setNotifyPhones(on: Boolean) = saveShared { it.copy(notifyPhones = on) }
    fun setPreCoolHotTemp(tempC: Double) {
        saveShared { it.copy(preCoolHotTempC = tempC.coerceIn(22.0, 45.0)) }
        refresh()
    }

    fun saveFlow(flow: HouseFlow, mirrorToHa: Boolean = false) {
        saveShared { cur ->
            val rest = cur.flows.filterNot { it.id == flow.id }
            cur.copy(flows = rest + flow)
        }
        if (mirrorToHa) {
            app.scope.launch {
                val haId = flow.haAutomationId.ifBlank { flow.id.replace(Regex("[^a-z0-9_]"), "_") }
                val payload = NaturalFlowParser.toHaAutomationJson(flow, app.config.current, visibleEntities())
                runCatching {
                    app.ha.saveAutomation(haId, payload)
                    saveShared { cur ->
                        cur.copy(flows = cur.flows.map { if (it.id == flow.id) it.copy(haAutomationId = "automation.$haId") else it })
                    }
                }.onFailure { Log.w(TAG, "HA automation mirror skipped: ${it.message}") }
            }
        }
        refresh()
    }

    fun toggleFlow(id: String, enabled: Boolean) {
        saveShared { cur -> cur.copy(flows = cur.flows.map { if (it.id == id) it.copy(enabled = enabled) else it }) }
        refresh()
    }

    fun deleteFlow(id: String) {
        val removed = app.config.current.entities.flows.firstOrNull { it.id == id }
        saveShared { cur -> cur.copy(flows = cur.flows.filterNot { it.id == id }) }
        removed?.haAutomationId?.trim()?.takeIf { it.isNotBlank() }?.let { haAutoId ->
            app.scope.launch { runCatching { app.ha.callService("automation", "turn_off", haAutoId) } }
        }
        refresh()
    }

    fun runFlowNow(flow: HouseFlow) {
        val (calls, msg) = flowEngine.buildCalls(flow)
        app.scope.launch {
            val ents = visibleEntities()
            val undo = if (calls.isNotEmpty()) runCatching { executeTracked(calls, ents) }.getOrDefault(emptyList()) else emptyList()
            if (msg != null) LiveProgressNotifier.postAlert(app, flow.name, msg)
            val nowMs = System.currentTimeMillis()
            val eids = calls.map { it.entityId }.distinct()
            addLog(
                kind = "flow",
                title = "Ran flow: ${flow.name}",
                saved = 0.0,
                dedupeId = "flow_manual:${flow.id}:$nowMs",
                reason = "Triggered manually · ${NaturalFlowParser.describe(flow, ents)}.",
                actions = buildList {
                    addAll(BrainLogSync.describeServiceCalls(calls, ents))
                    if (msg != null) add("Alert: \"$msg\"")
                },
                entityIds = eids,
                areaName = resolveAreasLabel(eids, app.ha.areaOf.value, app.ha.accessibleAreas()),
                autonomous = false,
                undo = undo.map { CallSpec.from(it) },
            )
            saveShared { cur -> cur.copy(flows = cur.flows.map { if (it.id == flow.id) it.copy(lastTriggeredMs = nowMs) else it }) }
        }
    }

    fun setCircadian(cfg: CircadianConfig) {
        saveShared { it.copy(circadian = cfg) }
        refresh()
    }

    fun setVacation(cfg: VacationConfig) {
        val prevEnabled = app.config.current.entities.vacation.enabled
        saveShared { it.copy(vacation = cfg) }
        lastVacAutoSyncSig = ""
        lastVacAutoSyncAttemptMs = 0L
        prefs.edit().remove("vac_auto_sync_sig").apply()
        if (cfg.enabled != prevEnabled) {
            val vacEnt = EntityResolver.vacationModeEntity(app.config.current, app.ha.entities.value)
            if (vacEnt != null && vacEnt.domain in setOf("input_boolean", "switch")) {
                val wantOn = cfg.enabled
                if (vacEnt.on != wantOn) {
                    app.scope.launch {
                        runCatching { app.ha.callService(vacEnt.domain, if (wantOn) "turn_on" else "turn_off", vacEnt.id) }
                    }
                }
            }
        }
        refresh()
    }

    fun setBatteryType(entityId: String, type: String) {
        saveShared { cur ->
            val next = cur.batteryTypes.toMutableMap()
            if (type.isBlank()) next.remove(entityId) else next[entityId] = type.trim()
            cur.copy(batteryTypes = next)
        }
        refresh()
    }

    fun saveEnergyJob(job: EnergyAutoJob) {
        saveShared { cur -> cur.copy(energyAutoJobs = cur.energyAutoJobs.filterNot { it.id == job.id } + job) }
        refresh()
    }

    fun toggleEnergyJob(id: String, armed: Boolean) {
        saveShared { cur -> cur.copy(energyAutoJobs = cur.energyAutoJobs.map { if (it.id == id) it.copy(armed = armed) else it }) }
        refresh()
    }

    fun deleteEnergyJob(id: String) {
        saveShared { cur -> cur.copy(energyAutoJobs = cur.energyAutoJobs.filterNot { it.id == id }) }
        refresh()
    }

    fun runEnergyJobNow(job: EnergyAutoJob) {
        app.scope.launch {
            val nowMs = System.currentTimeMillis()
            val ents = visibleEntities()
            val calls = listOf(ServiceCallSpec(job.domain, job.service, job.entityId))
            val undo = runCatching { executeTracked(calls, ents) }.getOrDefault(emptyList())
            addLog(
                kind = "energy",
                title = "Started ${job.label}",
                saved = 0.0,
                dedupeId = "ejob_manual:${job.id}:$nowMs",
                reason = "Started manually from Energy Auto-Run.",
                actions = BrainLogSync.describeServiceCalls(calls, ents),
                entityIds = listOf(job.entityId),
                areaName = resolveAreasLabel(listOf(job.entityId), app.ha.areaOf.value, app.ha.accessibleAreas()),
                autonomous = false,
                undo = undo.map { CallSpec.from(it) },
            )
            saveShared { cur ->
                cur.copy(
                    energyAutoJobs = cur.energyAutoJobs.map { j ->
                        if (j.id == job.id) j.copy(lastRunMs = nowMs, armed = if (j.oneShot) false else j.armed) else j
                    },
                )
            }
        }
    }

    /** Executes restore/turn-off calls for any expired timed climate overrides (e.g. Auto-Off 1h/2h/4h). */
    suspend fun evaluateExpiredClimateOverrides(nowMs: Long = System.currentTimeMillis()) {
        if (app.ha.link.value != HaSocket.Link.Online || app.ha.isRestrictedOrChildSession()) return
        val expired: List<com.houseconsole.app.core.ClimateOverride>
        overrideExpiryMutex.lock()
        try {
            val curCfg = app.config.current.entities
            expired = com.houseconsole.app.core.ClimateIntelligence.expiredOverrides(curCfg.climateOverrides, nowMs)
            if (expired.isEmpty()) {
                com.houseconsole.app.core.ClimateOverrideScheduler.sync(app, curCfg.climateOverrides, nowMs)
                return
            }
            val expPairs = expired.map { "${it.entityId}:${it.untilMs}" }.toSet()
            saveShared { cur ->
                cur.copy(climateOverrides = cur.climateOverrides.filterNot { "${it.entityId}:${it.untilMs}" in expPairs })
            }
            com.houseconsole.app.core.ClimateOverrideScheduler.sync(app, app.config.current.entities.climateOverrides, nowMs)
        } finally {
            overrideExpiryMutex.unlock()
        }
        for (ov in expired) {
            val dedupeKey = "${ov.entityId}:${ov.untilMs}"
            val shouldRun = firedOverrideKeys.add(dedupeKey)
            if (!shouldRun) continue
            val restoreCalls = com.houseconsole.app.core.ClimateIntelligence.buildRestoreCalls(ov)
            if (restoreCalls.isNotEmpty()) {
                runCatching { app.ha.executeServiceCalls(restoreCalls) }
                val restoredLabel = if (ov.restoreMode == "off") {
                    "Turned off ${ov.zoneName}"
                } else {
                    "Reverted ${ov.zoneName} to ${ov.restoreMode}"
                }
                val areaName = app.ha.areaOf.value[ov.entityId]?.let { aid ->
                    app.ha.areas.value.firstOrNull { it.id == aid }?.name
                }.orEmpty()
                addLog(
                    kind = "climate_override",
                    title = restoredLabel,
                    saved = 0.0,
                    dedupeId = "climate_ov_exp:$dedupeKey",
                    reason = "Timed ${ov.label.ifBlank { ov.kind }} override finished.",
                    actions = listOf(restoredLabel),
                    entityIds = listOf(ov.entityId),
                    areaName = areaName,
                    autonomous = true,
                    mirrorLogbook = true,
                )
            }
        }
    }

    /** Executes the stored One Button (used by the home-screen widget). */
    suspend fun runStoredOneButton(): Boolean {
        val raw = prefs.getString("one_button", null) ?: return false
        val stored = runCatching { json.decodeFromString(StoredOneButton.serializer(), raw) }.getOrNull() ?: return false
        app.ha.executeServiceCalls(stored.calls.map { it.toSpec() })
        return true
    }

    fun storedOneButtonLabel(): String? = prefs.getString("one_button", null)
        ?.let { runCatching { json.decodeFromString(StoredOneButton.serializer(), it).label }.getOrNull() }

    /* ------------------------------------------------------------------ */
    /* SHARED CONFIG + PERSISTENCE                                        */
    /* ------------------------------------------------------------------ */

    fun saveShared(transform: (EntityConfig) -> EntityConfig) {
        app.config.update { it.copy(entities = transform(it.entities)) }
        if (!app.ha.isAdmin.value) return
        app.scope.launch {
            runCatching {
                val shared = app.config.current.toSharedHomeConfig()
                app.ha.saveSharedConfig(shared)
                app.config.markConfigSynced(shared.updatedAt)
            }
        }
    }

    private fun deviceDisplayName(): String {
        val wall = app.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false)
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            wall && model.isNotEmpty() -> "$model (Wall)"
            wall -> "Wall Tablet"
            model.isNotEmpty() -> model
            else -> "House Control"
        }
    }

    private fun resolveAreasLabel(
        entityIds: List<String>,
        areaOf: Map<String, String>,
        areas: List<com.houseconsole.app.ha.Area>,
    ): String {
        if (entityIds.isEmpty()) return ""
        val namesById = areas.associate { it.id to it.name }
        val resolved = entityIds.mapNotNull { eid -> areaOf[eid]?.let { aid -> namesById[aid] } }.distinct()
        return when {
            resolved.isEmpty() -> ""
            resolved.size <= 2 -> resolved.joinToString(" & ")
            else -> "${resolved.take(2).joinToString(", ")} +${resolved.size - 2}"
        }
    }

    private fun addLog(
        kind: String,
        title: String,
        saved: Double,
        dedupeId: String,
        reason: String = "",
        actions: List<String> = emptyList(),
        entityIds: List<String> = emptyList(),
        areaName: String = "",
        autonomous: Boolean = false,
        undo: List<CallSpec> = emptyList(),
        mirrorLogbook: Boolean = false,
    ) {
        val nowMs = System.currentTimeMillis()
        val passiveDetection = kind in setOf("anomaly", "appliance", "emergency")
        val dedupeWindowMs = if (passiveDetection) 6 * 3_600_000L else 120_000L
        val entry = AssistantLogEntry(
            ts = nowMs,
            kind = kind,
            title = title,
            savedDollars = saved,
            id = dedupeId,
            reason = reason.trim(),
            actions = actions.filter { it.isNotBlank() }.distinct(),
            entityIds = entityIds.filter { it.isNotBlank() }.distinct(),
            areaName = areaName.trim(),
            device = deviceDisplayName(),
            autonomous = autonomous,
            undo = undo,
        )
        val snapshot = synchronized(log) {
            if (!loggedIds.add(dedupeId)) return
            if (log.any { it.title == title && it.kind == kind && nowMs - it.ts < dedupeWindowMs && kind != "plan" }) return
            log += entry
            val cutoff = nowMs - 400 * DAY
            val expired = log.removeAll { it.ts < cutoff }
            var trimmed = false
            while (log.size > 3000) {
                log.removeAt(0)
                trimmed = true
            }
            if (expired || trimmed) {
                loggedIds.retainAll(log.map { it.id }.toSet())
            }
            log.toList()
        }
        logs.value = snapshot
        app.scope.launch(Dispatchers.IO) {
            runCatching { logFile.writeText(json.encodeToString(ListSerializer(AssistantLogEntry.serializer()), snapshot)) }
        }
        scheduleBrainLogSync()
        if (mirrorLogbook && app.ha.isAdmin.value && app.ha.link.value == HaSocket.Link.Online) {
            app.scope.launch(Dispatchers.IO) {
                app.ha.writeLogbookEntry(
                    title = title,
                    reason = reason,
                    entityId = entityIds.firstOrNull(),
                )
            }
        }
    }

    private fun scheduleBrainLogSync() {
        if (!app.ha.isAdmin.value || app.ha.link.value != HaSocket.Link.Online) return
        synchronized(brainLogSyncLock) {
            brainLogSyncJob?.cancel()
            brainLogSyncJob = app.scope.launch(Dispatchers.IO) {
                delay(1_500L)
                val current = logEntries()
                runCatching { app.ha.saveBrainLog(current) }
                    .onFailure { Log.w(TAG, "brain log sync failed: ${it.message}") }
            }
        }
    }

    private fun ensureHomeAddresses(ents: Map<String, Entity>) {
        val (lat, lon) = EntityResolver.homeLatLon(ents) ?: return
        val key = String.format(Locale.US, "%.4f,%.4f", lat, lon)
        if (key == homeAddrCoordKey && homeAddresses.isNotEmpty()) return
        if (key == geocodingCoordKey) return
        geocodingCoordKey = key
        app.scope.launch(Dispatchers.IO) {
            val resolved = reverseGeocode(lat, lon)
            if (resolved.isNotEmpty()) {
                homeAddresses = resolved
                homeAddrCoordKey = key
                prefs.edit()
                    .putString("home_addr_key", key)
                    .putStringSet("home_addr_vals", resolved.toSet())
                    .apply()
                refresh()
            } else {
                // Allow a later retry if offline / geocoder temporarily unavailable
                geocodingCoordKey = null
            }
        }
    }

    private suspend fun reverseGeocode(lat: Double, lon: Double): List<String> = runCatching {
        if (!Geocoder.isPresent()) return@runCatching emptyList()
        val geocoder = Geocoder(app, Locale.getDefault())
        val list: List<Address> = if (Build.VERSION.SDK_INT >= 33) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (cont.isActive) cont.resume(addresses)
                    }
                    override fun onError(errorMessage: String?) {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                })
            }
        } else {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lon, 1).orEmpty()
        }
        val a = list.firstOrNull() ?: return@runCatching emptyList()
        val out = linkedSetOf<String>()
        a.getAddressLine(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        val sub = a.subThoroughfare?.trim().orEmpty()
        val th = a.thoroughfare?.trim().orEmpty()
        if (sub.isNotEmpty() && th.isNotEmpty()) out += "$sub $th"
        val feat = a.featureName?.trim().orEmpty()
        if (feat.isNotEmpty() && feat.any(Char::isDigit) && feat.count(Char::isLetter) >= 3) out += feat
        out.toList()
    }.getOrDefault(emptyList())

    private fun persist(nowMs: Long) {
        lastSaveMs = nowMs
        val memStr = runCatching { json.encodeToString(MemoryState.serializer(), memory.state) }.getOrNull()
        val habStr = runCatching { json.encodeToString(HabitState.serializer(), habits.state) }.getOrNull()
        val logStr = runCatching { json.encodeToString(ListSerializer(AssistantLogEntry.serializer()), logEntries()) }.getOrNull()
        val acMinSnap = acMinutes.toFloat()
        app.scope.launch(Dispatchers.IO) {
            if (memStr != null) runCatching { memoryFile.writeText(memStr) }
            if (habStr != null) runCatching { habitsFile.writeText(habStr) }
            if (logStr != null) runCatching { logFile.writeText(logStr) }
            prefs.edit().putFloat("ac_minutes", acMinSnap).apply()
        }
    }

    private fun <T> readFile(f: File, parse: (String) -> T): T? =
        if (!f.exists()) null else runCatching { parse(f.readText()) }.getOrNull()
}
