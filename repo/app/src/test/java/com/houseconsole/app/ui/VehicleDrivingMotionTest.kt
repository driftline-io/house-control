package com.houseconsole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

class VehicleDrivingMotionTest {

    @Test
    fun detectWheelPairFindsFrontAndRearWheelsInSyntheticStudioRender() {
        val sw = 160
        val sh = 90
        val luma = FloatArray(sw * sh) { 26f } // dark studio backdrop

        // Bright white car body silhouette spanning x=[24..140], y=[24..64]
        for (y in 24..64) {
            for (x in 24..140) {
                luma[y * sw + x] = 215f
            }
        }

        fun stampWheel(cx: Float, cy: Float, rx: Float, ry: Float) {
            for (y in 0 until sh) {
                for (x in 0 until sw) {
                    val nx = (x - cx) / rx
                    val ny = (y - cy) / ry
                    val r = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                    if (r <= 1.0f) {
                        if (r >= 0.74f) {
                            luma[y * sw + x] = 12f // black tyre rubber ring
                        } else {
                            // Dark alloy turbine spokes
                            val ang = atan2(ny.toDouble(), nx.toDouble())
                            val spoke = (cos(ang * 10.0) * 0.5 + 0.5).toFloat()
                            luma[y * sw + x] = 16f + spoke * 36f
                        }
                    }
                }
            }
        }

        // Front wheel (larger, lower, left-center) & rear wheel (smaller, higher, right)
        stampWheel(cx = 80f, cy = 62f, rx = 10f, ry = 14f)
        stampWheel(cx = 130f, cy = 57f, rx = 7f, ry = 11f)

        val pair = detectWheelPairFromLuma(luma, sw, sh)
        assertNotNull("Expected both wheels to be detected", pair)
        val (front, rear) = pair!!
        assertTrue("Front wheel should be on the left", front.cx < rear.cx)
        assertEquals(80f / sw, front.cx, 0.04f)
        assertEquals(62f / sh, front.cy, 0.05f)
        assertEquals(130f / sw, rear.cx, 0.04f)
        assertEquals(57f / sh, rear.cy, 0.05f)
        assertTrue("Front wheel should be >= rear wheel height", front.ry >= rear.ry)
    }

    @Test
    fun detectWheelPairReturnsNullOnUniformOrNonCarImage() {
        val sw = 160
        val sh = 90
        val flat = FloatArray(sw * sh) { 120f }
        assertNull(detectWheelPairFromLuma(flat, sw, sh))

        // Vertical gradient sky/wall with no wheels
        val grad = FloatArray(sw * sh) { idx -> (idx / sw) * 2.5f }
        assertNull(detectWheelPairFromLuma(grad, sw, sh))
    }

    @Test
    fun mapBitmapNormToCropViewMatchesCenterCropGeometry() {
        // 16:9 bitmap (1600x900) cropped into a narrower 1000x900 view -> crops left & right by 300px each
        val narrow = mapBitmapNormToCropView(
            nx = 0.5f,
            ny = 0.7f,
            nrx = 0.06f,
            nry = 0.15f,
            bmpW = 1600f,
            bmpH = 900f,
            viewW = 1000f,
            viewH = 900f,
        )
        assertEquals(500f, narrow.cx, 0.01f)
        assertEquals(630f, narrow.cy, 0.01f)
        assertEquals(96f, narrow.rx, 0.01f)
        assertEquals(135f, narrow.ry, 0.01f)

        // Same bitmap cropped into a wider 1600x600 view -> crops top & bottom by 150px each
        val wide = mapBitmapNormToCropView(
            nx = 0.5f,
            ny = 0.7f,
            nrx = 0.06f,
            nry = 0.15f,
            bmpW = 1600f,
            bmpH = 900f,
            viewW = 1600f,
            viewH = 600f,
        )
        assertEquals(800f, wide.cx, 0.01f)
        assertEquals(480f, wide.cy, 0.01f) // 0.7 * 900 - 150 = 480
        assertEquals(96f, wide.rx, 0.01f)
        assertEquals(135f, wide.ry, 0.01f)
    }

