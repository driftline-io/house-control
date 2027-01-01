package com.houseconsole.app.ui

import androidx.compose.ui.draw.clipToBounds
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import com.houseconsole.app.house
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Tune
import androidx.core.content.ContextCompat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.R
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** vehicle-bento.js: the car's range (or charge), its picture, battery bar, and the lock, where it is and inside temperature. */
@SuppressLint("MissingPermission")
internal fun readBestLastKnownLocation(ctx: Context): Pair<Double, Double>? {
    val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!hasFine && !hasCoarse) return null
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val now = System.currentTimeMillis()
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= 31) runCatching { lm.getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull()?.let(::add)
        runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()?.let(::add)
        runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()?.let(::add)
    }.filter { now - it.time < 30 * 60_000L }
    val best: Location = candidates.maxWithOrNull(
        compareBy<Location> { it.time / 60_000L }.thenByDescending { -it.accuracy },
    ) ?: return null
    return best.latitude to best.longitude
}

internal fun computeVehicleDirection(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, imperial: Boolean = false): Triple<Double, String, String>? {
    val r = Math.PI / 180.0
    val a1 = fromLat * r; val o1 = fromLon * r
    val a2 = toLat * r; val o2 = toLon * r
    val sinDLat = Math.sin((a2 - a1) / 2.0)
    val sinDLon = Math.sin((o2 - o1) / 2.0)
    val a = sinDLat * sinDLat + Math.cos(a1) * Math.cos(a2) * sinDLon * sinDLon
    val m = 2.0 * 6_371_000.0 * Math.asin(Math.sqrt(a.coerceIn(0.0, 1.0)))
    if (m < 1.0) return null
    val bearing = (Math.toDegrees(
        Math.atan2(
            Math.sin(o2 - o1) * Math.cos(a2),
            Math.cos(a1) * Math.sin(a2) - Math.sin(a1) * Math.cos(a2) * Math.cos(o2 - o1),
        ),
    ) + 360.0) % 360.0
    val cardinal = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(Math.round(bearing / 45.0) % 8).toInt()]
    val distStr = if (imperial) {
        val ft = m * 3.28084
        if (ft < 1000.0) "${(Math.round(ft / 10.0) * 10).toInt()} ft"
        else "%.1f mi".format(java.util.Locale.US, m / 1609.344)
    } else {
        when {
            m < 100.0 -> "${Math.round(m).toInt()} m"
            m < 1000.0 -> "${(Math.round(m / 10.0) * 10).toInt()} m"
            else -> "%.1f km".format(java.util.Locale.US, m / 1000.0)
        }
    }
    return Triple(bearing, cardinal, distStr)
}

