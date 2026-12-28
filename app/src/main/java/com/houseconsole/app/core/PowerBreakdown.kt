package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PowerSource { Measured, Estimated }

enum class PowerCategory { Ev, Climate, Pool, Appliance, Light, Media, Fan, Plug, Other }

data class PowerConsumer(
    val key: String,
    val name: String,
    val watts: Double,
    val source: PowerSource,
    val category: PowerCategory,
    val detail: String? = null,
    val entityId: String? = null,
    val calibrated: Boolean = false,
    val children: List<PowerConsumer> = emptyList(),
    val stale: Boolean = false,
)

data class TariffPeriod(val label: String, val ratePerKwh: Double, val isPeak: Boolean, val isOffPeak: Boolean)

data class HourlyEnergySlice(val hour: Int, val gridInKwh: Double, val gridOutKwh: Double, val solarKwh: Double)

object TariffCalculator {
    fun defaultImportWindows(tariff: TariffConfig): List<TariffWindow> = listOf(
        TariffWindow("Off-Peak", tariff.offPeakStartHour, tariff.offPeakEndHour, tariff.offPeakRate),
        TariffWindow("Peak", tariff.peakStartHour, tariff.peakEndHour, tariff.peakRate),
        TariffWindow("Shoulder", tariff.offPeakEndHour, tariff.peakStartHour, tariff.shoulderRate),
    )

    fun defaultExportWindows(tariff: TariffConfig): List<TariffWindow> = listOf(
        TariffWindow("Standard export", 0, 24, tariff.feedInRate),
    )

    fun currentPeriod(tariff: TariffConfig, hourOfDay: Int): TariffPeriod {
        val h = ((hourOfDay % 24) + 24) % 24
        if (tariff.importWindows.isNotEmpty()) {
            val matched = tariff.importWindows.firstOrNull { inWindow(h, it.startHour, it.endHour) }
            if (matched != null) {
                val maxRate = tariff.importWindows.maxOf { it.ratePerKwh }
                val minRate = tariff.importWindows.minOf { it.ratePerKwh }
                val isPeak = tariff.importWindows.size > 1 && matched.ratePerKwh >= maxRate - 0.001
                val isOffPeak = tariff.importWindows.size > 1 && matched.ratePerKwh <= minRate + 0.001
                return TariffPeriod(matched.label.ifBlank { "Import" }, matched.ratePerKwh, isPeak = isPeak, isOffPeak = isOffPeak)
            }
            return TariffPeriod("Standard", tariff.flatRate, isPeak = false, isOffPeak = false)
        }
        if (!tariff.useTou) {
            return TariffPeriod("Flat rate", tariff.flatRate, isPeak = false, isOffPeak = false)
        }
        val inPeak = inWindow(h, tariff.peakStartHour, tariff.peakEndHour)
        val inOffPeak = inWindow(h, tariff.offPeakStartHour, tariff.offPeakEndHour)
        return when {
            inPeak -> TariffPeriod("Peak", tariff.peakRate, isPeak = true, isOffPeak = false)
            inOffPeak -> TariffPeriod("Off-Peak", tariff.offPeakRate, isPeak = false, isOffPeak = true)
            else -> TariffPeriod("Shoulder", tariff.shoulderRate, isPeak = false, isOffPeak = false)
        }
    }

    fun currentExportPeriod(tariff: TariffConfig, hourOfDay: Int): TariffPeriod {
        val h = ((hourOfDay % 24) + 24) % 24
        if (tariff.exportWindows.isNotEmpty()) {
            val matched = tariff.exportWindows.firstOrNull { inWindow(h, it.startHour, it.endHour) }
            if (matched != null) {
                return TariffPeriod(matched.label.ifBlank { "Export" }, matched.ratePerKwh, isPeak = false, isOffPeak = false)
            }
        }
        return TariffPeriod("Feed-in", tariff.feedInRate, isPeak = false, isOffPeak = false)
    }