    @Test
    fun drivingVelocityCurvesScaleSmoothlyWithoutAliasing() {
        assertEquals(0f, visualWheelRevPerSec(0f), 0.001f)
        assertEquals(0f, visualRoadCyclesPerSec(0f), 0.001f)

        val slowWheel = visualWheelRevPerSec(15f)
        val medWheel = visualWheelRevPerSec(55f)
        val fastWheel = visualWheelRevPerSec(110f)
        assertTrue(slowWheel > 0.5f)
        assertTrue(medWheel > slowWheel)
        assertTrue(fastWheel > medWheel)
        assertTrue("Wheel rev/s should stay sub-Nyquist for 60Hz multi-spoke rendering", fastWheel < 3.0f)

        val slowRoad = visualRoadCyclesPerSec(15f)
        val fastRoad = visualRoadCyclesPerSec(110f)
        assertTrue(fastRoad > slowRoad * 2.5f)
        assertTrue(abs(fastRoad - slowRoad) > 1.5f)
    }

    @Test
    fun circularFeatherMaskClearsAllFourCornersOutsideInscribedCircle() {
        val sz = 64
        val buf = IntArray(sz * sz) { 0xFF334455.toInt() }
        applyCircularFeatherMask(buf, sz, innerFrac = 0.74f)

        // All four square corners must be strictly transparent (zero alpha)
        assertEquals(0, buf[0] ushr 24)
        assertEquals(0, buf[sz - 1] ushr 24)
        assertEquals(0, buf[(sz - 1) * sz] ushr 24)
        assertEquals(0, buf[sz * sz - 1] ushr 24)

        // Center must remain 100% opaque with untouched RGB
        val center = buf[(sz / 2) * sz + (sz / 2)]
        assertEquals(255, center ushr 24)
        assertEquals(0x334455, center and 0x00FFFFFF)

        // Edge pixel in feather zone must have partial alpha (0 < alpha < 255)
        val featherX = (sz * 0.93f).toInt()
        val featherAlpha = buf[(sz / 2) * sz + featherX] ushr 24
        assertTrue("Expected partial feather alpha, got $featherAlpha", featherAlpha in 1..254)
    }

    @Test
    fun mapBitmapNormToFitViewCentersWideTabletStageWithoutCroppingWheels() {
        // 16:9 bitmap (1600x900) fitted into a wide 1080x320 tablet banner
        val fit = mapBitmapNormToCropView(
            nx = 0.5f,
            ny = 0.7f,
            nrx = 0.06f,
            nry = 0.14f,
            bmpW = 1600f,
            bmpH = 900f,
            viewW = 1080f,
            viewH = 320f,
            useFit = true,
        )
        val expectedScale = 320f / 900f
        assertEquals(540f, fit.cx, 0.05f)
        assertEquals(0.7f * 320f, fit.cy, 0.05f)
        assertEquals(0.06f * 1600f * expectedScale, fit.rx, 0.05f)
        assertEquals(0.14f * 900f * expectedScale, fit.ry, 0.05f)
        // Entire wheel stays strictly within vertical view bounds (0..320)
        assertTrue(fit.cy - fit.ry >= 0f)
        assertTrue(fit.cy + fit.ry <= 320f)
    }

