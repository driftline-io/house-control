package com.houseconsole.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiTouchGesturesTest {

    @Test
    fun deliberateTwoFingerParallelSwipeDownIsDetected() {
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(200f, 300f),
            start1 = Offset(360f, 305f),
            cur0 = Offset(208f, 490f),
            cur1 = Offset(370f, 492f),
            thresholdPx = 150f,
        )
        assertEquals(TwoFingerSwipeDirection.DOWN, dir)
    }

    @Test
    fun deliberateTwoFingerParallelSwipeUpIsDetected() {
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(220f, 600f),
            start1 = Offset(390f, 595f),
            cur0 = Offset(214f, 410f),
            cur1 = Offset(385f, 405f),
            thresholdPx = 150f,
        )
        assertEquals(TwoFingerSwipeDirection.UP, dir)
    }

    @Test
    fun shortTwoFingerMovementDoesNotFire() {
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(200f, 300f),
            start1 = Offset(350f, 300f),
            cur0 = Offset(202f, 400f),
            cur1 = Offset(352f, 405f),
            thresholdPx = 150f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, dir)
    }

    @Test
    fun symmetricPinchToZoomInAndOutNeverTriggersSwipe() {
        val spread = classifyTwoFingerVerticalSwipe(
            start0 = Offset(300f, 400f),
            start1 = Offset(360f, 450f),
            cur0 = Offset(180f, 220f),
            cur1 = Offset(480f, 640f),
            thresholdPx = 135f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, spread)

        val pinch = classifyTwoFingerVerticalSwipe(
            start0 = Offset(180f, 220f),
            start1 = Offset(480f, 640f),
            cur0 = Offset(300f, 400f),
            cur1 = Offset(360f, 450f),
            thresholdPx = 135f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, pinch)
    }

    @Test
    fun asymmetricOneFingerAnchoredPinchNeverTriggersSwipe() {
        // Thumb mostly anchored while index spreads 320px upward (shifts midpoint Y by -165px)
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(300f, 520f),
            start1 = Offset(360f, 470f),
            cur0 = Offset(295f, 510f),
            cur1 = Offset(420f, 150f),
            thresholdPx = 135f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, dir)
    }

    @Test
    fun driftingSpreadZoomNeverTriggersSwipe() {
        // Both fingers drift upward while spreading rapidly apart
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(300f, 500f),
            start1 = Offset(360f, 500f),
            cur0 = Offset(190f, 380f),
            cur1 = Offset(490f, 260f),
            thresholdPx = 135f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, dir)
    }

    @Test
    fun diagonalOrHorizontalTwoFingerPanNeverTriggersVerticalSwipe() {
        // Cumulative horizontal pan exceeds vertical slope even though vertical travel > threshold
        val dir = classifyTwoFingerVerticalSwipe(
            start0 = Offset(150f, 300f),
            start1 = Offset(260f, 300f),
            cur0 = Offset(410f, 470f),
            cur1 = Offset(520f, 470f),
            thresholdPx = 135f,
        )
        assertEquals(TwoFingerSwipeDirection.NONE, dir)
    }

    @Test
    fun exclusionRegistrySuppressesTouchesInsideMapBoundsAndClearsOnDispose() {
        val registry = MultiTouchExclusionRegistry()
        val mapKey = Any()
        val mapBounds = Rect(left = 32f, top = 180f, right = 1048f, bottom = 920f)
        registry.update(mapKey, mapBounds)

        assertTrue(registry.contains(Offset(500f, 500f)))
        assertFalse(registry.contains(Offset(500f, 1200f)))
        // Even if one finger lands outside and the second finger lands inside the map, suppress
        assertTrue(registry.containsAny(listOf(Offset(500f, 1000f), Offset(520f, 880f))))
        assertFalse(registry.containsAny(listOf(Offset(200f, 1100f), Offset(400f, 1150f))))

        // Zero-area rect clears entry
        registry.update(mapKey, Rect.Zero)
        assertFalse(registry.contains(Offset(500f, 500f)))

        // Re-register and remove explicitly on dispose
        registry.update(mapKey, mapBounds)
        assertTrue(registry.contains(Offset(500f, 500f)))
        registry.remove(mapKey)
        assertFalse(registry.contains(Offset(500f, 500f)))
    }
}
