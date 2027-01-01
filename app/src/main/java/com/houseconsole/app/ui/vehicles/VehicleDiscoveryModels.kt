package com.houseconsole.app.ui

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.core.HouseUnits
import com.houseconsole.app.ha.Entity
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

enum class VehicleMotionState {
    DRIVING,
    CHARGING,
    PARKED_HOME,
    PARKED_AWAY,
    ASLEEP,
}

data class TireReading(
    val label: String,
    val pressure: Double?,
    val unit: String,
    val warning: Boolean,
)

data class VehicleSnapshot(
    val index: Int,
    val config: EvConfig,
    val name: String,
    val subtitle: String,
    val prefix: String,
    val motionState: VehicleMotionState,
    val atHome: Boolean,
    val asleep: Boolean,
    // Battery & Charging
    val batteryPct: Int?,
    val usableBatteryPct: Int?,
    val rangeKm: Int?,
    val estRangeKm: Int?,
    val rangeUnit: String,
    val chargingState: String?,
    val isCharging: Boolean,
    val chargePowerKw: Double?,
    val chargeRate: Double?,
    val chargeRateUnit: String,
    val chargerCurrentA: Int?,
    val chargerVoltageV: Int?,
    val energyAddedKwh: Double?,
    val timeToFullIso: String?,
    val cablePlugged: Boolean?,
    val chargeSwitch: Entity?,
    val chargeLimitNumber: Entity?,
    val chargeCurrentNumber: Entity?,
    val chargePortCover: Entity?,
    val chargeCableLock: Entity?,
    // Security & Closures
    val lockEntity: Entity?,
    val sentrySwitch: Entity?,
    val dashcamSensor: Entity?,
    val userPresent: Boolean?,
    val frontDriverDoor: Entity?,
    val frontPassengerDoor: Entity?,
    val rearDriverDoor: Entity?,
    val rearPassengerDoor: Entity?,
    val frontDriverWindow: Entity?,
    val frontPassengerWindow: Entity?,
    val rearDriverWindow: Entity?,
    val rearPassengerWindow: Entity?,
    val windowsCover: Entity?,
    val frunkCover: Entity?,
    val trunkCover: Entity?,
    // Climate & Comfort
    val climateEntity: Entity?,
    val insideTempC: Double?,
    val outsideTempC: Double?,
    val defrostSwitch: Entity?,
    val preconditioning: Boolean?,
    val seatHeaters: List<Entity>,
    val steeringHeater: Entity?,
    val autoSeatSwitches: List<Entity>,
    // Tires
    val tireFL: TireReading?,
    val tireFR: TireReading?,
    val tireRL: TireReading?,
    val tireRR: TireReading?,
    // Location, Trip & Info
    val locationTracker: Entity?,
    val routeTracker: Entity?,
    val speedKmh: Double?,
    val shiftState: String?,
    val odometer: Double?,
    val odometerUnit: String,
    val destination: String?,
    val distanceToArrival: Double?,
    val timeToArrivalIso: String?,
    val socAtArrival: Int?,
    val updateEntity: Entity?,
    val mediaPlayer: Entity?,
    // Remote Buttons
    val wakeButton: Entity?,
    val flashButton: Entity?,
    val honkButton: Entity?,
    val homelinkButton: Entity?,
    val fartButton: Entity?,
    val keylessButton: Entity?,
    // Derived photo URL for current state + optional top-down studio render
    val activeImageUrl: String?,
    val topDownImageUrl: String?,
    val entityCount: Int,
    val fuelPct: Int? = null,
    val fuelRangeKm: Int? = null,
    val isElectric: Boolean = true,
    val isHybrid: Boolean = false,
    val garageDoor: Entity? = null,
    val isManualOnly: Boolean = false,
    val garageMeta: com.houseconsole.core.ha.EvGarageMeta? = null,
    val lockStateStale: Boolean = false,
)

object VehicleDiscovery {
    private val NON_DOOR_LOCK_TOKENS = listOf("charge_cable", "cable", "charge_port", "child", "glovebox", "speed_limit", "valet")

