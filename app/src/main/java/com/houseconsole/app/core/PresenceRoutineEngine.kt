package com.houseconsole.app.core

import com.houseconsole.app.positioning.ConsensusDecision

/**
 * #3.4 Smart Presence-Driven Household Routines:
 * Connects [ConsensusDecision] (room-level consensus) and [PlacesPolicy] (distance/direction)
 * to surface non-intrusive arrival, departure, and room-handoff prompts.
 */
data class PresenceRoutinePrompt(
    val id: String,
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val icon: String,
    val kind: String, // "leaving" | "arriving" | "room_handoff"
)

object PresenceRoutineEngine {
    fun evaluatePrompts(
        everyoneAway: Boolean,
        securityOpenCount: Int,
        approachingPersonName: String?,
        approachingDistanceM: Double?,
        roomDecision: ConsensusDecision?,
        outdoorTempC: Double? = null,
    ): List<PresenceRoutinePrompt> {
        val prompts = mutableListOf<PresenceRoutinePrompt>()

        if (everyoneAway && securityOpenCount > 0) {
            prompts += PresenceRoutinePrompt(
                id = "routine:leaving_check",
                title = "Everyone left",
                subtitle = "$securityOpenCount door/window item${if (securityOpenCount == 1) "" else "s"} still open",
                actionLabel = "Run Leaving Check",
                icon = "shield-lock-outline",
                kind = "leaving",
            )
        }

        if (!approachingPersonName.isNullOrBlank() && approachingDistanceM != null && approachingDistanceM in 300.0..5_000.0) {
            val dist = PlacesPolicy.formatDistance(approachingDistanceM)
            val climateNote = when {
                outdoorTempC != null && outdoorTempC >= 28.0 -> " — pre-cool home?"
                outdoorTempC != null && outdoorTempC <= 13.0 -> " — pre-heat home?"
                else -> " — welcome lights ready?"
            }
            prompts += PresenceRoutinePrompt(
                id = "routine:arriving:${approachingPersonName.lowercase()}",
                title = "$approachingPersonName heading home ($dist)",
                subtitle = "Detected approaching$climateNote",
                actionLabel = "Prepare Home",
                icon = "home-import-outline",
                kind = "arriving",
            )
        }

        if (roomDecision != null && roomDecision.switched && !roomDecision.electedRoomId.isNullOrBlank()) {
            val roomLabel = roomDecision.electedRoomId.replace('_', ' ').replaceFirstChar(Char::uppercase)
            prompts += PresenceRoutinePrompt(
                id = "routine:handoff:${roomDecision.deviceId}:${roomDecision.electedRoomId}",
                title = "Moved to $roomLabel",
                subtitle = "Transfer music & lighting focus?",
                actionLabel = "Move Here",
                icon = "speaker-multiple",
                kind = "room_handoff",
            )
        }

        return prompts
    }
}
