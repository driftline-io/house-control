package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, unit-testable household coordination & safety engine covering:
 *  - #2 Pass the Baton (auto-resetting household micro-states + ADHD nudge snooze)
 *  - #3 Pre-Flight Leaving Check & Split-Arrival Choreography
 *  - #4 Pet Thermal & Alone-at-Home Safety Guardian
 *  - #7 Kids' Visual Morning & Bedtime Launchpad
 */
object HouseholdLivingEngine {

    /* ------------------------------------------------------------------ */
    /* #2 PASS THE BATON — SHARED HOUSEHOLD MICRO-STATES                  */
    /* ------------------------------------------------------------------ */

    data class BatonStatus(
        val baton: HouseholdBaton,
        val isDone: Boolean,
        val isOverdue: Boolean,
        val subtitle: String,
        val autoAlert: String? = null,
    )

    fun starterBatons(): List<HouseholdBaton> = listOf(
        HouseholdBaton(
            id = "baton_pet_feed",
            title = "Feed Pets",
            icon = "silverware-fork-knife",
            kind = "pet_feed",
            resetSchedule = "twice_daily",
            resetHour = 5,
            secondResetHour = 16,
            nudgeAfterHour = 19,
        ),
        HouseholdBaton(
            id = "baton_dishwasher",
            title = "Dishwasher",
            icon = "dishwasher",
            kind = "dishwasher",
            resetSchedule = "manual",
            statusNote = "Dirty",
        ),
        HouseholdBaton(
            id = "baton_meds",
            title = "Daily Meds",
            icon = "shield-home",
            kind = "meds",
            resetSchedule = "daily",
            resetHour = 4,
            nudgeAfterHour = 9,
        ),
        HouseholdBaton(
            id = "baton_bins",
            title = "Take Bins Out",
            icon = "delete-outline",
            kind = "bins",
            resetSchedule = "weekly",
            resetHour = 7,
            weekday = 3, // Wednesday
            nudgeAfterHour = 19,
        ),
        HouseholdBaton(
            id = "baton_plants",
            title = "Water Plants",
            icon = "flower",
            kind = "plants",
            resetSchedule = "weekly",
            resetHour = 7,
            weekday = 7, // Sunday
        ),
    )

