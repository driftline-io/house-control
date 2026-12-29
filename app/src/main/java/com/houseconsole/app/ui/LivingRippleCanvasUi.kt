package com.houseconsole.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.FloorplanLayoutEngine
import com.houseconsole.app.core.TactileAudioEngine
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreTactileAndSpatialPhysics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class FloorplanInteractionMode(val label: String) {
    EXPLORE("Explore"),
    PAINT_LIGHTS("Paint Lights"),
    DRAG_AUDIO("Drag Audio"),
    DOMINO_WAVE("Domino Wave"),
}

enum class PaintLightBrush(val label: String, val turnOn: Boolean, val brightnessPct: Int, val kelvin: Int) {
    WARM("Warm 55%", true, 55, 2700),
    BRIGHT("Bright 90%", true, 90, 4000),
    OFF("Lights Off", false, 0, 2700),
}

@Composable
fun LivingRippleModeBar(
    mode: FloorplanInteractionMode,
    brush: PaintLightBrush,
    hasAudioDrag: Boolean,
    hasLightPaint: Boolean,
    onSelectMode: (FloorplanInteractionMode) -> Unit,
    onSelectBrush: (PaintLightBrush) -> Unit,
) {
    val t = LocalWc.current
    val modes = FloorplanInteractionMode.entries.filter {
        when (it) {
            FloorplanInteractionMode.EXPLORE -> true
            FloorplanInteractionMode.PAINT_LIGHTS, FloorplanInteractionMode.DOMINO_WAVE -> hasLightPaint
            FloorplanInteractionMode.DRAG_AUDIO -> hasAudioDrag
        }
    }
    if (modes.size <= 1) return
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEach { m ->
            val sel = m == mode
            val col = when (m) {
                FloorplanInteractionMode.PAINT_LIGHTS -> WcTokens.Amber
                FloorplanInteractionMode.DRAG_AUDIO -> Color(0xFF8B5CF6)
                FloorplanInteractionMode.DOMINO_WAVE -> t.accent2
                FloorplanInteractionMode.EXPLORE -> t.accent
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (sel) col.copy(alpha = 0.18f) else t.sunken)
                    .border(1.dp, if (sel) col else t.border, RoundedCornerShape(50))
                    .clickable { onSelectMode(m) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (sel) Box(Modifier.size(6.dp).clip(CircleShape).background(col))
                Text(m.label, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) col else t.inkMuted, maxLines = 1)
            }
        }
        if (mode == FloorplanInteractionMode.PAINT_LIGHTS || mode == FloorplanInteractionMode.DOMINO_WAVE) {
            PaintLightBrush.entries.forEach { b ->
                val bSel = b == brush
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (bSel) t.accent else t.surface)
                        .border(1.dp, if (bSel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable { onSelectBrush(b) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(b.label, style = WcType.label.copy(fontSize = 10.sp), color = if (bSel) t.onAccent else t.inkMuted, maxLines = 1)
                }
            }
        }
    }
}

/**
 * Interactive overlay atop a 2D floorplan blueprint for:
 * - **Paint Lights**: stroke across rooms to paint Warm / Bright / Off lighting
 * - **Domino Wave**: tap any room to cascade light updates outward (`delay = dist_m * 140ms`)
 * - **Drag Audio**: draw an elastic violet tether across walls from a playing room to another room
 */
