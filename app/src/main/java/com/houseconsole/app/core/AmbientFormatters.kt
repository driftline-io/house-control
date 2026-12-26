package com.houseconsole.app.core

/**
 * #1.2 / #2.2 / #5.2 Extracted Ambient Layout Scaling Helper (strangler extraction from AmbientScreen.kt).
 */
data class CompactAmbientBounds(
    val nodeDiameterDp: Float,
    val homeDiameterDp: Float,
    val wingYDp: Float,
)

object AmbientLayoutCalculator {
    fun computeEnergyNodeBounds(stageHeightDp: Float): CompactAmbientBounds {
        val h = stageHeightDp.coerceAtLeast(80f)
        val maxTwoRow = (h - 18f) * 0.46f
        val node = minOf(h * 0.38f, maxTwoRow, 100f).coerceIn(38f, 100f)
        val home = (node * 1.16f).coerceAtMost((h - 8f).coerceAtLeast(42f)).coerceAtMost(116f)
        val maxWingY = (h * 0.5f - node * 0.5f - 4f).coerceAtLeast(node * 0.5f + 3f)
        val wingY = (h * 0.27f).coerceAtLeast(node * 0.5f + 4f).coerceAtMost(maxWingY)
        return CompactAmbientBounds(node, home, wingY)
    }
}
