package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Home Assistant instance unit configuration & country metadata (`get_config`).
 * Allows North American (`°F`, `mi`, `mph`, `inHg`, `in`), Canadian (`°C`, `km`, `km/h`, `kPa`/`hPa`),
 * UK (`°C`, `mi`, `mph`), and metric (`°C`, `km`, `km/h`, `hPa`) homes to render accurately.
 */
@Serializable
data class HaUnitSystem(
    val temperatureUnit: String = "°C",
    val lengthUnit: String = "km",
    val windSpeedUnit: String = "km/h",
    val pressureUnit: String = "hPa",
    val precipUnit: String = "mm",
    val country: String = "",
    val fromGetConfig: Boolean = false,
) {
    val isFahrenheit: Boolean get() = temperatureUnit.contains("F", ignoreCase = true)
    val isImperialDistance: Boolean get() = lengthUnit.equals("mi", ignoreCase = true)
    val isMphWind: Boolean get() = windSpeedUnit.equals("mph", ignoreCase = true) || windSpeedUnit.equals("mi/h", ignoreCase = true)

    companion object {
        val METRIC = HaUnitSystem()
        val US_IMPERIAL = HaUnitSystem(
            temperatureUnit = "°F",
            lengthUnit = "mi",
            windSpeedUnit = "mph",
            pressureUnit = "inHg",
            precipUnit = "in",
            country = "US",
        )

        fun fromGetConfig(obj: JsonObject?): HaUnitSystem {
            if (obj == null) return METRIC
            val us = obj["unit_system"] as? JsonObject
            fun prim(o: JsonObject?, k: String): String =
                (o?.get(k) as? JsonPrimitive)?.content?.trim().orEmpty()

            val country = prim(obj, "country").uppercase(Locale.US)
            val temp = prim(us, "temperature").ifBlank { if (country in US_FAHRENHEIT_COUNTRIES) "°F" else "°C" }
            val len = prim(us, "length").ifBlank { if (country in setOf("US", "GB", "UK")) "mi" else "km" }
            val wind = prim(us, "wind_speed").ifBlank { if (len.equals("mi", true)) "mph" else "km/h" }
            val pressure = prim(us, "pressure").ifBlank { if (country == "US") "inHg" else "hPa" }
            val precip = prim(us, "accumulated_precipitation").ifBlank { if (country == "US") "in" else "mm" }
            return HaUnitSystem(
                temperatureUnit = temp,
                lengthUnit = len,
                windSpeedUnit = wind,
                pressureUnit = pressure,
                precipUnit = precip,
                country = country,
                fromGetConfig = true,
            )
        }

        internal val US_FAHRENHEIT_COUNTRIES = setOf("US", "BS", "KY", "LR", "PW", "FM", "MH")
        internal val TWELVE_HOUR_COUNTRIES = setOf("US", "CA", "AU", "NZ", "PH", "IN", "MX", "CO", "EG", "SA")
        internal val US_ENGLISH_COUNTRIES = setOf("US", "CA", "PH", "PR", "GU", "VI")
    }
}

/**
 * Resolved user/household display preferences combining HA `unit_system` with explicit overrides.
 */
