package com.houseconsole.app.ambient

import kotlinx.serialization.Serializable

/**
 * #9 Ambient CPU/GPU Pause Optimizations for cooler, quieter 24/7 wall tablets.
 */
@Serializable
data class AmbientPerfConfig(
    val pauseDashboardRendering: Boolean = true,
    val throttleTelemetryMs: Long = 5_000L,
    val reduceAnimationFps: Boolean = true,
)

data class AmbientPerfState(
    val renderDashboard: Boolean,
    val telemetryIntervalMs: Long,
    val targetFps: Int,
)

object AmbientPerfPolicy {
    fun decide(
        ambientActive: Boolean,
        isLowPowerDevice: Boolean = false,
        config: AmbientPerfConfig = AmbientPerfConfig(),
    ): AmbientPerfState {
        if (!ambientActive) {
            return AmbientPerfState(
                renderDashboard = true,
                telemetryIntervalMs = 1_000L,
                targetFps = 60,
            )
        }
        return AmbientPerfState(
            renderDashboard = !config.pauseDashboardRendering,
            telemetryIntervalMs = config.throttleTelemetryMs.coerceAtLeast(1_000L),
            targetFps = when {
                isLowPowerDevice && config.reduceAnimationFps -> 15
                config.reduceAnimationFps -> 30
                else -> 60
            },
        )
    }
}
