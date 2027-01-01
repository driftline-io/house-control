package com.houseconsole.app.core

import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.rainWarning
import com.houseconsole.core.ha.CoreAttentionDismissalSync
import com.houseconsole.core.ha.CoreVehicleGarageAndReminders
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.core.ha.ReminderUrgency
import kotlin.math.roundToInt

enum class TabAttentionSeverity { CRITICAL, IMPORTANT }

data class TabAttentionItem(
    val id: String,
    val tab: Tab,
    val title: String,
    val detail: String,
    val severity: TabAttentionSeverity,
    val targetSubView: String? = null,
    val targetAreaId: String? = null,
    val stickyUntilResolved: Boolean = false,
    val targetChatPeerId: String? = null,
    val targetMessageId: String? = null,
    val occurredAtMs: Long = 0L,
)

data class TabAttentionSummary(
    val byTab: Map<Tab, List<TabAttentionItem>> = emptyMap(),
    val badgeCounts: Map<Tab, Int> = emptyMap(),
    val criticalTabs: Set<Tab> = emptySet(),
    val activeIds: Set<String> = emptySet(),
)

/**
 * Computes genuinely important, actionable per-tab attention items for navigation dots and banners.
 * Explicitly excludes routine everyday state (lights on, open blinds, normal running AC, playing media,
 * or normal EV charging) so dots always signal something worth looking at when tapped.
 */
object TabAttentionEngine {
    private val SEVERE_WEATHER = setOf("lightning", "lightning-rainy", "pouring", "hail", "exceptional")
    private val HAZARD_CLASSES = setOf("smoke", "gas", "carbon_monoxide", "moisture", "water_leak")
    private val APPLIANCE_DONE_STATES = setOf("finished", "complete", "completed", "done", "ready_to_unload")
    private fun entityChangedMs(e: Entity?): Long =
        e?.lastChanged?.takeIf { it > 0.0 }?.let { (it * 1000.0).toLong() } ?: 0L

