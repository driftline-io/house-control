package com.houseconsole.app.ui

import kotlinx.serialization.Serializable
import kotlin.math.abs

/**
 * #7 Compass / Edge-Swipe Navigation for wall tablets.
 */
@Serializable
data class CompassNavConfig(
    val enabled: Boolean = false,
    val leftTarget: String = "areas",
    val rightTarget: String = "cameras",
    val upTarget: String = "overview",
    val downTarget: String = "media",
    val minSwipeDp: Float = 72f,
)

object CompassNavPolicy {
    /**
     * Resolves a directional edge swipe vector `(dx, dy)` in px into a destination tab key,
     * rejecting short or ambiguous diagonal swipes.
     */
    fun resolveSwipe(dx: Float, dy: Float, thresholdPx: Float, config: CompassNavConfig): String? {
        if (!config.enabled || thresholdPx <= 0f) return null
        val ax = abs(dx)
        val ay = abs(dy)
        if (maxOf(ax, ay) < thresholdPx) return null
        // Reject ambiguous diagonals
        if (ax > 0f && ay > 0f && (minOf(ax, ay) / maxOf(ax, ay)) > 0.65f) return null
        return if (ax > ay) {
            if (dx > 0f) config.rightTarget else config.leftTarget
        } else {
            if (dy > 0f) config.downTarget else config.upTarget
        }.takeIf { it.isNotBlank() }
    }
}