    @Test
    fun detectWheelPairRejectsUnderBumperShadowAndLocksRealFrontAndRearWheels() {
        // Reproduces the exact 3/4 studio car geometry where a dark far-side tyre / shadow
        // protrudes under the bright front bumper (x~0.21, y~0.78) AND the rear wheel sits
        // right beside a thin rear bumper edge (x~0.82).
        val sw = 180
        val sh = 101
        val luma = FloatArray(sw * sh) { idx ->
            val y = idx / sw
            if (y > 76) 48f else 22f // dark studio wall above, lighter grey asphalt below
        }

        // White car body spanning x=[24..156], y=[28..74] (leaving thin rear bumper x=155..156 behind rear wheel)
        for (y in 28..74) {
            for (x in 24..156) {
                luma[y * sw + x] = 205f
            }
        }
        // Dark far-side tyre / bumper shadow protruding under the front nose (x=36, y=79)
        for (y in 72..86) {
            for (x in 28..46) {
                val r = hypot(((x - 37f) / 9f).toDouble(), ((y - 79f) / 7f).toDouble())
                if (r <= 1.0) luma[y * sw + x] = 14f
            }
        }

        fun stampWheel(cx: Float, cy: Float, rx: Float, ry: Float) {
            for (y in 0 until sh) {
                for (x in 0 until sw) {
                    val nx = (x - cx) / rx
                    val ny = (y - cy) / ry
                    val r = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                    if (r <= 1.0f) {
                        if (r >= 0.74f) {
                            luma[y * sw + x] = 10f
                        } else {
                            val ang = atan2(ny.toDouble(), nx.toDouble())
                            val spoke = (cos(ang * 10.0) * 0.5 + 0.5).toFloat()
                            luma[y * sw + x] = 16f + spoke * 38f
                        }
                    }
                }
            }
        }

        // Real front wheel at x=91 (0.506), y=71 (0.703) & rear wheel at x=147 (0.817), y=64 (0.634)
        stampWheel(cx = 91f, cy = 71f, rx = 11f, ry = 14f)
        stampWheel(cx = 147f, cy = 64f, rx = 7f, ry = 11f)

        val pair = detectWheelPairFromLuma(luma, sw, sh)
        assertNotNull("Expected real front & rear wheels to be detected", pair)
        val (front, rear) = pair!!
        assertEquals(91f / sw, front.cx, 0.04f)
        assertEquals(71f / sh, front.cy, 0.05f)
        assertEquals(147f / sw, rear.cx, 0.04f)
        assertEquals(64f / sh, rear.cy, 0.05f)
        // Must NEVER pick the x~0.21 under-bumper shadow
        assertTrue("Front wheel must not latch onto bumper overhang shadow", front.cx > 0.40f)
        assertTrue("Rear wheel must latch onto actual rear wheel", rear.cx > 0.75f)
    }

    @Test
    fun downsampleArgbToLumaSmoothsSinglePixelSpokeGlints() {
        val ow = 9
        val oh = 9
        val pixels = IntArray(ow * oh) { 0xFF141414.toInt() } // dark 20 luma
        pixels[4 * ow + 4] = 0xFFFFFFFF.toInt() // single bright 255 specular pixel in center
        val out = downsampleArgbToLuma(pixels, ow, oh, sw = 1, sh = 1)
        // Average of 8 dark (20) + 1 bright (255) = ~46.1 (well below paint threshold!)
        assertEquals((8f * 20f + 255f) / 9f, out[0], 1.0f)
    }