    fun evaluate(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
        weatherFacts: WeatherFacts? = null,
        familyMessages: List<FamilyMessage> = emptyList(),
        familySenderId: String = "",
        familyReadByThread: Map<String, Long> = emptyMap(),
        deviceId: String = "",
        isTabletMode: Boolean = false,
        haBrainState: HouseControlProtocol.StateSnapshot? = null,
        wanMonitorEnabled: Boolean = false,
        wanState: CoreVoiceAndProviderPolicy.WanState = CoreVoiceAndProviderPolicy.WanState.UNKNOWN,
        dismissedIds: Set<String> = emptySet(),
        guestActive: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        todayEpochDay: Long = java.time.LocalDate.now().toEpochDay(),
    ): TabAttentionSummary {
        val raw = mutableListOf<TabAttentionItem>()

        // 1. Rooms (Areas): only HIGH mould/condensation risks — never routine lights/blinds/AC.
        ClimateIntelligence.assessRoomMouldRisks(config, entities, areas, areaOf, unitPrefs = unitPrefs)
            .filter { it.severity == ClimateIntelligence.MouldSeverity.HIGH }
            .forEach { risk ->
                raw += TabAttentionItem(
                    id = "mould:${risk.areaId}",
                    tab = Tab.Areas,
                    title = "High mould risk · ${risk.areaName}",
                    detail = risk.reason.ifBlank { "Check room ventilation or dehumidify." },
                    severity = TabAttentionSeverity.IMPORTANT,
                    targetSubView = "climate",
                    targetAreaId = risk.areaId,
                )
            }

        // 2. Family: unread messages addressed to this device (clears automatically when read).
        if (!guestActive && familySenderId.isNotBlank()) {
            val unreadMsgs = familyMessages
                .filter { msg ->
                    FamilyMessaging.isAddressedToDevice(msg, familySenderId, deviceId, isTabletMode) &&
                        msg.ts > (familyReadByThread[msg.threadKey()] ?: 0L)
                }
                .sortedByDescending { it.ts }
            if (unreadMsgs.isNotEmpty()) {
                val latest = unreadMsgs.first()
                val peerId = FamilyMessaging.peerIdFor(latest, familySenderId)
                val rawBody = if (latest.isVoiceNote) FamilyMessaging.voiceNoteSummaryText(latest.audioDurationSec) else latest.text.trim()
                val snippet = rawBody.replace('\n', ' ').take(68)
                val from = latest.senderName.trim().ifBlank { "Family" }
                val detail = if (snippet.isNotBlank()) "$from: $snippet" else "Tap View to open Messages."
                raw += TabAttentionItem(
                    id = "family:unread",
                    tab = Tab.Family,
                    title = "${unreadMsgs.size} unread family message${if (unreadMsgs.size == 1) "" else "s"}",
                    detail = detail,
                    severity = TabAttentionSeverity.IMPORTANT,
                    targetSubView = "family",
                    stickyUntilResolved = true,
                    targetChatPeerId = peerId,
                    targetMessageId = latest.id,
                )
            }
        }

        // 3. Security: triggered alarm, hazards, jammed/unlocked locks, open garage/gate, unacked Sentinel, WAN offline.
        entities.values.forEach { e ->
            when {
                e.domain == "alarm_control_panel" && e.state.equals("triggered", true) -> {
                    raw += TabAttentionItem(
                        id = "alarm:${e.id}",
                        tab = Tab.Security,
                        title = "${e.name} triggered",
                        detail = "Check Security immediately.",
                        severity = TabAttentionSeverity.CRITICAL,
                        targetSubView = "security",
                        stickyUntilResolved = true,
                    )
                }
                e.domain == "binary_sensor" && e.on && e.str("device_class")?.lowercase() in HAZARD_CLASSES -> {
                    val cls = e.str("device_class")?.replace('_', ' ')?.replaceFirstChar { it.uppercase() } ?: "Hazard"
                    raw += TabAttentionItem(
                        id = "hazard:${e.id}",
                        tab = Tab.Security,
                        title = "$cls alert · ${e.name}",
                        detail = "Active safety sensor requires attention.",
                        severity = TabAttentionSeverity.CRITICAL,
                        targetSubView = "security",
                        stickyUntilResolved = true,
                    )
                }
                e.domain == "lock" && e.available && e.state.equals("jammed", true) -> {
                    raw += TabAttentionItem(
                        id = "lock_jam:${e.id}",
                        tab = Tab.Security,
                        title = "${e.name} jammed",
                        detail = "Inspect the lock physically.",
                        severity = TabAttentionSeverity.CRITICAL,
                        targetSubView = "security",
                        stickyUntilResolved = true,
                    )
                }
                e.domain == "lock" && e.available && e.state.equals("unlocked", true) -> {
                    raw += TabAttentionItem(
                        id = "lock_open:${e.id}",
                        tab = Tab.Security,
                        title = "${e.name} unlocked",
                        detail = "Review Locks & Cams to lock up.",
                        severity = TabAttentionSeverity.IMPORTANT,
                        targetSubView = "security",
                        occurredAtMs = entityChangedMs(e),
                    )
                }
                e.domain == "cover" && e.available && EntityResolver.isGarageOrGateCover(e) && e.state.equals("open", true) -> {
                    raw += TabAttentionItem(
                        id = "garage_open:${e.id}",
                        tab = Tab.Security,
                        title = "${e.name} is open",
                        detail = "Tap to view Locks & Cams.",
                        severity = TabAttentionSeverity.IMPORTANT,
                        targetSubView = "security",
                        occurredAtMs = entityChangedMs(e),
                    )
                }
            }
        }
        haBrainState?.sentinelIncidents
            ?.filter { !it.acknowledged && it.resolvedAtMs == null && !it.status.equals("resolved", true) }
            ?.forEach { inc ->
                raw += TabAttentionItem(
                    id = "sentinel:${inc.id}",
                    tab = Tab.Security,
                    title = inc.title.ifBlank { "Network Sentinel alert" },
                    detail = inc.summary.ifBlank { "Review Network tab for details." },
                    severity = if (inc.severity.equals("critical", true)) TabAttentionSeverity.CRITICAL else TabAttentionSeverity.IMPORTANT,
                    targetSubView = "network",
                    occurredAtMs = inc.updatedAtMs,
                )
            }
        if (wanMonitorEnabled && wanState == CoreVoiceAndProviderPolicy.WanState.OFFLINE) {
            raw += TabAttentionItem(
                id = "wan:offline",
                tab = Tab.Security,
                title = "Internet connection offline",
                detail = "Local home controls remain active.",
                severity = TabAttentionSeverity.IMPORTANT,
                targetSubView = "network",
            )
        }

        // 4. Weather: severe weather conditions or active rain warning.
        val wxCond = EntityResolver.currentWeatherCondition(config, entities)?.lowercase()
        val rainWarn = rainWarning(weatherFacts, entities)
        if (wxCond in SEVERE_WEATHER) {
            val label = wxCond?.replace('-', ' ')?.replaceFirstChar { it.uppercase() } ?: "Severe weather"
            raw += TabAttentionItem(
                id = "weather:severe:$wxCond",
                tab = Tab.Weather,
                title = "Severe weather · $label",
                detail = rainWarn?.text ?: "Check forecast and radar details.",
                severity = TabAttentionSeverity.IMPORTANT,
            )
        } else if (rainWarn != null) {
            raw += TabAttentionItem(
                id = "weather:rain",
                tab = Tab.Weather,
                title = "Rain warning",
                detail = rainWarn.text,
                severity = TabAttentionSeverity.IMPORTANT,
            )
        }

        // 5. Energy: Storm/Outage survival mode or critically low home battery (<= 15% and not charging).
        if (LifeEventModesEngine.activeModes(config, nowMs).any { it.kind == LifeEventModesEngine.KIND_STORM_OUTAGE }) {
            raw += TabAttentionItem(
                id = "energy:storm_outage",
                tab = Tab.Energy,
                title = "Storm / Outage mode active",
                detail = "Non-essential loads are protected to preserve battery.",
                severity = TabAttentionSeverity.CRITICAL,
                stickyUntilResolved = true,
            )
        }
        val energy = EnergyNow(entities, config)
        val soc = energy.soc
        if (soc != null && soc.isFinite() && soc <= 15.0 && (energy.batteryKw ?: 0.0) >= -0.05) {
            raw += TabAttentionItem(
                id = "energy:low_battery",
                tab = Tab.Energy,
                title = "Home battery low (${soc.roundToInt()}%)",
                detail = "Reserve is running low; consider reducing heavy loads.",
                severity = if (soc <= 10.0) TabAttentionSeverity.CRITICAL else TabAttentionSeverity.IMPORTANT,
            )
        }

        // 6. Vehicles: overdue reminders, parked unlocked, or battery/fuel <= 15% while not charging.
        EntityResolver.activeVehicles(config, entities).forEachIndexed { idx, ev ->
            val vName = ev.name.ifBlank { "Vehicle ${idx + 1}" }
            val key = "${idx}_$vName"
            val odoKm = ev.garage?.manualOdometerKm
            CoreVehicleGarageAndReminders.evaluateReminders(ev.garage, odoKm, todayEpochDay = todayEpochDay)
                .filter { it.urgency == ReminderUrgency.OVERDUE }
                .forEach { rem ->
                    raw += TabAttentionItem(
                        id = "car_rem:$key:${rem.kind}",
                        tab = Tab.Cars,
                        title = "$vName · ${rem.label} overdue",
                        detail = rem.detail,
                        severity = TabAttentionSeverity.IMPORTANT,
                    )
                }
            val lockEnt = com.houseconsole.app.ui.VehicleDiscovery.resolveDoorLockEntity(ev, entities)
            val lockStale = com.houseconsole.app.ui.VehicleDiscovery.isLockStateStaleWhileAsleep(ev, entities, lockEnt)
            val atHome = EntityResolver.isEvAtHome(ev, entities)
            val moving = (EntityResolver.evSpeedKmh(ev, entities) ?: 0.0) > 2.0
            if (lockEnt != null && lockEnt.available && lockEnt.state.equals("unlocked", true) && !moving && atHome && !lockStale) {
                raw += TabAttentionItem(
                    id = "car_unlock:$key",
                    tab = Tab.Cars,
                    title = "$vName is unlocked",
                    detail = "Check Vehicles to lock it.",
                    severity = TabAttentionSeverity.IMPORTANT,
                    occurredAtMs = entityChangedMs(lockEnt),
                )
            }
            val batEnt = ev.batteryLevel.takeIf { it.isNotBlank() }?.let { entities[it] }
            val batPct = batEnt?.state?.toDoubleOrNull()
            val chgState = ev.charging.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.lowercase() }
            if (batPct != null && batPct.isFinite() && batPct <= 15.0 && chgState != "charging") {
                raw += TabAttentionItem(
                    id = "car_low:$key",
                    tab = Tab.Cars,
                    title = "$vName low (${batPct.roundToInt()}%)",
                    detail = "Plug in or refuel soon.",
                    severity = TabAttentionSeverity.IMPORTANT,
                    occurredAtMs = entityChangedMs(batEnt),
                )
            }
        }