data class ResolvedUnitPrefs(
    val isFahrenheit: Boolean = false,
    val isImperialDistance: Boolean = false,
    val use12HourClock: Boolean = false,
    val isUsEnglish: Boolean = false,
    val haIsFahrenheit: Boolean = false,
    val country: String = "",
) {
    val tempUnit: String get() = if (isFahrenheit) "°F" else "°C"
    val windUnit: String get() = if (isImperialDistance) "mph" else "km/h"
    val distanceUnit: String get() = if (isImperialDistance) "mi" else "km"
    val pressureUnit: String get() = if (isImperialDistance) "inHg" else "hPa"
    val precipUnit: String get() = if (isImperialDistance) "in" else "mm"

    companion object {
        const val PREF_AUTO = "auto"
        const val PREF_METRIC = "metric"
        const val PREF_IMPERIAL = "imperial"

        const val CLOCK_AUTO = "auto"
        const val CLOCK_12H = "12h"
        const val CLOCK_24H = "24h"

        const val LANG_AUTO = "auto"
        const val LANG_EN_US = "en-US"
        const val LANG_EN_AU = "en-AU"
        const val LANG_EN_GB = "en-GB"

        val METRIC = ResolvedUnitPrefs()
        val US_IMPERIAL = ResolvedUnitPrefs(
            isFahrenheit = true,
            isImperialDistance = true,
            use12HourClock = true,
            isUsEnglish = true,
            haIsFahrenheit = true,
            country = "US",
        )

        fun resolve(
            config: AppConfig,
            haUnitSystem: HaUnitSystem = HaUnitSystem.METRIC,
            deviceLocale: Locale = Locale.getDefault(),
        ): ResolvedUnitPrefs {
            val uPref = config.unitSystemPref.trim().lowercase(Locale.US)
            val isF = when (uPref) {
                PREF_IMPERIAL -> true
                PREF_METRIC -> false
                else -> haUnitSystem.isFahrenheit ||
                    (!haUnitSystem.fromGetConfig && haUnitSystem.country.isBlank() && deviceLocale.country.uppercase(Locale.US) in HaUnitSystem.US_FAHRENHEIT_COUNTRIES)
            }
            val isImpDist = when (uPref) {
                PREF_IMPERIAL -> true
                PREF_METRIC -> false
                else -> haUnitSystem.isImperialDistance ||
                    (!haUnitSystem.fromGetConfig && haUnitSystem.country.isBlank() && deviceLocale.country.uppercase(Locale.US) in setOf("US", "GB", "UK"))
            }
            val cPref = config.clockFormatPref.trim().lowercase(Locale.US)
            val use12 = when (cPref) {
                CLOCK_12H -> true
                CLOCK_24H -> false
                else -> {
                    val country = haUnitSystem.country.ifBlank { deviceLocale.country.uppercase(Locale.US) }
                    country in HaUnitSystem.TWELVE_HOUR_COUNTRIES
                }
            }
            val eVar = config.englishVariant.trim()
            val usEnglish = when {
                eVar.equals(LANG_EN_US, ignoreCase = true) -> true
                eVar.equals(LANG_EN_AU, ignoreCase = true) || eVar.equals(LANG_EN_GB, ignoreCase = true) -> false
                else -> {
                    val c = haUnitSystem.country.ifBlank { deviceLocale.country.uppercase(Locale.US) }
                    c in HaUnitSystem.US_ENGLISH_COUNTRIES
                }
            }
            return ResolvedUnitPrefs(
                isFahrenheit = isF,
                isImperialDistance = isImpDist,
                use12HourClock = use12,
                isUsEnglish = usEnglish,
                haIsFahrenheit = haUnitSystem.isFahrenheit,
                country = haUnitSystem.country,
            )
        }
    }
}

/**
 * Pure unit conversion & display helpers across temperature, distance, speed, pressure, precip, clock, and tariffs.
 */
object HouseUnits {
    private const val KMH_TO_MPH = 0.621371
    private const val HPA_TO_INHG = 0.02952998
    private const val MM_TO_IN = 0.0393701

    fun cToF(c: Double): Double = c * 9.0 / 5.0 + 32.0
    fun fToC(f: Double): Double = (f - 32.0) * 5.0 / 9.0

    fun cDeltaToDisplay(deltaC: Double, isFahrenheit: Boolean): Double =
        if (isFahrenheit) deltaC * 9.0 / 5.0 else deltaC

    fun formatDeltaC(deltaC: Double, isFahrenheit: Boolean): String =
        "${String.format(Locale.US, "%.1f", cDeltaToDisplay(deltaC, isFahrenheit))}${if (isFahrenheit) "°F" else "°C"}"

    fun isFahrenheitUnit(unit: String?, defaultIsF: Boolean = false): Boolean {
        val clean = unit?.trim().orEmpty()
        return when {
            clean.isEmpty() -> defaultIsF
            clean.contains("F", ignoreCase = true) -> true
            clean.contains("C", ignoreCase = true) -> false
            else -> defaultIsF
        }
    }

    fun isEntityFahrenheit(entity: Entity?, haDefaultIsF: Boolean = false): Boolean =
        isFahrenheitUnit(
            entity?.str("unit_of_measurement") ?: entity?.str("temperature_unit"),
            defaultIsF = haDefaultIsF,
        )

