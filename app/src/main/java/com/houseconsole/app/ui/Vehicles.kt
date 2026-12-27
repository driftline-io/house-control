package com.houseconsole.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/* ========================================================================== */
/* VEHICLE AUTO-DISCOVERY & STATE MODEL (100% generic across EV/car brands)   */
/* ========================================================================== */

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
)

object VehicleDiscovery {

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

        val lockEnt = byId(ev.lock) ?: find("lock", "_lock", "_door_lock")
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

        val motionState = when {
            isDriving -> VehicleMotionState.DRIVING
            isCharging -> VehicleMotionState.CHARGING
            asleep -> VehicleMotionState.ASLEEP
            atHome -> VehicleMotionState.PARKED_HOME
            else -> VehicleMotionState.PARKED_AWAY
        }

        // Ignore `update.*` / `media_player.*` entity_picture icons (e.g. square brand logos) so unconfigured cars show the clean studio silhouette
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
            insideTempC = (insideTempEnt?.num()?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, insideTempEnt, false) })
                ?: (climateEnt?.double("current_temperature")?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, climateEnt, false) }),
            outsideTempC = outsideTempEnt?.num()?.let { com.houseconsole.app.core.HouseUnits.entityTempToC(it, outsideTempEnt, false) },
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
            odometer = odoEnt?.num(),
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
        )
    }
}

/* ========================================================================== */
/* CARS TAB UI                                                                */
/* ========================================================================== */

