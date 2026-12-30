package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Pure-JVM mixed-powertrain garage metadata (manual cars without an HA integration,
 * Bluetooth disconnect parked-spot pins, and service/registration/insurance reminders).
 */
@Serializable
data class EvGarageMeta(
    val powertrain: String = "", // "", "ev", "phev", "ice"
    val manualOnly: Boolean = false,
    val licensePlate: String = "",
    val bluetoothDeviceName: String = "",
    val parkedLat: Double? = null,
    val parkedLon: Double? = null,
    val parkedAtMs: Long = 0L,
    val parkedNote: String = "",
    val manualOdometerKm: Double? = null,
    val serviceDueDateIso: String = "",
    val serviceDueOdometerKm: Double? = null,
    val regoDueDateIso: String = "",
    val insuranceDueDateIso: String = "",
)

enum class ReminderUrgency { OVERDUE, DUE_SOON, OK }

data class VehicleReminderItem(
    val kind: String,
    val label: String,
    val detail: String,
    val urgency: ReminderUrgency,
    val sortDays: Long,
)

object CoreVehicleGarageAndReminders {
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    fun normalizePowertrain(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "ice", "gas", "petrol", "diesel", "fuel" -> "ice"
        "phev", "hybrid", "plug-in" -> "phev"
        "ev", "electric" -> "ev"
        else -> ""
    }

    fun powertrainLabel(meta: EvGarageMeta?, isElectricFallback: Boolean, isHybridFallback: Boolean): String =
        when (normalizePowertrain(meta?.powertrain)) {
            "ice" -> "GAS"
            "phev" -> "HYBRID"
            "ev" -> "EV"
            else -> when {
                isHybridFallback -> "HYBRID"
                isElectricFallback -> "EV"
                else -> "GAS"
            }
        }

    fun evaluateReminders(
        meta: EvGarageMeta?,
        currentOdometerKm: Double?,
        todayEpochDay: Long = LocalDate.now().toEpochDay(),
        dueSoonDays: Long = 30L,
        dueSoonKm: Double = 1000.0,
    ): List<VehicleReminderItem> {
        if (meta == null) return emptyList()
        val out = mutableListOf<VehicleReminderItem>()

        fun addDateReminder(kind: String, label: String, rawIso: String) {
            val clean = rawIso.trim()
            if (clean.isEmpty()) return
            val date = runCatching { LocalDate.parse(clean.take(10), DATE_FMT) }.getOrNull() ?: return
            val delta = date.toEpochDay() - todayEpochDay
            val urgency = when {
                delta < 0 -> ReminderUrgency.OVERDUE
                delta <= dueSoonDays -> ReminderUrgency.DUE_SOON
                else -> ReminderUrgency.OK
            }
            val detail = when {
                delta < -1 -> "Overdue by ${-delta} days ($clean)"
                delta == -1L -> "Overdue by 1 day ($clean)"
                delta == 0L -> "Due today ($clean)"
                delta == 1L -> "Due tomorrow ($clean)"
                else -> "Due in $delta days ($clean)"
            }
            out += VehicleReminderItem(kind = kind, label = label, detail = detail, urgency = urgency, sortDays = delta)
        }

        addDateReminder("service_date", "Service due", meta.serviceDueDateIso)
        addDateReminder("rego", "Registration", meta.regoDueDateIso)
        addDateReminder("insurance", "Insurance", meta.insuranceDueDateIso)

        val dueKm = meta.serviceDueOdometerKm?.takeIf { it.isFinite() && it > 0.0 }
        val curKm = currentOdometerKm?.takeIf { it.isFinite() && it >= 0.0 }
        if (dueKm != null && curKm != null) {
            val remKm = dueKm - curKm
            val urgency = when {
                remKm < 0.0 -> ReminderUrgency.OVERDUE
                remKm <= dueSoonKm -> ReminderUrgency.DUE_SOON
                else -> ReminderUrgency.OK
            }
            val detail = if (remKm < 0.0) {
                "Overdue by ${(-remKm).roundToInt()} km (target ${dueKm.roundToInt()} km)"
            } else {
                "In ${remKm.roundToInt()} km (at ${dueKm.roundToInt()} km)"
            }
            // Rough sort equivalent: ~50 km/day so odometer reminders interleave cleanly with dates
            out += VehicleReminderItem(
                kind = "service_km",
                label = "Service (odometer)",
                detail = detail,
                urgency = urgency,
                sortDays = (remKm / 50.0).roundToInt().toLong(),
            )
        }

        return out.sortedWith(compareBy<VehicleReminderItem>({ it.urgency.ordinal }, { it.sortDays }, { it.label }))
    }

    fun matchesCarBluetoothName(configuredName: String, deviceName: String?): Boolean {
        val cfg = configuredName.trim().lowercase()
        val dev = deviceName?.trim()?.lowercase().orEmpty()
        if (cfg.length < 3 || dev.length < 3) return false
        return dev == cfg || dev.contains(cfg) || cfg.contains(dev)
    }

    fun formatParkedAge(parkedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (parkedAtMs <= 0L) return ""
        val diffMin = ((nowMs - parkedAtMs).coerceAtLeast(0L)) / 60_000L
        return when {
            diffMin < 1L -> "Just now"
            diffMin < 60L -> "${diffMin}m ago"
            diffMin < 1_440L -> "${diffMin / 60L}h ago"
            else -> "${diffMin / 1_440L}d ago"
        }
    }

    fun buildGeoUri(lat: Double, lon: Double, label: String): String {
        val encoded = URLEncoder.encode(label.ifBlank { "Parked Car" }, StandardCharsets.UTF_8.name())
        return "geo:$lat,$lon?q=$lat,$lon($encoded)"
    }
}