    /** Normalizes a raw reading (with optional entity unit or HA default) into canonical Celsius. */
    fun tempToC(raw: Double, entityUnit: String? = null, haDefaultIsF: Boolean = false): Double =
        if (isFahrenheitUnit(entityUnit, haDefaultIsF)) fToC(raw) else raw

    fun entityTempToC(raw: Double, entity: Entity?, haDefaultIsF: Boolean = false): Double =
        tempToC(raw, entity?.str("unit_of_measurement") ?: entity?.str("temperature_unit"), haDefaultIsF)

    /** Converts canonical Celsius into the target entity's expected native unit, rounded sensibly. */
    fun cToEntityUnit(tempC: Double, entityUnit: String? = null, haDefaultIsF: Boolean = false): Double {
        return if (isFahrenheitUnit(entityUnit, haDefaultIsF)) {
            cToF(tempC).roundToInt().toDouble()
        } else {
            (tempC * 2.0).roundToInt() / 2.0
        }
    }

    fun cToDisplay(tempC: Double, isFahrenheit: Boolean): Double =
        if (isFahrenheit) cToF(tempC) else tempC

    fun entityTempToDisplay(
        raw: Double,
        entityUnit: String?,
        prefs: ResolvedUnitPrefs,
    ): Double {
        val c = tempToC(raw, entityUnit, prefs.haIsFahrenheit)
        return cToDisplay(c, prefs.isFahrenheit)
    }

    fun formatDisplayTemp(
        displayVal: Double,
        decimals: Int = 0,
        includeUnit: Boolean = true,
        isFahrenheit: Boolean = false,
    ): String {
        val suffix = if (includeUnit) (if (isFahrenheit) "°F" else "°C") else "°"
        return if (decimals <= 0) {
            "${displayVal.roundToInt()}$suffix"
        } else {
            "${String.format(Locale.US, "%.${decimals}f", displayVal)}$suffix"
        }
    }

    fun formatCanonicalTempC(
        tempC: Double,
        prefs: ResolvedUnitPrefs,
        decimals: Int = 0,
        includeUnit: Boolean = true,
    ): String = formatDisplayTemp(
        displayVal = cToDisplay(tempC, prefs.isFahrenheit),
        decimals = decimals,
        includeUnit = includeUnit,
        isFahrenheit = prefs.isFahrenheit,
    )

    fun formatEntityTemp(
        raw: Double,
        entityUnit: String?,
        prefs: ResolvedUnitPrefs,
        decimals: Int = 0,
        includeUnit: Boolean = true,
    ): String = formatDisplayTemp(
        displayVal = entityTempToDisplay(raw, entityUnit, prefs),
        decimals = decimals,
        includeUnit = includeUnit,
        isFahrenheit = prefs.isFahrenheit,
    )

    /** Resolves (min, max, step) in the climate entity's native unit (`°F` -> 50..90 step 1, `°C` -> 16..30 step 0.5). */
    fun climateMinMaxStep(entity: Entity, haDefaultIsF: Boolean = false): Triple<Double, Double, Double> {
        val isF = isEntityFahrenheit(entity, haDefaultIsF) ||
            ((entity.double("min_temp") ?: 0.0) > 40.0 || (entity.double("max_temp") ?: 0.0) > 45.0)
        val min = entity.double("min_temp") ?: if (isF) 50.0 else 16.0
        val max = (entity.double("max_temp") ?: if (isF) 90.0 else 30.0).coerceAtLeast(min + if (isF) 2.0 else 1.0)
        val step = entity.double("target_temp_step") ?: if (isF) 1.0 else 0.5
        return Triple(min, max, step)
    }

    fun speedToKmh(raw: Double, unit: String?, haDefaultIsMph: Boolean = false): Double =
        when (unit?.trim()?.lowercase(Locale.US)) {
            "mph", "mi/h" -> raw / KMH_TO_MPH
            "m/s" -> raw * 3.6
            "kn", "kts" -> raw * 1.852
            "km/h", "kmh", "kph" -> raw
            else -> if (haDefaultIsMph) raw / KMH_TO_MPH else raw
        }