        // 7. Manage (Devices): stuck vacuum or finished washer/dryer/dishwasher cycle.
        entities.values.filter { it.domain == "vacuum" && it.available && it.state.equals("error", true) }.forEach { v ->
            raw += TabAttentionItem(
                id = "vac_err:${v.id}",
                tab = Tab.Devices,
                title = "${v.name} needs attention",
                detail = "Vacuum reported an error.",
                severity = TabAttentionSeverity.IMPORTANT,
                targetSubView = "devices",
                occurredAtMs = entityChangedMs(v),
            )
        }
        val ec = config.entities
        listOf(
            "washer" to ("Washer" to ec.washerStatus),
            "dryer" to ("Dryer" to ec.dryerStatus),
            "dishwasher" to ("Dishwasher" to ec.dishwasherStatus),
        ).forEach { (kind, pair) ->
            val (label, eid) = pair
            val apEnt = eid.takeIf { it.isNotBlank() }?.let { entities[it] }
            val st = apEnt?.state?.trim()?.lowercase()
            if (st != null && st in APPLIANCE_DONE_STATES) {
                raw += TabAttentionItem(
                    id = "appliance_done:$kind",
                    tab = Tab.Devices,
                    title = "$label finished",
                    detail = "Ready to unload.",
                    severity = TabAttentionSeverity.IMPORTANT,
                    targetSubView = "devices",
                    occurredAtMs = entityChangedMs(apEnt),
                )
            }
        }

        val householdDismissals = haBrainState?.attentionDismissals.orEmpty()
        val activeIds = raw.mapTo(linkedSetOf()) { it.id }
        val visible = raw.filter {
            !CoreAttentionDismissalSync.isDismissed(
                id = it.id,
                occurredAtMs = it.occurredAtMs,
                stickyUntilResolved = it.stickyUntilResolved,
                localDismissedIds = dismissedIds,
                householdDismissals = householdDismissals,
                nowMs = nowMs,
            )
        }
        val byTab = visible.groupBy { it.tab }
        val badgeCounts = byTab.mapValues { it.value.size }
        val criticalTabs = byTab.filterValues { list -> list.any { it.severity == TabAttentionSeverity.CRITICAL } }.keys
        return TabAttentionSummary(
            byTab = byTab,
            badgeCounts = badgeCounts,
            criticalTabs = criticalTabs,
            activeIds = activeIds,
        )
    }
}
