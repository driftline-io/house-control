package com.houseconsole.app.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import androidx.core.graphics.get
import androidx.core.graphics.createBitmap

/**
 * Normalized wheel geometry in source bitmap space (`0f..1f`), separating:
 * - Outer tyre ellipse `(cx, cy, rx, ry)` used for road contact-patch anchoring, and
 * - High-resolution fitted alloy rim ellipse `(rimCx, rimCy, rimRx, rimRy)` used for
 *   zero-wobble perspective rotation around the true axle hub.
 *
 * In 3/4 vehicle views, the outer tyre cylinder projects wider toward the nose due to
 * visible tread depth, while the flat alloy rim face sits shifted toward the rear and
 * slightly lower inside the tyre. Keeping both ellipses distinct prevents eccentric
 * hub wobble and tyre-sidewall crescents during 360-degree rotation.
 */
internal data class DetectedWheelSpec(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
    val rimScale: Float = 0.74f,
    val rimCx: Float = cx,
    val rimCy: Float = cy,
    val rimRx: Float = rx * rimScale,
    val rimRy: Float = ry * rimScale,
    val shadeSlopeX: Float = 0f,
    val shadeSlopeY: Float = 0f,
    val backingColorArgb: Int = 0xFF0C0E14.toInt(),
    val rimBitmap: ImageBitmap? = null,
)

/**
 * Detected two-wheel driving rig in normalized bitmap space.
 * [frontWheel] is the larger/closer wheel; [rearWheel] is the smaller/farther wheel.
 * [facingLeft] is true when the car's nose points left (wheels spin counter-clockwise,
 * road rushes left-to-right along the contact-patch vector).
 */
internal data class VehicleDrivingRig(
    val bmpWidth: Int,
    val bmpHeight: Int,
    val frontWheel: DetectedWheelSpec,
    val rearWheel: DetectedWheelSpec,
    val facingLeft: Boolean,
)

/** Projected ellipse in view pixel coordinates after applying `ContentScale.Crop` or `ContentScale.Fit`. */
internal data class CropEllipse(
    val cx: Float,
    val cy: Float,
    val rx: Float,
    val ry: Float,
)

/**
 * Maps a normalized bitmap ellipse `(nx, ny, nrx, nry)` through Compose's exact
 * `ContentScale.Crop` (`useFit = false`) or `ContentScale.Fit` (`useFit = true`)
 * center transform into view pixel coordinates.
 */
internal fun mapBitmapNormToCropView(
    nx: Float,
    ny: Float,
    nrx: Float,
    nry: Float,
    bmpW: Float,
    bmpH: Float,
    viewW: Float,
    viewH: Float,
    useFit: Boolean = false,
): CropEllipse {
    if (bmpW <= 0f || bmpH <= 0f || viewW <= 0f || viewH <= 0f) {
        return CropEllipse(0f, 0f, 0f, 0f)
    }
    val scale = if (useFit) min(viewW / bmpW, viewH / bmpH) else max(viewW / bmpW, viewH / bmpH)
    val offX = (viewW - bmpW * scale) * 0.5f
    val offY = (viewH - bmpH * scale) * 0.5f
    return CropEllipse(
        cx = nx * bmpW * scale + offX,
        cy = ny * bmpH * scale + offY,
        rx = nrx * bmpW * scale,
        ry = nry * bmpH * scale,
    )
}

/**
 * Smooth sub-Nyquist visual angular velocity (revolutions per second) so multi-spoke wheels
 * always visibly roll forward cleanly at 60Hz without wagon-wheel strobing or aliasing.
 */
internal fun visualWheelRevPerSec(speedKmh: Float): Float {
    val spd = speedKmh.coerceIn(0f, 160f)
    if (spd < 0.5f) return 0f
    return 0.58f + 2.25f * (1f - exp(-spd / 42f))
}

/**
 * Road marking scroll rate (cycles per second) scaling smoothly with live vehicle speed.
 */
internal fun visualRoadCyclesPerSec(speedKmh: Float): Float {
    val spd = speedKmh.coerceIn(0f, 160f)
    if (spd < 0.5f) return 0f
    return 0.36f + (spd / 30f).coerceIn(0f, 3.8f)
}

/**
 * Applies a strictly circular radial smoothstep alpha mask directly to an ARGB `size × size`
 * pixel buffer. Every pixel outside the inscribed circle (`d >= 1f`, including all 4 corners)
 * is zeroed to `0x00000000` so rotating sprites can never exhibit square corner artifacts.
 */
internal fun applyCircularFeatherMask(
    pixels: IntArray,
    size: Int,
    innerFrac: Float = 0.84f,
) {
    if (size <= 0 || pixels.size < size * size) return
    val half = (size - 1) * 0.5f
    val invR = if (half > 0f) 1f / half else 1f
    val clampedInner = innerFrac.coerceIn(0.1f, 0.95f)
    val featherSpan = (1f - clampedInner).coerceAtLeast(0.05f)
    for (y in 0 until size) {
        val ny = (y - half) * invR
        val rowOff = y * size
        for (x in 0 until size) {
            val nx = (x - half) * invR
            val d = hypot(nx, ny)
            val idx = rowOff + x
            if (d >= 1f) {
                pixels[idx] = 0
            } else if (d > clampedInner) {
                val t = (d - clampedInner) / featherSpan
                val s = 1f - t
                val mask = s * s * (3f - 2f * s)
                val c = pixels[idx]
                val origA = (c ushr 24) and 0xFF
                val newA = (origA * mask).roundToInt().coerceIn(0, 255)
                pixels[idx] = (newA shl 24) or (c and 0x00FFFFFF)
            }
        }
    }
}

/**
 * Deterministic 3×3 stratified area-averaging (box-filter) downsampler from raw ARGB pixels
 * into a `(sw × sh)` luminance grid (`0f..255f`). Avoids Android Skia's 2×2 point-sampled
 * `createScaledBitmap` aliasing on thin bumpers and bright wheel-spoke glints.
 */
