package com.houseconsole.app.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/* ========================================================================== */
/* VEHICLE AUTO-DISCOVERY & STATE MODEL (100% generic across EV/car brands)   */
/* ========================================================================== */


private val VEHICLE_ROAD_LANES = listOf(
    floatArrayOf(0.032f, 0.080f, 0.26f, 0.88f, 1.4f, 0.15f),
    floatArrayOf(0.076f, 0.115f, 0.31f, 1.00f, 2.2f, 0.28f),
    floatArrayOf(0.130f, 0.145f, 0.37f, 1.22f, 2.8f, 0.20f),
)

@Composable
internal fun VehicleShowcaseStage(
    v: VehicleSnapshot,
    wide: Boolean,
    studioBg: Color,
    imageLoader: (suspend (String) -> ByteArray)?,
    smoothedSpeedKmh: () -> Float,
    suspensionSec: () -> Float,
    wheelAngleDeg: () -> Float,
    roadPhase: () -> Float,
    pulse: () -> Float,
) {
    val groundClip = remember { Path() }
            Crossfade(
                targetState = v.activeImageUrl to v.motionState,
                animationSpec = tween(if (LocalMotionLevel.current == MotionLevel.STILL) 0 else 650),
                label = "car_render",
            ) { (url, mState) ->
                val bmp = rememberArtwork(url, imageLoader, maxDimPx = 2048)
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
                                        val spd = smoothedSpeedKmh()
                                        val susp = suspensionSec()
                                        val amp = (0.55f + (spd / 75f).coerceIn(0f, 0.65f)) * density
                                        val heave = (sin(susp * 7.2f) * 0.65f + sin(susp * 13.8f + 1.1f) * 0.35f) * amp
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
                                filterQuality = FilterQuality.High,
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
                                                    val fitH = bh * fitScale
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
                                                    val topEdge = (size.height - fitH) * 0.5f
                                                    if (topEdge > 2f && size.height > 0f) {
                                                        val fadeH = fitH * 0.14f
                                                        val t0 = (topEdge / size.height).coerceIn(0f, 0.45f)
                                                        val t1 = ((topEdge + fadeH) / size.height).coerceIn(t0 + 0.01f, 0.49f)
                                                        val t2 = ((topEdge + fitH - fadeH) / size.height).coerceIn(0.51f, 0.99f)
                                                        val t3 = ((topEdge + fitH) / size.height).coerceIn(t2 + 0.01f, 1f)
                                                        drawRect(
                                                            brush = Brush.verticalGradient(
                                                                colorStops = arrayOf(
                                                                    0f to Color.Transparent,
                                                                    t0 to Color.Transparent,
                                                                    t1 to Color.Black,
                                                                    t2 to Color.Black,
                                                                    t3 to Color.Transparent,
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
                                        val highSpeedBlur = ((smoothedSpeedKmh() - 50f) / 70f).coerceIn(0f, 0.30f)
                                        val curWheelDeg = wheelAngleDeg()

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
                                                    rotate(degrees = spinSign * (curWheelDeg - 6f), pivot = Offset.Zero)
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
                                                rotate(degrees = spinSign * curWheelDeg, pivot = Offset.Zero)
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

                                val speedNow = smoothedSpeedKmh()
                                val suspNow = suspensionSec()
                                val roadP = roadPhase()
                                val speedNorm = ((speedNow - 5f) / 80f).coerceIn(0.15f, 1f)
                                val slope = if (abs(ux) > 0.05f) uy / ux else 0f
                                val clipMargin = 2.dp.toPx()
                                val leftClipY = (anchor.y + slope * (0f - anchor.x) + clipMargin).coerceIn(h * 0.55f, h)
                                val rightClipY = (anchor.y + slope * (w - anchor.x) + clipMargin).coerceIn(h * 0.55f, h)
                                groundClip.reset()
                                groundClip.apply {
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
                                    val hlPulse = 0.84f + 0.16f * sin(suspNow * 9.5f)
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
                                    for (lane in VEHICLE_ROAD_LANES) {
                                        val yOff = h * lane[0]
                                        val dashLen = w * lane[1] * (0.85f + 0.35f * speedNorm)
                                        val spacing = w * lane[2]
                                        val phase = (roadP * lane[3]) % 1f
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
                                        val frac = ((roadP * (0.95f + (i % 3) * 0.22f) + i * 0.137f) % 1.4f) - 0.2f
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
                        drivePhase = wheelAngleDeg() / 360f,
                        roadPhase = roadPhase(),
                        pulse = pulse(),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
}