    internal fun isSecondaryVehicleLockId(entityId: String): Boolean {
        val slug = entityId.substringAfter('.').lowercase()
        return NON_DOOR_LOCK_TOKENS.any { it in slug }
    }

    private fun statusSensorForPrefix(prefix: String, entities: Map<String, Entity>): Entity? {
        if (prefix.isBlank()) return null
        return entities.values.firstOrNull { e ->
            if (e.domain != "binary_sensor") return@firstOrNull false
            val slug = e.id.substringAfter('.').lowercase()
            (slug.startsWith(prefix) || slug.contains("_$prefix")) && (slug.endsWith("_status") || slug.endsWith("_online"))
        }
    }

    /** Resolves the vehicle's primary door lock entity while ignoring secondary locks (charge cable, child, etc.). */
    internal fun resolveDoorLockEntity(ev: EvConfig, entities: Map<String, Entity>): Entity? {
        ev.lock.takeIf { it.isNotBlank() && !isSecondaryVehicleLockId(it) }?.let { entities[it] }?.let { return it }
        val prefix = inferPrefix(ev)
        if (prefix.isNotBlank()) {
            val candidates = entities.values.filter { e ->
                if (e.domain != "lock" || isSecondaryVehicleLockId(e.id)) return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                slug.startsWith(prefix) || slug.contains("_$prefix")
            }
            val exact = listOf("${prefix}lock", "${prefix}door_lock", "${prefix}doors")
            exact.firstNotNullOfOrNull { want ->
                candidates.firstOrNull { it.id.substringAfter('.').lowercase() == want }
            }?.let { return it }
            candidates.firstOrNull {
                val slug = it.id.substringAfter('.').lowercase()
                slug.endsWith("_lock") || slug.endsWith("_door_lock")
            }?.let { return it }
        }
        return ev.lock.takeIf { it.isNotBlank() && !isSecondaryVehicleLockId(it) }?.let { entities[it] }
    }

    /** Returns true when the vehicle is parked, not charging, and its status/online sensor reports asleep (`off`). */
    internal fun isVehicleAsleep(ev: EvConfig, entities: Map<String, Entity>): Boolean {
        val prefix = inferPrefix(ev)
        val speedKmh = EntityResolver.evSpeedKmh(ev, entities)
        if (speedKmh != null && speedKmh > EntityResolver.EV_DRIVING_SPEED_KMH) return false
        val shift = if (prefix.isNotBlank()) {
            entities.values.firstOrNull { e ->
                val slug = e.id.substringAfter('.').lowercase()
                e.domain == "sensor" && e.available && (slug.startsWith(prefix) || slug.contains("_$prefix")) && slug.endsWith("_shift_state")
            }?.state?.uppercase()
        } else null
        if (shift in setOf("D", "R", "DRIVE", "REVERSE")) return false
        val chargingEnt = ev.charging.takeIf { it.isNotBlank() }?.let { entities[it] }
            ?: if (prefix.isNotBlank()) {
                entities.values.firstOrNull { e ->
                    val slug = e.id.substringAfter('.').lowercase()
                    (e.domain == "sensor" || e.domain == "binary_sensor") &&
                        (slug.startsWith(prefix) || slug.contains("_$prefix")) &&
                        (slug.endsWith("_charging") || slug.endsWith("_charging_state"))
                }
            } else null
        val chargingLow = chargingEnt?.state?.lowercase().orEmpty()
        val powerKw = ev.power.takeIf { it.isNotBlank() }?.let { entities[it]?.num() }
        if (chargingLow == "charging" || chargingLow == "on" || (powerKw != null && powerKw > 0.2)) return false
        val statusSensor = statusSensorForPrefix(prefix, entities)
        return statusSensor != null && statusSensor.available && statusSensor.state.equals("off", true)
    }

