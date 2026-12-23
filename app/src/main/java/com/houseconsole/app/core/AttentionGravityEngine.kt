package com.houseconsole.app.core

/**
 * 2.2 Attention Gravity:
 * Routes time-sensitive cues (doorbell rings, room handoffs, wake briefings) exclusively
 * to the single household surface closest to the occupant when room confidence is high,
 * falling back cleanly to broadcast when presence is ambiguous.
 */
object AttentionGravityEngine {
    const val DEFAULT_CONFIDENCE_THRESHOLD = 0.55f
    const val WAKE_RECENCY_WINDOW_MS = 90_000L

    enum class SurfaceKind(val id: String, val label: String) {
        TABLET("tablet", "Wall Tablet"),
        PHONE("phone", "Phone"),
        TV("tv", "Living Room TV"),
        WATCH("watch", "Watch"),
        CAR("car", "In-Car Display"),
    }

    data class SurfaceCandidate(
        val id: String,
        val kind: SurfaceKind,
        val label: String,
        val roomId: String? = null,
        val isScreenOn: Boolean = false,
        val isDriving: Boolean = false,
        val isAvailable: Boolean = true,
    )

    data class RouteInput(
        val detectedRoomId: String? = null,
        val roomConfidence: Float = 0f,
        val lastWakeSurfaceId: String? = null,
        val lastWakeAtMs: Long = 0L,
        val nowMs: Long = 0L,
        val hourOfDay: Int = 12,
        val surfaces: List<SurfaceCandidate> = emptyList(),
        val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
    )

    data class RouteDecision(
        val targetSurfaceIds: List<String>,
        val isBroadcastFallback: Boolean,
        val primarySurfaceId: String?,
        val wakeContextMode: String,
        val reason: String,
    )

    fun wakeContextForHour(hourOfDay: Int): String = when (hourOfDay) {
        in 6..10 -> "morning_launch"
        in 18..22 -> "evening_calm"
        23, in 0..5 -> "night_quiet"
        else -> "day_standard"
    }

    fun route(input: RouteInput): RouteDecision {
        val available = input.surfaces.filter { it.isAvailable }
        val wakeMode = wakeContextForHour(input.hourOfDay)
        if (available.isEmpty()) {
            return RouteDecision(
                targetSurfaceIds = emptyList(),
                isBroadcastFallback = true,
                primarySurfaceId = null,
                wakeContextMode = wakeMode,
                reason = "No active surfaces available",
            )
        }

        // 1. Driving takes absolute priority for hands-free in-car delivery.
        val drivingCar = available.firstOrNull { it.kind == SurfaceKind.CAR && it.isDriving }
        if (drivingCar != null) {
            return RouteDecision(
                targetSurfaceIds = listOf(drivingCar.id),
                isBroadcastFallback = false,
                primarySurfaceId = drivingCar.id,
                wakeContextMode = wakeMode,
                reason = "Routed to ${drivingCar.label} (currently driving)",
            )
        }

        // 2. Fresh face/motion wake on a specific panel outranks stale room guesses.
        val wakeFresh = input.lastWakeSurfaceId != null &&
            input.lastWakeAtMs > 0L &&
            (input.nowMs - input.lastWakeAtMs) in 0L..WAKE_RECENCY_WINDOW_MS
        if (wakeFresh) {
            val woken = available.firstOrNull { it.id == input.lastWakeSurfaceId }
            if (woken != null) {
                return RouteDecision(
                    targetSurfaceIds = listOf(woken.id),
                    isBroadcastFallback = false,
                    primarySurfaceId = woken.id,
                    wakeContextMode = wakeMode,
                    reason = "Routed to ${woken.label} (recent approach wake)",
                )
            }
        }

        // 3. Score room-matched surfaces when room localization clears the confidence bar.
        if (!input.detectedRoomId.isNullOrBlank() && input.roomConfidence >= input.confidenceThreshold) {
            val inRoom = available.filter { it.roomId == input.detectedRoomId }
            if (inRoom.isNotEmpty()) {
                val winner = inRoom.maxByOrNull { s ->
                    var score = 100
                    if (s.isScreenOn) score += 40
                    score += when (s.kind) {
                        SurfaceKind.TABLET -> 30
                        SurfaceKind.TV -> 20
                        SurfaceKind.PHONE -> 15
                        SurfaceKind.WATCH -> 10
                        SurfaceKind.CAR -> 0
                    }
                    score
                }!!
                val pct = (input.roomConfidence * 100f).toInt().coerceIn(0, 100)
                return RouteDecision(
                    targetSurfaceIds = listOf(winner.id),
                    isBroadcastFallback = false,
                    primarySurfaceId = winner.id,
                    wakeContextMode = wakeMode,
                    reason = "Routed to ${winner.label} ($pct% room confidence)",
                )
            }
        }

        // 4. Ambiguous presence: broadcast safely so urgent rings are never silently dropped.
        return RouteDecision(
            targetSurfaceIds = available.map { it.id },
            isBroadcastFallback = true,
            primarySurfaceId = available.firstOrNull { it.isScreenOn }?.id ?: available.first().id,
            wakeContextMode = wakeMode,
            reason = "Presence ambiguous — broadcasting to all ${available.size} surfaces",
        )
    }
}
