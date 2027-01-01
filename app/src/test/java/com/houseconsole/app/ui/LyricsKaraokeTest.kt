package com.houseconsole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsKaraokeTest {

    @Test
    fun computeLyricCenterScrollOffsetHandlesSingleMultiLineAndFallback() {
        assertEquals(30, computeLyricCenterScrollOffset(itemHeightPx = 60, fallbackItemHeightPx = 40))
        assertEquals(56, computeLyricCenterScrollOffset(itemHeightPx = 112, fallbackItemHeightPx = 40))
        assertEquals(84, computeLyricCenterScrollOffset(itemHeightPx = 168, fallbackItemHeightPx = 40))
        assertEquals(20, computeLyricCenterScrollOffset(itemHeightPx = null, fallbackItemHeightPx = 40))
        assertEquals(0, computeLyricCenterScrollOffset(itemHeightPx = -10, fallbackItemHeightPx = 40))
    }

    @Test
    fun computeVisibleItemCenterDeltaPxHandlesAboveCenteredBelowAndTallItems() {
        // Viewport [0, 400] -> center = 200
        assertEquals(-50, computeVisibleItemCenterDeltaPx(itemOffset = 120, itemSize = 60, viewportStartOffset = 0, viewportEndOffset = 400))
        assertEquals(0, computeVisibleItemCenterDeltaPx(itemOffset = 170, itemSize = 60, viewportStartOffset = 0, viewportEndOffset = 400))
        assertEquals(80, computeVisibleItemCenterDeltaPx(itemOffset = 250, itemSize = 60, viewportStartOffset = 0, viewportEndOffset = 400))
        // Tall 3-line wrapped item of height 180 starting at 160 -> midpoint 250 -> delta +50
        assertEquals(50, computeVisibleItemCenterDeltaPx(itemOffset = 160, itemSize = 180, viewportStartOffset = 0, viewportEndOffset = 400))
    }

    @Test
    fun computeKaraokeLineSweepsZeroAndFull() {
        val single = listOf(KaraokeLineSpan(left = 50f, right = 250f, top = 0f, bottom = 30f))
        assertTrue(computeKaraokeLineSweeps(single, progress = 0f, containerWidth = 300f, containerHeight = 36f).isEmpty())
        assertTrue(computeKaraokeLineSweeps(emptyList(), progress = 0.5f, containerWidth = 300f, containerHeight = 36f).isEmpty())

        val full = computeKaraokeLineSweeps(single, progress = 1f, containerWidth = 300f, containerHeight = 36f)
        assertEquals(1, full.size)
        assertTrue(full[0].isFullLine)
        assertEquals(0f, full[0].top, 0.01f)
        assertEquals(36f, full[0].bottom, 0.01f)
        assertEquals(300f, full[0].right, 0.01f)

        val mid = computeKaraokeLineSweeps(single, progress = 0.5f, containerWidth = 300f, containerHeight = 36f)
        assertEquals(1, mid.size)
        assertFalse(mid[0].isFullLine)
        assertEquals(150f, mid[0].right, 0.01f)
    }

    @Test
    fun computeKaraokeLineSweepsMultiLineUnequalWidths() {
        // Line widths: 100, 200, 100 -> total 400
        val spans = listOf(
            KaraokeLineSpan(left = 100f, right = 200f, top = 4f, bottom = 32f),
            KaraokeLineSpan(left = 50f, right = 250f, top = 32f, bottom = 60f),
            KaraokeLineSpan(left = 100f, right = 200f, top = 60f, bottom = 88f),
        )

        // 25% = 100px -> line 0 full
        val p25 = computeKaraokeLineSweeps(spans, progress = 0.25f, containerWidth = 300f, containerHeight = 96f)
        assertEquals(1, p25.size)
        assertTrue(p25[0].isFullLine)
        assertEquals(0f, p25[0].top, 0.01f)
        assertEquals(32f, p25[0].bottom, 0.01f)
        assertEquals(300f, p25[0].right, 0.01f)

        // 50% = 200px -> line 0 full + line 1 half (50 + 100 = 150)
        val p50 = computeKaraokeLineSweeps(spans, progress = 0.50f, containerWidth = 300f, containerHeight = 96f)
        assertEquals(2, p50.size)
        assertTrue(p50[0].isFullLine)
        assertFalse(p50[1].isFullLine)
        assertEquals(32f, p50[1].top, 0.01f)
        assertEquals(60f, p50[1].bottom, 0.01f)
        assertEquals(150f, p50[1].right, 0.01f)

        // 87.5% = 350px -> line 0 full + line 1 full + line 2 half (100 + 50 = 150, bottom = containerHeight)
        val p875 = computeKaraokeLineSweeps(spans, progress = 0.875f, containerWidth = 300f, containerHeight = 96f)
        assertEquals(3, p875.size)
        assertTrue(p875[0].isFullLine)
        assertTrue(p875[1].isFullLine)
        assertFalse(p875[2].isFullLine)
        assertEquals(60f, p875[2].top, 0.01f)
        assertEquals(96f, p875[2].bottom, 0.01f)
        assertEquals(150f, p875[2].right, 0.01f)
    }
}