    private fun inWindow(hour: Int, start: Int, end: Int): Boolean {
        val s = start.coerceIn(0, 23)
        val e = end.coerceIn(0, 24)
        if (s == e) return true
        if (s == 0 && e == 24) return true
        val eMod = e % 24
        return if (s < e) hour in s until e else (hour >= s || hour < eMod)
    }

    fun costPerHour(watts: Double, ratePerKwh: Double): Double = (watts / 1000.0) * ratePerKwh

    /** Exact hour-by-hour net electricity bill (positive = cost, negative = credit) for today. */
    fun dailyNetCostHourly(hours: List<HourlyEnergySlice>, tariff: TariffConfig): Double {
        var total = tariff.dailySupply
        for (h in hours) {
            val impRate = currentPeriod(tariff, h.hour).ratePerKwh
            val expRate = currentExportPeriod(tariff, h.hour).ratePerKwh
            total += h.gridInKwh * impRate - h.gridOutKwh * expRate
        }
        return total
    }

    /** Exact hour-by-hour solar savings today (self-consumed solar * hourly import rate + export * hourly FiT). */
    fun solarSavingsHourly(hours: List<HourlyEnergySlice>, tariff: TariffConfig): Double {
        var total = 0.0
        for (h in hours) {
            val impRate = currentPeriod(tariff, h.hour).ratePerKwh
            val expRate = currentExportPeriod(tariff, h.hour).ratePerKwh
            val selfUsed = (h.solarKwh - h.gridOutKwh).coerceAtLeast(0.0)
            total += selfUsed * impRate + h.gridOutKwh * expRate
        }
        return total
    }

    /** Estimated net electricity bill (positive = cost, negative = credit) for today. */
    fun dailyNetCost(
        importKwh: Double,
        exportKwh: Double,
        tariff: TariffConfig,
        avgImportRate: Double = effectiveAvgRate(tariff),
        avgExportRate: Double = effectiveAvgExportRate(tariff),
    ): Double = (importKwh * avgImportRate) - (exportKwh * avgExportRate) + tariff.dailySupply

    /** Estimated savings today from self-consumed solar + feed-in credit. */
    fun solarSavingsToday(
        pvKwh: Double,
        exportKwh: Double,
        tariff: TariffConfig,
        avgImportRate: Double = effectiveAvgRate(tariff),
        avgExportRate: Double = effectiveAvgExportRate(tariff),
    ): Double {
        val selfUsed = (pvKwh - exportKwh).coerceAtLeast(0.0)
        return selfUsed * avgImportRate + exportKwh * avgExportRate
    }

    fun effectiveAvgRate(tariff: TariffConfig): Double {
        if (tariff.importWindows.isNotEmpty()) {
            return (0 until 24).map { currentPeriod(tariff, it).ratePerKwh }.average()
        }
        return if (!tariff.useTou) tariff.flatRate else (tariff.peakRate * 0.25 + tariff.shoulderRate * 0.45 + tariff.offPeakRate * 0.30)
    }

    fun effectiveAvgExportRate(tariff: TariffConfig): Double {
        if (tariff.exportWindows.isNotEmpty()) {
            return (0 until 24).map { currentExportPeriod(tariff, it).ratePerKwh }.average()
        }
        return tariff.feedInRate
    }

    /** Actionable advice for running heavy appliances or EV charging right now. */
    fun runAdvice(solarKw: Double?, loadKw: Double?, batterySoc: Double?, tariff: TariffConfig, hourOfDay: Int): Pair<String, Boolean> {
        val surplusKw = ((solarKw ?: 0.0) - (loadKw ?: 0.0))
        val period = currentPeriod(tariff, hourOfDay)
        return when {
            surplusKw >= 1.2 -> "Great time to run appliances · ${"%.1f".format(surplusKw)} kW free solar surplus" to true
            (batterySoc ?: 0.0) >= 85.0 && (solarKw ?: 0.0) >= 1.5 -> "Battery full & sunny · ideal for heavy loads or EV" to true
            period.isOffPeak -> "Off-peak rate (${formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh) · cheapest grid window" to true
            period.isPeak -> "Peak tariff (${formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh) · delay heavy loads if possible" to false
            else -> "${period.label} (${formatCents(period.ratePerKwh, tariff.currencySymbol)}/kWh)" to false
        }
    }

