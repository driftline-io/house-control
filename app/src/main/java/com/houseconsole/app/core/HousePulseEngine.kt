package com.houseconsole.app.core

/**
 * 6.2 House Pulse:
 * A tiny, wordless 5-state sensory grammar driving:
 * - Subtle 4dp peripheral edge aura on wall tablet, phone, and iOS shells
 * - 3-beat tactile haptic chords on darkened ambient / watch screens
 * - Compact single-byte code (`0..4`) synced to Wear OS via `/house/glance`
 */
object HousePulseEngine {
    enum class State(
        val code: Int,
        val label: String,
        val colorHex: Long,
        val breathDurationMs: Int,
        val chordTimingsMs: LongArray,
        val chordAmplitudes: IntArray,
    ) {
        CALM(
            code = 0,
            label = "Calm",
            colorHex = 0xFF588DFF,
            breathDurationMs = 4200,
            chordTimingsMs = longArrayOf(0L, 140L),
            chordAmplitudes = intArrayOf(0, 70),
        ),
        SURPLUS(
            code = 1,
            label = "Solar Surplus",
            colorHex = 0xFF2FD494,
            breathDurationMs = 3400,
            chordTimingsMs = longArrayOf(0L, 110L, 120L, 180L),
            chordAmplitudes = intArrayOf(0, 90, 0, 140),
        ),
        ARRIVING(
            code = 2,
            label = "Arriving Soon",
            colorHex = 0xFFF2AE30,
            breathDurationMs = 2600,
            chordTimingsMs = longArrayOf(0L, 90L, 90L, 90L, 90L, 120L),
            chordAmplitudes = intArrayOf(0, 80, 0, 110, 0, 140),
        ),
        OPEN_ENTRY(
            code = 3,
            label = "Entry Open",
            colorHex = 0xFFDF840C,
            breathDurationMs = 1900,
            chordTimingsMs = longArrayOf(0L, 70L, 80L, 70L),
            chordAmplitudes = intArrayOf(0, 190, 0, 190),
        ),
        ALERT(
            code = 4,
            label = "Attention",
            colorHex = 0xFFF25F58,
            breathDurationMs = 1100,
            chordTimingsMs = longArrayOf(0L, 120L, 70L, 120L, 70L, 200L),
            chordAmplitudes = intArrayOf(0, 230, 0, 230, 0, 255),
        );

        companion object {
            fun fromCode(code: Int): State = entries.firstOrNull { it.code == code } ?: CALM
        }
    }

    data class Snapshot(
        val state: State,
        val detail: String,
    )

    fun evaluate(
        hasUrgentAlert: Boolean = false,
        hasOpenEntry: Boolean = false,
        isSomeoneArrivingSoon: Boolean = false,
        hasFreeSolarSurplus: Boolean = false,
    ): Snapshot = when {
        hasUrgentAlert -> Snapshot(State.ALERT, "Urgent alert active")
        hasOpenEntry -> Snapshot(State.OPEN_ENTRY, "Door or gate open")
        isSomeoneArrivingSoon -> Snapshot(State.ARRIVING, "Family arriving soon")
        hasFreeSolarSurplus -> Snapshot(State.SURPLUS, "Free solar surplus")
        else -> Snapshot(State.CALM, "All calm")
    }
}
