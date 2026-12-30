package com.houseconsole.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.cos
import kotlin.math.sin

/* ========================================================================== */
/* VEHICLE AUTO-DISCOVERY & STATE MODEL (100% generic across EV/car brands)   */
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
    var addingManualCar by remember { mutableStateOf(false) }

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
                    if (isAdmin) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { addingManualCar = true }
                                .padding(horizontal = 16.dp, vertical = 9.dp),
                        ) {
                            Text("+ Add Manual Car", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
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
        if (addingManualCar && isAdmin) {
            AddManualVehicleDialog(
                onAdd = { ev -> onUpdateEv(vehicles.size, ev); addingManualCar = false },
                onDismiss = { addingManualCar = false },
            )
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
    val direction = remember(origin, active.locationTracker, active.garageMeta?.parkedLat, active.garageMeta?.parkedLon) {
        val carLat = active.locationTracker?.double("latitude") ?: active.garageMeta?.parkedLat
        val carLon = active.locationTracker?.double("longitude") ?: active.garageMeta?.parkedLon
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
        // Multi-vehicle selector bar + Add Manual Car pill
        if (vehicles.size > 1 || isAdmin) {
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
                            MdiIcon(if (v.isElectric) "car-electric" else "car", if (sel) Color.White else t.inkMuted, Modifier.size(16.dp))
                            Spacer(Modifier.width(7.dp))
                            Text(
                                v.name,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = if (sel) Color.White else t.ink,
                            )
                            (v.batteryPct ?: v.fuelPct)?.let { pct ->
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "$pct%",
                                    style = WcType.label.copy(fontSize = 10.5.sp),
                                    color = if (sel) Color.White.copy(alpha = 0.85f) else t.inkMuted,
                                )
                            }
                        }
                    }
                    if (isAdmin) {
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { addingManualCar = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("plus", t.accent, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Add Car", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent)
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

        // Card 1: Charging & Battery (EV / PHEV only) or Fuel & Garage (ICE)
        if (active.isElectric) {
            item(key = "veh_charging_${active.index}") {
                VehicleChargingCard(active, ::callEntity)
            }
        } else {
            item(key = "veh_fuel_garage_${active.index}") {
                WcCard(padding = 20.dp) {
                    val t = LocalWc.current
                    BentoHead("gas-station", t.accent, "GARAGE", t.accent)
                    Spacer(Modifier.height(10.dp))
                    Text("Fuel & Garage", style = WcType.headlineSm, color = t.ink)
                    Spacer(Modifier.height(10.dp))
                    val stats = buildList {
                        active.fuelPct?.let { add("Fuel" to "$it%") }
                        active.fuelRangeKm?.let { add("Range" to "$it ${active.rangeUnit.ifBlank { "km" }}") }
                        active.odometer?.let { add("Odometer" to "${it.roundToInt()} ${active.odometerUnit}") }
                    }
                    if (stats.isNotEmpty()) StatPillGrid(stats)
                    active.garageDoor?.let { gd ->
                        Spacer(Modifier.height(10.dp))
                        val isOpen = gd.state == "open"
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(gd.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                            Text(if (isOpen) "Close" else "Open", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable { callEntity("cover", if (isOpen) "close_cover" else "open_cover", gd.id, emptyMap()) }.padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                    }
                }
            }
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

        // Card 5: Mixed-Powertrain Maintenance Reminders, Bluetooth Auto-Pin & Parked Spot Pin
        item(key = "veh_garage_extras_${active.index}") {
            VehicleMaintenanceAndParkCard(
                v = active,
                deviceLoc = deviceLoc,
                canEdit = isAdmin,
                onUpdateEv = { updated -> onUpdateEv(active.index, updated) },
            )
        }
    }

    if (addingManualCar && isAdmin) {
        AddManualVehicleDialog(
            onAdd = { ev -> onUpdateEv(vehicles.size, ev); selectedIdx = vehicles.size; addingManualCar = false },
            onDismiss = { addingManualCar = false },
        )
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
internal fun StatPillGrid(items: List<Pair<String, String>>) {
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
internal fun VehicleFallbackSilhouette(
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