    fun formatMoney(amount: Double, symbol: String = "$"): String {
        val sign = if (amount < -0.005) "-" else ""
        return "$sign$symbol${"%.2f".format(abs(amount))}"
    }

    fun formatCents(ratePerKwh: Double, symbol: String = "$"): String =
        if (ratePerKwh < 1.0 && symbol == "$") "${(ratePerKwh * 100).roundToInt()}¢" else "$symbol${"%.2f".format(ratePerKwh)}"
}

data class PowerBreakdownResult(
    val totalHouseWatts: Double?,
    val consumers: List<PowerConsumer>,
    val measuredWatts: Double,
    val estimatedWatts: Double,
    val untrackedWatts: Double,
    val measuredSensorCount: Int,
) {
    val accountedWatts: Double get() = measuredWatts + estimatedWatts
    val denominatorWatts: Double get() = maxOf(totalHouseWatts ?: 0.0, accountedWatts, 1.0)
    val accountedPct: Int?
        get() = totalHouseWatts?.takeIf { it > 10.0 }?.let {
            ((accountedWatts / it) * 100.0).coerceIn(0.0, 100.0).roundToInt()
        }
}

/**
 * Combines real hardware power sensors in Home Assistant (device_class=power, W/kW)
 * with zero-hardware live wattage estimates for active devices that lack a power sensor
 * (HVAC, pool equipment, lights scaled by brightness, TVs/speakers, fans, appliances).
 *
 * Automatically excludes whole-house, solar, battery, grid, and forecast aggregate sensors
 * to avoid double counting, and skips estimating any device that already has a measured
 * power sensor.
 */
object PowerBreakdown {

    private val AGGREGATE_KEYWORDS = listOf(
        "solar", "pv_", "_pv", "inverter", "grid", "import", "export", "feed_in", "feedin",
        "battery", "powerwall", "fronius", "solaredge", "sungrow", "enphase",
        "house_load", "home_load", "total_load", "load_power", "site_power", "active_power_total",
        "power_production", "forecast", "consumption_total", "whole_house", "mains_power",
        "phase_a", "phase_b", "phase_c", "l1_power", "l2_power", "l3_power", "plant_",
    )

    private val TV_KEYWORDS = listOf("tv", "television", "oled", "bravia", "samsung", "lg", "projector", "display", "frame", "apple_tv", "shield")
    private val SPEAKER_KEYWORDS = listOf("speaker", "sonos", "homepod", "nest", "mini", "hub", "echo", "alexa", "google_home", "bose")
    private val SLUG_SUFFIX_REGEX = Regex("(_power|_wattage|_watts|_current_consumption|_consumption|_electric_consumption_w|_w)$")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val SENSOR_NAME_SUFFIX_REGEX = Regex("\\s+(Power|Wattage|Watts|Current Consumption)$", RegexOption.IGNORE_CASE)

