package com.houseconsole.app.core

import android.content.Context
import androidx.core.content.edit

/**
 * Bundle B (#11 + #32): Role-aware First-Week Starter Checklist stored inside existing
 * `"overview_layout"` SharedPreferences (no new prefs file needed).
 */
object FirstWeekChecklistEngine {
    private const val PREFS_NAME = "overview_layout"
    private const val KEY_DONE_PREFIX = "fw_done_"
    private const val KEY_DISMISSED = "fw_dismissed"

    data class ChecklistStep(
        val id: String,
        val title: String,
        val subtitle: String,
        val targetAction: String, // "dock" | "climate" | "security" | "family" | "settings"
    )

    fun stepsFor(isAdmin: Boolean, hasSolar: Boolean, hasClimate: Boolean): List<ChecklistStep> =
        if (isAdmin) {
            listOf(
                ChecklistStep(
                    id = "pin_dock",
                    title = "Pin your 4 phone tabs",
                    subtitle = "Choose which daily Spaces stay on your bottom bar.",
                    targetAction = "dock",
                ),
                if (hasClimate) {
                    ChecklistStep(
                        id = "comfort_profile",
                        title = "Try a Comfort Profile",
                        subtitle = "Set Home, Eco, or Night once for every room.",
                        targetAction = "climate",
                    )
                } else {
                    ChecklistStep(
                        id = "energy_glance",
                        title = if (hasSolar) "Check your solar glance" else "Review Energy controls",
                        subtitle = "Switch between calm Glance and Tuning details anytime.",
                        targetAction = "energy",
                    )
                },
                ChecklistStep(
                    id = "bedtime_check",
                    title = "Run a Bedtime ready check",
                    subtitle = "Verify locks, doors, and perimeter sensors before sleep.",
                    targetAction = "security",
                ),
            )
        } else {
            listOf(
                ChecklistStep(
                    id = "test_alerts",
                    title = "Check family messages & alerts",
                    subtitle = "Make sure household check-ins reach this phone.",
                    targetAction = "family",
                ),
                ChecklistStep(
                    id = "pin_dock",
                    title = "Pin your 3–4 favorites",
                    subtitle = "Keep the tabs you actually open on the bottom bar.",
                    targetAction = "dock",
                ),
                ChecklistStep(
                    id = "text_privacy",
                    title = "Set text size & privacy",
                    subtitle = "Adjust readability, motion level, and location pause.",
                    targetAction = "settings",
                ),
            )
        }

    fun isDismissed(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_DISMISSED, false)

    fun setDismissed(context: Context, dismissed: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { putBoolean(KEY_DISMISSED, dismissed) }
    }

    fun completedIds(context: Context, isAdmin: Boolean): Set<String> {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString("$KEY_DONE_PREFIX${if (isAdmin) "admin" else "member"}", null).orEmpty()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun markCompleted(context: Context, isAdmin: Boolean, stepId: String) {
        val next = completedIds(context, isAdmin) + stepId
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString("$KEY_DONE_PREFIX${if (isAdmin) "admin" else "member"}", next.sorted().joinToString(","))
        }
    }
}

/**
 * #13 Feel Pulse vote tracker persisted inside existing `"comfort_profiles_prefs"`.
 * Three consecutive identical votes (`"too_warm"` or `"too_cold"`) suggest a 0.5°C shift.
 */
object FeelPulseTracker {
    private const val PREFS_NAME = "comfort_profiles_prefs"
    private const val KEY_STREAK_VOTE = "feel_pulse_vote"
    private const val KEY_STREAK_COUNT = "feel_pulse_count"
    const val THRESHOLD = 3

    data class PulseState(
        val lastVote: String = "",
        val streakCount: Int = 0,
    ) {
        val suggestedDeltaC: Double?
            get() = when {
                streakCount >= THRESHOLD && lastVote == "too_warm" -> -0.5
                streakCount >= THRESHOLD && lastVote == "too_cold" -> 0.5
                else -> null
            }
    }

    fun recordVote(prev: PulseState, vote: String): PulseState = when (vote) {
        "just_right" -> PulseState(lastVote = "just_right", streakCount = 0)
        "too_warm", "too_cold" -> {
            val count = if (prev.lastVote == vote) prev.streakCount + 1 else 1
            PulseState(lastVote = vote, streakCount = count)
        }
        else -> prev
    }

    fun load(context: Context): PulseState {
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return PulseState(
            lastVote = sp.getString(KEY_STREAK_VOTE, null).orEmpty(),
            streakCount = sp.getInt(KEY_STREAK_COUNT, 0),
        )
    }

    fun save(context: Context, state: PulseState) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_STREAK_VOTE, state.lastVote)
            putInt(KEY_STREAK_COUNT, state.streakCount)
        }
    }
}
