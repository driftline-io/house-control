package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

/**
 * Pure core energy snapshot resolving solar, battery, grid, forecast, and EV readings from [EntityConfig].
 * Kept in `core` so MCP, widgets, assistant engines, and UI share one definition without UI layering inversions.
 */
class EnergyNow(
    private val e: Map<String, Entity>,
    config: AppConfig = Endpoints.currentConfig(),
) {
    private val ec = config.entities
    private fun n(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it]?.state?.toDoubleOrNull() }
    private fun s(id: String) = id.takeIf { it.isNotBlank() }?.let { e[it]?.state }
    private fun pos(v: Double?) = if (v != null && v > 0) v else 0.0

    val solarKw = n(ec.pvPower)
    val pv1Kw = n(ec.pv1Power)
    val pv2Kw = n(ec.pv2Power)
    val loadKw = n(ec.loadPower)
    val batteryKw = n(ec.batteryPower) // + charging, - discharging
    val importKw = n(ec.gridImportPower)
    val exportKw = n(ec.gridExportPower)
    val soc = n(ec.batterySoc)
    val capacity = n(ec.batteryCapacity)
    val health = n(ec.batterySoh)
    val cellTemp = n(ec.batteryTemp)
    val dSolar = n(ec.dailyPv)
    val dImport = n(ec.dailyGridImport)
    val dExport = n(ec.dailyGridExport)
    val dCharge = n(ec.dailyBatteryCharge)
    val dDischarge = n(ec.dailyBatteryDischarge)
    val dLoad = n(ec.dailyLoad)

    // Forecast.Solar (optional)
    val forecastToday = n(ec.forecastToday.ifBlank { "sensor.energy_production_today" })
    val forecastRemaining = n(ec.forecastRemaining.ifBlank { "sensor.energy_production_today_remaining" })
    val forecastTomorrow = n(ec.forecastTomorrow.ifBlank { "sensor.energy_production_tomorrow" })
    val forecastNowKw = n(ec.forecastNow.ifBlank { "sensor.power_production_now" })?.let { it / 1000.0 }
    val forecastThisHour = n(ec.forecastCurrentHour.ifBlank { "sensor.energy_current_hour" })
    val forecastNextHour = n(ec.forecastNextHour.ifBlank { "sensor.energy_next_hour" })

    // EVs (optional; supports 1 or more vehicles)
    data class EvLive(
        val name: String,
        val charging: String?,
        val kw: Double?,
        val cable: String?,
        val battery: Double?,
        val range: Double?,
        val rangeUnit: String = "km",
        val where: String?,
        val atHome: Boolean = true,
        val speedKmh: Double? = null,
    )

    val vehicles: List<EvLive> = ec.resolvedEvs().mapNotNull { ev ->
        val bat = n(ev.batteryLevel)
        val rngEnt = e[ev.range]
        val rng = n(ev.range)
        if (bat == null && rng == null) return@mapNotNull null
        val isHome = EntityResolver.isEvAtHome(ev, e)
        EvLive(
            name = ev.name.ifBlank { "EV" },
            charging = s(ev.charging),
            kw = n(ev.power),
            cable = s(ev.cable),
            battery = bat,
            range = rng,
            rangeUnit = rngEnt?.str("unit_of_measurement").orEmpty().ifBlank { "km" },
            where = if (isHome && ev.location.isNotBlank()) "home" else s(ev.location),
            atHome = isHome,
            speedKmh = EntityResolver.evSpeedKmh(ev, e),
        )
    }

    val primaryEv = vehicles.firstOrNull { it.atHome && it.charging.equals("charging", true) }
        ?: vehicles.firstOrNull { it.charging.equals("charging", true) }
        ?: vehicles.firstOrNull()
    val carCharging = primaryEv?.charging
    // Only count EV charging load toward home energy when the vehicle is at home
    val carKw = vehicles
        .filter { it.atHome && it.charging.equals("charging", true) }
        .mapNotNull { it.kw }
        .takeIf { it.isNotEmpty() }
        ?.sum()
        ?: primaryEv?.takeIf { it.atHome }?.kw
    val carCable = primaryEv?.cable
    val carBattery = primaryEv?.battery
    val carRange = primaryEv?.range
    val carWhere = primaryEv?.where

    val selfPowered: Int?
        get() = if (dImport != null && dLoad != null && dLoad > 0.01) {
            ((1.0 - dImport / dLoad) * 100.0).coerceIn(0.0, 100.0).roundToInt()
        } else null

    val liveSelfPowered: Int?
        get() {
            val rawLoad = loadKw ?: return null
            if (importKw == null && solarKw == null) return null
            val l = pos(rawLoad)
            if (l < 0.05) return if (pos(importKw) < 0.01 && solarKw != null) 100 else null
            val imp = pos(importKw)
            return ((1.0 - imp / l) * 100.0).coerceIn(0.0, 100.0).roundToInt()
        }

    val stored: Double? get() = if (soc != null && capacity != null) soc / 100.0 * capacity else null
}