internal fun downsampleArgbToLuma(
    pixels: IntArray,
    ow: Int,
    oh: Int,
    sw: Int,
    sh: Int,
): FloatArray {
    val luma = FloatArray(sw * sh)
    val cellW = ow.toFloat() / sw
    val cellH = oh.toFloat() / sh
    val offsets = floatArrayOf(0.2f, 0.5f, 0.8f)
    val ys = IntArray(3)
    val xs = IntArray(3)
    for (y in 0 until sh) {
        val y0 = y * cellH
        for (k in 0..2) ys[k] = (y0 + cellH * offsets[k]).toInt().coerceIn(0, oh - 1)
        val outRow = y * sw
        for (x in 0 until sw) {
            val x0 = x * cellW
            for (k in 0..2) xs[k] = (x0 + cellW * offsets[k]).toInt().coerceIn(0, ow - 1)
            var sum = 0f
            for (ky in 0..2) {
                val srcRow = ys[ky] * ow
                for (kx in 0..2) {
                    val c = pixels[srcRow + xs[kx]]
                    val a = (c ushr 24) and 0xFF
                    sum += if (a < 60) {
                        255f
                    } else {
                        val r = (c ushr 16) and 0xFF
                        val g = (c ushr 8) and 0xFF
                        val b = c and 0xFF
                        0.299f * r + 0.587f * g + 0.114f * b
                    }
                }
            }
            luma[outRow + x] = sum / 9f
        }
    }
    return luma
}

/**
 * Samples a 5-stop vertical gradient from the left & right edges of [bitmap] so wide tablet
 * stages using `ContentScale.Fit` blend seamlessly into the studio backdrop with no hard seams.
 */
internal fun sampleVehicleBackdropGradient(bitmap: Bitmap): List<Color> {
    val w = bitmap.width
    val h = bitmap.height
    if (w < 8 || h < 8) return listOf(Color(0xFF0E1117), Color(0xFF141820), Color(0xFF232730))
    val fracs = floatArrayOf(0.04f, 0.28f, 0.54f, 0.78f, 0.96f)
    val leftXs = intArrayOf(2, min(4, w - 1))
    val rightXs = intArrayOf(max(0, w - 5), max(0, w - 3))
    return fracs.map { f ->
        val y = (f * (h - 1)).roundToInt().coerceIn(0, h - 1)
        var rSum = 0
        var gSum = 0
        var bSum = 0
        var cnt = 0
        for (x in leftXs) {
            val p = bitmap[x, y]
            rSum += AndroidColor.red(p); gSum += AndroidColor.green(p); bSum += AndroidColor.blue(p)
            cnt++
        }
        for (x in rightXs) {
            val p = bitmap[x, y]
            rSum += AndroidColor.red(p); gSum += AndroidColor.green(p); bSum += AndroidColor.blue(p)
            cnt++
        }
        Color(
            red = (rSum / cnt).coerceIn(0, 255),
            green = (gSum / cnt).coerceIn(0, 255),
            blue = (bSum / cnt).coerceIn(0, 255),
        )
    }
}

/**
 * Refines and strictly validates a coarse wheel candidate by ray-casting to the surrounding
 * fender arch (left, top, right) and locating the lowest dark-rubber-to-road contact patch.
 * Returns `null` if the candidate is an open under-bumper or road shadow lacking solid
 * fender walls or a valid dark tyre ring.
 */