@SuppressLint("MissingPermission")
@Composable
fun CarsTab(
    config: AppConfig,
    entities: Map<String, Entity>,
    wide: Boolean,
    imageLoader: (suspend (String) -> ByteArray)?,
    onService: (domain: String, service: String, data: JsonObject) -> Unit,
    onUpdateEv: (index: Int, updated: EvConfig) -> Unit,
    isAdmin: Boolean = true,
    onUploadVehiclePhoto: (suspend (fileName: String, bytes: ByteArray) -> String)? = null,
    onDeleteVehiclePhoto: ((String) -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val vehicles = remember(config.entities, entities) { VehicleDiscovery.discover(config, entities) }
    var selectedIdx by remember { mutableIntStateOf(0) }
    val safeIdx = selectedIdx.coerceIn(0, (vehicles.size - 1).coerceAtLeast(0))
    val active = vehicles.getOrNull(safeIdx)
    var editingPhotos by remember { mutableStateOf(false) }

    // Live handheld GPS for distance + compass bearing when car is away
    val isWall = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false) }
    val ownerId = remember(ctx) { runCatching { ctx.applicationContext.house.assistant.ownerPersonId() }.getOrNull() }
    var deviceLoc by remember { mutableStateOf(if (!isWall) readBestLastKnownLocation(ctx) else null) }
    LaunchedEffect(isWall, active?.atHome) {
        if (isWall || active == null || active.atHome) return@LaunchedEffect
        readBestLastKnownLocation(ctx)?.let { deviceLoc = it }
        val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if ((!hasFine && !hasCoarse) || Build.VERSION.SDK_INT < 30) return@LaunchedEffect
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@LaunchedEffect
        val provider = when {
            Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> null
        } ?: return@LaunchedEffect
        val cancelSignal = CancellationSignal()
        try {
            kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
                cont.invokeOnCancellation { cancelSignal.cancel() }
                runCatching {
                    lm.getCurrentLocation(provider, cancelSignal, ctx.mainExecutor) { loc ->
                        if (loc != null) deviceLoc = loc.latitude to loc.longitude
                        if (cont.isActive) cont.resumeWith(Result.success(Unit))
                    }
                }.onFailure {
                    if (cont.isActive) cont.resumeWith(Result.success(Unit))
                }
            }
        } finally {
            cancelSignal.cancel()
        }
    }

    if (active == null) {
        val autoDetectedEv = remember(config.entities, entities) {
            com.houseconsole.app.core.EntityAutoDetector.detect(config.entities, entities)
        }
        val detectedVehicles = remember(autoDetectedEv) {
            autoDetectedEv.config.resolvedEvs().filter { it.hasAnyMapping() }
        }
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            WcCard(Modifier.widthIn(max = 460.dp), padding = 24.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF119B67).copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        MdiIcon("car-electric", Color(0xFF119B67), Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("No vehicles configured", style = WcType.headlineSm, color = t.ink)
                        Text("Connect an EV or car integration in Home Assistant", style = WcType.bodySm, color = t.inkMuted)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    if (isAdmin && detectedVehicles.isNotEmpty()) {
                        "Detected ${detectedVehicles.size} vehicle sensor group${if (detectedVehicles.size == 1) "" else "s"} in Home Assistant ready to link."
                    } else {
                        "Map your car visually in Settings → Rooms & Entities → Configure Entities to unlock live battery, charging, climate, tire pressures, doors, and studio renders."
                    },
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isAdmin && detectedVehicles.isNotEmpty()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFF119B67))
                                .clickable {
                                    detectedVehicles.forEachIndexed { idx, ev ->
                                        onUpdateEv(idx, ev)
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                        ) {
                            Text("Auto-Link ${detectedVehicles.size} EV${if (detectedVehicles.size == 1) "" else "s"}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                        }
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable(onClick = onOpenSettings)
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Text("Open Settings", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }
        return
    }

    val homeCoords = entities["zone.home"]?.let { h ->
        val lat = h.double("latitude"); val lon = h.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val ownerCoords = ownerId?.let { entities[it] }?.let { p ->
        val lat = p.double("latitude"); val lon = p.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val origin = if (isWall) homeCoords else (deviceLoc ?: ownerCoords ?: homeCoords)
    val direction = remember(origin, active.locationTracker) {
        val carLat = active.locationTracker?.double("latitude")
        val carLon = active.locationTracker?.double("longitude")
        if (origin == null || carLat == null || carLon == null) null
        else computeVehicleDirection(origin.first, origin.second, carLat, carLon)
    }

    fun callEntity(domain: String, service: String, entityId: String, extra: Map<String, Any> = emptyMap()) {
        onService(
            domain,
            service,
            buildJsonObject {
                put("entity_id", entityId)
                extra.forEach { (k, v) ->
                    when (v) {
                        is Number -> put(k, v.toDouble())
                        is Boolean -> put(k, v)
                        else -> put(k, v.toString())
                    }
                }
            },
        )
    }

    val dockBottom = LocalBottomDockClearance.current
    val cols = if (wide) 2 else 1
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(cols),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (wide) 22.dp else 14.dp,
            end = if (wide) 22.dp else 14.dp,
            top = 12.dp,
            bottom = 36.dp + dockBottom,
        ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalItemSpacing = 16.dp,
    ) {
        // Multi-vehicle selector bar (only shown when > 1 car exists)
        if (vehicles.size > 1) {
            item(key = "veh_switcher", span = StaggeredGridItemSpan.FullLine) {
                Row(
                    Modifier.rise().fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    vehicles.forEachIndexed { idx, v ->
                        val sel = idx == safeIdx
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) t.accent else t.surface)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                .clickable { selectedIdx = idx }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("car-electric", if (sel) Color.White else t.inkMuted, Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                v.name,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = if (sel) Color.White else t.ink,
                            )
                            v.batteryPct?.let { pct ->
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "$pct%",
                                    style = WcType.label.copy(fontSize = 10.5.sp),
                                    color = if (sel) Color.White.copy(alpha = 0.85f) else t.inkMuted,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Full-width Hero Showroom Card with dynamic state render + battery + quick action row
        item(key = "veh_hero_${active.index}", span = StaggeredGridItemSpan.FullLine) {
            VehicleHeroCard(
                v = active,
                wide = wide,
                direction = direction,
                imageLoader = imageLoader,
                onCall = ::callEntity,
                canEditPhotos = isAdmin,
                onEditPhotos = { editingPhotos = true },
            )
        }

        // Card 1: Charging & Battery
        item(key = "veh_charging_${active.index}") {
            VehicleChargingCard(active, ::callEntity)
        }

        // Card 2: Climate & Comfort
        item(key = "veh_climate_${active.index}") {
            VehicleClimateCard(active, ::callEntity)
        }

        // Card 3: Chassis Inspection, Doors, Windows & 4-Wheel Tire Pressures
        item(key = "veh_chassis_${active.index}") {
            VehicleChassisCard(active, imageLoader, ::callEntity)
        }

        // Card 4: Location, Trip, Remote Controls & Software
        item(key = "veh_details_${active.index}") {
            VehicleLocationAndControlsCard(active, direction, ::callEntity)
        }
    }

    if (editingPhotos && isAdmin) {
        VehiclePhotoEditorDialog(
            vehicle = active,
            imageLoader = imageLoader,
            onUpload = onUploadVehiclePhoto,
            onDeleteImage = onDeleteVehiclePhoto,
            onSave = { updated ->
                onUpdateEv(active.index, updated)
                editingPhotos = false
            },
            onDismiss = { editingPhotos = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleHeroCard(
    v: VehicleSnapshot,
    wide: Boolean,
    direction: Triple<Double, String, String>?,
    imageLoader: (suspend (String) -> ByteArray)?,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
    canEditPhotos: Boolean,
    onEditPhotos: () -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val blue = Color(0xFF1684C4)
    val amber = Color(0xFFDF840C)
    val crimson = Color(0xFFD93832)

    val reducedMotion = LocalReducedMotion.current
    val isDriving = v.motionState == VehicleMotionState.DRIVING
    val needsPulse = !reducedMotion && (v.isCharging || isDriving || (v.sentrySwitch?.on == true))
    val inf = if (needsPulse) rememberInfiniteTransition(label = "car_hero") else null
    val pulse: Float = inf?.animateFloat(0.35f, 0.95f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")?.value ?: 0.65f

    // Continuous speed-coupled driving physics (zero phase jumps as speedKmh updates live)
    val latestSpeedKmh = rememberUpdatedState((v.speedKmh ?: 42.0).toFloat().coerceIn(6f, 150f))
    var wheelAngleDeg by remember { mutableFloatStateOf(0f) }
    var roadPhase by remember { mutableFloatStateOf(0f) }
    var suspensionSec by remember { mutableFloatStateOf(0f) }
    var smoothedSpeedKmh by remember { mutableFloatStateOf(latestSpeedKmh.value) }
    LaunchedEffect(isDriving, reducedMotion) {
        if (!isDriving || reducedMotion) return@LaunchedEffect
        var lastNanos = 0L
        smoothedSpeedKmh = latestSpeedKmh.value
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val dt = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    smoothedSpeedKmh += (latestSpeedKmh.value - smoothedSpeedKmh) * (dt * 2.4f).coerceAtMost(1f)
                    wheelAngleDeg = (wheelAngleDeg + visualWheelRevPerSec(smoothedSpeedKmh) * 360f * dt) % 360f
                    roadPhase = (roadPhase + visualRoadCyclesPerSec(smoothedSpeedKmh) * dt) % 1f
                    suspensionSec += dt * (0.9f + (smoothedSpeedKmh / 65f).coerceIn(0f, 1.35f))
                }
                lastNanos = frameNanos
            }
        }
    }

    var confirmAction by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(confirmAction) {
        if (confirmAction != null) {
            delay(4000)
            confirmAction = null
        }
    }

    val stateAccent = when (v.motionState) {
        VehicleMotionState.DRIVING -> blue
        VehicleMotionState.CHARGING -> emerald
        VehicleMotionState.PARKED_HOME -> emerald
        VehicleMotionState.PARKED_AWAY -> amber
        VehicleMotionState.ASLEEP -> t.inkMuted
    }
    val unitPrefs = LocalUnitPrefs.current
    val stateLabel = when (v.motionState) {
        VehicleMotionState.DRIVING -> v.speedKmh?.let { "DRIVING · ${com.houseconsole.app.core.HouseUnits.formatSpeedKmh(it, unitPrefs.isImperialDistance)}" } ?: "DRIVING"
        VehicleMotionState.CHARGING -> v.chargePowerKw?.let { "CHARGING · ${"%.1f".format(Locale.US, it)} kW" } ?: "CHARGING"
        VehicleMotionState.PARKED_HOME -> "PARKED · HOME"
        VehicleMotionState.PARKED_AWAY -> direction?.let { "AWAY · ${it.third} ${it.second}" } ?: "PARKED · AWAY"
        VehicleMotionState.ASLEEP -> "ASLEEP"
    }

    val studioBg = Color(0xFF101215)
    WcCard(padding = 0.dp) {
        // 1. Dynamic State-Driven Car Showcase Stage
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (wide) Modifier.height(320.dp) else Modifier.aspectRatio(16f / 9.4f))
                .clipToBounds()
                .background(studioBg),
        ) {
            Crossfade(
                targetState = v.activeImageUrl to v.motionState,
                animationSpec = tween(650),
                label = "car_render",
            ) { (url, mState) ->
                val bmp = rememberArtwork(url, imageLoader)
                if (bmp != null) {
                    val useFit = wide && bmp.width > bmp.height
                    val stageBackdrop by produceState<List<Color>?>(
                        initialValue = null,
                        key1 = bmp,
                        key2 = useFit,
                    ) {
                        if (!useFit) {
                            value = null
                            return@produceState
                        }
                        value = withContext(Dispatchers.Default) {
                            runCatching { sampleVehicleBackdropGradient(bmp.asAndroidBitmap()) }.getOrNull()
                        }
                    }
                    val drivingRig by produceState<VehicleDrivingRig?>(
                        initialValue = null,
                        key1 = bmp,
                        key2 = mState == VehicleMotionState.DRIVING,
                    ) {
                        if (mState != VehicleMotionState.DRIVING) {
                            value = null
                            return@produceState
                        }
                        value = withContext(Dispatchers.Default) {
                            runCatching { detectVehicleDrivingRig(bmp.asAndroidBitmap()) }.getOrNull()
                        }
                    }

                    Box(
                        Modifier
                            .fillMaxSize()
                            .clipToBounds()
                            .then(
                                if (stageBackdrop != null && stageBackdrop!!.size >= 2) {
                                    Modifier.background(Brush.verticalGradient(stageBackdrop!!))
                                } else {
                                    Modifier.background(studioBg)
                                },
                            ),
                    ) {
                        // Sprung car body + pixel-locked 3D spinning wheel rims moving together with subtle road heave
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .graphicsLayer {
                                    if (mState == VehicleMotionState.DRIVING) {
                                        val amp = (0.55f + (smoothedSpeedKmh / 75f).coerceIn(0f, 0.65f)) * density
                                        val heave = (sin(suspensionSec * 7.2f) * 0.65f + sin(suspensionSec * 13.8f + 1.1f) * 0.35f) * amp
                                        scaleX = 1.012f
                                        scaleY = 1.012f
                                        translationY = heave
                                    }
                                },
                        ) {
                            Image(
                                bitmap = bmp,
                                contentDescription = v.name,
                                contentScale = if (useFit) ContentScale.Fit else ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(
                                        if (useFit) {
                                            Modifier
                                                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                                .drawWithContent {
                                                    drawContent()
                                                    val bw = bmp.width.toFloat().coerceAtLeast(1f)
                                                    val bh = bmp.height.toFloat().coerceAtLeast(1f)
                                                    val fitScale = minOf(size.width / bw, size.height / bh)
                                                    val fitW = bw * fitScale
                                                    val leftEdge = (size.width - fitW) * 0.5f
                                                    if (leftEdge > 2f && size.width > 0f) {
                                                        val fadeW = fitW * 0.11f
                                                        val f0 = (leftEdge / size.width).coerceIn(0f, 0.45f)
                                                        val f1 = ((leftEdge + fadeW) / size.width).coerceIn(f0 + 0.01f, 0.49f)
                                                        val f2 = ((leftEdge + fitW - fadeW) / size.width).coerceIn(0.51f, 0.99f)
                                                        val f3 = ((leftEdge + fitW) / size.width).coerceIn(f2 + 0.01f, 1f)
                                                        drawRect(
                                                            brush = Brush.horizontalGradient(
                                                                colorStops = arrayOf(
                                                                    0f to Color.Transparent,
                                                                    f0 to Color.Transparent,
                                                                    f1 to Color.Black,
                                                                    f2 to Color.Black,
                                                                    f3 to Color.Transparent,
                                                                    1f to Color.Transparent,
                                                                ),
                                                            ),
                                                            blendMode = BlendMode.DstIn,
                                                        )
                                                    }
                                                }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )

                            if (mState == VehicleMotionState.DRIVING) {
                                val rig = drivingRig
                                if (rig != null) {
                                    Canvas(Modifier.fillMaxSize().clipToBounds()) {
                                        val spinSign = if (rig.facingLeft) -1f else 1f
                                        val highSpeedBlur = ((smoothedSpeedKmh - 50f) / 70f).coerceIn(0f, 0.30f)

                                        fun drawSpinningWheel(wheel: DetectedWheelSpec) {
                                            val rimBmp = wheel.rimBitmap ?: return
                                            val proj = mapBitmapNormToCropView(
                                                nx = wheel.rimCx,
                                                ny = wheel.rimCy,
                                                nrx = wheel.rimRx,
                                                nry = wheel.rimRy,
                                                bmpW = rig.bmpWidth.toFloat(),
                                                bmpH = rig.bmpHeight.toFloat(),
                                                viewW = size.width,
                                                viewH = size.height,
                                                useFit = useFit,
                                            )
                                            val erx = proj.rx
                                            val ery = proj.ry
                                            if (erx < 4f || ery < 4f) return
                                            val aspectX = (erx / ery).coerceIn(0.35f, 1.25f)
                                            val halfSz = ery.roundToInt().coerceAtLeast(1)
                                            val dstOff = IntOffset(-halfSz, -halfSz)
                                            val dstSz = IntSize(halfSz * 2, halfSz * 2)
                                            val backingCol = Color(wheel.backingColorArgb)

                                            // Clean barrel-matched backing disc inside the rim masks stationary spokes underneath
                                            // so spinning spokes never ghost against the static source photo
                                            withTransform({
                                                translate(left = proj.cx, top = proj.cy)
                                                scale(scaleX = aspectX, scaleY = 1f, pivot = Offset.Zero)
                                            }) {
                                                drawCircle(
                                                    brush = Brush.radialGradient(
                                                        colorStops = arrayOf(
                                                            0f to backingCol,
                                                            0.84f to backingCol,
                                                            1f to Color.Transparent,
                                                        ),
                                                        center = Offset.Zero,
                                                        radius = ery,
                                                    ),
                                                    radius = ery,
                                                    center = Offset.Zero,
                                                )
                                            }

                                            // Optional single trailing motion-blur pass only at highway speeds (>50 km/h)
                                            if (highSpeedBlur > 0.02f) {
                                                withTransform({
                                                    translate(left = proj.cx, top = proj.cy)
                                                    scale(scaleX = aspectX, scaleY = 1f, pivot = Offset.Zero)
                                                    rotate(degrees = spinSign * (wheelAngleDeg - 6f), pivot = Offset.Zero)
                                                }) {
                                                    drawImage(
                                                        image = rimBmp,
                                                        dstOffset = dstOff,
                                                        dstSize = dstSz,
                                                        alpha = highSpeedBlur,
                                                    )
                                                }
                                            }

                                            // Crisp full-opacity rotating real rim locked to exact 3D perspective ellipse
                                            withTransform({
                                                translate(left = proj.cx, top = proj.cy)
                                                scale(scaleX = aspectX, scaleY = 1f, pivot = Offset.Zero)
                                                rotate(degrees = spinSign * wheelAngleDeg, pivot = Offset.Zero)
                                            }) {
                                                drawImage(
                                                    image = rimBmp,
                                                    dstOffset = dstOff,
                                                    dstSize = dstSz,
                                                    alpha = 1f,
                                                )
                                            }

                                            // Stationary directional wheel-well shading matching the original fender shadow
                                            // and studio key light so lighting stays fixed to the car while the spokes spin
                                            val shadeMag = hypot(wheel.shadeSlopeX.toDouble(), wheel.shadeSlopeY.toDouble()).toFloat()
                                            if (shadeMag > 0.03f) {
                                                val sdx = wheel.shadeSlopeX / shadeMag
                                                val sdy = wheel.shadeSlopeY / shadeMag
                                                val shadowAlpha = (shadeMag * 0.62f).coerceIn(0f, 0.38f)
                                                val lightAlpha = (shadeMag * 0.22f).coerceIn(0f, 0.14f)
                                                withTransform({
                                                    translate(left = proj.cx, top = proj.cy)
                                                    scale(scaleX = aspectX, scaleY = 1f, pivot = Offset.Zero)
                                                }) {
                                                    drawCircle(
                                                        brush = Brush.linearGradient(
                                                            colorStops = arrayOf(
                                                                0f to Color.Black.copy(alpha = shadowAlpha),
                                                                0.48f to Color.Transparent,
                                                                1f to Color(0xFFE6EEF9).copy(alpha = lightAlpha),
                                                            ),
                                                            start = Offset(-sdx * ery, -sdy * ery),
                                                            end = Offset(sdx * ery, sdy * ery),
                                                        ),
                                                        radius = ery * 0.94f,
                                                        center = Offset.Zero,
                                                    )
                                                }
                                            }

                                            // Stationary overhead studio rim gleam (stays fixed to ceiling light as wheel spins)
                                            drawArc(
                                                brush = Brush.verticalGradient(
                                                    colors = listOf(Color.White.copy(alpha = 0.14f), Color.Transparent),
                                                    startY = proj.cy - ery,
                                                    endY = proj.cy,
                                                ),
                                                startAngle = -145f,
                                                sweepAngle = 110f,
                                                useCenter = false,
                                                topLeft = Offset(proj.cx - erx * 0.96f, proj.cy - ery * 0.96f),
                                                size = Size(erx * 1.92f, ery * 1.92f),
                                                style = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round),
                                            )
                                        }

                                        drawSpinningWheel(rig.frontWheel)
                                        drawSpinningWheel(rig.rearWheel)
                                    }
                                }
                            }
                        }

                        // Perspective moving road markings, asphalt streaks & headlight ground shimmer
                        // strictly clipped below the front-to-rear tyre contact plane so road lines never cross the car
                        if (mState == VehicleMotionState.DRIVING) {
                            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                                val w = size.width
                                val h = size.height
                                val rig = drivingRig
                                val anchor: Offset
                                val ux: Float
                                val uy: Float
                                if (rig != null) {
                                    val frontProj = mapBitmapNormToCropView(
                                        rig.frontWheel.cx, rig.frontWheel.cy, rig.frontWheel.rx, rig.frontWheel.ry,
                                        rig.bmpWidth.toFloat(), rig.bmpHeight.toFloat(), w, h, useFit = useFit,
                                    )
                                    val rearProj = mapBitmapNormToCropView(
                                        rig.rearWheel.cx, rig.rearWheel.cy, rig.rearWheel.rx, rig.rearWheel.ry,
                                        rig.bmpWidth.toFloat(), rig.bmpHeight.toFloat(), w, h, useFit = useFit,
                                    )
                                    val p1 = Offset(frontProj.cx, frontProj.cy + frontProj.ry)
                                    val p2 = Offset(rearProj.cx, rearProj.cy + rearProj.ry)
                                    val dx = p2.x - p1.x
                                    val dy = p2.y - p1.y
                                    val d = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
                                    anchor = p1
                                    ux = dx / d
                                    uy = dy / d
                                } else {
                                    anchor = Offset(w * 0.48f, h * 0.84f)
                                    ux = 0.985f
                                    uy = -0.172f
                                }

                                val speedNorm = ((smoothedSpeedKmh - 5f) / 80f).coerceIn(0.15f, 1f)
                                val slope = if (abs(ux) > 0.05f) uy / ux else 0f
                                val clipMargin = 2.dp.toPx()
                                val leftClipY = (anchor.y + slope * (0f - anchor.x) + clipMargin).coerceIn(h * 0.55f, h)
                                val rightClipY = (anchor.y + slope * (w - anchor.x) + clipMargin).coerceIn(h * 0.55f, h)
                                val groundClip = Path().apply {
                                    moveTo(0f, leftClipY)
                                    lineTo(w, rightClipY)
                                    lineTo(w, h)
                                    lineTo(0f, h)
                                    close()
                                }

                                clipPath(groundClip) {
                                    // 1. Subtle headlight road shimmer pool ahead of the nose
                                    val hlDist = w * 0.30f
                                    val hlCenter = Offset(anchor.x - ux * hlDist, (anchor.y - uy * hlDist + h * 0.04f).coerceIn(h * 0.72f, h * 0.98f))
                                    val hlPulse = 0.84f + 0.16f * sin(suspensionSec * 9.5f)
                                    drawOval(
                                        brush = Brush.radialGradient(
                                            colors = listOf(Color(0xFFE0F2FE).copy(alpha = 0.10f * hlPulse), Color.Transparent),
                                            center = hlCenter,
                                            radius = w * 0.22f,
                                        ),
                                        topLeft = Offset(hlCenter.x - w * 0.22f, hlCenter.y - h * 0.055f),
                                        size = Size(w * 0.44f, h * 0.11f),
                                    )

                                    // 2. Subtle perspective dashed lane lines moving front -> rear along the tarmac
                                    val lanes = listOf(
                                        // yOffsetFrac, dashFrac, spacingFrac, speedMult, strokeDp, alpha
                                        floatArrayOf(0.032f, 0.080f, 0.26f, 0.88f, 1.4f, 0.15f),
                                        floatArrayOf(0.076f, 0.115f, 0.31f, 1.00f, 2.2f, 0.28f),
                                        floatArrayOf(0.130f, 0.145f, 0.37f, 1.22f, 2.8f, 0.20f),
                                    )
                                    for (lane in lanes) {
                                        val yOff = h * lane[0]
                                        val dashLen = w * lane[1] * (0.85f + 0.35f * speedNorm)
                                        val spacing = w * lane[2]
                                        val phase = (roadPhase * lane[3]) % 1f
                                        val strokePx = lane[4].dp.toPx()
                                        val baseAlpha = lane[5]

                                        for (i in -3..5) {
                                            val s = (i + phase) * spacing
                                            val x0 = anchor.x + ux * s
                                            val y0 = anchor.y + yOff + uy * s
                                            val x1 = x0 + ux * dashLen
                                            val y1 = y0 + uy * dashLen
                                            val midX = (x0 + x1) * 0.5f
                                            val edgeFade = (minOf(midX / (w * 0.18f), (w - midX) / (w * 0.18f))).coerceIn(0f, 1f)
                                            val a = baseAlpha * edgeFade
                                            if (a <= 0.015f) continue
                                            val lineStart = Offset(x0, y0)
                                            val lineEnd = Offset(x1, y1)
                                            drawLine(
                                                brush = Brush.linearGradient(
                                                    colors = listOf(Color.Transparent, Color(0xFFDBEAFE).copy(alpha = a * 0.30f), Color.Transparent),
                                                    start = lineStart,
                                                    end = lineEnd,
                                                ),
                                                start = lineStart,
                                                end = lineEnd,
                                                strokeWidth = strokePx * 2.4f,
                                                cap = StrokeCap.Round,
                                            )
                                            drawLine(
                                                brush = Brush.linearGradient(
                                                    colors = listOf(
                                                        Color.Transparent,
                                                        Color(0xFFE6E8EB).copy(alpha = a),
                                                        Color(0xFFE6E8EB).copy(alpha = a * 0.90f),
                                                        Color.Transparent,
                                                    ),
                                                    start = lineStart,
                                                    end = lineEnd,
                                                ),
                                                start = lineStart,
                                                end = lineEnd,
                                                strokeWidth = strokePx,
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                    }

                                    // 3. Fine satin asphalt grain & passing surface reflection streaks
                                    for (i in 0 until 8) {
                                        val frac = ((roadPhase * (0.95f + (i % 3) * 0.22f) + i * 0.137f) % 1.4f) - 0.2f
                                        val s = (frac - 0.5f) * w * 1.45f
                                        val yOff = h * (0.016f + (i % 5) * 0.028f)
                                        val seg = w * (0.085f + (i % 3) * 0.050f) * (0.8f + 0.45f * speedNorm)
                                        val x0 = anchor.x + ux * s
                                        val y0 = anchor.y + yOff + uy * s
                                        val x1 = x0 + ux * seg
                                        val y1 = y0 + uy * seg
                                        val midX = (x0 + x1) * 0.5f
                                        val edgeFade = (minOf(midX / (w * 0.18f), (w - midX) / (w * 0.18f))).coerceIn(0f, 1f)
                                        val a = (0.08f + 0.07f * speedNorm) * edgeFade
                                        if (a <= 0.01f) continue
                                        val col = if (i % 3 == 0) Color(0xFFBAE6FD) else Color(0xFFC5C8CE)
                                        drawLine(
                                            brush = Brush.linearGradient(
                                                colors = listOf(Color.Transparent, col.copy(alpha = a), Color.Transparent),
                                                start = Offset(x0, y0),
                                                end = Offset(x1, y1),
                                            ),
                                            start = Offset(x0, y0),
                                            end = Offset(x1, y1),
                                            strokeWidth = 1.2.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    VehicleFallbackSilhouette(
                        motionState = mState,
                        drivePhase = wheelAngleDeg / 360f,
                        roadPhase = roadPhase,
                        pulse = pulse,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // Subtle charging glow layered over the studio floor when plugged in and charging
            if (v.motionState == VehicleMotionState.CHARGING) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, emerald.copy(alpha = 0.18f * pulse)),
                            ),
                        ),
                )
            }

            // Top subtle scrim + status pills + photo edit button
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent))),
            )
            // Bottom subtle blend into card body
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB8101215)))),
            )

            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Live state pill
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xB80E1117))
                        .border(1.dp, stateAccent.copy(alpha = 0.50f), RoundedCornerShape(50))
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(stateAccent.copy(alpha = if (v.motionState == VehicleMotionState.CHARGING || v.motionState == VehicleMotionState.DRIVING) pulse else 1f)),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        stateLabel,
                        style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.9.sp, fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                if (v.sentrySwitch?.on == true) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xB80E1117))
                            .border(1.dp, crimson.copy(alpha = 0.55f), RoundedCornerShape(50))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(crimson.copy(alpha = pulse)))
                        Spacer(Modifier.width(5.dp))
                        Text("SENTRY", style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp), color = Color.White, maxLines = 1, softWrap = false)
                    }
                }

                if (v.asleep && v.wakeButton != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xCC232730))
                            .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(50))
                            .clickable { onCall("button", "press", v.wakeButton.id, emptyMap()) }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("power", Color.White, Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Wake car", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                }

                if (canEditPhotos) {
                    // Change / add car photos pill button (HA admins only; syncs to all connected devices)
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xA60E1117))
                            .border(1.dp, Color(0x3DFFFFFF), RoundedCornerShape(50))
                            .clickable(onClick = onEditPhotos)
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("camera-outline", Color.White.copy(alpha = 0.92f), Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (v.activeImageUrl.isNullOrBlank()) "Add photo" else "Photos",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            // Bottom-left title overlaid cleanly on dark studio vignette
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Text(
                    v.name,
                    style = WcType.headlineMd.copy(fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subBits = buildList {
                    if (v.subtitle.isNotBlank()) add(v.subtitle)
                    v.odometer?.let {
                        val odoKm = com.houseconsole.app.core.HouseUnits.distanceToKm(it, v.odometerUnit, unitPrefs.isImperialDistance && v.odometerUnit.isBlank())
                        add(com.houseconsole.app.core.HouseUnits.formatDistanceKm(odoKm, unitPrefs.isImperialDistance))
                    }
                    v.updateEntity?.str("installed_version")?.takeIf { it.isNotBlank() }?.let { add("v$it") }
                }
                if (subBits.isNotEmpty()) {
                    Text(
                        subBits.joinToString(" · "),
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 2. Battery Bar + Hero Telemetry + Quick Action Circles
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.weight(1f)) {
                    TweenText(
                        v.batteryPct?.let { "$it%" } ?: "—",
                        WcType.headlineLg.copy(fontSize = 36.sp, fontWeight = FontWeight.Light),
                        t.ink,
                    )
                    if (v.rangeKm != null) {
                        val rKm = com.houseconsole.app.core.HouseUnits.distanceToKm(v.rangeKm.toDouble(), v.rangeUnit, unitPrefs.isImperialDistance && v.rangeUnit.isBlank())
                        Spacer(Modifier.width(10.dp))
                        Text(
                            com.houseconsole.app.core.HouseUnits.formatDistanceKm(rKm, unitPrefs.isImperialDistance),
                            style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
                            color = t.inkMuted,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(bottom = 6.dp),
                        )
                    }
                    if (v.asleep) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Tap Wake for live data",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 7.dp),
                        )
                    }
                }
                val limitPct = v.chargeLimitNumber?.num()?.roundToInt()
                if (limitPct != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Limit $limitPct%",
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Battery bar with charge limit marker tick
            val battFrac = ((v.batteryPct ?: 0) / 100f).coerceIn(0f, 1f)
            val limitFrac = v.chargeLimitNumber?.num()?.let { (it / 100.0).toFloat().coerceIn(0.1f, 1f) }
            val barColor = when {
                v.batteryPct == null -> t.inkDim.copy(alpha = 0.25f)
                v.batteryPct <= 15 -> crimson
                v.batteryPct <= 25 -> amber
                else -> emerald
            }
            Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(t.sunken)) {
                Box(
                    Modifier
                        .fillMaxWidth(battFrac)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(barColor.copy(alpha = 0.80f), barColor),
                            ),
                        ),
                )
                if (limitFrac != null) {
                    Box(
                        Modifier
                            .fillMaxWidth(limitFrac)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(t.ink.copy(alpha = 0.7f)))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Quick Actions Row (Lock, Climate, Charge Port, Sentry, Frunk, Trunk, Wake)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                v.lockEntity?.let { lock ->
                    val isLocked = lock.state == "locked"
                    val confirming = confirmAction == "unlock"
                    QuickCarActionPill(
                        icon = if (isLocked) "lock" else "lock-open-variant",
                        label = when {
                            confirming -> "Tap to unlock"
                            isLocked -> "Locked"
                            lock.available -> "Unlocked"
                            else -> "Lock"
                        },
                        active = !isLocked && lock.available,
                        accent = if (confirming) amber else if (!isLocked && lock.available) amber else t.accent,
                    ) {
                        if (isLocked) {
                            if (confirming) {
                                confirmAction = null
                                onCall("lock", "unlock", lock.id, emptyMap())
                            } else {
                                confirmAction = "unlock"
                            }
                        } else {
                            confirmAction = null
                            onCall("lock", "lock", lock.id, emptyMap())
                        }
                    }
                }

                v.climateEntity?.let { clim ->
                    val climOn = clim.available && clim.state != "off"
                    QuickCarActionPill(
                        icon = "fan",
                        label = if (climOn) "Climate On" else "Climate",
                        active = climOn,
                        accent = blue,
                    ) {
                        onCall("climate", if (climOn) "turn_off" else "turn_on", clim.id, emptyMap())
                    }
                }

                v.chargePortCover?.let { port ->
                    val isOpen = port.state == "open"
                    QuickCarActionPill(
                        icon = "ev-station",
                        label = if (isOpen) "Port Open" else "Charge Port",
                        active = isOpen,
                        accent = emerald,
                    ) {
                        onCall("cover", if (isOpen) "close_cover" else "open_cover", port.id, emptyMap())
                    }
                }

                v.sentrySwitch?.let { sentry ->
                    val on = sentry.on
                    QuickCarActionPill(
                        icon = "shield-lock",
                        label = if (on) "Sentry On" else "Sentry",
                        active = on,
                        accent = crimson,
                    ) {
                        onCall("switch", if (on) "turn_off" else "turn_on", sentry.id, emptyMap())
                    }
                }

                v.frunkCover?.let { frunk ->
                    val isOpen = frunk.state == "open"
                    val confirming = confirmAction == "frunk"
                    QuickCarActionPill(
                        icon = "car",
                        label = if (confirming) "Confirm Frunk" else if (isOpen) "Frunk Open" else "Frunk",
                        active = isOpen || confirming,
                        accent = amber,
                    ) {
                        if (confirming) {
                            confirmAction = null
                            onCall("cover", "open_cover", frunk.id, emptyMap())
                        } else {
                            confirmAction = "frunk"
                        }
                    }
                }

                v.trunkCover?.let { trunk ->
                    val isOpen = trunk.state == "open"
                    val confirming = confirmAction == "trunk"
                    QuickCarActionPill(
                        icon = "car-back",
                        label = if (confirming) "Confirm Trunk" else if (isOpen) "Trunk Open" else "Trunk",
                        active = isOpen || confirming,
                        accent = amber,
                    ) {
                        if (confirming) {
                            confirmAction = null
                            onCall("cover", if (isOpen) "close_cover" else "open_cover", trunk.id, emptyMap())
                        } else {
                            confirmAction = "trunk"
                        }
                    }
                }

                v.wakeButton?.let { wake ->
                    QuickCarActionPill(
                        icon = "power",
                        label = "Wake",
                        active = false,
                        accent = t.accent,
                    ) {
                        onCall("button", "press", wake.id, emptyMap())
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickCarActionPill(
    icon: String,
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) accent.copy(alpha = if (t.dark) 0.22f else 0.14f) else t.sunken)
            .border(1.dp, if (active) accent.copy(alpha = 0.55f) else t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, if (active) accent else t.inkMuted, Modifier.size(16.dp))
        Spacer(Modifier.width(7.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            color = if (active) accent else t.ink,
        )
    }
}

@Composable
private fun VehicleChargingCard(
    v: VehicleSnapshot,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val badge = when {
        v.isCharging -> v.chargePowerKw?.let { "${"%.1f".format(Locale.US, it)} kW" } ?: "CHARGING"
        v.cablePlugged == true -> "PLUGGED IN"
        v.chargingState != null -> v.chargingState.replace('_', ' ').uppercase()
        else -> "IDLE"
    }

    WcCard(padding = 20.dp) {
        BentoHead("ev-station", if (v.isCharging) emerald else t.inkMuted, badge, if (v.isCharging) emerald else t.inkMuted)
        Spacer(Modifier.height(10.dp))
        Text("Charging & Battery", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        // Live charging stats grid
        val unitPrefs = LocalUnitPrefs.current
        val stats = buildList {
            v.chargePowerKw?.let { add("Power" to "${"%.1f".format(Locale.US, it)} kW") }
            v.chargeRate?.let {
                val rKmh = com.houseconsole.app.core.HouseUnits.speedToKmh(it, v.chargeRateUnit, unitPrefs.isImperialDistance && v.chargeRateUnit.isBlank())
                add("Rate" to com.houseconsole.app.core.HouseUnits.formatSpeedKmh(rKmh, unitPrefs.isImperialDistance))
            }
            if (v.chargerVoltageV != null || v.chargerCurrentA != null) {
                val vv = v.chargerVoltageV?.let { "${it}V" }.orEmpty()
                val aa = v.chargerCurrentA?.let { "${it}A" }.orEmpty()
                add("Supply" to listOf(vv, aa).filter { it.isNotBlank() }.joinToString(" · "))
            }
            v.energyAddedKwh?.let { add("Added" to "${"%.1f".format(Locale.US, it)} kWh") }
            v.estRangeKm?.let {
                val eKm = com.houseconsole.app.core.HouseUnits.distanceToKm(it.toDouble(), v.rangeUnit, unitPrefs.isImperialDistance && v.rangeUnit.isBlank())
                add("Est. Range" to com.houseconsole.app.core.HouseUnits.formatDistanceKm(eKm, unitPrefs.isImperialDistance))
            }
            val homeZone = LocalHomeZone.current
            v.timeToFullIso?.let { formatIsoEta(it, homeZone)?.let { eta -> add("Full at" to eta) } }
        }
        if (stats.isNotEmpty()) {
            StatPillGrid(stats)
            Spacer(Modifier.height(12.dp))
        }

        // Start / Stop charging switch
        v.chargeSwitch?.let { sw ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Charging", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        when {
                            v.isCharging -> "Actively charging"
                            v.cablePlugged == true -> "Cable connected · paused"
                            else -> "Unplugged"
                        },
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(
                    checked = sw.on,
                    onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", sw.id, emptyMap()) },
                )
            }
            Spacer(Modifier.height(10.dp))
        }

        // Charge Limit slider
        v.chargeLimitNumber?.let { num ->
            val minV = num.double("min")?.toFloat()?.takeIf { it.isFinite() } ?: 50f
            val maxV = (num.double("max")?.toFloat()?.takeIf { it.isFinite() } ?: 100f).coerceAtLeast(minV + 1f)
            val curV = (num.num()?.toFloat()?.takeIf { it.isFinite() } ?: 80f).coerceIn(minV, maxV)
            var draft by remember(curV) { mutableFloatStateOf(curV) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Charge limit", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("${draft.roundToInt()}%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = emerald, maxLines = 1, softWrap = false)
            }
            Slider(
                value = draft.coerceIn(minV, maxV),
                onValueChange = { draft = it },
                valueRange = minV..maxV,
                onValueChangeFinished = {
                    onCall("number", "set_value", num.id, mapOf("value" to draft.roundToInt()))
                },
                colors = SliderDefaults.colors(thumbColor = emerald, activeTrackColor = emerald),
            )
        }

        // Charge Current slider
        v.chargeCurrentNumber?.let { num ->
            val minV = num.double("min")?.toFloat()?.takeIf { it.isFinite() } ?: 1f
            val maxV = (num.double("max")?.toFloat()?.takeIf { it.isFinite() } ?: 32f).coerceAtLeast(minV + 1f)
            val curV = (num.num()?.toFloat()?.takeIf { it.isFinite() } ?: 16f).coerceIn(minV, maxV)
            var draft by remember(curV) { mutableFloatStateOf(curV) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Charge current", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("${draft.roundToInt()} A", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
            }
            Slider(
                value = draft.coerceIn(minV, maxV),
                onValueChange = { draft = it },
                valueRange = minV..maxV,
                onValueChangeFinished = {
                    onCall("number", "set_value", num.id, mapOf("value" to draft.roundToInt()))
                },
                colors = SliderDefaults.colors(thumbColor = t.accent, activeTrackColor = t.accent),
            )
        }

        // Charge Cable Lock
        v.chargeCableLock?.let { cl ->
            val locked = cl.state == "locked"
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.sunken)
                    .clickable { onCall("lock", if (locked) "unlock" else "lock", cl.id, emptyMap()) }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (locked) "lock" else "lock-open-variant", t.inkMuted, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Charge cable lock", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                Text(
                    if (cl.available) (if (locked) "Locked" else "Unlocked") else "—",
                    style = WcType.label.copy(fontSize = 11.sp),
                    color = t.inkMuted,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleClimateCard(
    v: VehicleSnapshot,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val warm = Color(0xFFDF840C)
    val clim = v.climateEntity
    val climOn = clim != null && clim.available && clim.state != "off"
    val unitPrefs = LocalUnitPrefs.current
    val isClimF = clim != null && com.houseconsole.app.core.HouseUnits.isEntityFahrenheit(clim, unitPrefs.haIsFahrenheit)
    val targetTemp = clim?.double("temperature") ?: if (isClimF) 70.0 else 21.0
    val (minTemp, maxTemp, climStep) = if (clim != null) {
        com.houseconsole.app.core.HouseUnits.climateMinMaxStep(clim, unitPrefs.haIsFahrenheit)
    } else {
        Triple(if (isClimF) 60.0 else 15.0, if (isClimF) 85.0 else 28.0, 1.0)
    }
    val stepSize = if (isClimF) 1.0 else maxOf(1.0, climStep)

    WcCard(padding = 20.dp) {
        BentoHead(
            icon = "air-conditioner",
            tint = if (climOn) blue else t.inkMuted,
            badge = when {
                v.defrostSwitch?.on == true -> "DEFROST"
                v.preconditioning == true -> "PRECONDITIONING"
                climOn -> "ACTIVE"
                else -> "OFF"
            },
            badgeColor = if (v.defrostSwitch?.on == true) warm else if (climOn) blue else t.inkMuted,
        )
        Spacer(Modifier.height(10.dp))
        Text("Cabin & Comfort", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        // Inside & Outside temp tiles
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
            ) {
                Column {
                    Text("CABIN", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = t.inkDim)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        v.insideTempC?.let {
                            com.houseconsole.app.core.HouseUnits.formatEntityTemp(
                                it,
                                clim?.str("temperature_unit"),
                                unitPrefs,
                                decimals = 0,
                                includeUnit = true,
                            )
                        } ?: "—",
                        style = WcType.headlineMd.copy(fontSize = 24.sp, fontWeight = FontWeight.Light),
                        color = t.ink,
                    )
                }
            }
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
            ) {
                Column {
                    Text("EXTERIOR", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = t.inkDim)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        v.outsideTempC?.let {
                            com.houseconsole.app.core.HouseUnits.formatEntityTemp(
                                it,
                                clim?.str("temperature_unit"),
                                unitPrefs,
                                decimals = 0,
                                includeUnit = true,
                            )
                        } ?: "—",
                        style = WcType.headlineMd.copy(fontSize = 24.sp, fontWeight = FontWeight.Light),
                        color = t.ink,
                    )
                }
            }
        }

        if (clim != null) {
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Target temperature", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (climOn) "HVAC running" else "Tap power or +/−", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = climOn,
                        onCheckedChange = { onCall("climate", if (it) "turn_on" else "turn_off", clim.id, emptyMap()) },
                    )
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(36.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape)
                            .clickable {
                                val next = (targetTemp - stepSize).coerceAtLeast(minTemp)
                                onCall("climate", "set_temperature", clim.id, mapOf("temperature" to next))
                            },
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon("minus", t.ink, Modifier.size(16.dp)) }
                    Text(
                        com.houseconsole.app.core.HouseUnits.formatEntityTemp(targetTemp, clim.str("temperature_unit"), unitPrefs, decimals = 0, includeUnit = false),
                        style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Box(
                        Modifier
                            .size(36.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape)
                            .clickable {
                                val next = (targetTemp + stepSize).coerceAtMost(maxTemp)
                                onCall("climate", "set_temperature", clim.id, mapOf("temperature" to next))
                            },
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon("plus", t.ink, Modifier.size(16.dp)) }
                }
            }
        }

        // Defrost switch
        v.defrostSwitch?.let { def ->
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (def.on) warm.copy(alpha = if (t.dark) 0.18f else 0.12f) else t.sunken)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("car-defrost-front", if (def.on) warm else t.inkMuted, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text("Max Defrost", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                Switch(
                    checked = def.on,
                    onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", def.id, emptyMap()) },
                )
            }
        }

        // Seat heaters + steering wheel heater
        if (v.seatHeaters.isNotEmpty() || v.steeringHeater != null) {
            Spacer(Modifier.height(12.dp))
            Text("HEATERS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
            Spacer(Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                v.seatHeaters.forEach { seat ->
                    val opts = seat.strings("options")
                        .ifEmpty { listOf("off", "low", "medium", "high") }
                    val label = seat.name.replace(v.name, "", ignoreCase = true).replace("Seat heater", "", ignoreCase = true)
                        .trim().ifBlank { seat.name }
                    HeaterSelectRow("car-seat-heater", "Seat · $label", seat.state, opts, warm) { opt ->
                        onCall("select", "select_option", seat.id, mapOf("option" to opt))
                    }
                }
                v.steeringHeater?.let { sh ->
                    if (sh.domain == "select") {
                        val opts = sh.strings("options")
                            .ifEmpty { listOf("off", "low", "high") }
                        HeaterSelectRow("steering", "Steering wheel", sh.state, opts, warm) { opt ->
                            onCall("select", "select_option", sh.id, mapOf("option" to opt))
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("steering", if (sh.on) warm else t.inkMuted, Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Steering wheel heater", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                            Switch(checked = sh.on, onCheckedChange = { onCall("switch", if (it) "turn_on" else "turn_off", sh.id, emptyMap()) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaterSelectRow(
    icon: String,
    label: String,
    currentState: String,
    options: List<String>,
    warm: Color,
    onSelect: (String) -> Unit,
) {
    val t = LocalWc.current
    val cur = currentState.lowercase()
    val isActive = cur !in setOf("off", "unknown", "unavailable", "")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon(icon, if (isActive) warm else t.inkMuted, Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.take(4).forEach { opt ->
                val sel = cur == opt.lowercase()
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (sel) (if (opt.equals("off", true)) t.surface else warm.copy(alpha = 0.22f)) else t.surface.copy(alpha = 0.55f))
                        .border(1.dp, if (sel) (if (opt.equals("off", true)) t.inkMuted else warm) else t.border, RoundedCornerShape(10.dp))
                        .clickable { onSelect(opt) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        opt.replaceFirstChar { it.uppercase() },
                        style = WcType.label.copy(fontSize = 10.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (sel && !opt.equals("off", true)) warm else if (sel) t.ink else t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleChassisCard(
    v: VehicleSnapshot,
    imageLoader: (suspend (String) -> ByteArray)?,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val amber = Color(0xFFDF840C)
    val crimson = Color(0xFFD93832)
    val topDownBmp = rememberArtwork(v.topDownImageUrl, imageLoader)
    val studioBg = Color(0xFF101215)
    val onDarkStage = topDownBmp != null

    val pulse: Float = if (v.isCharging && !LocalReducedMotion.current) {
        val inf = rememberInfiniteTransition(label = "chassis_pulse")
        inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse),
            label = "chassis_charge_pulse",
        ).value
    } else 0.72f

    val openClosures = buildList {
        if (v.frunkCover?.state == "open") add("Frunk")
        if (v.trunkCover?.state == "open") add("Trunk")
        if (v.chargePortCover?.state == "open") add("Charge port")
        if (v.frontDriverDoor?.on == true) add("Front-L door")
        if (v.frontPassengerDoor?.on == true) add("Front-R door")
        if (v.rearDriverDoor?.on == true) add("Rear-L door")
        if (v.rearPassengerDoor?.on == true) add("Rear-R door")
        if (v.frontDriverWindow?.on == true) add("Front-L window")
        if (v.frontPassengerWindow?.on == true) add("Front-R window")
        if (v.rearDriverWindow?.on == true) add("Rear-L window")
        if (v.rearPassengerWindow?.on == true) add("Rear-R window")
    }
    val allClosed = openClosures.isEmpty()

    WcCard(padding = 20.dp) {
        BentoHead(
            icon = "car-door",
            tint = if (allClosed) emerald else amber,
            badge = if (allClosed) "ALL CLOSED" else "${openClosures.size} OPEN",
            badgeColor = if (allClosed) emerald else amber,
        )
        Spacer(Modifier.height(10.dp))
        Text("Doors, Windows & Tires", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(12.dp))

        // Top-down chassis stage with photorealistic studio render (or vector silhouette fallback) and 4 pinned tire readouts
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(if (onDarkStage) studioBg else t.sunken)
                .border(
                    width = 1.dp,
                    color = if (onDarkStage) Color.White.copy(alpha = 0.08f) else Color.Transparent,
                    shape = RoundedCornerShape(18.dp),
                )
                .padding(horizontal = 14.dp, vertical = if (onDarkStage) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left tires (FL / RL)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (onDarkStage) 52.dp else 38.dp),
                horizontalAlignment = Alignment.End,
            ) {
                TireBadge(v.tireFL, Alignment.End, onDark = onDarkStage)
                TireBadge(v.tireRL, Alignment.End, onDark = onDarkStage)
            }

            // Center top-down vehicle render + live closure/charging telemetry overlay
            Box(
                modifier = Modifier
                    .width(if (onDarkStage) 136.dp else 106.dp)
                    .height(if (onDarkStage) 200.dp else 152.dp),
                contentAlignment = Alignment.Center,
            ) {
                val bodyStroke = t.inkMuted.copy(alpha = 0.55f)
                val bodyFill = t.surface
                val glassFill = t.ink.copy(alpha = if (t.dark) 0.14f else 0.08f)
                val frunkOpen = v.frunkCover?.state == "open"
                val trunkOpen = v.trunkCover?.state == "open"
                val flDoorOpen = v.frontDriverDoor?.on == true
                val frDoorOpen = v.frontPassengerDoor?.on == true
                val rlDoorOpen = v.rearDriverDoor?.on == true
                val rrDoorOpen = v.rearPassengerDoor?.on == true

                if (topDownBmp != null) {
                    Image(
                        bitmap = topDownBmp,
                        contentDescription = "${v.name} top-down view",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val left = w * if (topDownBmp != null) 0.24f else 0.22f
                    val right = w * if (topDownBmp != null) 0.76f else 0.78f
                    val top = h * if (topDownBmp != null) 0.11f else 0.06f
                    val bottom = h * if (topDownBmp != null) 0.89f else 0.94f
                    val cw = right - left
                    val ch = bottom - top

                    if (topDownBmp == null) {
                        // Vector fallback when no top-down render is configured
                        val wheelW = 8.dp.toPx()
                        val wheelH = 22.dp.toPx()
                        val wheelColor = t.inkMuted.copy(alpha = 0.7f)
                        drawRoundRect(wheelColor, Offset(left - wheelW * 0.55f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(right - wheelW * 0.45f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(left - wheelW * 0.55f, bottom - ch * 0.14f - wheelH), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(right - wheelW * 0.45f, bottom - ch * 0.14f - wheelH), Size(wheelW, wheelH), CornerRadius(4f, 4f))

                        drawRoundRect(bodyFill, Offset(left, top), Size(cw, ch), CornerRadius(24.dp.toPx(), 24.dp.toPx()))
                        drawRoundRect(bodyStroke, Offset(left, top), Size(cw, ch), CornerRadius(24.dp.toPx(), 24.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                        drawRoundRect(glassFill, Offset(left + 8.dp.toPx(), top + ch * 0.24f), Size(cw - 16.dp.toPx(), ch * 0.52f), CornerRadius(12.dp.toPx(), 12.dp.toPx()))
                    } else {
                        // Subtle wheel leader ticks connecting the 4 tire readouts to each wheel well
                        val tickColor = Color.White.copy(alpha = 0.20f)
                        val frontY = top + ch * 0.21f
                        val rearY = bottom - ch * 0.21f
                        drawLine(tickColor, Offset(2.dp.toPx(), frontY), Offset(left - 2.dp.toPx(), frontY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(right + 2.dp.toPx(), frontY), Offset(w - 2.dp.toPx(), frontY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(2.dp.toPx(), rearY), Offset(left - 2.dp.toPx(), rearY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(right + 2.dp.toPx(), rearY), Offset(w - 2.dp.toPx(), rearY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                    }

                    // Live telemetry overlays (frunk/trunk open glow, door ajar bars, charge port pulse)
                    if (frunkOpen) {
                        drawRoundRect(amber.copy(alpha = 0.40f), Offset(left + 5.dp.toPx(), top + 4.dp.toPx()), Size(cw - 10.dp.toPx(), ch * 0.18f), CornerRadius(14.dp.toPx(), 14.dp.toPx()))
                    }
                    if (trunkOpen) {
                        drawRoundRect(amber.copy(alpha = 0.40f), Offset(left + 5.dp.toPx(), bottom - ch * 0.18f - 4.dp.toPx()), Size(cw - 10.dp.toPx(), ch * 0.18f), CornerRadius(14.dp.toPx(), 14.dp.toPx()))
                    }
                    if (flDoorOpen) drawLine(amber, Offset(left - 2.dp.toPx(), top + ch * 0.28f), Offset(left - 11.dp.toPx(), top + ch * 0.44f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (frDoorOpen) drawLine(amber, Offset(right + 2.dp.toPx(), top + ch * 0.28f), Offset(right + 11.dp.toPx(), top + ch * 0.44f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (rlDoorOpen) drawLine(amber, Offset(left - 2.dp.toPx(), top + ch * 0.54f), Offset(left - 11.dp.toPx(), top + ch * 0.70f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (rrDoorOpen) drawLine(amber, Offset(right + 2.dp.toPx(), top + ch * 0.54f), Offset(right + 11.dp.toPx(), top + ch * 0.70f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)

                    if (v.chargePortCover?.state == "open" || v.isCharging) {
                        val portCenter = Offset(left - 1.dp.toPx(), bottom - ch * 0.12f)
                        val portColor = if (v.isCharging) emerald else amber
                        if (v.isCharging) {
                            drawCircle(portColor.copy(alpha = 0.28f * pulse), 9.dp.toPx(), portCenter)
                        }
                        drawCircle(portColor, 4.5.dp.toPx(), portCenter)
                    }
                }
            }

            // Right tires (FR / RR)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(if (onDarkStage) 52.dp else 38.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                TireBadge(v.tireFR, Alignment.Start, onDark = onDarkStage)
                TireBadge(v.tireRR, Alignment.Start, onDark = onDarkStage)
            }
        }

        if (openClosures.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                openClosures.forEach { name ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(amber.copy(alpha = 0.16f))
                            .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text("$name open", style = WcType.label.copy(fontSize = 10.sp), color = amber)
                    }
                }
            }
        }

        // Window Vent / Close controls
        v.windowsCover?.let { win ->
            Spacer(Modifier.height(12.dp))
            val vented = win.state == "open"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (vented) amber.copy(alpha = 0.18f) else t.sunken)
                        .border(1.dp, if (vented) amber.copy(alpha = 0.5f) else t.border, RoundedCornerShape(12.dp))
                        .clickable { onCall("cover", "open_cover", win.id, emptyMap()) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Vent Windows", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (vented) amber else t.ink)
                }
                Box(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .clickable { onCall("cover", "close_cover", win.id, emptyMap()) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Close Windows", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
                }
            }
        }
    }
}

@Composable
private fun TireBadge(reading: TireReading?, align: Alignment.Horizontal, onDark: Boolean = false) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val amber = Color(0xFFDF840C)
    val crimson = Color(0xFFD93832)
    val psi = reading?.pressure
    val lowWarn = reading?.warning == true || (psi != null && reading.unit.equals("psi", true) && psi < 34.0)
    val labelColor = if (onDark) Color.White.copy(alpha = 0.55f) else t.inkDim
    val emptyColor = if (onDark) Color.White.copy(alpha = 0.45f) else t.inkMuted
    val color = when {
        reading == null || psi == null -> labelColor
        lowWarn -> crimson
        reading.unit.equals("psi", true) && psi < 37.0 -> amber
        else -> emerald
    }
    Column(horizontalAlignment = align) {
        Text(
            reading?.label ?: "—",
            style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp),
            color = labelColor,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            psi?.let { "${"%.1f".format(Locale.US, it)}" } ?: "—",
            style = WcType.headlineSm.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            color = if (psi == null) emptyColor else color,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            reading?.unit?.uppercase() ?: "PSI",
            style = WcType.label.copy(fontSize = 9.sp),
            color = labelColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleLocationAndControlsCard(
    v: VehicleSnapshot,
    direction: Triple<Double, String, String>?,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val emerald = Color(0xFF119B67)
    val blue = Color(0xFF1684C4)

    val carLat = v.locationTracker?.double("latitude")
    val carLon = v.locationTracker?.double("longitude")
    val compassAzimuth = rememberDeviceCompassAzimuth(
        latitude = carLat,
        longitude = carLon,
        enabled = !v.atHome && direction != null,
    )
    val carArrowAngle = rememberContinuousAngle(
        CompassMath.relativeArrowAngle(direction?.first ?: 0.0, compassAzimuth?.toDouble()),
    )
    val locBadge = when {
        v.atHome -> "AT HOME"
        direction != null -> "${direction.third} ${direction.second}"
        v.locationTracker?.available == true -> v.locationTracker.state.replace('_', ' ').uppercase()
        else -> "LOCATION"
    }

    WcCard(padding = 20.dp) {
        BentoHead("map-marker", if (v.atHome) emerald else blue, locBadge, if (v.atHome) emerald else blue)
        Spacer(Modifier.height(10.dp))
        Text("Location, Trip & Controls", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        // Location + Open in Maps row
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(t.sunken)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!v.atHome && direction != null) {
                MdiIcon("navigation", blue, Modifier.size(18.dp).rotate(carArrowAngle))
            } else {
                MdiIcon("map-marker", if (v.atHome) emerald else t.inkMuted, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        v.atHome -> "Parked at home"
                        direction != null -> "${direction.third} ${direction.second}"
                        v.locationTracker?.available == true -> v.locationTracker.state.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        else -> "Location unavailable while asleep"
                    },
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                if (carLat != null && carLon != null) {
                    Text(
                        "${"%.4f".format(Locale.US, carLat)}, ${"%.4f".format(Locale.US, carLon)}",
                        style = WcType.bodySm.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                    )
                }
            }
            if (carLat != null && carLon != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable {
                            val label = Uri.encode(v.name)
                            val uri = Uri.parse("geo:$carLat,$carLon?q=$carLat,$carLon($label)")
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text("Maps", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                }
            }
        }

        // Trip & Vehicle info stats
        val unitPrefs = LocalUnitPrefs.current
        val tripStats = buildList {
            v.speedKmh?.takeIf { it > 0.5 }?.let { add("Speed" to com.houseconsole.app.core.HouseUnits.formatSpeedKmh(it, unitPrefs.isImperialDistance)) }
            v.shiftState?.takeIf { it.isNotBlank() }?.let { add("Gear" to it.uppercase()) }
            v.destination?.takeIf { it.isNotBlank() }?.let { add("Destination" to it) }
            v.distanceToArrival?.takeIf { it > 0.1 }?.let {
                val remKm = com.houseconsole.app.core.HouseUnits.distanceToKm(it, v.rangeUnit, unitPrefs.isImperialDistance && v.rangeUnit.isBlank())
                add("Remaining" to com.houseconsole.app.core.HouseUnits.formatDistanceKm(remKm, unitPrefs.isImperialDistance, decimals = 1))
            }
            val homeZone = LocalHomeZone.current
            v.timeToArrivalIso?.let { formatIsoEta(it, homeZone)?.let { eta -> add("ETA" to eta) } }
            v.socAtArrival?.let { add("Arrival SoC" to "$it%") }
            v.odometer?.let {
                val odoKm = com.houseconsole.app.core.HouseUnits.distanceToKm(it, v.odometerUnit, unitPrefs.isImperialDistance && v.odometerUnit.isBlank())
                val disp = com.houseconsole.app.core.HouseUnits.kmToDisplay(odoKm, unitPrefs.isImperialDistance).roundToInt()
                add("Odometer" to "${"%,d".format(Locale.US, disp)} ${unitPrefs.distanceUnit}")
            }
            if (v.userPresent == true) add("Driver" to "Present")
        }
        if (tripStats.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            StatPillGrid(tripStats)
        }

        // In-car media if active
        v.mediaPlayer?.takeIf { it.state == "playing" }?.let { mp ->
            val track = listOfNotNull(mp.str("media_title"), mp.str("media_artist")).joinToString(" · ")
            if (track.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("music-note", t.accent, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(track, style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Remote buttons
        val buttons = buildList {
            v.flashButton?.let { add(Triple("car-light-high", "Flash Lights", it)) }
            v.honkButton?.let { add(Triple("bullhorn", "Honk Horn", it)) }
            v.homelinkButton?.let { add(Triple("garage", "HomeLink", it)) }
            v.fartButton?.let { add(Triple("weather-windy", "Play Fart", it)) }
            v.wakeButton?.let { add(Triple("power", "Wake Car", it)) }
        }
        if (buttons.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Text("REMOTE COMMANDS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEach { (icon, label, btn) ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .clickable { onCall("button", "press", btn.id, emptyMap()) }
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(icon, t.inkMuted, Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
                    }
                }
            }
        }

        // Firmware / Software Update row
        v.updateEntity?.let { upd ->
            val curVer = upd.str("installed_version")
            val latestVer = upd.str("latest_version")
            val hasUpd = upd.on && latestVer != null && latestVer != curVer
            if (curVer != null || hasUpd) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (hasUpd) t.accent.copy(alpha = 0.14f) else t.sunken)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("update", if (hasUpd) t.accent else t.inkMuted, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (hasUpd) "Software update available" else "Software up to date",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        Text(
                            if (hasUpd) "$curVer → $latestVer" else (curVer ?: "—"),
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                        )
                    }
                    if (hasUpd) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent)
                                .clickable { onCall("update", "install", upd.id, emptyMap()) }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text("Install", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatPillGrid(items: List<Pair<String, String>>) {
    val t = LocalWc.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .padding(horizontal = 11.dp, vertical = 8.dp),
                    ) {
                        Text(label.uppercase(), style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.7.sp), color = t.inkDim)
                        Spacer(Modifier.height(2.dp))
                        Text(value, style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Studio-lit vector EV fallback shown when no custom photo URL is configured yet. */
@Composable
private fun VehicleFallbackSilhouette(
    motionState: VehicleMotionState,
    drivePhase: Float,
    pulse: Float,
    modifier: Modifier = Modifier,
    roadPhase: Float = drivePhase,
) {
    val emerald = Color(0xFF119B67)
    val blue = Color(0xFF1684C4)
    Canvas(modifier.background(Color(0xFF101215))) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val groundY = h * 0.78f

        // Subtle studio floor gradient glow
        val floorColor = when (motionState) {
            VehicleMotionState.CHARGING -> emerald.copy(alpha = 0.24f * pulse)
            VehicleMotionState.DRIVING -> blue.copy(alpha = 0.22f)
            else -> Color(0x248A8F98)
        }
        drawOval(
            brush = Brush.radialGradient(listOf(floorColor, Color.Transparent), center = Offset(cx, groundY), radius = w * 0.42f),
            topLeft = Offset(cx - w * 0.42f, groundY - h * 0.14f),
            size = Size(w * 0.84f, h * 0.28f),
        )

        // Moving highway road dashes rushing left -> right beneath left-facing car when driving
        if (motionState == VehicleMotionState.DRIVING) {
            val spacing = w * 0.28f
            val dashLen = w * 0.12f
            for (laneIdx in 0..1) {
                val y = groundY + (if (laneIdx == 0) 10.dp.toPx() else 22.dp.toPx())
                val mult = if (laneIdx == 0) 1.0f else 1.25f
                val ph = (roadPhase * mult) % 1f
                for (i in -1..5) {
                    val x0 = (i + ph) * spacing - spacing * 0.5f
                    val x1 = x0 + dashLen
                    val mid = (x0 + x1) * 0.5f
                    val fade = (minOf(mid / (w * 0.18f), (w - mid) / (w * 0.18f))).coerceIn(0f, 1f)
                    if (fade > 0.02f) {
                        drawLine(
                            color = Color(0xFFE6E8EB).copy(alpha = (if (laneIdx == 0) 0.38f else 0.22f) * fade),
                            start = Offset(x0, y),
                            end = Offset(x1, y),
                            strokeWidth = (if (laneIdx == 0) 2.8f else 3.6f).dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }

        // Sleek SUV fastback silhouette facing left
        val body = Path().apply {
            val l = w * 0.18f
            val r = w * 0.82f
            val bw = r - l
            moveTo(l + bw * 0.04f, groundY - h * 0.08f)
            lineTo(l + bw * 0.02f, groundY - h * 0.18f)
            cubicTo(l + bw * 0.04f, groundY - h * 0.26f, l + bw * 0.15f, groundY - h * 0.30f, l + bw * 0.26f, groundY - h * 0.32f)
            cubicTo(l + bw * 0.38f, groundY - h * 0.46f, l + bw * 0.56f, groundY - h * 0.49f, l + bw * 0.73f, groundY - h * 0.41f)
            cubicTo(l + bw * 0.85f, groundY - h * 0.35f, l + bw * 0.94f, groundY - h * 0.29f, l + bw * 0.98f, groundY - h * 0.22f)
            lineTo(l + bw * 0.98f, groundY - h * 0.09f)
            close()
        }
        drawPath(body, brush = Brush.verticalGradient(listOf(Color(0xFFF1F5F9), Color(0xFFC5C8CE)), startY = h * 0.25f, endY = groundY))
        drawPath(body, color = Color(0x44FFFFFF), style = Stroke(1.4.dp.toPx()))

        // Headlight glow when driving or charging
        if (motionState == VehicleMotionState.DRIVING || motionState == VehicleMotionState.CHARGING) {
            val hlX = w * 0.20f
            val hlY = groundY - h * 0.19f
            drawCircle(
                brush = Brush.radialGradient(listOf(Color(0xCCFFFFFF), Color.Transparent), Offset(hlX, hlY), w * 0.10f),
                radius = w * 0.10f,
                center = Offset(hlX, hlY),
            )
        }

        // Wheels (spinning spokes when driving!)
        val wheelR = h * 0.125f
        val wheelCenters = listOf(Offset(w * 0.32f, groundY - wheelR * 0.78f), Offset(w * 0.70f, groundY - wheelR * 0.78f))
        wheelCenters.forEach { center ->
            drawCircle(Color(0xFF0B0E14), wheelR, center)
            drawCircle(Color(0xFF383B42), wheelR * 0.68f, center, style = Stroke(2.dp.toPx()))
            val spokeCount = 6
            val baseAngle = if (motionState == VehicleMotionState.DRIVING) -drivePhase * 360f else 0f
            for (s in 0 until spokeCount) {
                val rad = Math.toRadians((baseAngle + s * (360.0 / spokeCount)))
                drawLine(
                    Color(0xFF63625D),
                    center,
                    Offset(center.x + (cos(rad) * wheelR * 0.62f).toFloat(), center.y + (sin(rad) * wheelR * 0.62f).toFloat()),
                    strokeWidth = 2.dp.toPx(),
                )
            }
            drawCircle(Color(0xFF232730), wheelR * 0.22f, center)
        }

        // Charging indicator pulse on rear fender when charging
        if (motionState == VehicleMotionState.CHARGING) {
            val port = Offset(w * 0.78f, groundY - h * 0.24f)
            drawCircle(emerald.copy(alpha = 0.85f * pulse), 6.dp.toPx(), port)
        }
    }
}

@Composable
private fun VehiclePhotoEditorDialog(
    vehicle: VehicleSnapshot,
    imageLoader: (suspend (String) -> ByteArray)?,
    onUpload: (suspend (fileName: String, bytes: ByteArray) -> String)?,
    onDeleteImage: ((String) -> Unit)? = null,
    onSave: (EvConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember(vehicle.config) { mutableStateOf(vehicle.config.name.ifBlank { vehicle.name }) }
    var subtitle by remember(vehicle.config) { mutableStateOf(vehicle.config.subtitle) }
    var parkedUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.imageUrl) }
    var drivingUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.drivingImageUrl) }
    var chargingUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.chargingImageUrl) }
    var topDownUrl by remember(vehicle.config) { mutableStateOf(vehicle.config.topDownImageUrl) }
    var uploadTarget by remember { mutableStateOf("parked") }
    var uploading by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var uploadError by remember { mutableStateOf(false) }
    val sessionUploaded = remember(vehicle.config) { mutableStateListOf<String>() }

    fun dismissAndCleanup() {
        sessionUploaded.forEach { onDeleteImage?.invoke(it) }
        sessionUploaded.clear()
        onDismiss()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        uploading = true
        uploadStatus = null
        uploadError = false
        scope.launch {
            val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "vehicle" }
            val fileName = "vehicle_${slug}_${uploadTarget}_${System.currentTimeMillis() % 100_000}.jpg"
            val bytesResult = runCatching { withContext(Dispatchers.IO) { compressImageUri(ctx, uri) } }
            val bytes = bytesResult.getOrNull()
            if (bytes == null) {
                uploading = false
                uploadError = true
                uploadStatus = bytesResult.exceptionOrNull()?.message ?: "Could not read selected image"
                return@launch
            }
            if (onUpload == null) {
                uploading = false
                uploadError = true
                uploadStatus = "Home Assistant upload unavailable"
                return@launch
            }
            // Upload directly into Home Assistant Image Storage so every connected phone & tablet syncs;
            // never silently fall back to device-local file:// URIs that other devices cannot read.
            val uploadResult = runCatching { onUpload(fileName, bytes) }
            val uploadedUri = uploadResult.getOrNull()
            uploading = false
            if (uploadedUri != null) {
                sessionUploaded += uploadedUri
                when (uploadTarget) {
                    "driving" -> drivingUrl = uploadedUri
                    "charging" -> chargingUrl = uploadedUri
                    "topdown" -> topDownUrl = uploadedUri
                    else -> parkedUrl = uploadedUri
                }
                uploadError = false
                uploadStatus = "Uploaded to Home Assistant — tap Save to sync to all devices"
            } else {
                uploadError = true
                uploadStatus = "Upload to Home Assistant failed (${uploadResult.exceptionOrNull()?.message?.take(80) ?: "check connection"}). Please retry."
            }
        }
    }

    Dialog(onDismissRequest = ::dismissAndCleanup, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(26.dp))
                .padding(20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Vehicle Photos & Info", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = ::dismissAndCleanup),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.inkMuted, Modifier.size(16.dp)) }
            }
            Text(
                "Uploaded photos are stored in Home Assistant and synced live to every connected tablet & phone. The Cars tab switches automatically between Parked, Driving, and Charging.",
                style = WcType.bodySm,
                color = t.inkMuted,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Vehicle Name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("Model / Trim") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            VehicleStatePhotoSlot(
                title = "Parked / Default",
                hint = "Shown when parked or asleep",
                motionState = VehicleMotionState.PARKED_HOME,
                url = parkedUrl,
                imageLoader = imageLoader,
                uploading = uploading && uploadTarget == "parked",
                onUrlChange = { parkedUrl = it },
                onPickPhoto = { uploadTarget = "parked"; picker.launch("image/*") },
                onClear = { parkedUrl = "" },
            )
            VehicleStatePhotoSlot(
                title = "Driving",
                hint = "Shown automatically while moving",
                motionState = VehicleMotionState.DRIVING,
                url = drivingUrl,
                imageLoader = imageLoader,
                uploading = uploading && uploadTarget == "driving",
                onUrlChange = { drivingUrl = it },
                onPickPhoto = { uploadTarget = "driving"; picker.launch("image/*") },
                onClear = { drivingUrl = "" },
            )
            VehicleStatePhotoSlot(
                title = "Charging",
                hint = "Shown automatically while plugged in & charging",
                motionState = VehicleMotionState.CHARGING,
                url = chargingUrl,
                imageLoader = imageLoader,
                uploading = uploading && uploadTarget == "charging",
                onUrlChange = { chargingUrl = it },
                onPickPhoto = { uploadTarget = "charging"; picker.launch("image/*") },
                onClear = { chargingUrl = "" },
            )
            VehicleStatePhotoSlot(
                title = "Top-Down (Tires & Doors)",
                hint = "Overhead bird's-eye render shown in Doors, Windows & Tires",
                motionState = VehicleMotionState.PARKED_HOME,
                url = topDownUrl,
                imageLoader = imageLoader,
                uploading = uploading && uploadTarget == "topdown",
                onUrlChange = { topDownUrl = it },
                onPickPhoto = { uploadTarget = "topdown"; picker.launch("image/*") },
                onClear = { topDownUrl = "" },
                portrait = true,
            )

            val hasLocalFileUrl = listOf(parkedUrl, drivingUrl, chargingUrl, topDownUrl).any {
                it.trim().startsWith("file://", ignoreCase = true)
            }
            if (hasLocalFileUrl) {
                Text(
                    "Local file:// paths cannot sync to other devices — use Choose photo or a Home Assistant / https:// URL.",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = Color(0xFFDF840C),
                )
            }

            if (uploading) {
                Text("Uploading photo to Home Assistant…", style = WcType.bodySm, color = t.accent)
            }
            uploadStatus?.let { msg ->
                Text(
                    msg,
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (uploadError) Color(0xFFD93832) else t.inkMuted,
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).clickable(onClick = ::dismissAndCleanup).padding(horizontal = 14.dp, vertical = 9.dp),
                ) { Text("Cancel", style = WcType.bodySm, color = t.inkMuted) }
                Spacer(Modifier.width(8.dp))
                val canSave = !uploading && !hasLocalFileUrl
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (canSave) t.accent else t.accent.copy(alpha = 0.4f))
                        .clickable(enabled = canSave) {
                            val nextParked = parkedUrl.trim()
                            val nextDriving = drivingUrl.trim()
                            val nextCharging = chargingUrl.trim()
                            val nextTopDown = topDownUrl.trim()
                            val kept = setOf(nextParked, nextDriving, nextCharging, nextTopDown).filter { it.isNotBlank() }.toSet()
                            val previous = setOf(
                                vehicle.config.imageUrl.trim(),
                                vehicle.config.drivingImageUrl.trim(),
                                vehicle.config.chargingImageUrl.trim(),
                                vehicle.config.topDownImageUrl.trim(),
                            ).filter { it.isNotBlank() }
                            // Clean up replaced HA-managed images and any unused intermediate uploads from this session
                            (previous + sessionUploaded).distinct().filter { it !in kept }.forEach { stale ->
                                onDeleteImage?.invoke(stale)
                            }
                            sessionUploaded.clear()
                            onSave(
                                vehicle.config.copy(
                                    name = name.trim().ifBlank { vehicle.name },
                                    subtitle = subtitle.trim(),
                                    imageUrl = nextParked,
                                    drivingImageUrl = nextDriving,
                                    chargingImageUrl = nextCharging,
                                    topDownImageUrl = nextTopDown,
                                ),
                            )
                        }
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) { Text("Save", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
            }
        }
    }
}

@Composable
private fun VehicleStatePhotoSlot(
    title: String,
    hint: String,
    motionState: VehicleMotionState,
    url: String,
    imageLoader: (suspend (String) -> ByteArray)?,
    uploading: Boolean,
    onUrlChange: (String) -> Unit,
    onPickPhoto: () -> Unit,
    onClear: () -> Unit,
    portrait: Boolean = false,
) {
    val t = LocalWc.current
    val bmp = rememberArtwork(url.takeIf { it.isNotBlank() }, imageLoader)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .width(if (portrait) 56.dp else 96.dp)
                    .height(if (portrait) 80.dp else 56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF101215))
                    .clickable(enabled = !uploading, onClick = onPickPhoto),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(
                        bmp,
                        contentDescription = title,
                        contentScale = if (portrait) ContentScale.Fit else ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    VehicleFallbackSilhouette(motionState = motionState, drivePhase = 0.25f, pulse = 0.8f, modifier = Modifier.fillMaxSize())
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(hint, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent.copy(alpha = if (t.dark) 0.22f else 0.14f))
                            .border(1.dp, t.accent.copy(alpha = 0.55f), RoundedCornerShape(50))
                            .clickable(enabled = !uploading, onClick = onPickPhoto)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (uploading) "Uploading…" else if (url.isBlank()) "Choose photo" else "Change photo",
                            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            color = t.accent,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (url.isNotBlank()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable(onClick = onClear)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text("Remove", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            placeholder = { Text("Or paste /local/vehicles/car.jpg or https://...", style = WcType.bodySm) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val ETA_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())

private fun compressImageUri(ctx: Context, uri: Uri): ByteArray {
    val raw = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Unable to read image")
    val maxDim = 1280
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) sample *= 2
    val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: error("Invalid image file")
    val scale = minOf(1f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
    val outBmp = if (scale < 0.99f) {
        Bitmap.createScaledBitmap(decoded, (decoded.width * scale).roundToInt(), (decoded.height * scale).roundToInt(), true)
    } else decoded
    val baos = ByteArrayOutputStream()
    outBmp.compress(Bitmap.CompressFormat.JPEG, 88, baos)
    if (outBmp !== decoded) outBmp.recycle()
    decoded.recycle()
    return baos.toByteArray()
}

private fun formatIsoEta(iso: String, zone: ZoneId = ZoneId.systemDefault()): String? = runCatching {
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