    fun compute(
        config: AppConfig,
        entities: Map<String, Entity>,
        totalHouseWatts: Double?,
    ): PowerBreakdownResult {
        val ec = config.entities
        val hiddenSet = ec.hiddenPowerEntities.toSet()
        val overrides = ec.powerOverrides
        val deps = ec.powerDependencies
        val excludedIds = buildSet {
            listOf(
                ec.pvPower, ec.pv1Power, ec.pv2Power, ec.loadPower, ec.batteryPower, ec.gridImportPower, ec.gridExportPower,
                ec.forecastNow, "sensor.power_production_now",
            ).filter { it.isNotBlank() }.forEach { add(it) }
            addAll(hiddenSet)
        }
        val awayEvPowerIds = buildSet {
            for (ev in ec.resolvedEvs()) {
                val powerId = ev.power.trim()
                if (powerId.isNotBlank() && !EntityResolver.isEvAtHome(ev, entities)) {
                    add(powerId)
                }
            }
        }

        fun overrideWatts(key: String, entityId: String?, defaultW: Double): Pair<Double, Boolean> {
            val ov = overrides[key] ?: entityId?.let { overrides[it] }
            return if (ov != null && ov >= 0.0) ov to true else defaultW to false
        }

        fun dependencyMet(key: String, entityId: String?): Boolean {
            val depId = (deps[key] ?: entityId?.let { deps[it] })?.trim().orEmpty()
            if (depId.isEmpty()) return true
            val dep = entities[depId] ?: return false
            return isEntityActive(dep)
        }

        val consumers = mutableListOf<PowerConsumer>()
        val measuredSlugs = mutableSetOf<String>()
        val evPowerIds = mutableSetOf<String>()
        var measuredSensorCount = 0

        // 1. Configured EV charger power sensors (only counted toward home energy when the EV is at home)
        for (ev in ec.resolvedEvs()) {
            val powerId = ev.power.trim()
            if (powerId.isBlank() || powerId in hiddenSet) continue
            val e = entities[powerId] ?: continue
            evPowerIds += powerId
            if (!EntityResolver.isEvAtHome(ev, entities)) continue
            measuredSensorCount += 1
            val w = powerWatts(e) ?: continue
            if (w >= 5.0) {
                measuredSlugs += normalizeSlug(powerId)
                measuredSlugs += normalizeSlug(ev.name)
                consumers += PowerConsumer(
                    key = "ev:$powerId",
                    name = ev.name.ifBlank { e.name },
                    watts = w,
                    source = PowerSource.Measured,
                    category = PowerCategory.Ev,
                    detail = "EV charging",
                    entityId = powerId,
                )
            }
        }

        // 2. All other real hardware / virtual power sensors in HA
        for (e in entities.values) {
            if (e.domain != "sensor") continue
            if (e.id in excludedIds || e.id in evPowerIds || e.id in awayEvPowerIds) continue
            if (!isPowerSensor(e)) continue
            val lowerId = e.id.lowercase()
            if (AGGREGATE_KEYWORDS.any { it in lowerId }) continue

            measuredSensorCount += 1
            val slug = normalizeSlug(e.id)
            val nameSlug = normalizeSlug(e.name)
            measuredSlugs += slug
            measuredSlugs += nameSlug

            val w = powerWatts(e) ?: continue
            if (w < 2.0) continue
            // Only mark stale when HA reports unavailable/unknown — lastChanged stays constant on steady loads.
            val isStale = !e.available
            consumers += PowerConsumer("measured:${e.id}", cleanSensorName(e.name), w, PowerSource.Measured, inferCategory(e.id, e.name), if (isStale) "Outdated" else "Measured sensor", e.id, stale = isStale)
        }

        val longMeasuredSlugs = ArrayList<String>(measuredSlugs.size)
        for (m in measuredSlugs) {
            if (m.length >= 3) longMeasuredSlugs += m
        }
        fun hasMeasuredFor(entityId: String, name: String): Boolean {
            val s1 = normalizeSlug(entityId)
            val s2 = normalizeSlug(name)
            if (s1.length >= 3 && s1 in measuredSlugs) return true
            if (s2.length >= 3 && s2 in measuredSlugs) return true
            if (s1.length < 4 && s2.length < 4) return false
            for (m in longMeasuredSlugs) {
                if ((s1.length >= 4 && (m.contains(s1) || s1.contains(m))) ||
                    (s2.length >= 4 && (m.contains(s2) || s2.contains(m)))
                ) {
                    return true
                }
            }
            return false
        }

        // 3. Zero-hardware estimates for active devices without a measured sensor

        // 3a. Climate / HVAC
        for (e in entities.values) {
            if (e.domain != "climate" || !e.available || e.id in hiddenSet) continue
            if (EntityResolver.isEvEntity(config, e.id)) continue
            if (e.id == ec.poolHeater) continue
            if (hasMeasuredFor(e.id, e.name)) continue
            if (!dependencyMet("est:${e.id}", e.id)) continue

            val action = e.str("hvac_action")?.lowercase()
            val st = e.state.lowercase()
            val defaultW = when {
                action == "heating" || action == "cooling" -> 1500.0
                action == "drying" -> 400.0
                action == "fan" -> 120.0
                action == "idle" || action == "off" -> 0.0
                st == "heat" || st == "cool" || st == "heat_cool" || st == "auto" -> 1200.0
                st == "dry" -> 400.0
                st == "fan_only" -> 120.0
                else -> 0.0
            }
            if (defaultW > 0.0) {
                val (watts, cal) = overrideWatts("est:${e.id}", e.id, defaultW)
                if (watts > 0.0) {
                    val modeLabel = (action ?: st).replace('_', ' ').replaceFirstChar { it.uppercase() }
                    consumers += PowerConsumer(
                        key = "est:${e.id}",
                        name = e.name,
                        watts = watts,
                        source = PowerSource.Estimated,
                        category = PowerCategory.Climate,
                        detail = if (cal) "$modeLabel · calibrated" else "$modeLabel · est.",
                        entityId = e.id,
                        calibrated = cal,
                    )
                }
            }
        }

        // 3b. Pool equipment (heater, pump, jets, bubbles)
        fun checkPool(id: String, label: String, estWatts: Double) {
            if (id.isBlank() || id in hiddenSet) return
            val e = entities[id] ?: return
            if (!e.available || hasMeasuredFor(e.id, e.name)) return
            if (!dependencyMet("est:pool:$id", id)) return
            val action = e.str("hvac_action")?.lowercase()
            val active = if (e.domain == "climate") {
                action == "heating" || (action == null && e.state.lowercase() == "heat")
            } else {
                e.on
            }
            if (active) {
                val (watts, cal) = overrideWatts("est:pool:$id", id, estWatts)
                if (watts > 0.0) {
                    consumers += PowerConsumer(
                        key = "est:pool:$id",
                        name = e.name.ifBlank { label },
                        watts = watts,
                        source = PowerSource.Estimated,
                        category = PowerCategory.Pool,
                        detail = if (cal) "Pool · calibrated" else "Pool · est.",
                        entityId = id,
                        calibrated = cal,
                    )
                }
            }
        }
        checkPool(ec.poolHeater, "Pool Heater", 2400.0)
        checkPool(ec.poolPump, "Pool Pump", 750.0)
        checkPool(ec.poolJets, "Pool Jets", 900.0)
        checkPool(ec.poolBubbles, "Pool Bubbles", 600.0)

        // 3c. Configured Appliances (coffee machine, washer, dryer, dishwasher) when no power sensor is active
        fun checkAppliance(stateId: String, powerId: String, label: String, estWatts: Double) {
            if (stateId.isBlank() || stateId in hiddenSet) return
            if (powerId.isNotBlank() && entities[powerId]?.let { powerWatts(it) } != null) return
            val e = entities[stateId] ?: return
            if (!e.available || hasMeasuredFor(e.id, label)) return
            if (!dependencyMet("est:app:$stateId", stateId)) return
            val st = e.state.lowercase()
            val blocked = listOf("not_", "not ", "no_", "un", "done", "complete", "finish", "off", "idle", "standby")
            val running = st in setOf("on", "running", "active", "washing", "drying", "spinning", "heating", "rinse", "rinsing", "brewing") ||
                (blocked.none { it in st } && ("run" in st || "wash" in st || "dry" in st || "heat" in st))
            if (!running) return
            val (watts, cal) = overrideWatts("est:app:$stateId", stateId, estWatts)
            if (watts > 0.0) {
                consumers += PowerConsumer(
                    key = "est:app:$stateId",
                    name = label,
                    watts = watts,
                    source = PowerSource.Estimated,
                    category = PowerCategory.Appliance,
                    detail = "${e.state.replaceFirstChar { it.uppercase() }} · ${if (cal) "calibrated" else "est."}",
                    entityId = stateId,
                    calibrated = cal,
                )
            }
        }
        checkAppliance(ec.coffeeSwitch, "", "Coffee Machine", 1200.0)
        checkAppliance(ec.washerStatus.ifBlank { ec.washerPhase }.ifBlank { ec.washerSwitch }, ec.washerPower, "Washing Machine", 600.0)
        checkAppliance(ec.dryerRunning.ifBlank { ec.dryerStatus }, ec.dryerPower, "Dryer", 1800.0)
        checkAppliance(ec.dishwasherState.ifBlank { ec.dishwasherStatus }, ec.dishwasherPower, "Dishwasher", 1200.0)

        // 3d. Active Lights (grouped cleanly if > 1 so it doesn't flood the list)
        val activeLights = entities.values
            .filter { it.domain == "light" && it.on && it.id !in hiddenSet && !hasMeasuredFor(it.id, it.name) && dependencyMet("est:${it.id}", it.id) }
            .filter { e ->
                // Skip aggregate light groups (entity_id list attribute indicates a group)
                e.attrs["entity_id"] == null
            }
            .mapNotNull { e ->
                val bri = (e.double("brightness") ?: 255.0).coerceIn(0.0, 255.0) / 255.0
                val defaultW = 2.0 + bri * 10.0
                val (watts, cal) = overrideWatts("est:${e.id}", e.id, defaultW)
                if (watts <= 0.0) null else PowerConsumer(
                    key = "est:${e.id}",
                    name = e.name,
                    watts = watts,
                    source = PowerSource.Estimated,
                    category = PowerCategory.Light,
                    detail = "${(bri * 100).roundToInt()}% brightness · ${if (cal) "calibrated" else "est."}",
                    entityId = e.id,
                    calibrated = cal,
                )
            }
            .sortedByDescending { it.watts }

        if (activeLights.size == 1) {
            consumers += activeLights.first()
        } else if (activeLights.size > 1) {
            consumers += PowerConsumer(
                key = "est:lights_group",
                name = "Lights (${activeLights.size} on)",
                watts = activeLights.sumOf { it.watts },
                source = PowerSource.Estimated,
                category = PowerCategory.Light,
                detail = "Tap to inspect · est.",
                children = activeLights,
            )
        }

        // 3e. Active Media Players (TVs, speakers)
        for (e in entities.values) {
            if (e.domain != "media_player" || e.state.lowercase() != "playing" || e.id in hiddenSet) continue
            if (EntityResolver.isEvEntity(config, e.id)) continue
            if (hasMeasuredFor(e.id, e.name)) continue
            if (!dependencyMet("est:${e.id}", e.id)) continue
            val lower = "${e.id.lowercase()} ${e.name.lowercase()} ${e.str("device_class")?.lowercase().orEmpty()}"
            val defaultW = when {
                TV_KEYWORDS.any { it in lower } -> 110.0
                SPEAKER_KEYWORDS.any { it in lower } -> 8.0
                else -> 25.0
            }
            val (watts, cal) = overrideWatts("est:${e.id}", e.id, defaultW)
            if (watts > 0.0) {
                consumers += PowerConsumer(
                    key = "est:${e.id}",
                    name = e.name,
                    watts = watts,
                    source = PowerSource.Estimated,
                    category = PowerCategory.Media,
                    detail = if (cal) "Playing · calibrated" else "Playing · est.",
                    entityId = e.id,
                    calibrated = cal,
                )
            }
        }

        // 3f. Active Fans
        for (e in entities.values) {
            if (e.domain != "fan" || !e.on || e.id in hiddenSet) continue
            if (hasMeasuredFor(e.id, e.name)) continue
            if (!dependencyMet("est:${e.id}", e.id)) continue
            val pct = (e.double("percentage") ?: 50.0).coerceIn(0.0, 100.0) / 100.0
            val defaultW = 10.0 + pct * 35.0
            val (watts, cal) = overrideWatts("est:${e.id}", e.id, defaultW)
            if (watts > 0.0) {
                consumers += PowerConsumer(
                    key = "est:${e.id}",
                    name = e.name,
                    watts = watts,
                    source = PowerSource.Estimated,
                    category = PowerCategory.Fan,
                    detail = "${(pct * 100).roundToInt()}% speed · ${if (cal) "calibrated" else "est."}",
                    entityId = e.id,
                    calibrated = cal,
                )
            }
        }

        val sorted = consumers.sortedByDescending { it.watts }
        val measuredW = sorted.filter { it.source == PowerSource.Measured }.sumOf { it.watts }
        val estimatedW = sorted.filter { it.source == PowerSource.Estimated }.sumOf { it.watts }
        val untrackedW = totalHouseWatts?.let { (it - measuredW - estimatedW).coerceAtLeast(0.0) } ?: 0.0

        return PowerBreakdownResult(
            totalHouseWatts = totalHouseWatts,
            consumers = sorted,
            measuredWatts = measuredW,
            estimatedWatts = estimatedW,
            untrackedWatts = untrackedW,
            measuredSensorCount = measuredSensorCount,
        )
    }