    fun currentCycleStartMs(
        baton: HouseholdBaton,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long {
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val h1 = baton.resetHour.coerceIn(0, 23)
        return when (baton.resetSchedule.lowercase()) {
            "manual" -> 0L
            "daily" -> {
                val todayReset = zdt.toLocalDate().atTime(h1, 0).atZone(zone)
                (if (!zdt.isBefore(todayReset)) todayReset else todayReset.minusDays(1)).toInstant().toEpochMilli()
            }
            "twice_daily" -> {
                val h2 = baton.secondResetHour.coerceIn(0, 23)
                val lo = minOf(h1, h2)
                val hi = maxOf(h1, h2)
                val tLo = zdt.toLocalDate().atTime(lo, 0).atZone(zone)
                val tHi = zdt.toLocalDate().atTime(hi, 0).atZone(zone)
                val chosen = when {
                    !zdt.isBefore(tHi) -> tHi
                    !zdt.isBefore(tLo) -> tLo
                    else -> tHi.minusDays(1)
                }
                chosen.toInstant().toEpochMilli()
            }
            "weekly" -> {
                val targetDow = DayOfWeek.of(baton.weekday.coerceIn(1, 7))
                var day = zdt.toLocalDate()
                while (day.dayOfWeek != targetDow) {
                    day = day.minusDays(1)
                }
                var reset = day.atTime(h1, 0).atZone(zone)
                if (zdt.isBefore(reset)) reset = reset.minusWeeks(1)
                reset.toInstant().toEpochMilli()
            }
            else -> 0L
        }
    }

    fun evaluateBatons(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<BatonStatus> {
        val bc = config.entities.batons
        if (bc.batons.isEmpty()) return emptyList()
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val snoozed = bc.nudgesSnoozedUntilMs > nowMs

        return bc.batons.map { b ->
            val cycleStart = currentCycleStartMs(b, nowMs, zone)
            val sensor = b.autoSensorEntityId.takeIf { it.isNotBlank() }?.let { entities[it] }
                ?: if (b.kind == "dishwasher" && config.entities.dishwasherStatus.isNotBlank()) {
                    entities[config.entities.dishwasherStatus]
                } else null

            var autoAlert: String? = null
            var sensorDone = false

            if (b.kind == "dishwasher" && sensor != null && sensor.available) {
                val st = sensor.state.lowercase()
                val lcMs = (sensor.lastChanged * 1000.0).toLong()
                if (st in setOf("finished", "complete", "completed", "done", "end") && lcMs > b.doneAtMs) {
                    autoAlert = "Clean — ready to unload"
                }
            } else if (sensor != null && sensor.available && b.autoTriggerState.isNotBlank()) {
                val lcMs = (sensor.lastChanged * 1000.0).toLong()
                if (sensor.state.equals(b.autoTriggerState, true) && (cycleStart == 0L || lcMs >= cycleStart)) {
                    sensorDone = true
                }
            }

            val manualDone = if (b.resetSchedule == "manual") {
                b.doneAtMs > 0L && autoAlert == null
            } else {
                b.doneAtMs >= cycleStart && b.doneAtMs > 0L
            }
            val isDone = (manualDone || sensorDone) && autoAlert == null

            val isOverdue = !isDone && !snoozed && (
                autoAlert != null ||
                    (b.nudgeAfterHour in 1..23 && zdt.hour >= b.nudgeAfterHour &&
                        (b.resetSchedule != "weekly" || b.weekday == zdt.dayOfWeek.value))
                )

            val subtitle = when {
                autoAlert != null -> autoAlert
                isDone -> {
                    val whenHm = if (b.doneAtMs > 0L) ClimateIntelligence.formatClockHm(b.doneAtMs, zone) else "Today"
                    val who = if (sensorDone && !manualDone) "Sensor" else b.doneBy.ifBlank { "Done" }
                    "$who · $whenHm"
                }
                b.resetSchedule == "twice_daily" -> {
                    val meal = if (zdt.hour >= b.secondResetHour) "Evening" else "Morning"
                    "$meal pending"
                }
                b.statusNote.isNotBlank() -> b.statusNote
                else -> "Tap when done"
            }

            BatonStatus(
                baton = b,
                isDone = isDone,
                isOverdue = isOverdue,
                subtitle = subtitle,
                autoAlert = autoAlert,
            )
        }
    }

    fun toggleBaton(
        baton: HouseholdBaton,
        currentlyDone: Boolean,
        actorName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): HouseholdBaton = if (currentlyDone) {
        baton.copy(doneAtMs = 0L, doneBy = "")
    } else {
        baton.copy(doneAtMs = nowMs, doneBy = actorName.ifBlank { "Home" })
    }

    /* ------------------------------------------------------------------ */
    /* #3 PRE-FLIGHT LEAVING CHECK & SPLIT-ARRIVAL CHOREOGRAPHY           */
    /* ------------------------------------------------------------------ */

    data class PreFlightItem(
        val id: String,
        val severity: String, // "warn" | "info"
        val icon: String,
        val title: String,
        val detail: String,
        val fixLabel: String? = null,
        val fixCalls: List<ServiceCallSpec> = emptyList(),
    )

    data class PreFlightReport(
        val items: List<PreFlightItem>,
        val allFixCalls: List<ServiceCallSpec>,
        val affectedEntities: List<Entity>,
        val headline: String,
    ) {
        val allClear: Boolean get() = items.isEmpty()
    }

    fun evaluatePreFlightCheck(
        config: AppConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String> = emptyMap(),
        rainSoon: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): PreFlightReport {
        val da = config.entities.departureArrival
        val items = mutableListOf<PreFlightItem>()
        val allFixCalls = mutableListOf<ServiceCallSpec>()
        val affectedIds = LinkedHashSet<String>()

        // 1. Unlocked & unreachable doors
        val unlockedLocks = entities.values.filter { e -> e.domain == "lock" && e.available && !EntityResolver.isEvEntity(config, e.id) && e.state != "locked" }
        if (unlockedLocks.isNotEmpty()) {
            val calls = unlockedLocks.map { ServiceCallSpec("lock", "lock", it.id) }
            unlockedLocks.forEach { affectedIds += it.id }
            allFixCalls += calls
            items += PreFlightItem(
                id = "pf_locks",
                severity = "warn",
                icon = "lock-open-variant",
                title = "${unlockedLocks.size} ${if (unlockedLocks.size == 1) "lock" else "locks"} unlocked",
                detail = unlockedLocks.joinToString(", ") { it.name },
                fixLabel = "Lock",
                fixCalls = calls,
            )
        }
        SafetyAndTruthHelpers.appendOfflineLockWarnings(config, entities, items, affectedIds)

        // 2. Open exterior doors / windows / garages
        if (da.checkOpenDoors) {
            val openGarages = entities.values.filter { e ->
                e.domain == "cover" && e.available && !EntityResolver.isEvEntity(config, e.id) &&
                    (e.str("device_class")?.lowercase() in setOf("garage", "gate") || "garage" in e.id.lowercase()) &&
                    e.state in setOf("open", "opening")
            }
            if (openGarages.isNotEmpty()) {
                val calls = openGarages.map { ServiceCallSpec("cover", "close_cover", it.id) }
                openGarages.forEach { affectedIds += it.id }
                allFixCalls += calls
                items += PreFlightItem(
                    id = "pf_garage",
                    severity = "warn",
                    icon = "garage",
                    title = "${openGarages.first().name} is open",
                    detail = if (openGarages.size > 1) "+${openGarages.size - 1} more entry covers open" else "Close before leaving",
                    fixLabel = "Close",
                    fixCalls = calls,
                )
            }
            val openContacts = entities.values.filter { e ->
                HouseIntelligence.isExteriorThermalSensor(e) && e.on
            }
            if (openContacts.isNotEmpty()) {
                items += PreFlightItem(
                    id = "pf_contacts",
                    severity = "warn",
                    icon = "door",
                    title = "${openContacts.size} exterior ${if (openContacts.size == 1) "door/window" else "doors/windows"} open",
                    detail = openContacts.take(3).joinToString(", ") { it.name },
                )
            }
        }

        // 3. Safety plugs left on (iron, hair straightener, space heater)
        if (da.checkSafetyPlugs) {
            val hotPlugs = HousingModesEngine.evaluateSafetyPlugs(config, entities, nowMs, assumeAway = true)
            if (hotPlugs.isNotEmpty()) {
                val calls = hotPlugs.map { it.shutoffCall }
                hotPlugs.forEach { affectedIds += it.rule.entityId }
                allFixCalls += calls
                items += PreFlightItem(
                    id = "pf_plugs",
                    severity = "warn",
                    icon = "power",
                    title = "${hotPlugs.size} heat/safety ${if (hotPlugs.size == 1) "plug" else "plugs"} still on",
                    detail = hotPlugs.joinToString(", ") { it.displayName },
                    fixLabel = "Turn Off",
                    fixCalls = calls,
                )
            }
        }

        // 4. Active climates (respect Pet Guardian & active Guest Stay!)
        val petSafeSkip = config.entities.petGuardian.enabled &&
            (config.entities.petGuardian.manualArmed || config.entities.petGuardian.autoArmWhenAway)
        val guestSkip = config.entities.guestStay.enabled && config.entities.guestStay.suppressAwayAutomations &&
            (config.entities.guestStay.checkoutAtMs == 0L || config.entities.guestStay.checkoutAtMs > nowMs)
        if (da.checkActiveClimate && !petSafeSkip && !guestSkip) {
            val runningAc = ClimateIntelligence.homeClimates(config, entities).filter { it.state != "off" }
            if (runningAc.isNotEmpty()) {
                val calls = runningAc.map {
                    ServiceCallSpec("climate", "set_hvac_mode", it.id, buildJsonObject { put("hvac_mode", "off") })
                }
                runningAc.forEach { affectedIds += it.id }
                allFixCalls += calls
                items += PreFlightItem(
                    id = "pf_climate",
                    severity = "info",
                    icon = "snowflake",
                    title = "${runningAc.size} climate ${if (runningAc.size == 1) "zone" else "zones"} running",
                    detail = runningAc.take(3).joinToString(", ") { it.name },
                    fixLabel = "All Off",
                    fixCalls = calls,
                )
            }
        }

        // 5. Indoor lights still on
        val litLights = entities.values.filter { e ->
            e.domain == "light" && e.available && e.on && e.attrs["entity_id"] == null
        }
        if (litLights.isNotEmpty() && !guestSkip) {
            val calls = litLights.map { ServiceCallSpec("light", "turn_off", it.id) }
            litLights.forEach { affectedIds += it.id }
            allFixCalls += calls
            items += PreFlightItem(
                id = "pf_lights",
                severity = "info",
                icon = "lightbulb-outline",
                title = "${litLights.size} ${if (litLights.size == 1) "light" else "lights"} still on",
                detail = litLights.take(3).joinToString(", ") { it.name },
                fixLabel = "Lights Off",
                fixCalls = calls,
            )
        }

        // 6. Rain forecast advisory
        if (da.checkRainForecast && rainSoon) {
            items += PreFlightItem(
                id = "pf_rain",
                severity = "info",
                icon = "weather-rainy",
                title = "Rain expected soon",
                detail = "Grab an umbrella or rain jacket before heading out.",
            )
        }

        // 7. EV range check for vehicles at home
        if (da.checkEvRange) {
            for (ev in EntityResolver.activeVehicles(config, entities)) {
                if (!EntityResolver.isEvAtHome(ev, entities)) continue
                val rng = ev.range.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
                if (rng != null && rng < da.minEvRangeKm) {
                    items += PreFlightItem(
                        id = "pf_ev:${ev.name}",
                        severity = "info",
                        icon = "car-electric",
                        title = "${ev.name.ifBlank { "EV" }} range is ${rng.roundToInt()} km",
                        detail = "Below your ${da.minEvRangeKm} km pre-flight threshold.",
                    )
                }
            }
        }

        val affected = affectedIds.mapNotNull { entities[it] }
        val headline = when {
            items.isEmpty() -> "All clear — ready to leave"
            allFixCalls.isEmpty() -> "${items.size} travel ${if (items.size == 1) "note" else "notes"}"
            else -> "${items.size} ${if (items.size == 1) "item" else "items"} to check before leaving"
        }
        return PreFlightReport(items = items, allFixCalls = allFixCalls, affectedEntities = affected, headline = headline)
    }

    data class ArrivalPlan(
        val label: String,
        val isQuietLateArrival: Boolean,
        val calls: List<ServiceCallSpec>,
    )

    fun isHourInWrapWindow(hour: Int, startHour: Int, endHour: Int): Boolean {
        val h = ((hour % 24) + 24) % 24
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    /**
     * Split-Arrival Choreography:
     * - Late night or someone already sleeping/home → quiet low-brightness warm pathway glow (15%, 2200K).
     * - First person arriving home in day/evening → welcoming entry/living lights (65%).
     */
    fun buildArrivalChoreography(
        config: AppConfig,
        entities: Map<String, Entity>,
        isFirstHome: Boolean,
        hourOfDay: Int,
    ): ArrivalPlan {
        val da = config.entities.departureArrival
        val isLate = isHourInWrapWindow(hourOfDay, da.lateArrivalStartHour, da.lateArrivalEndHour)
        val quietMode = isLate || !isFirstHome

        val candidateIds = if (quietMode) {
            da.pathwayLightIds.filter { entities[it]?.available == true }.ifEmpty {
                entities.values.filter { e ->
                    e.domain == "light" && e.available && e.attrs["entity_id"] == null &&
                        listOf("hall", "entry", "foyer", "porch", "corridor", "stair", "path").any {
                            it in e.id.lowercase() || it in e.name.lowercase()
                        }
                }.take(3).map { it.id }
            }
        } else {
            da.welcomeLightIds.filter { entities[it]?.available == true }.ifEmpty {
                entities.values.filter { e ->
                    e.domain == "light" && e.available && e.attrs["entity_id"] == null &&
                        listOf("entry", "hall", "living", "kitchen", "porch").any {
                            it in e.id.lowercase() || it in e.name.lowercase()
                        }
                }.take(4).map { it.id }
            }
        }

        val calls = candidateIds.map { id ->
            val data = if (quietMode) {
                buildJsonObject {
                    put("brightness_pct", 15)
                }
            } else {
                buildJsonObject {
                    put("brightness_pct", 65)
                }
            }
            ServiceCallSpec("light", "turn_on", id, data)
        }
        val label = if (quietMode) "Quiet Late-Arrival Pathway (15%)" else "Welcome Home Lights"
        return ArrivalPlan(label = label, isQuietLateArrival = quietMode, calls = calls)
    }

    /* ------------------------------------------------------------------ */
    /* #4 PET THERMAL & ALONE-AT-HOME SAFETY GUARDIAN                     */
    /* ------------------------------------------------------------------ */

    enum class PetAlertState { SAFE, TOO_HOT, TOO_COLD, NEEDS_SUNSET_LIGHT }

    data class PetGuardianStatus(
        val armed: Boolean,
        val everyoneAway: Boolean,
        val petNames: String,
        val indoorTempC: Double?,
        val alertState: PetAlertState,
        val headline: String,
        val detail: String,
        val recoveryLabel: String? = null,
        val recoveryCalls: List<ServiceCallSpec> = emptyList(),
        val sunsetLightCall: ServiceCallSpec? = null,
        val cameraEntityId: String? = null,
    )

    fun evaluatePetGuardian(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): PetGuardianStatus? {
        val pg = config.entities.petGuardian
        if (!pg.enabled) return null

        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) }
        val armed = pg.manualArmed || (pg.autoArmWhenAway && everyoneAway)

        val indoorClimates = ClimateIntelligence.homeClimates(config, entities)
        val areaTemps = if (pg.petAreaId.isNotBlank()) {
            entities.values.filter { e ->
                e.available && areaOf[e.id] == pg.petAreaId && (
                    (e.domain == "climate" && e.double("current_temperature") != null) ||
                        (e.domain == "sensor" && e.str("device_class") == "temperature" && e.state.toDoubleOrNull() != null)
                    )
            }.mapNotNull { it.double("current_temperature") ?: it.state.toDoubleOrNull() }
        } else emptyList()

        val allTemps = areaTemps.ifEmpty {
            val fromClimates = indoorClimates.mapNotNull { it.double("current_temperature") }.filter { it in 0.0..50.0 }
            fromClimates.ifEmpty {
                entities.values.filter { e ->
                    e.available && e.domain == "sensor" && e.str("device_class") == "temperature" &&
                        !listOf("outdoor", "outside", "exterior", "weather", "battery", "cpu", "pool").any { k ->
                            k in e.id.lowercase() || k in e.name.lowercase()
                        }
                }.mapNotNull { it.state.toDoubleOrNull() }.filter { it in 0.0..50.0 }
            }
        }
        val maxTemp = allTemps.maxOrNull()
        val minTemp = allTemps.minOrNull()
        val shownTemp = maxTemp ?: minTemp

        val petNames = pg.petNames.ifBlank { "Pets" }
        val cameraId = pg.petCameraId.takeIf { it.isNotBlank() && entities[it]?.available == true }
            ?: entities.values.firstOrNull { e ->
                e.domain == "camera" && e.available &&
                    listOf("pet", "living", "indoor", "lounge", "kitchen").any { it in e.id.lowercase() || it in e.name.lowercase() }
            }?.id

        val sun = entities["sun.sun"]
        val sunDown = sun?.state.equals("below_horizon", ignoreCase = true) ||
            (sun?.double("elevation") ?: 5.0) < -1.0
        val sunsetLight = pg.sunsetLightEntityId.takeIf { it.isNotBlank() }?.let { entities[it] }
        val sunsetLightCall = if (armed && sunDown && sunsetLight != null && sunsetLight.available && !sunsetLight.on) {
            ServiceCallSpec(sunsetLight.domain, "turn_on", sunsetLight.id)
        } else null

        if (armed && maxTemp != null && maxTemp >= pg.maxSafeTempC) {
            val coolZones = indoorClimates.filter { ClimateIntelligence.supportsMode(it, "cool") }
            val calls = coolZones.flatMap { c ->
                ClimateIntelligence.buildApplyCalls(c.id, "cool", pg.recoveryCoolTargetC, c.state, c.double("temperature"))
            }
            return PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = maxTemp,
                alertState = PetAlertState.TOO_HOT,
                headline = "$petNames alert · ${"%.1f".format(maxTemp)}° indoors!",
                detail = "Above ${pg.maxSafeTempC.roundToInt()}° safe limit while home is unattended.",
                recoveryLabel = if (calls.isNotEmpty()) "Cool to ${pg.recoveryCoolTargetC.roundToInt()}°" else null,
                recoveryCalls = calls,
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        if (armed && minTemp != null && minTemp <= pg.minSafeTempC) {
            val heatZones = indoorClimates.filter { ClimateIntelligence.supportsMode(it, "heat") }
            val calls = heatZones.flatMap { c ->
                ClimateIntelligence.buildApplyCalls(c.id, "heat", pg.recoveryHeatTargetC, c.state, c.double("temperature"))
            }
            return PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = minTemp,
                alertState = PetAlertState.TOO_COLD,
                headline = "$petNames alert · ${"%.1f".format(minTemp)}° indoors!",
                detail = "Below ${pg.minSafeTempC.roundToInt()}° safe limit while home is unattended.",
                recoveryLabel = if (calls.isNotEmpty()) "Heat to ${pg.recoveryHeatTargetC.roundToInt()}°" else null,
                recoveryCalls = calls,
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        if (sunsetLightCall != null) {
            return PetGuardianStatus(
                armed = true,
                everyoneAway = everyoneAway,
                petNames = petNames,
                indoorTempC = shownTemp,
                alertState = PetAlertState.NEEDS_SUNSET_LIGHT,
                headline = "Sun down · $petNames home alone",
                detail = "${shownTemp?.let { "${"%.1f".format(it)}° safe · " }.orEmpty()}Turn on ${sunsetLight!!.name} so they aren't in the dark.",
                recoveryLabel = "Lamp On",
                recoveryCalls = listOf(sunsetLightCall),
                sunsetLightCall = sunsetLightCall,
                cameraEntityId = cameraId,
            )
        }

        return PetGuardianStatus(
            armed = armed,
            everyoneAway = everyoneAway,
            petNames = petNames,
            indoorTempC = shownTemp,
            alertState = PetAlertState.SAFE,
            headline = if (armed) "$petNames safe · ${shownTemp?.let { "${"%.1f".format(it)}°" } ?: "monitoring"}" else "Pet Guardian standby",
            detail = if (armed) {
                "Safe band ${pg.minSafeTempC.roundToInt()}°–${pg.maxSafeTempC.roundToInt()}° · active while away."
            } else {
                "Auto-arms when everyone leaves home."
            },
            cameraEntityId = cameraId,
        )
    }

    /* ------------------------------------------------------------------ */
    /* #7 KIDS' VISUAL MORNING & BEDTIME LAUNCHPAD                        */
    /* ------------------------------------------------------------------ */

    data class KidStepStatus(
        val step: KidRoutineStep,
        val isDone: Boolean,
        val autoTicked: Boolean,
    )

    data class KidRoutineStatus(
        val routine: KidRoutine,
        val steps: List<KidStepStatus>,
        val doneCount: Int,
        val totalCount: Int,
        val minutesToTarget: Int,
        val isActiveWindow: Boolean,
        val allDone: Boolean,
        val weatherHint: String?,
        val todayIso: String,
    ) {
        val progress: Float get() = if (totalCount == 0) 0f else doneCount.toFloat() / totalCount.toFloat()
    }

    fun starterKidMorningRoutine(): KidRoutine = KidRoutine(
        id = "kid_morning",
        name = "Morning Launch",
        kind = "morning",
        windowStartHhMm = "06:30",
        targetTimeHhMm = "08:15",
        weekdays = listOf(1, 2, 3, 4, 5),
        steps = listOf(
            KidRoutineStep("ks_dress", "Get dressed", "human-male-child"),
            KidRoutineStep("ks_teeth", "Brush teeth", "check-circle"),
            KidRoutineStep("ks_bag", "Pack school bag", "school"),
            KidRoutineStep("ks_lights", "Bedroom light off", "lightbulb-off-outline"),
        ),
        rewardTitle = "Ready on time!",
    )

    fun starterKidBedtimeRoutine(): KidRoutine = KidRoutine(
        id = "kid_bedtime",
        name = "Bedtime Wind-Down",
        kind = "bedtime",
        windowStartHhMm = "19:00",
        targetTimeHhMm = "20:30",
        weekdays = listOf(1, 2, 3, 4, 5, 6, 7),
        steps = listOf(
            KidRoutineStep("kb_pjs", "Pyjamas on", "weather-night"),
            KidRoutineStep("kb_teeth", "Brush teeth", "check-circle"),
            KidRoutineStep("kb_tidy", "Tidy floor", "auto-fix"),
            KidRoutineStep("kb_read", "Reading time", "text-box-outline"),
        ),
        rewardTitle = "Bedtime star!",
    )

    private fun parseHhMmMinutes(raw: String, fallbackMin: Int): Int {
        val parts = raw.trim().split(":")
        if (parts.size != 2) return fallbackMin
        val h = parts[0].toIntOrNull()?.coerceIn(0, 23) ?: return fallbackMin
        val m = parts[1].toIntOrNull()?.coerceIn(0, 59) ?: return fallbackMin
        return h * 60 + m
    }

    fun evaluateKidRoutines(
        routines: List<KidRoutine>,
        entities: Map<String, Entity>,
        rainSoon: Boolean = false,
        outsideTempC: Double? = null,
        currentUserId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<KidRoutineStatus> {
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val todayIso = "%04d-%02d-%02d".format(zdt.year, zdt.monthValue, zdt.dayOfMonth)
        val nowMin = zdt.hour * 60 + zdt.minute
        val dow = zdt.dayOfWeek.value

        return routines.filter { it.enabled }.mapNotNull { r ->
            if (r.assignedUserIds.isNotEmpty() && !currentUserId.isNullOrBlank() && currentUserId !in r.assignedUserIds) {
                return@mapNotNull null
            }
            val startMin = parseHhMmMinutes(r.windowStartHhMm, 7 * 60)
            val targetMin = parseHhMmMinutes(r.targetTimeHhMm, 8 * 60 + 15)
            val endMin = (targetMin + 30).coerceAtMost(24 * 60 - 1)
            val inDay = r.weekdays.isEmpty() || dow in r.weekdays
            val inWindow = inDay && nowMin in startMin..endMin

            val stepStatuses = r.steps.map { step ->
                val autoHit = step.autoEntityId.isNotBlank() &&
                    entities[step.autoEntityId]?.let { e ->
                        e.available && e.state.equals(step.autoTargetState, ignoreCase = true)
                    } == true
                val manualDone = step.doneDateIso == todayIso
                KidStepStatus(step = step, isDone = manualDone || autoHit, autoTicked = autoHit && !manualDone)
            }
            val doneCount = stepStatuses.count { it.isDone }
            val weatherHint = if (r.kind == "morning") {
                when {
                    rainSoon -> "Pack a rain jacket"
                    outsideTempC != null && outsideTempC <= 16.0 -> "Grab a warm jumper (${outsideTempC.roundToInt()}°)"
                    outsideTempC != null && outsideTempC >= 29.0 -> "Pack a hat & water (${outsideTempC.roundToInt()}°)"
                    else -> null
                }
            } else null

            KidRoutineStatus(
                routine = r,
                steps = stepStatuses,
                doneCount = doneCount,
                totalCount = stepStatuses.size,
                minutesToTarget = (targetMin - nowMin).coerceAtLeast(0),
                isActiveWindow = inWindow,
                allDone = stepStatuses.isNotEmpty() && doneCount == stepStatuses.size,
                weatherHint = weatherHint,
                todayIso = todayIso,
            )
        }
    }

    fun toggleKidStep(
        routine: KidRoutine,
        stepId: String,
        todayIso: String,
    ): KidRoutine {
        val updatedSteps = routine.steps.map { s ->
            if (s.id == stepId) s.copy(doneDateIso = if (s.doneDateIso == todayIso) "" else todayIso) else s
        }
        val allDoneNow = updatedSteps.isNotEmpty() && updatedSteps.all { it.doneDateIso == todayIso }
        val nextStreak = if (allDoneNow && routine.lastCompletedDateIso != todayIso) {
            routine.streakDays + 1
        } else routine.streakDays
        return routine.copy(
            steps = updatedSteps,
            streakDays = nextStreak,
            lastCompletedDateIso = if (allDoneNow) todayIso else routine.lastCompletedDateIso,
        )
    }
}
