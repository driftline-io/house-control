package com.houseconsole.tv.core

import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.ReminderUrgency
import kotlin.math.roundToInt

/** Unified TV garage summary covering EV, PHEV, ICE, and manual-only vehicles. */
data class TvGarageVehicleSummary(
    val id: String,
    val name: String,
    val subtitle: String,
    val isElectric: Boolean,
    val isManual: Boolean,
    val batteryPct: Int?,
    val fuelPct: Int?,
    val rangeLabel: String?,
    val statusLabel: String,
    val reminderBadge: String?,
    val reminderUrgent: Boolean,
)

/** Concise living-room glance chip (no clutter / no fridge board). */
data class TvLivingGlanceItem(
    val label: String,
    val value: String,
    val accentKey: String, // "sky", "emerald", "amber", "red", "violet"
)

object TvCompanionResolvers {
    /** Selects the highest-priority active coordinated Alert Call (respecting restricted policy). */
    fun resolveActiveAlertCall(
        live: TvLiveState,
        dismissedCallIds: Set<String>,
    ): CoreAlertCallsAndPairing.AlertCallSnapshot? {
        if (live.isRestricted && live.forcedKidMode) return null
        if (!live.isAdmin && !live.policyReady) return null
        if (TvAccessControl.isExpiredPolicy(live.activePolicy)) return null
        val active = live.haBrainState?.alertCalls?.active.orEmpty()
        return active.firstOrNull { call ->
            call.state.isActive && call.callId !in dismissedCallIds
        }
    }

    /** Resolves EVs from `TvDomainResolver` plus manual/ICE cars configured in `sharedConfig.entities.evs`. */
    fun resolveGarageVehicles(
        live: TvLiveState,
        todayEpochDay: Long = java.time.LocalDate.now().toEpochDay(),
    ): List<TvGarageVehicleSummary> {
        val evs = TvDomainResolver.resolveEvs(live.visibleEntities, live.sharedConfig.entities)
        val out = mutableListOf<TvGarageVehicleSummary>()
        val usedNames = HashSet<String>()

        for (ev in evs) {
            usedNames += ev.name.lowercase()
            val status = when {
                ev.isCharging -> "Charging"
                ev.atHome -> "At home"
                else -> "Away"
            }
            val rng = ev.rangeKm?.let { "$it ${ev.rangeUnit.ifBlank { "km" }}" }
            out += TvGarageVehicleSummary(
                id = ev.id,
                name = ev.name,
                subtitle = if (ev.isCharging && (ev.chargerKw ?: 0.0) > 0.1) "%.1f kW".format(ev.chargerKw) else status,
                isElectric = true,
                isManual = false,
                batteryPct = ev.socPct,
                fuelPct = null,
                rangeLabel = rng,
                statusLabel = status,
                reminderBadge = null,
                reminderUrgent = false,
            )
        }

        // Also surface configured ICE/PHEV/manual vehicles (with fuel sensor or service reminders)
        live.sharedConfig.entities.evs.forEachIndexed { idx, rawEv ->
            val nm = rawEv.name.trim()
            if (nm.isEmpty() || nm.lowercase() in usedNames) return@forEachIndexed
            val pref = rawEv.prefix.trim().lowercase().let { if (it.isNotEmpty() && !it.endsWith("_")) "${it}_" else it }
            val fuelEnt = if (pref.isNotEmpty()) {
                live.visibleEntities.values.firstOrNull {
                    it.domain == "sensor" && it.id.substringAfter('.').lowercase().let { sl ->
                        sl.startsWith(pref) && (sl.endsWith("_fuel_level") || sl.endsWith("_fuel_remaining"))
                    }
                }
            } else null
            val odoEnt = if (pref.isNotEmpty()) {
                live.visibleEntities.values.firstOrNull {
                    it.domain == "sensor" && it.id.substringAfter('.').lowercase().let { sl ->
                        sl.startsWith(pref) && sl.endsWith("_odometer")
                    }
                }
            } else null
            val fuelPct = fuelEnt?.state?.toDoubleOrNull()?.roundToInt()
            val odoKm = odoEnt?.state?.toDoubleOrNull()
            val isManual = fuelPct == null && rawEv.batteryLevel.isBlank()
            val rem = if (isManual) "Manual" else "Garage"
            val power = if (rawEv.batteryLevel.isNotBlank()) "EV" else if (fuelPct != null) "GAS" else "CAR"
            out += TvGarageVehicleSummary(
                id = "garage_$idx",
                name = nm,
                subtitle = power,
                isElectric = rawEv.batteryLevel.isNotBlank(),
                isManual = isManual,
                batteryPct = null,
                fuelPct = fuelPct,
                rangeLabel = odoKm?.let { "${it.roundToInt()} km" },
                statusLabel = rem,
                reminderBadge = null,
                reminderUrgent = false,
            )
        }
        return out
    }

    /** Builds the concise Living-Room Glance Strip (no Fridge board). */
    fun buildLivingGlanceStrip(live: TvLiveState): List<TvLivingGlanceItem> {
        val out = mutableListOf<TvLivingGlanceItem>()
        val weather = TvDomainResolver.resolveWeather(live.visibleEntities, live.sharedConfig.entities, live.forecasts)
        val unit = if (live.isFahrenheit) "°F" else "°C"
        val indoorTemps = live.visibleEntities.values
            .filter { it.domain == "climate" && !TvAccessControl.isEvEntity(live.sharedConfig.entities, it.id) }
            .mapNotNull { it.dbl("current_temperature") }
        if (indoorTemps.isNotEmpty()) {
            val avg = indoorTemps.average().roundToInt()
            out += TvLivingGlanceItem("INDOOR", "$avg$unit", "sky")
        }
        weather?.tempC?.let { t ->
            out += TvLivingGlanceItem("OUTSIDE", "${t.roundToInt()}$unit", "amber")
        }
        val sec = TvDomainResolver.resolveSecurity(live.visibleEntities, live.sharedConfig.entities)
        if (!live.isRestricted && sec.locks.isNotEmpty()) {
            val unlocked = sec.locks.count { it.state != "locked" }
            out += if (unlocked > 0) {
                TvLivingGlanceItem("DOORS", "$unlocked unlocked", "red")
            } else {
                TvLivingGlanceItem("DOORS", "All locked", "emerald")
            }
        }
        val activeTimers = live.visibleEntities.values.count { it.domain == "timer" && it.state == "active" }
        if (activeTimers > 0) {
            out += TvLivingGlanceItem("TIMERS", "$activeTimers active", "violet")
        }
        val nextEv = live.calendarEvents.firstOrNull()
        if (nextEv != null && !live.isRestricted) {
            out += TvLivingGlanceItem("NEXT", nextEv.summary.take(18), "sky")
        }
        return out.take(5)
    }

    fun reminderSummary(items: List<com.houseconsole.core.ha.VehicleReminderItem>): Pair<String?, Boolean> {
        val first = items.firstOrNull { it.urgency != ReminderUrgency.OK } ?: return null to false
        return first.detail to (first.urgency == ReminderUrgency.OVERDUE)
    }
}
