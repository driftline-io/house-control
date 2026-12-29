package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.ln

/**
 * Pure climate psychrometrics, formatting, HVAC mode capability, and setback math extracted
 * into `:feature-climate` so unit tests and future TV/Wear callers reuse it without `:app`.
 */
object ClimatePsychrometrics {
    /** Magnus-Tetens dew point formula in °C (`a = 17.625`, `b = 243.04`). */
    fun dewPointC(tempC: Double, rhPct: Double): Double {
        val rh = rhPct.coerceIn(1.0, 100.0)
        val a = 17.625
        val b = 243.04
        val gamma = ln(rh / 100.0) + (a * tempC) / (b + tempC)
        return (b * gamma) / (a - gamma)
    }

    fun formatRemaining(untilMs: Long, nowMs: Long): String {
        val remMs = (untilMs - nowMs).coerceAtLeast(0L)
        if (remMs <= 0L) return "0m"
        val totalMin = ceil(remMs / 60_000.0).toLong().coerceAtLeast(1L)
        return when {
            totalMin < 60L -> "${totalMin}m"
            else -> {
                val h = totalMin / 60L
                val m = totalMin % 60L
                if (m == 0L) "${h}h" else "${h}h ${m}m"
            }
        }
    }

    fun formatClockHm(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
        return "%02d:%02d".format(zdt.hour, zdt.minute)
    }

    fun supportsMode(entity: Entity, mode: String): Boolean {
        val modes = entity.strings("hvac_modes")
        if (modes.isEmpty()) return mode in setOf("off", "cool", "heat")
        return modes.any { it.equals(mode, ignoreCase = true) }
    }

    /** Returns `0` (safe), `1` (watch), or `2` (high mould/condensation risk). */
    fun mouldSeverityScore(tempC: Double, rhPct: Double, outsideTempC: Double? = null): Int {
        val dp = dewPointC(tempC, rhPct)
        val spread = (tempC - dp).coerceAtLeast(0.0)
        val coldWall = outsideTempC != null &&
            outsideTempC < 14.0 &&
            rhPct >= 65.0 &&
            dp >= (tempC - (tempC - outsideTempC) * 0.25) - 1.0
        return when {
            rhPct >= 75.0 || spread <= 2.5 || coldWall -> 2
            rhPct >= 65.0 || spread <= 4.5 -> 1
            else -> 0
        }
    }

    /** Adjusts a target setpoint gently for peak-tariff shifting while preserving comfort bounds. */
    fun effectiveSetbackTargetC(baseTargetC: Double, hvacMode: String, deltaC: Double): Double {
        val safeDelta = deltaC.coerceIn(0.0, 4.0)
        return when (hvacMode.lowercase()) {
            "cool" -> (baseTargetC + safeDelta).coerceIn(16.0, 30.0)
            "heat" -> (baseTargetC - safeDelta).coerceIn(14.0, 26.0)
            else -> baseTargetC.coerceIn(14.0, 30.0)
        }
    }
}