    private val INACTIVE_STATES = setOf(
        "", "off", "idle", "standby", "stopped", "paused", "none", "inactive",
        "disabled", "closed", "unavailable", "unknown", "false", "0", "error", "fault",
    )

    /** Returns true when a dependency entity (switch, pump, chlorinator, sensor, climate, etc.) is currently active. */
    fun isEntityActive(e: Entity): Boolean {
        if (!e.available) return false
        val st = e.state.trim().lowercase()
        if (st in INACTIVE_STATES) return false
        return when (e.domain) {
            "climate" -> {
                val action = e.str("hvac_action")?.lowercase()
                if (action != null) action in setOf("heating", "cooling", "drying", "fan")
                else st in setOf("heat", "cool", "heat_cool", "auto", "dry", "fan_only")
            }
            "media_player" -> st == "playing"
            "switch", "binary_sensor", "input_boolean", "light", "fan", "pump", "humidifier", "water_heater" -> e.on
            else -> {
                val num = e.state.toDoubleOrNull()
                if (num != null) {
                    if (isPowerSensor(e)) (powerWatts(e) ?: 0.0) >= 2.0 else abs(num) > 0.0
                } else {
                    true
                }
            }
        }
    }

    private fun isPowerSensor(e: Entity): Boolean {
        val dc = e.str("device_class")?.lowercase()
        val unit = e.str("unit_of_measurement")?.trim()
        return dc == "power" || unit == "W" || unit == "kW" || unit == "MW" || unit == "mW"
    }

