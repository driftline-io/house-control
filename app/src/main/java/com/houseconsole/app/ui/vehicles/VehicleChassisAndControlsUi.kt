package com.houseconsole.app.ui

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HouseUnits
import java.util.Locale
import kotlin.math.roundToInt
import androidx.core.net.toUri

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleChassisCard(
    v: VehicleSnapshot,
    imageLoader: (suspend (String) -> ByteArray)?,
    onCall: (String, String, String, Map<String, Any>) -> Unit,
) {
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    val amber = Color(0xFFDF840C)
    val topDownBmp = rememberArtwork(v.topDownImageUrl, imageLoader, maxDimPx = 1280)
    val studioBg = Color(0xFF101215)
    val onDarkStage = topDownBmp != null

    val pulseState: State<Float>? = if (v.isCharging && !LocalReducedMotion.current) {
        val inf = rememberInfiniteTransition(label = "chassis_pulse")
        inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse),
            label = "chassis_charge_pulse",
        )
    } else null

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

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(if (onDarkStage) studioBg else t.sunken)
                .border(1.dp, if (onDarkStage) Color.White.copy(alpha = 0.08f) else Color.Transparent, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = if (onDarkStage) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (onDarkStage) 52.dp else 38.dp), horizontalAlignment = Alignment.End) {
                TireBadge(v.tireFL, Alignment.End, onDark = onDarkStage)
                TireBadge(v.tireRL, Alignment.End, onDark = onDarkStage)
            }

            Box(
                modifier = Modifier.width(if (onDarkStage) 136.dp else 106.dp).height(if (onDarkStage) 200.dp else 152.dp),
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
                    Image(bitmap = topDownBmp, contentDescription = "${v.name} top-down view", contentScale = ContentScale.Fit, filterQuality = FilterQuality.High, modifier = Modifier.fillMaxSize())
                }

                Canvas(Modifier.fillMaxSize()) {
                    val w = size.width; val h = size.height
                    val left = w * if (topDownBmp != null) 0.24f else 0.22f
                    val right = w * if (topDownBmp != null) 0.76f else 0.78f
                    val top = h * if (topDownBmp != null) 0.11f else 0.06f
                    val bottom = h * if (topDownBmp != null) 0.89f else 0.94f
                    val cw = right - left; val ch = bottom - top

                    if (topDownBmp == null) {
                        val wheelW = 8.dp.toPx(); val wheelH = 22.dp.toPx()
                        val wheelColor = t.inkMuted.copy(alpha = 0.7f)
                        drawRoundRect(wheelColor, Offset(left - wheelW * 0.55f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(right - wheelW * 0.45f, top + ch * 0.14f), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(left - wheelW * 0.55f, bottom - ch * 0.14f - wheelH), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(wheelColor, Offset(right - wheelW * 0.45f, bottom - ch * 0.14f - wheelH), Size(wheelW, wheelH), CornerRadius(4f, 4f))
                        drawRoundRect(bodyFill, Offset(left, top), Size(cw, ch), CornerRadius(24.dp.toPx(), 24.dp.toPx()))
                        drawRoundRect(bodyStroke, Offset(left, top), Size(cw, ch), CornerRadius(24.dp.toPx(), 24.dp.toPx()), style = Stroke(1.6.dp.toPx()))
                        drawRoundRect(glassFill, Offset(left + 8.dp.toPx(), top + ch * 0.24f), Size(cw - 16.dp.toPx(), ch * 0.52f), CornerRadius(12.dp.toPx(), 12.dp.toPx()))
                    } else {
                        val tickColor = Color.White.copy(alpha = 0.20f)
                        val frontY = top + ch * 0.21f; val rearY = bottom - ch * 0.21f
                        drawLine(tickColor, Offset(2.dp.toPx(), frontY), Offset(left - 2.dp.toPx(), frontY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(right + 2.dp.toPx(), frontY), Offset(w - 2.dp.toPx(), frontY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(2.dp.toPx(), rearY), Offset(left - 2.dp.toPx(), rearY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(tickColor, Offset(right + 2.dp.toPx(), rearY), Offset(w - 2.dp.toPx(), rearY), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
                    }

                    if (frunkOpen) drawRoundRect(amber.copy(alpha = 0.40f), Offset(left + 5.dp.toPx(), top + 4.dp.toPx()), Size(cw - 10.dp.toPx(), ch * 0.18f), CornerRadius(14.dp.toPx(), 14.dp.toPx()))
                    if (trunkOpen) drawRoundRect(amber.copy(alpha = 0.40f), Offset(left + 5.dp.toPx(), bottom - ch * 0.18f - 4.dp.toPx()), Size(cw - 10.dp.toPx(), ch * 0.18f), CornerRadius(14.dp.toPx(), 14.dp.toPx()))
                    if (flDoorOpen) drawLine(amber, Offset(left - 2.dp.toPx(), top + ch * 0.28f), Offset(left - 11.dp.toPx(), top + ch * 0.44f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (frDoorOpen) drawLine(amber, Offset(right + 2.dp.toPx(), top + ch * 0.28f), Offset(right + 11.dp.toPx(), top + ch * 0.44f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (rlDoorOpen) drawLine(amber, Offset(left - 2.dp.toPx(), top + ch * 0.54f), Offset(left - 11.dp.toPx(), top + ch * 0.70f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
                    if (rrDoorOpen) drawLine(amber, Offset(right + 2.dp.toPx(), top + ch * 0.54f), Offset(right + 11.dp.toPx(), top + ch * 0.70f), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)

                    if (v.chargePortCover?.state == "open" || v.isCharging) {
                        val portCenter = Offset(left - 1.dp.toPx(), bottom - ch * 0.12f)
                        val portColor = if (v.isCharging) emerald else amber
                        if (v.isCharging) drawCircle(portColor.copy(alpha = 0.28f * (pulseState?.value ?: 0.72f)), 9.dp.toPx(), portCenter)
                        drawCircle(portColor, 4.5.dp.toPx(), portCenter)
                    }
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (onDarkStage) 52.dp else 38.dp), horizontalAlignment = Alignment.Start) {
                TireBadge(v.tireFR, Alignment.Start, onDark = onDarkStage)
                TireBadge(v.tireRR, Alignment.Start, onDark = onDarkStage)
            }
        }

        if (openClosures.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                openClosures.forEach { name ->
                    Box(Modifier.clip(RoundedCornerShape(50)).background(amber.copy(alpha = 0.16f)).border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("$name open", style = WcType.label.copy(fontSize = 10.sp), color = amber)
                    }
                }
            }
        }

        v.windowsCover?.let { win ->
            Spacer(Modifier.height(12.dp))
            val vented = win.state == "open"
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                        .background(if (vented) amber.copy(alpha = 0.18f) else t.sunken)
                        .border(1.dp, if (vented) amber.copy(alpha = 0.5f) else t.border, RoundedCornerShape(12.dp))
                        .clickable { onCall("cover", "open_cover", win.id, emptyMap()) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Vent Windows", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (vented) amber else t.ink)
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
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
internal fun TireBadge(reading: TireReading?, align: Alignment.Horizontal, onDark: Boolean = false) {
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
        Text(reading?.label ?: "—", style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp), color = labelColor, maxLines = 1, softWrap = false)
        Text(psi?.let { "${"%.1f".format(Locale.US, it)}" } ?: "—", style = WcType.headlineSm.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = if (psi == null) emptyColor else color, maxLines = 1, softWrap = false)
        Text(reading?.unit?.uppercase() ?: "PSI", style = WcType.label.copy(fontSize = 9.sp), color = labelColor, maxLines = 1, softWrap = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleLocationAndControlsCard(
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
    val compassAzimuth = rememberDeviceCompassAzimuth(latitude = carLat, longitude = carLon, enabled = !v.atHome && direction != null)
    val carArrowAngle = rememberContinuousAngle(CompassMath.relativeArrowAngle(direction?.first ?: 0.0, compassAzimuth?.toDouble()))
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

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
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
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink,
                )
                if (carLat != null && carLon != null) {
                    Text("${"%.4f".format(Locale.US, carLat)}, ${"%.4f".format(Locale.US, carLon)}", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
            }
            if (carLat != null && carLon != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable {
                            val uri = "geo:$carLat,$carLon?q=$carLat,$carLon(${Uri.encode(v.name)})".toUri()
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text("Maps", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                }
            }
        }

        val unitPrefs = LocalUnitPrefs.current
        val tripStats = buildList {
            v.speedKmh?.takeIf { it > 0.5 }?.let { add("Speed" to HouseUnits.formatSpeedKmh(it, unitPrefs.isImperialDistance)) }
            v.shiftState?.takeIf { it.isNotBlank() }?.let { add("Gear" to it.uppercase()) }
            v.destination?.takeIf { it.isNotBlank() }?.let { add("Destination" to it) }
            v.distanceToArrival?.takeIf { it > 0.1 }?.let {
                val remKm = HouseUnits.distanceToKm(it, v.rangeUnit, unitPrefs.isImperialDistance && v.rangeUnit.isBlank())
                add("Remaining" to HouseUnits.formatDistanceKm(remKm, unitPrefs.isImperialDistance, decimals = 1))
            }
            val homeZone = LocalHomeZone.current
            v.timeToArrivalIso?.let { formatIsoEta(it, homeZone)?.let { eta -> add("ETA" to eta) } }
            v.socAtArrival?.let { add("Arrival SoC" to "$it%") }
            v.odometer?.let {
                val odoKm = HouseUnits.distanceToKm(it, v.odometerUnit, unitPrefs.isImperialDistance && v.odometerUnit.isBlank())
                val disp = HouseUnits.kmToDisplay(odoKm, unitPrefs.isImperialDistance).roundToInt()
                add("Odometer" to "${"%,d".format(Locale.US, disp)} ${unitPrefs.distanceUnit}")
            }
            if (v.userPresent == true) add("Driver" to "Present")
        }
        if (tripStats.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            StatPillGrid(tripStats)
        }

        v.mediaPlayer?.takeIf { it.state == "playing" }?.let { mp ->
            val track = listOfNotNull(mp.str("media_title"), mp.str("media_artist")).joinToString(" · ")
            if (track.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon("music-note", t.accent, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(track, style = WcType.bodySm, color = t.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
        }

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
                        Modifier.clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .clickable { onCall("button", "press", btn.id, emptyMap()) }.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(icon, t.inkMuted, Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = t.ink)
                    }
                }
            }
        }

        v.updateEntity?.let { upd ->
            val curVer = upd.str("installed_version")
            val latestVer = upd.str("latest_version")
            val hasUpd = upd.on && latestVer != null && latestVer != curVer
            if (curVer != null || hasUpd) {
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .background(if (hasUpd) t.accent.copy(alpha = 0.14f) else t.sunken)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("update", if (hasUpd) t.accent else t.inkMuted, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (hasUpd) "Software update available" else "Software up to date", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(if (hasUpd) "$curVer → $latestVer" else (curVer ?: "—"), style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    if (hasUpd) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable { onCall("update", "install", upd.id, emptyMap()) }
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