private fun refineWheelByArchAndGround(
    luma: FloatArray,
    sw: Int,
    sh: Int,
    cx0: Float,
    cy0: Float,
    rx0: Float,
    ry0: Float,
): DetectedWheelSpec? {
    fun at(x: Int, y: Int): Float = luma[y.coerceIn(0, sh - 1) * sw + x.coerceIn(0, sw - 1)]
    fun atf(x: Float, y: Float): Float = at(x.roundToInt(), y.roundToInt())

    val cx = cx0 * sw
    val cy = cy0 * sh
    val rx = rx0 * sw
    val ry = ry0 * sh

    val interior = FloatArray(12) { k ->
        val a = k * (Math.PI * 2.0 / 12.0)
        atf(cx + cos(a).toFloat() * rx * 0.72f, cy + sin(a).toFloat() * ry * 0.72f)
    }.apply { sort() }
    val darkBase = interior[interior.size / 3]
    val paintThresh = (darkBase + 50f).coerceIn(65f, 135f)

    // Start scanning past center spokes (minDist) so metallic glints never look like fender walls,
    // while still hitting thin rear/front bumper edges cleanly.
    fun castEdge(sx: Float, sy: Float, dx: Float, dy: Float, minDist: Float, maxDist: Float): Pair<Float, Boolean> {
        val startStep = max(5, (minDist * 2f).roundToInt())
        val maxSteps = max(startStep + 1, (maxDist * 2f).roundToInt())
        for (step in startStep..maxSteps) {
            val d = step * 0.5f
            val x = sx + dx * d
            val y = sy + dy * d
            if (x < 1f || x >= sw - 1f || y < 1f || y >= sh - 1f) return d to false
            if (atf(x, y) >= paintThresh) return d to true
        }
        return maxDist to false
    }

    // 1. Horizontal wheel-well walls (MUST hit solid car body on BOTH left & right)
    val maxH = rx * 1.9f
    val (dL1, hitL1) = castEdge(cx, cy - ry * 0.14f, -1f, 0f, rx * 0.60f, maxH)
    val (dR1, hitR1) = castEdge(cx, cy - ry * 0.14f, 1f, 0f, rx * 0.60f, maxH)
    if (!hitL1 || !hitR1) return null
    var newCx = cx + (dR1 - dL1) * 0.5f
    val archRx = (dL1 + dR1) * 0.5f
    if (archRx < 4f) return null

    // 2. Top fender arch boundary (at least 2 of 3 upward rays must hit solid paint)
    val topAngles = floatArrayOf(-100f, -90f, -80f)
    val topYs = ArrayList<Float>(3)
    for (deg in topAngles) {
        val rad = Math.toRadians(deg.toDouble())
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()
        val (d, hit) = castEdge(newCx, cy, dx, dy, ry * 0.55f, ry * 1.95f)
        if (hit) topYs.add(cy + dy * d)
    }
    if (topYs.size < 2) return null
    topYs.sort()
    val yTopArch = topYs[topYs.size / 2]

    // 3. Bottom tyre contact patch: locate the LOWEST dark-rubber row in the expected lower band
    //    that transitions immediately into >= 2 uniform lighter road rows (immune to bright spokes!).
    val bandHw = max(2, (archRx * 0.58f).roundToInt())
    val cxInt = newCx.roundToInt()
    val minYBot = (yTopArch + archRx * 1.90f).roundToInt().coerceAtLeast(1)
    val maxYBot = (yTopArch + archRx * 3.65f).roundToInt().coerceAtMost(sh - 3)

    fun rowMinMax(y: Int): Pair<Float, Float> {
        val yy = y.coerceIn(0, sh - 1)
        var mn = 255f
        var mx = 0f
        for (x in (cxInt - bandHw)..(cxInt + bandHw)) {
            val v = at(x, yy)
            if (v < mn) mn = v
            if (v > mx) mx = v
        }
        return mn to mx
    }

    var darkMin = darkBase
    val probeStart = (yTopArch + archRx * 1.30f).roundToInt().coerceIn(0, sh - 1)
    val probeEnd = maxYBot.coerceIn(probeStart, sh - 1)
    for (y in probeStart..probeEnd) {
        val (rm, _) = rowMinMax(y)
        if (rm < darkMin) darkMin = rm
    }
    val tyreDarkCap = max(22f, darkMin + 16f)

    var yBot = (yTopArch + archRx * 2.65f).coerceAtMost(sh - 1f)
    if (maxYBot >= minYBot) {
        for (y in minYBot..maxYBot) {
            val (mn0, _) = rowMinMax(y)
            if (mn0 <= tyreDarkCap) {
                for (skip in 1..2) {
                    if (y + skip + 1 >= sh) continue
                    val (mn1, mx1) = rowMinMax(y + skip)
                    val (mn2, mx2) = rowMinMax(y + skip + 1)
                    if (mn1 >= mn0 + 11f && mn2 >= mn0 + 11f && (mx1 - mn1) <= 24f && (mx2 - mn2) <= 24f) {
                        yBot = y + (skip - 1) * 0.5f
                        break
                    }
                }
            }
        }
    }

    val wheelH = max(archRx * 1.9f, yBot - yTopArch)
    val gapY = (yTopArch + 1.5f).roundToInt().coerceIn(0, sh - 1)
    val gapHw = max(1, bandHw / 2)
    var gapSum = 0f
    var gapCnt = 0
    for (x in (cxInt - gapHw)..(cxInt + gapHw)) {
        gapSum += at(x, gapY)
        gapCnt++
    }
    val topInset = wheelH * if (gapCnt > 0 && (gapSum / gapCnt) < 25f) 0.10f else 0.04f
    val yTopTyre = yTopArch + topInset
    val newCy = (yTopTyre + yBot) * 0.5f
    var newRy = ((yBot - yTopTyre) * 0.5f).coerceAtLeast(5f)

    // 4. Re-center horizontally at the refined equator (only if both sides hit solid walls cleanly)
    val eqY = newCy - newRy * 0.16f
    val (dL2, hitL2) = castEdge(newCx, eqY, -1f, 0f, archRx * 0.65f, archRx * 1.50f)
    val (dR2, hitR2) = castEdge(newCx, eqY, 1f, 0f, archRx * 0.65f, archRx * 1.50f)
    val newRx = if (hitL2 && hitR2) {
        newCx += (dR2 - dL2) * 0.5f
        ((dL2 + dR2) * 0.5f * 0.94f).coerceAtLeast(4f)
    } else {
        (archRx * 0.94f).coerceAtLeast(4f)
    }

    newRy = newRy.coerceIn(newRx / 1.02f, newRx / 0.58f)

    // 5. Strict post-refinement validation: must sit strictly inside frame with a dark rubber tyre ring
    val ncx = newCx / sw
    val ncy = newCy / sh
    val nrx = newRx / sw
    val nry = newRy / sh
    if (ncy + nry > 0.97f || ncy - nry < 0.25f || ncx - nrx < 0.04f || ncx + nrx > 0.96f) return null

    var tyreSum = 0f
    var tyreMax = 0f
    for (k in 0 until 12) {
        val a = k * (Math.PI * 2.0 / 12.0)
        val v = atf(newCx + cos(a).toFloat() * newRx * 0.84f, newCy + sin(a).toFloat() * newRy * 0.84f)
        tyreSum += v
        if (v > tyreMax) tyreMax = v
    }
    if (tyreSum / 12f > 52f || tyreMax > 102f) return null

    return DetectedWheelSpec(cx = ncx, cy = ncy, rx = nrx, ry = nry)
}