    /** True when the car is asleep and the lock entity did not update after the car entered sleep (cached pre-sleep state). */
    internal fun isLockStateStaleWhileAsleep(
        ev: EvConfig,
        entities: Map<String, Entity>,
        lockEnt: Entity? = resolveDoorLockEntity(ev, entities),
    ): Boolean {
        if (!isVehicleAsleep(ev, entities)) return false
        if (lockEnt == null || !lockEnt.available) return true
        val statusSensor = statusSensorForPrefix(inferPrefix(ev), entities)
        val livePostSleep = statusSensor != null && lockEnt.lastChanged > 0.0 && statusSensor.lastChanged > 0.0 &&
            lockEnt.lastChanged > statusSensor.lastChanged + 5.0
        return !livePostSleep
    }

    /** Resolves configured EVs or auto-discovers vehicles from Home Assistant entities. */
    fun discover(config: AppConfig, entities: Map<String, Entity>): List<VehicleSnapshot> {
        val configured = config.entities.resolvedEvs()
        val configs = if (configured.isNotEmpty()) configured else autoDiscoverConfigs(entities)
        return configs.mapIndexed { index, ev -> buildSnapshot(index, ev, entities) }
    }

    /** Fallback auto-discovery when no vehicle is explicitly configured in Settings. */
    internal fun autoDiscoverConfigs(entities: Map<String, Entity>): List<EvConfig> {
        val prefixes = LinkedHashSet<String>()
        for (e in entities.values) {
            val slug = e.id.substringAfter('.').lowercase()
            when {
                e.domain == "sensor" && slug.endsWith("_battery_range") ->
                    prefixes += slug.removeSuffix("battery_range")
                e.domain == "sensor" && slug.endsWith("_tire_pressure_front_left") ->
                    prefixes += slug.removeSuffix("tire_pressure_front_left")
                e.domain == "cover" && slug.endsWith("_frunk") ->
                    prefixes += slug.removeSuffix("frunk")
                e.domain == "sensor" && slug.endsWith("_fuel_level") ->
                    prefixes += slug.removeSuffix("fuel_level")
                e.domain == "sensor" && slug.endsWith("_fuel_remaining") ->
                    prefixes += slug.removeSuffix("fuel_remaining")
                e.domain == "sensor" && slug.endsWith("_fuel_range") ->
                    prefixes += slug.removeSuffix("fuel_range")
            }
        }
        return prefixes.filter { it.isNotBlank() }.map { pref ->
            val pretty = pref.trimEnd('_').replace('_', ' ').split(' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            EvConfig(name = pretty.ifBlank { "Vehicle" }, prefix = pref)
        }
    }

    /** Infers the entity object-id prefix (e.g. `mycar_`) from config or mapped entities. */
    internal fun inferPrefix(ev: EvConfig): String {
        val explicit = ev.prefix.trim().lowercase()
        if (explicit.isNotBlank()) return if (explicit.endsWith("_")) explicit else "${explicit}_"
        val hints = listOf(
            ev.batteryLevel to listOf("_battery_level", "_battery", "_soc"),
            ev.range to listOf("_battery_range", "_range"),
            ev.location to listOf("_location", "_tracker"),
            ev.lock to listOf("_lock", "_door_lock"),
            ev.climate to listOf("_climate", "_hvac"),
            ev.charging to listOf("_charging"),
        )
        for ((id, suffixes) in hints) {
            if (id.isBlank()) continue
            val slug = id.substringAfter('.').lowercase()
            for (suf in suffixes) {
                if (slug.endsWith(suf) && slug.length > suf.length) {
                    return slug.removeSuffix(suf) + "_"
                }
            }
        }
        return ""
    }

    /** Chooses the best image URL for the vehicle's current live state. */
    fun activeImageUrlFor(ev: EvConfig, state: VehicleMotionState, fallbackEntityPicture: String? = null): String? {
        val primary = ev.imageUrl.trim().takeIf { it.isNotBlank() }
        val driving = ev.drivingImageUrl.trim().takeIf { it.isNotBlank() }
        val charging = ev.chargingImageUrl.trim().takeIf { it.isNotBlank() }
        return when (state) {
            VehicleMotionState.DRIVING -> driving ?: primary ?: fallbackEntityPicture
            VehicleMotionState.CHARGING -> charging ?: primary ?: fallbackEntityPicture
            VehicleMotionState.PARKED_HOME,
            VehicleMotionState.PARKED_AWAY,
            VehicleMotionState.ASLEEP,
            -> primary ?: fallbackEntityPicture
        }
    }

    private fun buildSnapshot(index: Int, ev: EvConfig, entities: Map<String, Entity>): VehicleSnapshot {
        val prefix = inferPrefix(ev)
        val matched = if (prefix.isNotBlank()) {
            entities.values.filter { e ->
                val slug = e.id.substringAfter('.').lowercase()
                slug.startsWith(prefix) || slug.contains("_$prefix")
            }
        } else {
            listOf(
                ev.batteryLevel, ev.range, ev.charging, ev.power, ev.cable,
                ev.location, ev.lock, ev.insideTemp, ev.climate,
            ).filter { it.isNotBlank() }.mapNotNull { entities[it] }
        }

        fun byId(id: String): Entity? = id.takeIf { it.isNotBlank() }?.let { entities[it] }
        fun find(domain: String, vararg suffixes: String): Entity? {
            for (suf in suffixes) {
                matched.firstOrNull { it.domain == domain && it.id.substringAfter('.').lowercase().endsWith(suf) }?.let { return it }
            }
            return null
        }

        val battEnt = byId(ev.batteryLevel) ?: find("sensor", "_battery_level", "_state_of_charge", "_soc")
        val fuelEnt = find("sensor", "_fuel_level", "_fuel_remaining")
        val fuelRangeEnt = find("sensor", "_fuel_range")
        val garageEnt = entities.values.firstOrNull { it.domain == "cover" && it.str("device_class") == "garage" }
        val usableBattEnt = find("sensor", "_usable_battery_level")
        val rangeEnt = byId(ev.range) ?: find("sensor", "_battery_range", "_range")
        val estRangeEnt = find("sensor", "_estimate_battery_range", "_ideal_battery_range")
        val chargingEnt = byId(ev.charging) ?: find("sensor", "_charging", "_charging_state") ?: find("binary_sensor", "_charging")
        val powerEnt = byId(ev.power) ?: find("sensor", "_charger_power", "_charging_power")
        val rateEnt = find("sensor", "_charge_rate")
        val currentEnt = find("sensor", "_charger_current")
        val voltageEnt = find("sensor", "_charger_voltage")
        val energyAddedEnt = find("sensor", "_charge_energy_added")
        val timeToFullEnt = find("sensor", "_time_to_full_charge")
        val cableEnt = byId(ev.cable) ?: find("binary_sensor", "_charge_cable", "_plugged_in", "_charger")
        val chargeSwitch = find("switch", "_charge", "_charging")
        val chargeLimitNum = find("number", "_charge_limit")
        val chargeCurrentNum = find("number", "_charge_current", "_charging_amps")
        val chargePortCover = find("cover", "_charge_port_door", "_charge_port")
        val chargeCableLock = find("lock", "_charge_cable_lock")

        val lockEnt = resolveDoorLockEntity(ev, entities)
        val sentrySwitch = find("switch", "_sentry_mode", "_sentry")
        val dashcamSensor = find("binary_sensor", "_dashcam")
        val statusSensor = find("binary_sensor", "_status", "_online")
        val userPresentSensor = find("binary_sensor", "_user_present")

        val fdDoor = find("binary_sensor", "_front_driver_door", "_driver_front_door")
        val fpDoor = find("binary_sensor", "_front_passenger_door", "_passenger_front_door")
        val rdDoor = find("binary_sensor", "_rear_driver_door", "_driver_rear_door")
        val rpDoor = find("binary_sensor", "_rear_passenger_door", "_passenger_rear_door")
        val fdWin = find("binary_sensor", "_front_driver_window", "_driver_front_window")
        val fpWin = find("binary_sensor", "_front_passenger_window", "_passenger_front_window")
        val rdWin = find("binary_sensor", "_rear_driver_window", "_driver_rear_window")
        val rpWin = find("binary_sensor", "_rear_passenger_window", "_passenger_rear_window")
        val windowsCover = find("cover", "_windows")
        val frunkCover = find("cover", "_frunk", "_front_trunk")
        val trunkCover = find("cover", "_trunk", "_boot", "_tailgate")

        val climateEnt = byId(ev.climate) ?: find("climate", "_climate", "_hvac")
        val insideTempEnt = byId(ev.insideTemp) ?: find("sensor", "_inside_temperature", "_cabin_temperature")
        val outsideTempEnt = find("sensor", "_outside_temperature", "_exterior_temperature")
        val defrostSwitch = find("switch", "_defrost")
        val precondSensor = find("binary_sensor", "_preconditioning")
        val seatHeaters = matched.filter { it.domain == "select" && "seat_heater" in it.id.lowercase() }
            .sortedBy {
                val low = it.id.lowercase()
                when {
                    "front_left" in low -> 0
                    "front_right" in low -> 1
                    "rear_left" in low -> 2
                    "rear_center" in low -> 3
                    "rear_right" in low -> 4
                    else -> 5
                }
            }
        val steeringHeater = find("select", "_steering_wheel_heater") ?: find("switch", "_steering_wheel_heater")
        val autoSeatSwitches = matched.filter {
            it.domain == "switch" && ("auto_seat_climate" in it.id.lowercase() || "auto_steering_wheel" in it.id.lowercase())
        }.sortedBy { it.id }

        fun tire(label: String, pos: String): TireReading? {
            val s = find("sensor", "_tire_pressure_$pos", "_tyre_pressure_$pos")
            val w = find("binary_sensor", "_tire_pressure_warning_$pos", "_tyre_pressure_warning_$pos")
            if (s == null && w == null) return null
            val p = s?.num()
            val u = s?.str("unit_of_measurement").orEmpty().ifBlank { "psi" }
            return TireReading(label, p, u, w?.on == true)
        }
        val tireFL = tire("FL", "front_left")
        val tireFR = tire("FR", "front_right")
        val tireRL = tire("RL", "rear_left")
        val tireRR = tire("RR", "rear_right")

        val locTracker = byId(ev.location) ?: find("device_tracker", "_location", "_tracker")
        val routeTracker = find("device_tracker", "_route")
        val speedEnt = find("sensor", "_speed")
        val shiftEnt = find("sensor", "_shift_state")
        val odoEnt = find("sensor", "_odometer", "_mileage")
        val destEnt = find("sensor", "_destination")
        val distArrEnt = find("sensor", "_distance_to_arrival")
        val timeArrEnt = find("sensor", "_time_to_arrival")
        val socArrEnt = find("sensor", "_state_of_charge_at_arrival")
        val updateEnt = find("update", "_update", "_software_update", "_firmware")
        val mediaEnt = find("media_player", "_media_player")

        val wakeBtn = find("button", "_wake", "_wake_up", "_force_data_update")
        val flashBtn = find("button", "_flash_lights", "_flash")
        val honkBtn = find("button", "_honk_horn", "_horn")
        val homelinkBtn = find("button", "_homelink")
        val fartBtn = find("button", "_play_fart", "_fart")
        val keylessBtn = find("button", "_keyless_driving")

        val battPct = battEnt?.num()?.roundToInt()
        val rangeKm = rangeEnt?.num()?.roundToInt()
        val chargingLow = chargingEnt?.state?.lowercase().orEmpty()
        val chargePowerKw = powerEnt?.num()
        val isCharging = chargingLow == "charging" || chargingLow == "on" || (chargePowerKw != null && chargePowerKw > 0.2)
        val speedKmh = EntityResolver.evSpeedKmh(ev, entities) ?: speedEnt?.num()
        val shiftStr = shiftEnt?.takeIf { it.available }?.state
        val isDriving = (speedKmh != null && speedKmh > EntityResolver.EV_DRIVING_SPEED_KMH) ||
            (shiftStr != null && shiftStr.uppercase() in setOf("D", "R", "DRIVE", "REVERSE"))
        val atHome = EntityResolver.isEvAtHome(ev, entities)
        val statusAsleep = statusSensor != null && statusSensor.available && statusSensor.state.equals("off", true)
        val coreAllUnknown = battPct == null && rangeKm == null && lockEnt?.available != true && insideTempEnt?.num() == null
        val asleep = !isDriving && !isCharging && (statusAsleep || (coreAllUnknown && matched.isNotEmpty()))

        val lockStale = asleep && !(lockEnt != null && statusSensor != null && lockEnt.lastChanged > 0.0 && statusSensor.lastChanged > 0.0 && lockEnt.lastChanged > statusSensor.lastChanged + 5.0)
        val manualOnly = ev.garage?.manualOnly == true
        val normPowertrain = com.houseconsole.core.ha.CoreVehicleGarageAndReminders.normalizePowertrain(ev.garage?.powertrain)
        val hasElectricSensors = battEnt != null || chargingEnt != null || powerEnt != null || ev.batteryLevel.isNotBlank()
        val resolvedElectric = when (normPowertrain) {
            "ice" -> false
            "phev", "ev" -> true
            else -> hasElectricSensors
        }
        val resolvedHybrid = normPowertrain == "phev" || (hasElectricSensors && (fuelEnt != null || fuelRangeEnt != null))
        val pLat = ev.garage?.parkedLat
        val pLon = ev.garage?.parkedLon
        val motionState = when {
            manualOnly && pLat != null && pLon != null -> {
                val h = entities["zone.home"]
                val hLat = h?.double("latitude"); val hLon = h?.double("longitude")
                if (hLat != null && hLon != null) {
                    val distKm = computeVehicleDirection(hLat, hLon, pLat, pLon)?.first
                    if (distKm != null && distKm <= 0.15) VehicleMotionState.PARKED_HOME else VehicleMotionState.PARKED_AWAY
                } else VehicleMotionState.PARKED_AWAY
            }
            manualOnly -> VehicleMotionState.PARKED_HOME
            isDriving -> VehicleMotionState.DRIVING
            isCharging -> VehicleMotionState.CHARGING
            asleep -> VehicleMotionState.ASLEEP
            atHome -> VehicleMotionState.PARKED_HOME
            else -> VehicleMotionState.PARKED_AWAY
        }

        val fallbackPic = matched
            .filter { it.domain != "update" && it.domain != "media_player" }
            .firstNotNullOfOrNull { it.str("entity_picture")?.takeIf(String::isNotBlank) }
        val activeUrl = activeImageUrlFor(ev, motionState, fallbackPic)
        val displayName = ev.name.ifBlank {
            prefix.trimEnd('_').replace('_', ' ').split(' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
                .ifBlank { "Vehicle ${index + 1}" }
        }

        return VehicleSnapshot(
            index = index,
            config = ev,
            name = displayName,
            subtitle = ev.subtitle.trim(),
            prefix = prefix,
            motionState = motionState,
            atHome = atHome,
            asleep = asleep,
            batteryPct = battPct,
            usableBatteryPct = usableBattEnt?.num()?.roundToInt(),
            rangeKm = rangeKm,
            estRangeKm = estRangeEnt?.num()?.roundToInt(),
            rangeUnit = rangeEnt?.str("unit_of_measurement").orEmpty().ifBlank { "km" },
            chargingState = chargingEnt?.takeIf { it.available }?.state,
            isCharging = isCharging,
            chargePowerKw = chargePowerKw,
            chargeRate = rateEnt?.num(),
            chargeRateUnit = rateEnt?.str("unit_of_measurement").orEmpty().ifBlank { "km/h" },
            chargerCurrentA = currentEnt?.num()?.roundToInt(),
            chargerVoltageV = voltageEnt?.num()?.roundToInt(),
            energyAddedKwh = energyAddedEnt?.num(),
            timeToFullIso = timeToFullEnt?.takeIf { it.available }?.state,
            cablePlugged = cableEnt?.takeIf { it.available }?.on,
            chargeSwitch = chargeSwitch,
            chargeLimitNumber = chargeLimitNum,
            chargeCurrentNumber = chargeCurrentNum,
            chargePortCover = chargePortCover,
            chargeCableLock = chargeCableLock,
            lockEntity = lockEnt,
            sentrySwitch = sentrySwitch,
            dashcamSensor = dashcamSensor,
            userPresent = userPresentSensor?.takeIf { it.available }?.on,
            frontDriverDoor = fdDoor,
            frontPassengerDoor = fpDoor,
            rearDriverDoor = rdDoor,
            rearPassengerDoor = rpDoor,
            frontDriverWindow = fdWin,
            frontPassengerWindow = fpWin,
            rearDriverWindow = rdWin,
            rearPassengerWindow = rpWin,
            windowsCover = windowsCover,
            frunkCover = frunkCover,
            trunkCover = trunkCover,
            climateEntity = climateEnt,
            insideTempC = (insideTempEnt?.num()?.let { HouseUnits.entityTempToC(it, insideTempEnt, false) })
                ?: (climateEnt?.double("current_temperature")?.let { HouseUnits.entityTempToC(it, climateEnt, false) }),
            outsideTempC = outsideTempEnt?.num()?.let { HouseUnits.entityTempToC(it, outsideTempEnt, false) },
            defrostSwitch = defrostSwitch,
            preconditioning = precondSensor?.takeIf { it.available }?.on,
            seatHeaters = seatHeaters,
            steeringHeater = steeringHeater,
            autoSeatSwitches = autoSeatSwitches,
            tireFL = tireFL,
            tireFR = tireFR,
            tireRL = tireRL,
            tireRR = tireRR,
            locationTracker = locTracker,
            routeTracker = routeTracker,
            speedKmh = speedKmh,
            shiftState = shiftStr,
            odometer = odoEnt?.num() ?: ev.garage?.manualOdometerKm,
            odometerUnit = odoEnt?.str("unit_of_measurement").orEmpty().ifBlank { "km" },
            destination = destEnt?.takeIf { it.available }?.state,
            distanceToArrival = distArrEnt?.num(),
            timeToArrivalIso = timeArrEnt?.takeIf { it.available }?.state,
            socAtArrival = socArrEnt?.num()?.roundToInt(),
            updateEntity = updateEnt,
            mediaPlayer = mediaEnt,
            wakeButton = wakeBtn,
            flashButton = flashBtn,
            honkButton = honkBtn,
            homelinkButton = homelinkBtn,
            fartButton = fartBtn,
            keylessButton = keylessBtn,
            activeImageUrl = activeUrl,
            topDownImageUrl = ev.topDownImageUrl.trim().takeIf { it.isNotBlank() },
            entityCount = matched.size,
            fuelPct = fuelEnt?.num()?.roundToInt(),
            fuelRangeKm = fuelRangeEnt?.num()?.roundToInt(),
            isElectric = resolvedElectric,
            isHybrid = resolvedHybrid,
            garageDoor = garageEnt,
            isManualOnly = manualOnly,
            garageMeta = ev.garage,
            lockStateStale = lockStale,
        )
    }
}

private val ETA_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

internal fun formatIsoEta(iso: String, zone: ZoneId = ZoneId.systemDefault()): String? = runCatching {
    val inst = Instant.parse(iso)
    val now = Instant.now()
    val local = inst.atZone(zone)
    val mins = Duration.between(now, inst).toMinutes()
    val timeStr = ETA_TIME_FMT.format(local)
    when {
        mins <= 0 -> timeStr
        mins < 60 -> "$timeStr (${mins}m)"
        else -> "$timeStr (${mins / 60}h ${mins % 60}m)"
    }
}.getOrNull()
