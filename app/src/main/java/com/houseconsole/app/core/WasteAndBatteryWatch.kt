package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * `aura-domu` #1 Bin / Waste Collection Card (compatible with HA Waste Collection Schedule).
 */
@Serializable
data class WasteBin(
    val id: String,
    val label: String,
    /** Hex accent color (e.g. "#22C55E" green, "#FACC15" yellow recycling, "#EF4444" landfill). */
    val colorHex: Long = 0xFF22C55EL,
    /** ISO-8601 date string (`YYYY-MM-DD`) for next pickup. */
    val nextDateIso: String = "",
    /** Optional Home Assistant sensor entity ID (e.g. `sensor.waste_recycling`). */
    val entityId: String = "",
)

object WasteCollectionPolicy {
    fun daysUntil(bin: WasteBin, today: LocalDate = LocalDate.now()): Int? {
        val raw = bin.nextDateIso.trim().take(10)
        val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
        return ChronoUnit.DAYS.between(today, date).toInt()
    }

    fun countdownLabel(bin: WasteBin, today: LocalDate = LocalDate.now()): String {
        val days = daysUntil(bin, today) ?: return "Schedule TBD"
        return when {
            days < 0 -> "Missed / ${-days}d ago"
            days == 0 -> "Today"
            days == 1 -> "Tomorrow"
            else -> "In $days days"
        }
    }

    fun sortedByNext(bins: List<WasteBin>, today: LocalDate = LocalDate.now()): List<WasteBin> =
        bins.sortedWith(
            compareBy<WasteBin> { daysUntil(it, today)?.let { d -> if (d < 0) Int.MAX_VALUE - 1 else d } ?: Int.MAX_VALUE }
                .thenBy { it.label.lowercase() },
        )

    /** Infers a sensible bin color from common collection names. */
    fun colorForName(name: String): Long {
        val s = name.lowercase()
        return when {
            s.contains("recycl") || s.contains("yellow") -> 0xFFFACC15L
            s.contains("green") || s.contains("garden") || s.contains("organic") || s.contains("food") -> 0xFF22C55EL
            s.contains("glass") || s.contains("paper") || s.contains("blue") -> 0xFF3B82F6L
            s.contains("general") || s.contains("landfill") || s.contains("trash") || s.contains("rubbish") || s.contains("red") -> 0xFFEF4444L
            else -> 0xFF64748BL
        }
    }
}

/**
 * `aura-domu` #2 Low-Battery Sensor Watch.
 * Scans battery entities and bubbles critical/low sensors to the top.
 */
data class BatteryWatchEntry(
    val entityId: String,
    val name: String,
    val percent: Int,
    val status: BatteryWatchStatus,
)

enum class BatteryWatchStatus {
    CRITICAL,
    LOW,
    OK,
}

object LowBatteryWatchPolicy {
    const val DEFAULT_LOW_THRESHOLD = 25
    const val CRITICAL_THRESHOLD = 10

    private val NON_DEVICE_BATTERY_TOKENS = listOf(
        "power",
        "discharge",
        "charge_today",
        "charge today",
        "capacity",
        "solar",
        "inverter",
        "powerwall",
        "home_battery",
        "home battery",
        "house_battery",
        "house battery",
        "grid",
        "kwh",
        "watt",
    )

    fun isDeviceBatterySensor(entityId: String, friendlyName: String): Boolean {
        val idLow = entityId.lowercase()
        val nameLow = friendlyName.lowercase()
        if (!idLow.contains("battery") && !nameLow.contains("battery")) return false
        return NON_DEVICE_BATTERY_TOKENS.none { tok -> idLow.contains(tok) || nameLow.contains(tok) }
    }

    fun scan(
        entities: Map<String, Pair<String, String>>, // entityId -> (friendlyName, rawState)
        lowThresholdPct: Int = DEFAULT_LOW_THRESHOLD,
        onlyFlagged: Boolean = false,
    ): List<BatteryWatchEntry> {
        val low = lowThresholdPct.coerceIn(5, 50)
        return entities.entries.mapNotNull { (id, pair) ->
            val (name, raw) = pair
            if (!isDeviceBatterySensor(id, name)) return@mapNotNull null
            val pct = raw.trim().removeSuffix("%").toDoubleOrNull()?.toInt() ?: return@mapNotNull null
            if (pct !in 0..100) return@mapNotNull null
            val status = when {
                pct <= CRITICAL_THRESHOLD -> BatteryWatchStatus.CRITICAL
                pct <= low -> BatteryWatchStatus.LOW
                else -> BatteryWatchStatus.OK
            }
            if (onlyFlagged && status == BatteryWatchStatus.OK) return@mapNotNull null
            BatteryWatchEntry(id, name.ifBlank { id }, pct, status)
        }.sortedWith(compareBy<BatteryWatchEntry> { it.percent }.thenBy { it.name.lowercase() })
    }
}
