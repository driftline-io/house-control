package com.houseconsole.core.ha

import java.time.Instant
import java.time.ZonedDateTime

/**
 * Pure climate helper utilities shared across `:app`, `:tv`, and `:wear`:
 * - Slug normalization and auto-off timer discovery (`timer.<slug>_ac_auto_off`, etc.)
 * - Home Assistant duration / ISO timestamp parsing
 * - Compact countdown label formatting (`Off in 42m`)
 */
object CoreClimateRules {
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

    private val TIMER_SUFFIXES = listOf(
        "_ac_auto_off",
        "_auto_off",
        "_ac_timer",
        "_climate_auto_off",
        "_timer",
    )

    fun candidateSlugs(climateId: String, friendlyName: String? = null): List<String> {
        val out = LinkedHashSet<String>()
        fun addVariants(raw: String) {
            val base = raw.lowercase()
                .replace("'s", "")
                .replace("’s", "")
                .replace("'", "")
                .replace(NON_ALNUM_REGEX, "_")
                .trim('_')
            if (base.isBlank()) return
            out += base
            val noSuffix = base
                .removeSuffix("_air_conditioner")
                .removeSuffix("_aircon")
                .removeSuffix("_climate")
                .removeSuffix("_ac")
                .trim('_')
            if (noSuffix.isNotBlank()) out += noSuffix
            val noRoom = noSuffix
                .removeSuffix("_bedroom")
                .removeSuffix("_room")
                .trim('_')
            if (noRoom.isNotBlank() && noRoom.length >= 3) out += noRoom
        }
        addVariants(climateId.removePrefix("climate."))
        if (!friendlyName.isNullOrBlank()) addVariants(friendlyName)
        return out.toList()
    }

    fun <T> findAutoOffTimer(
        climateId: String,
        friendlyName: String?,
        lookupEntity: (String) -> T?,
    ): Pair<String, T>? {
        for (slug in candidateSlugs(climateId, friendlyName)) {
            for (suffix in TIMER_SUFFIXES) {
                val tid = "timer.$slug$suffix"
                val entity = lookupEntity(tid)
                if (entity != null) return tid to entity
            }
        }
        return null
    }

    fun parseDurationSec(raw: String?): Long? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("none", ignoreCase = true) || clean.equals("null", ignoreCase = true)) {
            return null
        }
        val parts = clean.split(":").map { it.trim().toLongOrNull() ?: return null }
        return when (parts.size) {
            1 -> parts[0].coerceAtLeast(0L)
            2 -> (parts[0] * 60L + parts[1]).coerceAtLeast(0L)
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).coerceAtLeast(0L)
            else -> null
        }
    }

    fun parseHaTimestampEpochMs(raw: String?): Long? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { ZonedDateTime.parse(clean).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(clean).toEpochMilli() }.getOrNull()
    }

    fun formatShortRemaining(leftSec: Long): String {
        val totalMin = (leftSec + 59L) / 60L
        return when {
            leftSec < 60L -> "<1m"
            totalMin < 60L -> "${totalMin}m"
            totalMin % 60L == 0L -> "${totalMin / 60L}h"
            else -> "${totalMin / 60L}h ${totalMin % 60L}m"
        }
    }

    fun resolveAutoOffRemainingLabel(
        available: Boolean,
        state: String,
        finishesAtRaw: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        if (!available || state != "active") return null
        val finishesMs = parseHaTimestampEpochMs(finishesAtRaw) ?: return null
        val leftSec = ((finishesMs - nowMs) / 1000L).coerceAtLeast(0L)
        if (leftSec <= 0L) return null
        return "Off in ${formatShortRemaining(leftSec)}"
    }
}