    fun kmhToDisplay(kmh: Double, imperial: Boolean): Double =
        if (imperial) kmh * KMH_TO_MPH else kmh

    fun formatSpeedKmh(kmh: Double, imperial: Boolean): String =
        if (imperial) "${kmhToDisplay(kmh, true).roundToInt()} mph" else "${kmh.roundToInt()} km/h"

    fun distanceToKm(raw: Double, unit: String?, haDefaultIsMiles: Boolean = false): Double =
        when (unit?.trim()?.lowercase(Locale.US)) {
            "mi", "mile", "miles" -> raw / KMH_TO_MPH
            "m" -> raw / 1000.0
            "km" -> raw
            else -> if (haDefaultIsMiles) raw / KMH_TO_MPH else raw
        }

    fun kmToDisplay(km: Double, imperial: Boolean): Double =
        if (imperial) km * KMH_TO_MPH else km

    fun formatDistanceKm(km: Double, imperial: Boolean, decimals: Int = 0): String {
        val v = kmToDisplay(km, imperial)
        val unit = if (imperial) "mi" else "km"
        return if (decimals <= 0) "${v.roundToInt()} $unit" else "${String.format(Locale.US, "%.${decimals}f", v)} $unit"
    }

    fun pressureToHpa(raw: Double, unit: String?): Double =
        when (unit?.trim()?.lowercase(Locale.US)) {
            "inhg" -> raw / HPA_TO_INHG
            "psi" -> raw * 68.9476
            "kpa" -> raw * 10.0
            else -> raw
        }

    fun formatPressure(raw: Double, unit: String?, imperial: Boolean): String {
        val hpa = pressureToHpa(raw, unit)
        return if (imperial) {
            "${String.format(Locale.US, "%.2f", hpa * HPA_TO_INHG)} inHg"
        } else {
            "${hpa.roundToInt()} hPa"
        }
    }

    fun mmToDisplay(mm: Double, imperial: Boolean): Double =
        if (imperial) mm * MM_TO_IN else mm

    fun formatRainMm(mm: Double, imperial: Boolean): String =
        if (imperial) "${String.format(Locale.US, "%.2f", mm * MM_TO_IN)} in" else "${String.format(Locale.US, "%.1f", mm)} mm"

    fun formatPowerKw(kw: Double?): String = when {
        kw == null -> "—"
        abs(kw) < 1.0 -> "${(abs(kw) * 1000).roundToInt()} W"
        else -> "%.2f kW".format(Locale.US, abs(kw))
    }

    fun formatPowerParts(kw: Double?): Pair<String, String> = when {
        kw == null -> "—" to ""
        abs(kw) < 1.0 -> "${(abs(kw) * 1000).roundToInt()}" to "W"
        else -> "%.2f".format(Locale.US, abs(kw)) to "kW"
    }

    fun formatShortTempDeg(v: Double): String = "${"%.1f".format(Locale.US, v)}°"

    fun formatMmSs(secs: Int): String {
        val s = secs.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val r = s % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, r) else "%d:%02d".format(Locale.US, m, r)
    }

    fun formatClockHm(epochMs: Long, zone: ZoneId = ZoneId.systemDefault(), use12Hour: Boolean = false): String {
        val pattern = if (use12Hour) "h:mm a" else "HH:mm"
        return DateTimeFormatter.ofPattern(pattern, Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs))
    }

    /** Formats a canonical 24h HH:mm string into 12h AM/PM when [use12Hour] is true. */
    fun formatClockString(hhmm24: String, use12Hour: Boolean): String {
        if (!use12Hour) return hhmm24
        val parts = hhmm24.trim().split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return hhmm24
        val m = parts.getOrNull(1)?.take(2)?.toIntOrNull() ?: return hhmm24
        val amPm = if (h < 12) "AM" else "PM"
        val h12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        return "%d:%02d %s".format(h12, m, amPm)
    }

    fun regionalTerm(prefs: ResolvedUnitPrefs, usTerm: String, intlTerm: String): String =
        if (prefs.isUsEnglish) usTerm else intlTerm
}

/**
 * Regional & global electricity tariff presets including North America (`US TOU`, `CA NEM 3.0`,
 * `Canada TOU`) alongside Australia, UK, and Flat Rate schedules.
 */