@SuppressLint("MissingPermission")
@Composable
fun VehicleCard(
    entities: Map<String, Entity>,
    evConfig: com.houseconsole.app.core.EvConfig? = null,
    onClick: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val unitPrefs = LocalUnitPrefs.current
    val ctx = LocalContext.current
    val ev = evConfig ?: com.houseconsole.app.core.Endpoints.currentConfig().entities.resolvedEvs().firstOrNull() ?: return
    fun ent(id: String) = id.takeIf { it.isNotBlank() }?.let { entities[it] }
    val batt = ent(ev.batteryLevel).num()?.let { Math.round(it).toInt() }
    val rangeEnt = ent(ev.range)
    val rawRange = rangeEnt.num()
    val rangeKm = rawRange?.let {
        com.houseconsole.app.core.HouseUnits.distanceToKm(it, rangeEnt?.str("unit_of_measurement"), unitPrefs.haIsFahrenheit && rangeEnt?.str("unit_of_measurement").isNullOrBlank())
    }
    if (batt == null && rangeKm == null) return
    val charging = ent(ev.charging)?.state?.lowercase() == "charging"
    val power = ent(ev.power).num()
    val home = entities["zone.home"]; val car = ent(ev.location)
    val tracker = car?.state
    val atHome = car != null && com.houseconsole.app.core.EntityResolver.isEvAtHome(ev, entities)

    val isWall = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false) }
    val ownerId = remember(ctx) { runCatching { ctx.applicationContext.house.assistant.ownerPersonId() }.getOrNull() }
    var deviceLoc by remember { mutableStateOf(if (!isWall) readBestLastKnownLocation(ctx) else null) }

    // On handheld/phone devices, refresh live GPS once when the car is away so distance & bearing match where you are
    LaunchedEffect(isWall, atHome) {
        if (isWall || atHome) return@LaunchedEffect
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
        val sig = CancellationSignal()
        val loc = runCatching {
            kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                cont.invokeOnCancellation { sig.cancel() }
                lm.getCurrentLocation(provider, sig, ctx.mainExecutor) { result ->
                    if (cont.isActive) cont.resumeWith(Result.success(result))
                }
            }
        }.getOrNull()
        if (loc != null) deviceLoc = loc.latitude to loc.longitude
    }

    val ownerCoords = ownerId?.let { entities[it] }?.let { p ->
        val lat = p.double("latitude"); val lon = p.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val homeCoords = home?.let { h ->
        val lat = h.double("latitude"); val lon = h.double("longitude")
        if (lat != null && lon != null) lat to lon else null
    }
    val origin = if (isWall) homeCoords else (deviceLoc ?: ownerCoords ?: homeCoords)
    val dir = run {
        val carLat = car?.double("latitude"); val carLon = car?.double("longitude")
        if (origin == null || carLat == null || carLon == null) null
        else computeVehicleDirection(origin.first, origin.second, carLat, carLon, imperial = unitPrefs.isImperialDistance)
    }
    val lockEnt = VehicleDiscovery.resolveDoorLockEntity(ev, entities)
    val asleep = VehicleDiscovery.isVehicleAsleep(ev, entities)
    val lockStale = VehicleDiscovery.isLockStateStaleWhileAsleep(ev, entities, lockEnt)
    val lock = lockEnt?.state
    val speedKmh = com.houseconsole.app.core.EntityResolver.evSpeedKmh(ev, entities)
    val driving = speedKmh != null && speedKmh > com.houseconsole.app.core.EntityResolver.EV_DRIVING_SPEED_KMH
    val insideTempEnt = ent(ev.insideTemp)
    val insideTemp = insideTempEnt.num()?.let {
        com.houseconsole.app.core.HouseUnits.formatEntityTemp(it, insideTempEnt?.str("unit_of_measurement"), unitPrefs, decimals = 0, includeUnit = false)
    }
    val compassAzimuth = rememberDeviceCompassAzimuth(
        latitude = origin?.first,
        longitude = origin?.second,
        enabled = !isWall && !atHome && dir != null,
    )
    val carArrowAngle = rememberContinuousAngle(
        CompassMath.relativeArrowAngle(dir?.first ?: 0.0, compassAzimuth?.toDouble()),
    )
    val locBadge = if (atHome) "HOME" else if (dir != null) "${dir.third} ${dir.second}" else if (tracker != null) "AWAY" else ""
    val evTitle = ev.name.ifBlank { "Vehicle" }.uppercase()
    WcCard(padding = 20.dp, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF119B67).copy(alpha = if (t.dark) 0.16f else 0.12f)), contentAlignment = Alignment.Center) {
                MdiIcon("car-electric", Color(0xFF119B67), Modifier.size(19.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (locBadge.isNotEmpty()) {
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!atHome && dir != null) {
                            MdiIcon("navigation", t.accent, Modifier.size(13.dp).rotate(carArrowAngle))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(locBadge, style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 0.8.sp), color = if (atHome) Color(0xFF119B67) else t.inkMuted, maxLines = 1, softWrap = false)
                    }
                }
                if (insideTemp != null) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                        Text(insideTemp, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(evTitle, style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    TweenText(batt?.let { "$it%" } ?: "—", WcType.headlineLg.copy(fontSize = 34.sp, fontWeight = FontWeight.Light), t.ink)
                    if (rangeKm != null) Text("  ${com.houseconsole.app.core.HouseUnits.formatDistanceKm(rangeKm, unitPrefs.isImperialDistance)}", style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 5.dp))
                }
                Text(
                    when {
                        driving -> "Driving · ${com.houseconsole.app.core.HouseUnits.formatSpeedKmh(speedKmh!!, unitPrefs.isImperialDistance)}"
                        charging -> power?.let { "Charging · ${"%.1f".format(it)} kW" } ?: "Charging"
                        asleep && lock == "locked" -> "Asleep · locked"
                        asleep -> "Asleep · unplugged"
                        lock == "locked" -> "Locked · unplugged"
                        lock == "unlocked" && !lockStale -> "Unlocked · unplugged"
                        else -> "Unplugged"
                    },
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = when {
                        driving -> t.accent
                        charging -> Color(0xFF119B67)
                        else -> t.inkDim
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            val visualState = resolveVehicleVisualState(driving = driving, charging = charging, atHome = atHome)
            VehicleStatusTile(visualState)
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(t.sunken)) {
            Box(Modifier.fillMaxWidth(((batt ?: 0) / 100f).coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Color(0xFF119B67)))
        }
    }
}

enum class VehicleVisualState { DRIVING, CHARGING, AT_HOME, AWAY }

internal fun resolveVehicleVisualState(
    driving: Boolean,
    charging: Boolean,
    atHome: Boolean,
): VehicleVisualState = when {
    driving -> VehicleVisualState.DRIVING
    charging -> VehicleVisualState.CHARGING
    atHome -> VehicleVisualState.AT_HOME
    else -> VehicleVisualState.AWAY
}