/** Pure Kotlin wheel pair detector operating on a grayscale luminance grid (`0f..255f`). */
internal fun detectWheelPairFromLuma(
    luma: FloatArray,
    sw: Int,
    sh: Int,
): Pair<DetectedWheelSpec, DetectedWheelSpec>? {
    if (sw < 32 || sh < 20 || luma.size < sw * sh) return null

    fun at(x: Int, y: Int): Float = luma[y.coerceIn(0, sh - 1) * sw + x.coerceIn(0, sw - 1)]

    data class Cand(
        val score: Float,
        val cx: Float,
        val cy: Float,
        val rx: Float,
        val ry: Float,
    )

    val cos12 = FloatArray(12) { cos(it * Math.PI * 2.0 / 12.0).toFloat() }
    val sin12 = FloatArray(12) { sin(it * Math.PI * 2.0 / 12.0).toFloat() }
    val archAngles = floatArrayOf(-165f, -142f, -118f, -90f, -62f, -38f, -15f)
    val cosArch = FloatArray(archAngles.size) { cos(Math.toRadians(archAngles[it].toDouble())).toFloat() }
    val sinArch = FloatArray(archAngles.size) { sin(Math.toRadians(archAngles[it].toDouble())).toFloat() }
    val aspects = floatArrayOf(0.64f, 0.76f, 0.88f)

    val minCy = (sh * 0.48f).toInt()
    val maxCy = (sh * 0.82f).toInt()
    val minCx = (sw * 0.14f).toInt()
    val maxCx = (sw * 0.92f).toInt()
    val minRy = max(7, (sh * 0.09f).toInt())
    val maxRy = max(minRy + 2, (sh * 0.175f).toInt())

    val cands = ArrayList<Cand>(256)
    val rimSamples = FloatArray(12)
    val archVals = FloatArray(archAngles.size)

    var cy = minCy
    while (cy < maxCy) {
        var cx = minCx
        while (cx < maxCx) {
            if (at(cx, cy) <= 115f) {
                var ry = minRy
                while (ry <= maxRy) {
                    for (aspect in aspects) {
                        val rx = max(5, (ry * aspect).roundToInt())
                        if (cx - rx - 3 < 0 || cx + rx + 3 >= sw || cy - ry - 4 < 0 || cy + ry + 3 >= sh) continue

                        // 1. Outer tyre rubber ring (r = 0.85): consistently dark rubber all around
                        var tyreSum = 0f
                        var tyreMax = 0f
                        for (k in 0 until 12) {
                            val v = at((cx + cos12[k] * rx * 0.85f).roundToInt(), (cy + sin12[k] * ry * 0.85f).roundToInt())
                            tyreSum += v
                            if (v > tyreMax) tyreMax = v
                        }
                        val tyreMean = tyreSum / 12f
                        if (tyreMean > 48f || tyreMax > 88f) continue

                        // 2. Inner alloy/turbine rim (r = 0.48): metallic spoke texture
                        var rimSum = 0f
                        var rimMax = 0f
                        for (k in 0 until 12) {
                            val v = at((cx + cos12[k] * rx * 0.48f).roundToInt(), (cy + sin12[k] * ry * 0.48f).roundToInt())
                            rimSamples[k] = v
                            rimSum += v
                            if (v > rimMax) rimMax = v
                        }
                        if (rimMax > 155f) continue
                        val rimMean = rimSum / 12f
                        var rimVarSum = 0f
                        for (k in 0 until 12) rimVarSum += abs(rimSamples[k] - rimMean)
                        val rimVar = rimVarSum / 12f
                        val rimPop = max(0f, rimMean - tyreMean)

                        // 3. Fender arch contrast on all 3 sides (including tight r = 1.14 for thin rear bumpers)
                        var archSum = 0f
                        for (k in archAngles.indices) {
                            val v1 = at((cx + cosArch[k] * rx * 1.14f).roundToInt(), (cy + sinArch[k] * ry * 1.14f).roundToInt())
                            val v2 = at((cx + cosArch[k] * rx * 1.28f).roundToInt(), (cy + sinArch[k] * ry * 1.28f).roundToInt())
                            val v3 = at((cx + cosArch[k] * rx * 1.44f).roundToInt(), (cy + sinArch[k] * ry * 1.44f).roundToInt())
                            val mv = max(v1, max(v2, v3))
                            archVals[k] = mv
                            archSum += mv
                        }
                        val leftArch = max(archVals[0], archVals[1])
                        val topArch = max(archVals[2], max(archVals[3], archVals[4]))
                        val rightArch = max(archVals[5], archVals[6])
                        if (leftArch - tyreMean < 28f || topArch - tyreMean < 28f || rightArch - tyreMean < 28f) continue

                        // Reject dark windows/mirrors floating above bright car body
                        if (at(cx, (cy + ry * 1.25f).roundToInt().coerceAtMost(sh - 1)) > 130f) continue

                        val archContrast = (archSum / archAngles.size) - tyreMean
                        if (archContrast < 42f) continue

                        val score = archContrast * 1.0f + rimPop * 1.4f + rimVar * 2.6f - tyreMean * 1.1f + ry * 1.6f
                        cands.add(
                            Cand(
                                score = score,
                                cx = cx.toFloat() / sw,
                                cy = cy.toFloat() / sh,
                                rx = rx.toFloat() / sw,
                                ry = ry.toFloat() / sh,
                            ),
                        )
                    }
                    ry += 2
                }
            }
            cx += 2
        }
        cy += 2
    }

    if (cands.size < 2) return null
    cands.sortByDescending { it.score }

    // Non-maximum suppression: retain distinct spatial wheel-well peaks
    val peaks = ArrayList<Cand>(24)
    for (c in cands) {
        if (peaks.all { hypot((c.cx - it.cx).toDouble(), (c.cy - it.cy).toDouble()) > 0.12 }) {
            peaks.add(c)
            if (peaks.size >= 24) break
        }
    }

    val valid = ArrayList<Pair<Float, DetectedWheelSpec>>(peaks.size)
    for (p in peaks) {
        val ref = refineWheelByArchAndGround(luma, sw, sh, p.cx, p.cy, p.rx, p.ry)
        if (ref != null) valid.add(p.score to ref)
    }

    var bestPair: Pair<DetectedWheelSpec, DetectedWheelSpec>? = null
    var bestPairScore = Float.NEGATIVE_INFINITY
    for (i in valid.indices) {
        val (sa, ra) = valid[i]
        for (j in i + 1 until valid.size) {
            val (sb, rb) = valid[j]
            val dx = abs(ra.cx - rb.cx)
            val dy = abs(ra.cy - rb.cy)
            if (dx < 0.22f || dx > 0.64f) continue
            if (dy / dx > 0.42f) continue
            val rRatio = min(ra.ry, rb.ry) / max(ra.ry, rb.ry)
            if (rRatio < 0.62f) continue
            val (big, small) = if (ra.ry >= rb.ry) ra to rb else rb to ra
            // Perspective sanity: closer (larger) wheel cannot sit significantly higher than rear wheel
            if ((big.cy + big.ry) < (small.cy + small.ry) - 0.03f) continue
            val pairScore = sa + sb + rRatio * 45f
            if (pairScore > bestPairScore) {
                bestPairScore = pairScore
                bestPair = big to small
            }
        }
    }

    return bestPair
}

/**
 * High-resolution alloy rim ellipse refiner operating directly on the full-resolution ARGB
 * [pixels] buffer around a coarse outer-tyre detection [wheel].
 *
 * In 3/4 vehicle perspectives, the outer wheel opening includes visible tyre tread depth on
 * the nose-facing side, shifting the coarse arch box off the true axle hub and widening its
 * aspect ratio. This refiner extracts a local `112 × 112` patch, converts to illumination-
 * invariant log-luminance (so fender-arch shadows carry equal weight to sunlit lower spokes),
 * and fits the exact inner alloy rim ellipse `(rimCx, rimCy, rimRx, rimRy)` by maximizing
 * all-8-octant spoke containment, radial spoke convergence, circumferential rim-lip edge
 * alignment, and hub-cap stability while strictly avoiding paint and asphalt road leaks.
 */