data class RegionalTariffPreset(
    val id: String,
    val label: String,
    val currencySymbol: String,
    val flatRate: Double,
    val feedInRate: Double,
    val dailySupply: Double,
    val useTou: Boolean,
    val importWindows: List<TariffWindow>,
    val exportWindows: List<TariffWindow> = emptyList(),
)

object TariffPresets {
    val ALL: List<RegionalTariffPreset> = listOf(
        RegionalTariffPreset(
            id = "flat",
            label = "Flat Rate",
            currencySymbol = "$",
            flatRate = 0.32,
            feedInRate = 0.05,
            dailySupply = 1.10,
            useTou = false,
            importWindows = emptyList(),
        ),
        RegionalTariffPreset(
            id = "us_flat",
            label = "US Flat",
            currencySymbol = "$",
            flatRate = 0.17,
            feedInRate = 0.06,
            dailySupply = 0.45,
            useTou = false,
            importWindows = emptyList(),
        ),
        RegionalTariffPreset(
            id = "us_tou",
            label = "US TOU",
            currencySymbol = "$",
            flatRate = 0.22,
            feedInRate = 0.06,
            dailySupply = 0.50,
            useTou = true,
            importWindows = listOf(
                TariffWindow("Off-Peak", 21, 16, 0.16),
                TariffWindow("Peak", 16, 21, 0.46),
            ),
        ),
        RegionalTariffPreset(
            id = "ca_nem3",
            label = "CA NEM 3.0",
            currencySymbol = "$",
            flatRate = 0.34,
            feedInRate = 0.04,
            dailySupply = 0.55,
            useTou = true,
            importWindows = listOf(
                TariffWindow("Super Off-Peak", 9, 14, 0.14),
                TariffWindow("Off-Peak", 21, 9, 0.28),
                TariffWindow("Mid-Peak", 14, 16, 0.36),
                TariffWindow("Peak", 16, 21, 0.56),
            ),
            exportWindows = listOf(
                TariffWindow("Low Solar Export", 9, 16, 0.02),
                TariffWindow("Evening Export", 16, 21, 0.18),
                TariffWindow("Base Export", 21, 9, 0.04),
            ),
        ),
        RegionalTariffPreset(
            id = "canada_tou",
            label = "Canada TOU",
            currencySymbol = "C$",
            flatRate = 0.14,
            feedInRate = 0.06,
            dailySupply = 0.90,
            useTou = true,
            importWindows = listOf(
                TariffWindow("Ultra-Low", 23, 7, 0.03),
                TariffWindow("Off-Peak", 19, 23, 0.09),
                TariffWindow("Mid-Peak", 7, 16, 0.13),
                TariffWindow("On-Peak", 16, 19, 0.28),
            ),
        ),
        RegionalTariffPreset(
            id = "au_tou",
            label = "AU TOU",
            currencySymbol = "A$",
            flatRate = 0.34,
            feedInRate = 0.05,
            dailySupply = 1.15,
            useTou = true,
            importWindows = listOf(
                TariffWindow("Off-Peak", 22, 7, 0.22),
                TariffWindow("Shoulder", 7, 15, 0.30),
                TariffWindow("Peak", 15, 21, 0.54),
                TariffWindow("Shoulder", 21, 22, 0.30),
            ),
        ),
        RegionalTariffPreset(
            id = "solar_sponge",
            label = "Solar Sponge",
            currencySymbol = "A$",
            flatRate = 0.34,
            feedInRate = 0.05,
            dailySupply = 1.15,
            useTou = true,
            importWindows = listOf(
                TariffWindow("Free Solar", 11, 14, 0.0),
                TariffWindow("Peak", 16, 21, 0.56),
                TariffWindow("Off-Peak", 21, 11, 0.25),
            ),
        ),
        RegionalTariffPreset(
            id = "uk_ev",
            label = "UK / EV Night",
            currencySymbol = "£",
            flatRate = 0.245,
            feedInRate = 0.15,
            dailySupply = 0.60,
            useTou = true,
            importWindows = listOf(
                TariffWindow("EV Cheap", 0, 6, 0.075),
                TariffWindow("Day", 6, 24, 0.245),
            ),
        ),
    )
}