    @Test
    fun refineRimEllipseFromArgbLocksAsymmetric3DRimCenterAndAspect() {
        // 3/4 perspective wheel where visible tyre tread shifts the outer wheel box left/up
        // relative to the true recessed alloy rim face (outer=(300,220,80,100), rim=(314,226,52,74)).
        val ow = 600
        val oh = 400
        val pixels = IntArray(ow * oh)
        for (y in 0 until oh) {
            for (x in 0 until ow) {
                val ro = hypot(((x - 300f) / 80f).toDouble(), ((y - 220f) / 100f).toDouble()).toFloat()
                val ri = hypot(((x - 314f) / 52f).toDouble(), ((y - 226f) / 74f).toDouble()).toFloat()
                val v = when {
                    ri <= 1.0f -> {
                        val base = when {
                            ri < 0.16f -> 150f // center hub cap
                            ri > 0.92f -> 185f // bright rim barrel lip
                            else -> {
                                val ang = atan2(((y - 226f) / 74f).toDouble(), ((x - 314f) / 52f).toDouble())
                                if (cos(ang * 5.0) > 0.1) 185f else 24f
                            }
                        }
                        // Strong overhead fender shadow on top half of the rim
                        val shadow = if (y < 226) 0.58f else 1.0f
                        (base * shadow).toInt().coerceIn(0, 255)
                    }
                    ro <= 1.0f -> 18 // black rubber tyre
                    y > 315 -> 52 // grey asphalt road below contact patch
                    else -> 215 // bright car fender paint
                }
                pixels[y * ow + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        val outer = DetectedWheelSpec(
            cx = 300f / ow,
            cy = 220f / oh,
            rx = 80f / ow,
            ry = 100f / oh,
        )
        val refined = refineRimEllipseFromArgb(pixels, ow, oh, outer)

        // Must shift right/down onto the true alloy rim hub (314, 226) and narrow to true rim aspect!
        assertEquals(314f, refined.rimCx * ow, 3.5f)
        assertEquals(226f, refined.rimCy * oh, 3.5f)
        assertEquals(52f * 0.97f, refined.rimRx * ow, 4.5f)
        assertEquals(74f * 0.97f, refined.rimRy * oh, 4.5f)
        // Outer tyre geometry stays preserved for road-plane anchoring
        assertEquals(outer.cx, refined.cx, 0.0001f)
        assertEquals(outer.cy, refined.cy, 0.0001f)
    }

    @Test
    fun refineRimEllipseFromArgbLocksDarkTurbineRimWithoutLeakingIntoRoad() {
        // Dark satin turbine wheel (low luminance 14..58) with fender shadow above and grey road below
        val ow = 600
        val oh = 400
        val pixels = IntArray(ow * oh)
        for (y in 0 until oh) {
            for (x in 0 until ow) {
                val ro = hypot(((x - 300f) / 72f).toDouble(), ((y - 210f) / 96f).toDouble()).toFloat()
                val ri = hypot(((x - 310f) / 45f).toDouble(), ((y - 214f) / 68f).toDouble()).toFloat()
                val v = when {
                    ri <= 1.0f -> {
                        val base = when {
                            ri < 0.16f -> 20f
                            ri > 0.93f -> 48f
                            else -> {
                                val ang = atan2(((y - 214f) / 68f).toDouble(), ((x - 310f) / 45f).toDouble())
                                12f + ((cos(ang * 10.0) * 0.5 + 0.5) * 44.0).toFloat()
                            }
                        }
                        val shade = (0.65f + 0.35f * ((y - 146f) / 136f).coerceIn(0f, 1f))
                        (base * shade).toInt().coerceIn(0, 255)
                    }
                    ro <= 1.0f -> 14 // dark tyre rubber
                    y > 304 -> 48 // grey asphalt road
                    else -> 210 // white fender body
                }
                pixels[y * ow + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        val outer = DetectedWheelSpec(
            cx = 300f / ow,
            cy = 210f / oh,
            rx = 72f / ow,
            ry = 96f / oh,
        )
        val refined = refineRimEllipseFromArgb(pixels, ow, oh, outer)

        assertEquals(310f, refined.rimCx * ow, 3.5f)
        assertEquals(214f, refined.rimCy * oh, 4.0f)
        assertTrue("Rim bottom must stay cleanly inside tyre above road", (refined.rimCy + refined.rimRy) * oh < 296f)
    }

    @Test
    fun extractFeatheredRimPixelsClearsCornersAndMeasuresDirectionalLighting() {
        val ow = 200
        val oh = 200
        val pixels = IntArray(ow * oh)
        // Bright on right (+x) and bottom (+y), dark on top-left (-x, -y)
        for (y in 0 until oh) {
            for (x in 0 until ow) {
                val nx = (x - 100f) / 50f
                val ny = (y - 100f) / 60f
                val v = (70f + nx * 28f + ny * 18f).toInt().coerceIn(10, 230)
                pixels[y * ow + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        val wheel = DetectedWheelSpec(
            cx = 0.5f,
            cy = 0.5f,
            rx = 0.35f,
            ry = 0.40f,
            rimCx = 0.5f,
            rimCy = 0.5f,
            rimRx = 0.25f,
            rimRy = 0.30f,
        )
        val sprite = extractFeatheredRimPixels(pixels, ow, oh, wheel, outSizeOverride = 80)
        assertNotNull(sprite)
        val s = sprite!!
        assertEquals(80, s.size)
        // Square corners strictly transparent
        assertEquals(0, s.pixels[0] ushr 24)
        assertEquals(0, s.pixels[79] ushr 24)
        assertEquals(0, s.pixels[79 * 80] ushr 24)
        assertEquals(0, s.pixels[79 * 80 + 79] ushr 24)
        // Center strictly opaque
        assertEquals(255, s.pixels[40 * 80 + 40] ushr 24)
        // Lighting tilt detected as positive X and positive Y (brighter bottom-right)
        assertTrue("Expected positive shadeSlopeX, got ${s.shadeSlopeX}", s.shadeSlopeX > 0.08f)
        assertTrue("Expected positive shadeSlopeY, got ${s.shadeSlopeY}", s.shadeSlopeY > 0.05f)
    }
}