internal fun refineRimEllipseFromArgb(
    pixels: IntArray,
    ow: Int,
    oh: Int,
    wheel: DetectedWheelSpec,
): DetectedWheelSpec {
    if (ow < 64 || oh < 40 || pixels.size < ow * oh) return wheel
    val cxPx = wheel.cx * ow
    val cyPx = wheel.cy * oh
    val outerRx = wheel.rx * ow
    val outerRy = wheel.ry * oh
    if (outerRx < 8f || outerRy < 10f) return wheel

    val n = 112
    val side = max(outerRx * 2.8f, outerRy * 2.6f)
    val x0 = cxPx - side * 0.5f
    val y0 = cyPx - side * 0.5f
    val scale = side / n

    // Sample local high-resolution luminance patch directly from full-res ARGB pixels
    val raw = FloatArray(n * n)
    for (py in 0 until n) {
        val iy = (y0 + (py + 0.5f) * scale).roundToInt().coerceIn(0, oh - 1)
        val srcRow = iy * ow
        val dstRow = py * n
        for (px in 0 until n) {
            val ix = (x0 + (px + 0.5f) * scale).roundToInt().coerceIn(0, ow - 1)
            val c = pixels[srcRow + ix]
            val a = (c ushr 24) and 0xFF
            raw[dstRow + px] = if (a < 60) {
                255f
            } else {
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                0.299f * r + 0.587f * g + 0.114f * b
            }
        }
    }

    // 3x3 Gaussian smoothing to suppress JPEG/compression grain before gradients
    val sm = FloatArray(n * n)
    for (y in 1 until n - 1) {
        val r0 = (y - 1) * n
        val r1 = y * n
        val r2 = (y + 1) * n
        for (x in 1 until n - 1) {
            sm[r1 + x] = (
                raw[r0 + x - 1] + 2f * raw[r0 + x] + raw[r0 + x + 1] +
                    2f * raw[r1 + x - 1] + 4f * raw[r1 + x] + 2f * raw[r1 + x + 1] +
                    raw[r2 + x - 1] + 2f * raw[r2 + x] + raw[r2 + x + 1]
                ) * 0.0625f
        }
    }
    for (i in 0 until n) {
        sm[i] = sm[n + i]
        sm[(n - 1) * n + i] = sm[(n - 2) * n + i]
        sm[i * n] = sm[i * n + 1]
        sm[i * n + n - 1] = sm[i * n + n - 2]
    }

    // Illumination-invariant log-luminance so shadowed top spokes balance sunlit lower spokes
    val logL = FloatArray(n * n) { i -> ln(max(0f, sm[i]) + 10f) * 40f }

    // Sobel gradients in log-luminance space
    val gx = FloatArray(n * n)
    val gy = FloatArray(n * n)
    for (y in 1 until n - 1) {
        val r0 = (y - 1) * n
        val r1 = y * n
        val r2 = (y + 1) * n
        for (x in 1 until n - 1) {
            gx[r1 + x] = (logL[r0 + x + 1] + 2f * logL[r1 + x + 1] + logL[r2 + x + 1]) -
                (logL[r0 + x - 1] + 2f * logL[r1 + x - 1] + logL[r2 + x - 1])
            gy[r1 + x] = (logL[r2 + x - 1] + 2f * logL[r2 + x] + logL[r2 + x + 1]) -
                (logL[r0 + x - 1] + 2f * logL[r0 + x] + logL[r0 + x + 1])
        }
    }

    val ocx = (cxPx - x0) / scale
    val ocy = (cyPx - y0) / scale
    val orx = outerRx / scale
    val ory = outerRy / scale

    fun sample(grid: FloatArray, fx: Float, fy: Float): Float {
        val ix = floor(fx).toInt().coerceIn(0, n - 2)
        val iy = floor(fy).toInt().coerceIn(0, n - 2)
        val tx = (fx - ix).coerceIn(0f, 1f)
        val ty = (fy - iy).coerceIn(0f, 1f)
        val i00 = iy * n + ix
        val i10 = i00 + n
        val otx = 1f - tx
        val oty = 1f - ty
        return grid[i00] * otx * oty +
            grid[i00 + 1] * tx * oty +
            grid[i10] * otx * ty +
            grid[i10 + 1] * tx * ty
    }

    val m = 32
    val cosA = FloatArray(m) { cos(it * Math.PI * 2.0 / m).toFloat() }
    val sinA = FloatArray(m) { sin(it * Math.PI * 2.0 / m).toFloat() }
    val inTanOct = FloatArray(8)
    val midTanOct = FloatArray(8)
    val outTanOct = FloatArray(8)
    val lipRadOct = FloatArray(8)
    val az88Oct = FloatArray(8)
    val az107Oct = FloatArray(8)
    val r88 = FloatArray(m)
    val r107 = FloatArray(m)
    val octBuf = FloatArray(8)
    val in88Arr = FloatArray(8)
    val out107Arr = FloatArray(8)

    fun scoreRim(cx: Float, cy: Float, rx: Float, ry: Float): Float {
        if (cx - rx * 1.15f < 2f || cx + rx * 1.15f >= n - 2f ||
            cy - ry * 1.15f < 2f || cy + ry * 1.15f >= n - 2f
        ) {
            return -1e9f
        }
        // Rim must stay strictly inside the outer tyre vertically (preserve top/bottom sidewalls)
        if (cy + ry > ocy + ory * 0.90f || cy - ry < ocy - ory * 0.92f) return -1e9f

        // Exterior tyre rubber check at r = 1.08: must never spill onto bright car paint
        var extMax = 0f
        var extSum = 0f
        var extCnt = 0
        var k = 0
        while (k < m) {
            val v = sample(sm, cx + cosA[k] * rx * 1.08f, cy + sinA[k] * ry * 1.08f)
            extSum += v
            if (v > extMax) extMax = v
            extCnt++
            k += 2
        }
        if (extMax > 115f || (extSum / extCnt) > 65f) return -1e9f

        inTanOct.fill(0f)
        midTanOct.fill(0f)
        outTanOct.fill(0f)
        lipRadOct.fill(0f)
        az88Oct.fill(0f)
        az107Oct.fill(0f)
        var spokeRadAlign = 0f
        var roadLeakPen = 0f
        val invRx = 1f / rx
        val invRy = 1f / ry
        // Exterior smooth-tyre ring offset: at least 2.2 patch pixels beyond the rim lip in BOTH
        // X and Y so the 3x3 Sobel kernel on narrower foreshortened X radii never overlaps the lip
        val outRx = rx + max(2.2f, rx * 0.08f)
        val outRy = ry + max(2.2f, ry * 0.08f)

        for (i in 0 until m) {
            val ca = cosA[i]
            val sa = sinA[i]
            val octI = (i * 8) / m
            r88[i] = sample(logL, cx + ca * rx * 0.88f, cy + sa * ry * 0.88f)
            r107[i] = sample(logL, cx + ca * outRx, cy + sa * outRy)

            var nx = ca * invRx
            var ny = sa * invRy
            val nl = hypot(nx, ny).coerceAtLeast(1e-5f)
            nx /= nl
            ny /= nl
            val tx = -ny
            val ty = nx

            // 1. Circumferential rim-lip radial gradient at r = 1.00
            val gxr = sample(gx, cx + ca * rx, cy + sa * ry)
            val gyr = sample(gy, cx + ca * rx, cy + sa * ry)
            val radG = abs(gxr * nx + gyr * ny)
            val tanG = abs(gxr * tx + gyr * ty)
            lipRadOct[octI] += min(80f, radG) - 0.25f * min(60f, tanG)

            // Reject expanding bottom of rim onto dark-tyre -> brighter-asphalt road contact edge
            if (sa > 0.45f) {
                val vIn94 = sample(sm, cx + ca * rx * 0.94f, cy + sa * ry * 0.94f)
                val vOut108 = sample(sm, cx + ca * outRx, cy + sa * outRy)
                if (vOut108 > vIn94 + 6f) roadLeakPen += (vOut108 - vIn94 - 6f)
            }

            // 2. Inner spoke radial convergence at r = 0.42 (spokes have tangential >> radial gradient)
            val gx42 = sample(gx, cx + ca * rx * 0.42f, cy + sa * ry * 0.42f)
            val gy42 = sample(gy, cx + ca * rx * 0.42f, cy + sa * ry * 0.42f)
            spokeRadAlign += min(65f, abs(gx42 * tx + gy42 * ty)) - 0.40f * min(65f, abs(gx42 * nx + gy42 * ny))

            val gx66 = sample(gx, cx + ca * rx * 0.66f, cy + sa * ry * 0.66f)
            val gy66 = sample(gy, cx + ca * rx * 0.66f, cy + sa * ry * 0.66f)
            midTanOct[octI] += min(65f, abs(gx66 * tx + gy66 * ty))

            val gx88 = sample(gx, cx + ca * rx * 0.88f, cy + sa * ry * 0.88f)
            val gy88 = sample(gy, cx + ca * rx * 0.88f, cy + sa * ry * 0.88f)
            inTanOct[octI] += min(65f, abs(gx88 * tx + gy88 * ty))

            val gx107 = sample(gx, cx + ca * outRx, cy + sa * outRy)
            val gy107 = sample(gy, cx + ca * outRx, cy + sa * outRy)
            outTanOct[octI] += min(65f, abs(gx107 * tx + gy107 * ty))
        }

        for (i in 0 until m) {
            val octI = (i * 8) / m
            val ip = (i + 1) % m
            val im = (i + m - 1) % m
            az88Oct[octI] += abs(r88[ip] - r88[im])
            az107Oct[octI] += abs(r107[ip] - r107[im])
        }

        val olen = m / 8f
        for (o in 0 until 8) {
            in88Arr[o] = (inTanOct[o] + az88Oct[o] * 1.4f) / olen
            out107Arr[o] = (outTanOct[o] + az107Oct[o] * 1.4f) / olen
            midTanOct[o] /= olen
            lipRadOct[o] /= olen
        }

        // Octant spoke containment: high spoke energy up to r=0.88, calm smooth rubber by r=1.07
        var diffSum = 0f
        for (o in 0 until 8) {
            val d = in88Arr[o] - 1.45f * out107Arr[o]
            octBuf[o] = d
            diffSum += d
        }
        octBuf.sort()
        val containment = (diffSum / 8f) + 1.8f * (octBuf[0] + octBuf[1]) * 0.5f

        var midSum = 0f
        for (o in 0 until 8) {
            octBuf[o] = midTanOct[o]
            midSum += midTanOct[o]
        }
        octBuf.sort()
        val hubBalance = (midSum / 8f) + 2.0f * (octBuf[0] + octBuf[1]) * 0.5f

        var lipSum = 0f
        for (o in 0 until 8) {
            octBuf[o] = lipRadOct[o]
            lipSum += lipRadOct[o]
        }
        octBuf.sort()
        val lipScore = (lipSum / 8f) + 1.5f * (octBuf[0] + octBuf[1]) * 0.5f

        var outSum = 0f
        for (o in 0 until 8) {
            octBuf[o] = out107Arr[o]
            outSum += out107Arr[o]
        }
        octBuf.sort()
        val leakPen = (outSum / 8f) + 1.8f * (octBuf[6] + octBuf[7]) * 0.5f

        val alignScore = spokeRadAlign / m

        // Center-cap calm check at r = 0.11 (true hub cap sits centered without straddling a spoke)
        val c0 = sample(logL, cx, cy)
        var cVar = 0f
        val halfM = m / 2
        var hi = 0
        while (hi < halfM) {
            val ca = cosA[hi]
            val sa = sinA[hi]
            cVar += abs(sample(logL, cx + ca * rx * 0.11f, cy + sa * ry * 0.11f) - c0)
            cVar += abs(sample(logL, cx - ca * rx * 0.11f, cy - sa * ry * 0.11f) - c0)
            hi += 2
        }
        cVar /= halfM

        return containment * 1.6f +
            hubBalance * 1.3f +
            lipScore * 1.1f +
            alignScore * 1.0f -
            leakPen * 1.15f -
            roadLeakPen * 1.5f -
            min(25f, cVar) * 0.7f
    }

    // Stage 1: coarse grid covering realistic 3/4-perspective rim offsets & aspect ratios
    var bestScore = -1e9f
    var bcx = ocx
    var bcy = ocy
    var brx = orx * 0.65f
    var bry = ory * 0.72f
    val stepC = max(2.0f, ory * 0.07f)
    val ryFracs = floatArrayOf(0.64f, 0.70f, 0.75f, 0.80f)
    val rxFracs = floatArrayOf(0.54f, 0.60f, 0.66f, 0.72f, 0.78f)
    for (idy in -3..3) {
        val cy = ocy + idy * stepC
        for (idx in -4..4) {
            val cx = ocx + idx * stepC
            for (ryF in ryFracs) {
                val ry = ory * ryF
                for (rxF in rxFracs) {
                    val rx = orx * rxF
                    val asp = rx / ry
                    if (asp < 0.42f || asp > 1.05f) continue
                    val s = scoreRim(cx, cy, rx, ry)
                    if (s > bestScore) {
                        bestScore = s
                        bcx = cx
                        bcy = cy
                        brx = rx
                        bry = ry
                    }
                }
            }
        }
    }

    if (bestScore < 18f) return wheel

    // Stage 2: alternating 2D sub-pixel coordinate descent (center then radii)
    val refineSteps = floatArrayOf(1.5f, 0.75f, 0.35f)
    val dirs = floatArrayOf(-1f, 0f, 1f)
    for (step in refineSteps) {
        for (iter in 0 until 12) {
            var changed = false
            for (dx in dirs) {
                for (dy in dirs) {
                    if (dx == 0f && dy == 0f) continue
                    val ncx = bcx + dx * step
                    val ncy = bcy + dy * step
                    if (abs(ncx - ocx) > orx * 0.34f || abs(ncy - ocy) > ory * 0.24f) continue
                    val s = scoreRim(ncx, ncy, brx, bry)
                    if (s > bestScore + 1e-4f) {
                        bestScore = s
                        bcx = ncx
                        bcy = ncy
                        changed = true
                    }
                }
            }
            for (drx in dirs) {
                for (dry in dirs) {
                    if (drx == 0f && dry == 0f) continue
                    val nrx = brx + drx * step
                    val nry = bry + dry * step
                    if (nrx < orx * 0.44f || nrx > orx * 0.86f || nry < ory * 0.56f || nry > ory * 0.84f) continue
                    val asp = nrx / nry
                    if (asp < 0.40f || asp > 1.08f) continue
                    val s = scoreRim(bcx, bcy, nrx, nry)
                    if (s > bestScore + 1e-4f) {
                        bestScore = s
                        brx = nrx
                        bry = nry
                        changed = true
                    }
                }
            }
            if (!changed) break
        }
    }

    // Inset by 3% so the stationary rim bead lip & tyre sidewall remain untouched during rotation
    val rimInset = 0.97f
    val finalCx = ((x0 + bcx * scale) / ow).coerceIn(0.05f, 0.95f)
    val finalCy = ((y0 + bcy * scale) / oh).coerceIn(0.25f, 0.95f)
    val finalRx = (brx * scale * rimInset / ow).coerceIn(0.012f, wheel.rx * 0.92f)
    val finalRy = (bry * scale * rimInset / oh).coerceIn(0.025f, wheel.ry * 0.90f)
    return wheel.copy(
        rimCx = finalCx,
        rimCy = finalCy,
        rimRx = finalRx,
        rimRy = finalRy,
    )
}