@Composable
fun LivingRippleFloorInteractionOverlay(
    mode: FloorplanInteractionMode,
    brush: PaintLightBrush,
    floor: FloorplanLayoutEngine.FloorLayout,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    onPaintRoomLights: ((areaId: String, lightIds: List<String>, turnOn: Boolean, brightnessPct: Int, kelvin: Int) -> Unit)?,
    onThrowAudio: ((srcEntityId: String, dstEntityId: String, dstAreaName: String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    if (mode == FloorplanInteractionMode.EXPLORE) return
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val tactile = LocalTactilePrefs.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val scope = rememberCoroutineScope()

    val lightsByArea = remember(entities, areaOf) {
        areaOf.entries
            .filter { (eid, _) -> val e = entities[eid]; e != null && e.domain == "light" && e.available }
            .groupBy({ it.value }, { it.key })
    }
    val speakersByArea = remember(entities, areaOf) {
        areaOf.entries
            .filter { (eid, _) -> val e = entities[eid]; e != null && e.domain == "media_player" && e.available }
            .groupBy({ it.value }, { it.key })
    }

    var strokePoints by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var touchedAreas by remember { mutableStateOf<Set<String>>(emptySet()) }
    var audioSrc by remember { mutableStateOf<Pair<String, Offset>?>(null) } // entityId to start point
    var audioCur by remember { mutableStateOf<Offset?>(null) }
    var rippleOrigin by remember { mutableStateOf<Offset?>(null) }
    val rippleProg = remember { Animatable(0f) }

    LaunchedEffect(rippleOrigin, isStill) {
        val origin = rippleOrigin ?: return@LaunchedEffect
        if (isStill) {
            rippleProg.snapTo(0.45f)
            delay(500L)
            rippleOrigin = null
            rippleProg.snapTo(0f)
        } else {
            rippleProg.snapTo(0f)
            rippleProg.animateTo(1f, tween(durationMillis = 1_100, easing = Motion.EaseOut))
            if (rippleOrigin == origin) {
                rippleOrigin = null
                rippleProg.snapTo(0f)
            }
        }
    }

    fun hitRoom(pos: Offset, w: Int, h: Int): FloorplanLayoutEngine.RoomBlock? {
        if (w <= 0 || h <= 0) return null
        val nx = pos.x / w.toFloat()
        val ny = pos.y / h.toFloat()
        return floor.blocks.firstOrNull { nx in it.x..(it.x + it.w) && ny in it.y..(it.y + it.h) }
    }

    Box(
        modifier
            .fillMaxSize()
            .pointerInput(mode, brush, floor, lightsByArea, speakersByArea, isStill) {
                when (mode) {
                    FloorplanInteractionMode.PAINT_LIGHTS -> {
                        detectDragGestures(
                            onDragStart = { start ->
                                strokePoints = listOf(start)
                                touchedAreas = emptySet()
                                hitRoom(start, size.width, size.height)?.let { room ->
                                    val ids = lightsByArea[room.areaId].orEmpty()
                                    if (ids.isNotEmpty() && room.areaId !in touchedAreas) {
                                        touchedAreas = touchedAreas + room.areaId
                                        TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                                        onPaintRoomLights?.invoke(room.areaId, ids, brush.turnOn, brush.brightnessPct, brush.kelvin)
                                    }
                                }
                            },
                            onDragEnd = { strokePoints = emptyList(); touchedAreas = emptySet() },
                            onDragCancel = { strokePoints = emptyList(); touchedAreas = emptySet() },
                            onDrag = { change, _ ->
                                change.consume()
                                val pos = change.position
                                strokePoints = (strokePoints + pos).takeLast(64)
                                hitRoom(pos, size.width, size.height)?.let { room ->
                                    if (room.areaId !in touchedAreas) {
                                        val ids = lightsByArea[room.areaId].orEmpty()
                                        if (ids.isNotEmpty()) {
                                            touchedAreas = touchedAreas + room.areaId
                                            TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                                            onPaintRoomLights?.invoke(room.areaId, ids, brush.turnOn, brush.brightnessPct, brush.kelvin)
                                        }
                                    }
                                }
                            },
                        )
                    }
                    FloorplanInteractionMode.DOMINO_WAVE -> {
                        detectTapGestures { pos ->
                            if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                            rippleOrigin = pos
                            val ox = pos.x / size.width.toFloat()
                            val oy = pos.y / size.height.toFloat()
                            val nodes = floor.blocks.map { b ->
                                CoreTactileAndSpatialPhysics.DominoLightWavePlanner.RoomNode(
                                    areaId = b.areaId,
                                    centerX = b.x + b.w / 2f,
                                    centerY = b.y + b.h / 2f,
                                    lightEntityIds = lightsByArea[b.areaId].orEmpty(),
                                )
                            }
                            val steps = CoreTactileAndSpatialPhysics.DominoLightWavePlanner.planDominoWave(
                                originX = ox,
                                originY = oy,
                                rooms = nodes,
                                isStill = isStill,
                            )
                            TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                            scope.launch {
                                var prevDelay = 0L
                                steps.forEach { step ->
                                    val wait = (step.delayMs - prevDelay).coerceAtLeast(0L)
                                    if (wait > 0L) delay(wait)
                                    prevDelay = step.delayMs
                                    onPaintRoomLights?.invoke(step.areaId, step.entityIds, brush.turnOn, brush.brightnessPct, brush.kelvin)
                                }
                            }
                        }
                    }
                    FloorplanInteractionMode.DRAG_AUDIO -> {
                        detectDragGestures(
                            onDragStart = { start ->
                                val room = hitRoom(start, size.width, size.height) ?: return@detectDragGestures
                                val spk = speakersByArea[room.areaId].orEmpty()
                                    .maxByOrNull { if (entities[it]?.state == "playing") 2 else 1 }
                                if (spk != null) {
                                    audioSrc = spk to start
                                    audioCur = start
                                    TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                                }
                            },
                            onDragEnd = {
                                val src = audioSrc
                                val dstPos = audioCur
                                audioSrc = null
                                audioCur = null
                                if (src != null && dstPos != null) {
                                    val dstRoom = hitRoom(dstPos, size.width, size.height)
                                    val dstSpk = dstRoom?.let { speakersByArea[it.areaId]?.firstOrNull { id -> id != src.first } }
                                    if (dstRoom != null && dstSpk != null) {
                                        TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                                        onThrowAudio?.invoke(src.first, dstSpk, dstRoom.name)
                                    }
                                }
                            },
                            onDragCancel = { audioSrc = null; audioCur = null },
                            onDrag = { change, _ ->
                                change.consume()
                                audioCur = change.position
                            },
                        )
                    }
                    FloorplanInteractionMode.EXPLORE -> Unit
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (strokePoints.size >= 2) {
                val trail = Path().apply {
                    moveTo(strokePoints.first().x, strokePoints.first().y)
                    for (i in 1 until strokePoints.size) lineTo(strokePoints[i].x, strokePoints[i].y)
                }
                val col = if (brush.turnOn) WcTokens.Amber else Color(0xFF64748B)
                drawPath(trail, col.copy(alpha = 0.55f), style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round))
            }
            rippleOrigin?.let { origin ->
                val p = rippleProg.value
                val maxR = size.maxDimension * 0.9f
                val col = if (brush.turnOn) WcTokens.Amber else Color(0xFF64748B)
                drawCircle(col.copy(alpha = (1f - p) * 0.45f), radius = 16.dp.toPx() + p * maxR, center = origin, style = Stroke(width = 3.dp.toPx()))
                drawCircle(col.copy(alpha = (1f - p) * 0.25f), radius = 8.dp.toPx() + p * maxR * 0.65f, center = origin, style = Stroke(width = 2.dp.toPx()))
            }
            val src = audioSrc
            val cur = audioCur
            if (src != null && cur != null) {
                drawLine(Color(0xFF8B5CF6), src.second, cur, strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(Color(0xFF8B5CF6).copy(alpha = 0.28f), radius = 18.dp.toPx(), center = src.second)
                drawCircle(Color(0xFF8B5CF6), radius = 10.dp.toPx(), center = cur)
            }
        }
    }
}