    private fun powerWatts(e: Entity): Double? {
        val raw = e.state.toDoubleOrNull() ?: return null
        if (!raw.isFinite()) return null
        val unit = e.str("unit_of_measurement")?.trim().orEmpty()
        val w = when (unit) {
            "kW", "kw", "KW" -> raw * 1000.0
            "MW" -> raw * 1_000_000.0
            "mW" -> raw / 1000.0
            else -> raw
        }
        return abs(w)
    }

    private fun normalizeSlug(raw: String): String =
        raw.substringAfter('.')
            .lowercase()
            .replace(SLUG_SUFFIX_REGEX, "")
            .replace(NON_ALNUM_REGEX, "_")
            .trim('_')

    private fun cleanSensorName(name: String): String =
        name.replace(SENSOR_NAME_SUFFIX_REGEX, "").trim()

    private fun inferCategory(id: String, name: String): PowerCategory {
        val t = "${id.lowercase()} ${name.lowercase()}"
        return when {
            "ev" in t || "tesla" in t || "charger" in t || "wallbox" in t -> PowerCategory.Ev
            "ac" in t || "aircon" in t || "hvac" in t || "climate" in t || "heat_pump" in t -> PowerCategory.Climate
            "pool" in t || "spa" in t -> PowerCategory.Pool
            "light" in t || "lamp" in t -> PowerCategory.Light
            "tv" in t || "speaker" in t || "sonos" in t || "media" in t -> PowerCategory.Media
            "fan" in t -> PowerCategory.Fan
            "washer" in t || "dryer" in t || "dish" in t || "fridge" in t || "oven" in t -> PowerCategory.Appliance
            else -> PowerCategory.Plug
        }
    }
}