/** Pure-Kotlin extracted rim sprite buffer + stationary lighting & barrel color metadata. */
internal data class ExtractedRimSpriteData(
    val pixels: IntArray,
    val size: Int,
    val shadeSlopeX: Float,
    val shadeSlopeY: Float,
    val backingColorArgb: Int,
)

/**
 * Sub-pixel bilinearly samples the fitted rim ellipse from [pixels] into a crisp square
 * `outSize × outSize` texture with zero integer crop-rect center drift, gently equalizes
 * first-harmonic directional studio lighting (so fender shadows stay stationary rather than
 * orbiting upside-down with the spokes), and applies a strict circular smoothstep alpha mask.
 */
internal fun extractFeatheredRimPixels(
    pixels: IntArray,
    ow: Int,
    oh: Int,
    wheel: DetectedWheelSpec,
    outSizeOverride: Int? = null,
    innerFrac: Float = 0.84f,
    equalizeStrength: Float = 0.55f,
): ExtractedRimSpriteData? {
    if (ow < 16 || oh < 16 || pixels.size < ow * oh) return null
    val cx = wheel.rimCx * ow
    val cy = wheel.rimCy * oh
    val erx = wheel.rimRx * ow
    val ery = wheel.rimRy * oh
    if (erx < 6f || ery < 6f) return null

    val outSize = (outSizeOverride ?: (ery * 2f).roundToInt().coerceIn(72, 192)).coerceIn(32, 256)
    val half = (outSize - 1) * 0.5f
    val invHalf = if (half > 0f) 1f / half else 1f
    val total = outSize * outSize
    val rBuf = FloatArray(total)
    val gBuf = FloatArray(total)
    val bBuf = FloatArray(total)
    val aBuf = FloatArray(total)
    val lumas = FloatArray(total)
    var lumaCnt = 0

    var sumL = 0f
    var sumX = 0f
    var sumY = 0f
    var sumXX = 0f
    var sumYY = 0f

    // Pass 1: sub-pixel bilinear sample + orthogonal linear shading plane regression over r in [0.18, 0.88]
    for (y in 0 until outSize) {
        val ny = (y - half) * invHalf
        val sy = cy + ny * ery
        val iy = floor(sy).toInt().coerceIn(0, oh - 2)
        val ty = (sy - iy).coerceIn(0f, 1f)
        val oty = 1f - ty
        val row0 = iy * ow
        val row1 = row0 + ow
        val dstRow = y * outSize
        for (x in 0 until outSize) {
            val nx = (x - half) * invHalf
            val sx = cx + nx * erx
            val ix = floor(sx).toInt().coerceIn(0, ow - 2)
            val tx = (sx - ix).coerceIn(0f, 1f)
            val otx = 1f - tx

            val c00 = pixels[row0 + ix]
            val c10 = pixels[row0 + ix + 1]
            val c01 = pixels[row1 + ix]
            val c11 = pixels[row1 + ix + 1]
            val w00 = otx * oty
            val w10 = tx * oty
            val w01 = otx * ty
            val w11 = tx * ty

            val r = ((c00 ushr 16) and 0xFF) * w00 + ((c10 ushr 16) and 0xFF) * w10 +
                ((c01 ushr 16) and 0xFF) * w01 + ((c11 ushr 16) and 0xFF) * w11
            val g = ((c00 ushr 8) and 0xFF) * w00 + ((c10 ushr 8) and 0xFF) * w10 +
                ((c01 ushr 8) and 0xFF) * w01 + ((c11 ushr 8) and 0xFF) * w11
            val b = (c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
                (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11
            val a = ((c00 ushr 24) and 0xFF) * w00 + ((c10 ushr 24) and 0xFF) * w10 +
                ((c01 ushr 24) and 0xFF) * w01 + ((c11 ushr 24) and 0xFF) * w11

            val idx = dstRow + x
            rBuf[idx] = r
            gBuf[idx] = g
            bBuf[idx] = b
            aBuf[idx] = a

            val d = hypot(nx, ny)
            if (d in 0.18f..0.88f) {
                val lv = 0.299f * r + 0.587f * g + 0.114f * b
                sumL += lv
                sumX += lv * nx
                sumY += lv * ny
                sumXX += nx * nx
                sumYY += ny * ny
                lumas[lumaCnt++] = lv
            }
        }
    }

    val meanL = if (lumaCnt > 0) sumL / lumaCnt else 24f
    val denomL = max(14f, meanL)
    val rawAx = if (sumXX > 1e-4f) ((sumX / sumXX) / denomL).coerceIn(-0.45f, 0.45f) else 0f
    val rawAy = if (sumYY > 1e-4f) ((sumY / sumYY) / denomL).coerceIn(-0.45f, 0.45f) else 0f
    val eq = equalizeStrength.coerceIn(0f, 0.85f)
    val shadeSlopeX = rawAx * eq
    val shadeSlopeY = rawAy * eq

    // Backing disc color matched to the wheel's dark inner barrel (20th percentile)
    val backV = if (lumaCnt > 0) {
        lumas.sort(0, lumaCnt)
        lumas[(lumaCnt * 0.20f).toInt().coerceIn(0, lumaCnt - 1)].roundToInt().coerceIn(10, 44)
    } else {
        12
    }
    val backingColorArgb = (0xFF shl 24) or
        (backV shl 16) or
        ((backV + 1).coerceAtMost(255) shl 8) or
        (backV + 4).coerceAtMost(255)

    // Pass 2: write equalized ARGB pixels and apply circular smoothstep feather mask
    val outPixels = IntArray(total)
    for (y in 0 until outSize) {
        val ny = (y - half) * invHalf
        val dstRow = y * outSize
        for (x in 0 until outSize) {
            val nx = (x - half) * invHalf
            val idx = dstRow + x
            val tilt = 1f + shadeSlopeX * nx + shadeSlopeY * ny
            val gain = (1f / max(0.55f, tilt)).coerceIn(0.74f, 1.36f)
            val r = (rBuf[idx] * gain).roundToInt().coerceIn(0, 255)
            val g = (gBuf[idx] * gain).roundToInt().coerceIn(0, 255)
            val b = (bBuf[idx] * gain).roundToInt().coerceIn(0, 255)
            val a = aBuf[idx].roundToInt().coerceIn(0, 255)
            outPixels[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    applyCircularFeatherMask(outPixels, outSize, innerFrac = innerFrac)

    return ExtractedRimSpriteData(
        pixels = outPixels,
        size = outSize,
        shadeSlopeX = shadeSlopeX,
        shadeSlopeY = shadeSlopeY,
        backingColorArgb = backingColorArgb,
    )
}

/**
 * Analyzes a vehicle [Bitmap] off the main thread to locate the front & rear wheels, refine
 * each inner alloy rim ellipse at full resolution, and pre-extract radially-feathered circular
 * rim sprites for smooth, wobble-free 3D perspective spinning.
 * Returns `null` safely if two high-confidence wheels cannot be detected.
 */
internal fun detectVehicleDrivingRig(bitmap: Bitmap): VehicleDrivingRig? {
    val ow = bitmap.width
    val oh = bitmap.height
    if (ow < 64 || oh < 40) return null

    // Read pixels once (or from a software copy if hardware-backed) and box-filter downsample deterministically
    val readable = if (bitmap.config == Bitmap.Config.HARDWARE) {
        bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
    } else {
        bitmap
    }
    val pixels = IntArray(ow * oh)
    readable.getPixels(pixels, 0, ow, 0, 0, ow, oh)
    if (readable !== bitmap) readable.recycle()

    val sw = 180
    val sh = max(48, (oh.toFloat() * sw / ow).roundToInt())
    val luma = downsampleArgbToLuma(pixels, ow, oh, sw, sh)

    val (frontOuter, rearOuter) = detectWheelPairFromLuma(luma, sw, sh) ?: return null
    val frontRefined = refineRimEllipseFromArgb(pixels, ow, oh, frontOuter)
    val rearRefined = refineRimEllipseFromArgb(pixels, ow, oh, rearOuter)

    fun buildWheel(spec: DetectedWheelSpec): DetectedWheelSpec {
        val data = extractFeatheredRimPixels(pixels, ow, oh, spec) ?: return spec
        val out = createBitmap(data.size, data.size, Bitmap.Config.ARGB_8888)
        out.setHasAlpha(true)
        out.setPixels(data.pixels, 0, data.size, 0, 0, data.size, data.size)
        return spec.copy(
            shadeSlopeX = data.shadeSlopeX,
            shadeSlopeY = data.shadeSlopeY,
            backingColorArgb = data.backingColorArgb,
            rimBitmap = out.asImageBitmap(),
        )
    }

    val facingLeft = frontOuter.cx <= rearOuter.cx

    return VehicleDrivingRig(
        bmpWidth = ow,
        bmpHeight = oh,
        frontWheel = buildWheel(frontRefined),
        rearWheel = buildWheel(rearRefined),
        facingLeft = facingLeft,
    )
}