@Composable
internal fun VehicleStatusTile(state: VehicleVisualState) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val bgColor = when (state) {
        VehicleVisualState.DRIVING -> t.accent.copy(alpha = if (t.dark) 0.18f else 0.12f)
        VehicleVisualState.CHARGING -> emerald.copy(alpha = if (t.dark) 0.17f else 0.12f)
        VehicleVisualState.AT_HOME -> emerald.copy(alpha = if (t.dark) 0.14f else 0.10f)
        VehicleVisualState.AWAY -> t.sunken
    }
    val borderMod = if (state == VehicleVisualState.AWAY) Modifier.border(1.dp, t.border, RoundedCornerShape(18.dp)) else Modifier

    Box(
        Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .then(borderMod),
        contentAlignment = Alignment.Center,
    ) {
        when (state) {
            VehicleVisualState.AT_HOME -> {
                // Car parked cleanly beneath a house/garage roofline
                Canvas(Modifier.size(46.dp)) {
                    val u = size.width / 46f
                    val roof = Path().apply {
                        moveTo(4f * u, 19.5f * u)
                        lineTo(23f * u, 6.5f * u)
                        lineTo(42f * u, 19.5f * u)
                    }
                    drawPath(
                        roof,
                        color = emerald,
                        style = Stroke(width = 3.0f * u, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.52f),
                        start = Offset(8f * u, 17.5f * u),
                        end = Offset(8f * u, 37.5f * u),
                        strokeWidth = 2.5f * u,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.52f),
                        start = Offset(38f * u, 17.5f * u),
                        end = Offset(38f * u, 37.5f * u),
                        strokeWidth = 2.5f * u,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = emerald.copy(alpha = 0.28f),
                        start = Offset(6f * u, 39.5f * u),
                        end = Offset(40f * u, 39.5f * u),
                        strokeWidth = 1.8f * u,
                        cap = StrokeCap.Round,
                    )
                }
                MdiIcon("car", emerald, Modifier.size(26.dp).offset(y = 5.dp))
            }

            VehicleVisualState.DRIVING -> {
                // Sleek side-profile car gliding with animated speed lines
                val reducedEv = LocalReducedMotion.current
                val inf = if (reducedEv) null else rememberInfiniteTransition(label = "ev_drive")
                val streakState = inf?.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(850, easing = LinearEasing), RepeatMode.Restart),
                    label = "ev_streak",
                )
                val bounceState = inf?.animateFloat(
                    initialValue = -0.45f,
                    targetValue = 0.45f,
                    animationSpec = infiniteRepeatable(tween(420, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_bounce",
                )
                val accent = t.accent
                val bodyPath = remember { Path() }
                val cutoutsPath = remember { Path() }
                val silhouettePath = remember { Path() }
                val wheelOuterPath = remember { Path() }
                val wheelHubPath = remember { Path() }
                val tirePath = remember { Path() }
                Canvas(Modifier.size(48.dp)) {
                    val streak = streakState?.value ?: 0f
                    val bounce = bounceState?.value ?: 0f
                    val u = size.width / 48f
                    // Road baseline
                    drawLine(
                        color = accent.copy(alpha = 0.28f),
                        start = Offset(5f * u, 35.5f * u),
                        end = Offset(43f * u, 35.5f * u),
                        strokeWidth = 2.0f * u,
                        cap = StrokeCap.Round,
                    )
                    for ((rowY, len, phaseOff) in VEHICLE_DRIVE_STREAKS) {
                        val p = (streak + phaseOff) % 1f
                        val alpha = kotlin.math.sin(p * Math.PI).toFloat().coerceIn(0f, 1f) * 0.78f
                        val rightX = (13.8f - p * 4.5f) * u
                        val leftX = (rightX - len * u).coerceAtLeast(2.5f * u)
                        if (rightX > leftX) {
                            drawLine(
                                color = accent.copy(alpha = alpha),
                                start = Offset(leftX, rowY * u),
                                end = Offset(rightX, rowY * u),
                                strokeWidth = 2.0f * u,
                                cap = StrokeCap.Round,
                            )
                        }
                    }
                    // Side-profile EV silhouette with true vector window & wheel-arch cutouts
                    val dy = bounce * u
                    bodyPath.reset()
                    bodyPath.apply {
                        moveTo(15.5f * u, 30.5f * u + dy)
                        lineTo(14.6f * u, 26.6f * u + dy)
                        cubicTo(14.4f * u, 24.0f * u + dy, 15.2f * u, 22.2f * u + dy, 17.3f * u, 21.5f * u + dy)
                        cubicTo(19.5f * u, 17.5f * u + dy, 22.0f * u, 16.0f * u + dy, 26.5f * u, 16.0f * u + dy)
                        cubicTo(30.5f * u, 16.0f * u + dy, 33.2f * u, 18.0f * u + dy, 35.8f * u, 21.5f * u + dy)
                        cubicTo(39.8f * u, 22.0f * u + dy, 42.5f * u, 23.6f * u + dy, 43.0f * u, 26.8f * u + dy)
                        cubicTo(43.2f * u, 28.8f * u + dy, 42.2f * u, 30.5f * u + dy, 40.5f * u, 30.5f * u + dy)
                        close()
                    }
                    cutoutsPath.reset()
                    cutoutsPath.apply {
                        moveTo(20.0f * u, 21.6f * u + dy)
                        cubicTo(21.6f * u, 18.6f * u + dy, 23.4f * u, 17.8f * u + dy, 26.6f * u, 17.8f * u + dy)
                        cubicTo(29.8f * u, 17.8f * u + dy, 31.8f * u, 19.2f * u + dy, 33.4f * u, 21.6f * u + dy)
                        close()
                        addOval(Rect(Offset(21.5f * u, 30.6f * u), 4.6f * u))
                        addOval(Rect(Offset(36.2f * u, 30.6f * u), 4.6f * u))
                    }
                    silhouettePath.reset()
                    silhouettePath.op(bodyPath, cutoutsPath, PathOperation.Difference)
                    drawPath(silhouettePath, color = accent)

                    // Two solid tires with clean hub cutouts
                    for (cx in VEHICLE_WHEEL_XS) {
                        wheelOuterPath.reset()
                        wheelOuterPath.addOval(Rect(Offset(cx * u, 30.6f * u), 3.3f * u))
                        wheelHubPath.reset()
                        wheelHubPath.addOval(Rect(Offset(cx * u, 30.6f * u), 1.3f * u))
                        tirePath.reset()
                        tirePath.op(wheelOuterPath, wheelHubPath, PathOperation.Difference)
                        drawPath(tirePath, color = accent)
                    }
                }
            }

            VehicleVisualState.CHARGING -> {
                // Car with charging cord and pulsing lightning bolt
                val inf = if (LocalReducedMotion.current) null else rememberInfiniteTransition(label = "ev_charge")
                val pulseState = inf?.animateFloat(
                    initialValue = 0.93f,
                    targetValue = 1.09f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_bolt_pulse",
                )
                val glowAlphaState = inf?.animateFloat(
                    initialValue = 0.05f,
                    targetValue = 0.16f,
                    animationSpec = infiniteRepeatable(tween(1150, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                    label = "ev_glow",
                )
                val cordPath = remember { Path() }
                Canvas(Modifier.size(48.dp)) {
                    val u = size.width / 48f
                    drawCircle(
                        color = emerald.copy(alpha = glowAlphaState?.value ?: 0.10f),
                        radius = 16f * u,
                        center = Offset(34f * u, 15f * u),
                    )
                    cordPath.reset()
                    cordPath.moveTo(27.5f * u, 31.5f * u)
                    cordPath.cubicTo(34.5f * u, 31.5f * u, 37.5f * u, 28.5f * u, 36.5f * u, 23.5f * u)
                    drawPath(
                        cordPath,
                        color = emerald.copy(alpha = 0.65f),
                        style = Stroke(width = 2.4f * u, cap = StrokeCap.Round),
                    )
                }
                MdiIcon("car", emerald, Modifier.size(30.dp).offset(x = (-6).dp, y = 4.dp))
                MdiIcon(
                    "lightning-bolt",
                    emerald,
                    Modifier.size(22.dp).offset(x = 12.dp, y = (-10).dp).graphicsLayer {
                        val s = pulseState?.value ?: 1f
                        scaleX = s
                        scaleY = s
                    },
                )
            }

            VehicleVisualState.AWAY -> {
                // Parked away: car with location pin marker above
                MdiIcon("map-marker", t.accent, Modifier.size(16.dp).offset(y = (-11).dp))
                MdiIcon("car", t.inkMuted, Modifier.size(26.dp).offset(y = 6.dp))
            }
        }
    }
}

@Composable
internal fun MiniStat(icon: String, label: String, value: String, rotate: Float, modifier: Modifier) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(t.surface), contentAlignment = Alignment.Center) { MdiIcon(icon, t.ink, Modifier.size(20.dp).rotate(rotate)) }
        Spacer(Modifier.height(6.dp))
        Text(label, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private val VEHICLE_DRIVE_STREAKS = listOf(
    Triple(19.0f, 7.0f, 0.0f),
    Triple(23.5f, 9.0f, 0.33f),
    Triple(28.0f, 6.0f, 0.66f),
)

private val VEHICLE_WHEEL_XS = listOf(21.5f, 36.2f)
