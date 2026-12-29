package com.houseconsole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaProgressTest {
    @Test
    fun activePlaybackAdvances_pausedHolds_andStaleTimestampFallsBack() {
        val baseMs = 1_000_000L
        assertEquals(0.0, computeMediaProgressSeconds(true, 10.0, 0.0, baseMs, baseMs + 5_000L), 0.001)
        assertEquals(30.0, computeMediaProgressSeconds(false, 30.0, 214.0, baseMs, baseMs + 45_000L), 0.001)
        assertEquals(42.5, computeMediaProgressSeconds(true, 30.0, 214.0, baseMs, baseMs + 12_500L), 0.001)
        // Track end reached within 15s grace clamps cleanly to duration
        assertEquals(214.0, computeMediaProgressSeconds(true, 210.0, 214.0, baseMs, baseMs + 10_000L), 0.001)
        // Stale HA timestamp far beyond track end + 15s grace falls back to basePos instead of pinning 3:34/3:34
        assertEquals(45.0, computeMediaProgressSeconds(true, 45.0, 214.0, baseMs, baseMs + 600_000L), 0.001)
    }
}
