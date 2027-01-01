package com.houseconsole.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/* ========================================================================== */
/* VEHICLE AUTO-DISCOVERY & STATE MODEL (100% generic across EV/car brands)   */
/* ========================================================================== */


@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleHeroCard(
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
    val pulseState: State<Float>? = inf?.animateFloat(0.35f, 0.95f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Reverse), label = "pulse")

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
    val stateLabel = when {
        v.isManualOnly && v.motionState == VehicleMotionState.PARKED_AWAY ->
            direction?.let { "PARKED · ${it.third} ${it.second}" } ?: "PARKED · PINNED"
        v.isManualOnly -> buildList {
            add(com.houseconsole.core.ha.CoreVehicleGarageAndReminders.powertrainLabel(v.garageMeta, v.isElectric, v.isHybrid))
            v.garageMeta?.licensePlate?.takeIf { it.isNotBlank() }?.let { add(it) } ?: add("GARAGE")
        }.joinToString(" · ")
        v.motionState == VehicleMotionState.DRIVING -> v.speedKmh?.let { "DRIVING · ${com.houseconsole.app.core.HouseUnits.formatSpeedKmh(it, unitPrefs.isImperialDistance)}" } ?: "DRIVING"
        v.motionState == VehicleMotionState.CHARGING -> v.chargePowerKw?.let { "CHARGING · ${"%.1f".format(Locale.US, it)} kW" } ?: "CHARGING"
        v.motionState == VehicleMotionState.PARKED_HOME -> "PARKED · HOME"
        v.motionState == VehicleMotionState.PARKED_AWAY -> direction?.let { "AWAY · ${it.third} ${it.second}" } ?: "PARKED · AWAY"
        else -> "ASLEEP"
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
            VehicleShowcaseStage(
                v = v,
                wide = wide,
                studioBg = studioBg,
                imageLoader = imageLoader,
                smoothedSpeedKmh = { smoothedSpeedKmh },
                suspensionSec = { suspensionSec },
                wheelAngleDeg = { wheelAngleDeg },
                roadPhase = { roadPhase },
                pulse = { pulseState?.value ?: 0.65f },
            )

            // Subtle charging glow layered over the studio floor when plugged in and charging
            if (v.motionState == VehicleMotionState.CHARGING) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .graphicsLayer { alpha = (pulseState?.value ?: 0.65f) / 0.95f }
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, emerald.copy(alpha = 0.18f)),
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
                            .graphicsLayer {
                                alpha = if (v.motionState == VehicleMotionState.CHARGING || v.motionState == VehicleMotionState.DRIVING) {
                                    pulseState?.value ?: 0.65f
                                } else 1f
                            }
                            .clip(CircleShape)
                            .background(stateAccent),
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
                        Box(
                            Modifier
                                .size(6.dp)
                                .graphicsLayer { alpha = pulseState?.value ?: 0.65f }
                                .clip(CircleShape)
                                .background(crimson),
                        )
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
                    val staleUnlocked = !isLocked && v.lockStateStale
                    val confirming = confirmAction == "unlock"
                    QuickCarActionPill(
                        icon = if (isLocked || staleUnlocked) "lock" else "lock-open-variant",
                        label = when {
                            confirming -> "Tap to unlock"
                            isLocked -> "Locked"
                            staleUnlocked -> "Lock (asleep)"
                            lock.available -> "Unlocked"
                            else -> "Lock"
                        },
                        active = !isLocked && lock.available && !staleUnlocked,
                        accent = if (confirming) amber else if (!isLocked && lock.available && !staleUnlocked) amber else t.accent,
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

