package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure, unit-testable multi-housing & living-modes engine covering:
 *  - #6 Multi-Home & Passive Care-Home Peace-of-Mind monitoring (zero cameras)
 *  - #8 Renter & Apartment Smart-Plug Safety Guard, Live `¢/hr` Cost Badges, and Virtual Thermostats
 *  - #9 Guest & Short-Stay Welcome Pack (Wi-Fi QR payload + Stay Climate Guardrails & Auto-Expiry)
 *  - #10 Share-House & Granny-Flat Laundry Queue + Sub-Meter Cost Split
 */
object HousingModesEngine {

    /* ------------------------------------------------------------------ */
    /* #6 PASSIVE CARE-HOME PEACE OF MIND (CAMERA-FREE ACTIVITY GLANCE)   */
    /* ------------------------------------------------------------------ */

    enum class CareHomeLevel { NORMAL, QUIET_CHECK, OFFLINE }

    data class CareHomeGlance(
        val profileId: String,
        val homeName: String,
        val level: CareHomeLevel,
        val headline: String,
        val detail: String,
        val indoorTempC: Double? = null,
        val lastActivityMs: Long = 0L,
        val checkedAtMs: Long = 0L,
    )

    fun evaluateCareHomeSnapshot(
        profile: HomeProfile,
        states: List<Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): CareHomeGlance {
        if (states.isEmpty()) {
            return CareHomeGlance(
                profileId = profile.id,
                homeName = profile.name.ifBlank { "Care Home" },
                level = CareHomeLevel.OFFLINE,
                headline = "${profile.name.ifBlank { "Care Home" }} · unreachable",
                detail = "Couldn't reach Home Assistant snapshot.",
                checkedAtMs = nowMs,
            )
        }
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val todayStartMs = zdt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
        val keywords = profile.careActivityKeywords.map { it.lowercase() }.ifEmpty {
            listOf("kitchen", "kettle", "fridge", "living", "hall", "motion", "door")
        }

        val activityDomains = setOf("binary_sensor", "light", "switch", "media_player", "climate")
        val relevant = states.filter { e ->
            if (!e.available || e.domain !in activityDomains) return@filter false
            if (e.lastChanged <= 1_000_000_000.0) return@filter false
            val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
            keywords.any { hay.contains(it) }
        }
        val latest = relevant.maxByOrNull { it.lastChanged }
        val lastMs = latest?.let { (it.lastChanged * 1000.0).toLong() } ?: 0L

        val byId = states.associateBy { it.id }
        val indoorTemp = profile.careTempEntityId.takeIf { it.isNotBlank() }?.let { id ->
            byId[id]?.let { it.double("current_temperature") ?: it.state.toDoubleOrNull() }
        } ?: states.firstOrNull { e ->
            e.domain == "climate" && e.available && e.double("current_temperature") != null
        }?.double("current_temperature")
            ?: states.firstOrNull { e ->
                e.domain == "sensor" && e.available && e.str("device_class") == "temperature" &&
                    "outdoor" !in e.id.lowercase() && "outside" !in e.id.lowercase() &&
                    e.state.toDoubleOrNull()?.let { it in 5.0..45.0 } == true
            }?.state?.toDoubleOrNull()

        val tempTag = indoorTemp?.let { "${it.roundToInt()}°" }
        val activeToday = lastMs >= todayStartMs
        val hoursSince = if (lastMs > 0L) ((nowMs - lastMs) / 3_600_000.0) else 999.0
        val expectedBy = profile.careExpectedByHour.coerceIn(5, 22)
        val quietAlert = (!activeToday && zdt.hour >= expectedBy) || (zdt.hour in 9..21 && hoursSince >= 10.0)

        val homeTitle = profile.name.ifBlank { "Care Home" }
        val actClock = if (lastMs > 0L) ClimateIntelligence.formatClockHm(lastMs, zone) else null
        return if (quietAlert) {
            CareHomeGlance(
                profileId = profile.id,
                homeName = homeTitle,
                level = CareHomeLevel.QUIET_CHECK,
                headline = "$homeTitle · Quiet morning",
                detail = listOfNotNull(
                    latest?.let { "Last seen: ${it.name} at ${actClock ?: "earlier"}" } ?: "No morning activity detected yet",
                    tempTag,
                ).joinToString(" · "),
                indoorTempC = indoorTemp,
                lastActivityMs = lastMs,
                checkedAtMs = nowMs,
            )
        } else {
            val activeDesc = when {
                latest != null && actClock != null -> "${latest.name} $actClock"
                else -> "All normal"
            }
            CareHomeGlance(
                profileId = profile.id,
                homeName = homeTitle,
                level = CareHomeLevel.NORMAL,
                headline = listOfNotNull(homeTitle, activeDesc, tempTag).joinToString(" · "),
                detail = "Passive routine check normal (no cameras used).",
                indoorTempC = indoorTemp,
                lastActivityMs = lastMs,
                checkedAtMs = nowMs,
            )
        }
    }

    /* ------------------------------------------------------------------ */
    /* #8 RENTER & APARTMENT: SAFETY PLUGS, LIVE ¢/HR, VIRTUAL THERMOSTAT */
    /* ------------------------------------------------------------------ */

    data class SafetyPlugAlert(
        val rule: SafetyPlugRule,
        val displayName: String,
        val watts: Double?,
        val minutesOn: Long,
        val reason: String,
        val shouldAutoShutoff: Boolean,
        val shutoffCall: ServiceCallSpec,
    )

    data class RunningPlugCost(
        val entityId: String,
        val name: String,
        val watts: Double,
        val costPerHour: Double,
        val rateLabel: String,
    )

    data class VirtualThermostatState(
        val config: VirtualThermostatConfig,
        val currentTempC: Double?,
        val switchOn: Boolean,
        val isActive: Boolean,
        val desiredSwitchOn: Boolean?,
        val pendingCall: ServiceCallSpec?,
        val statusText: String,
    )

    private fun readPlugPowerW(plugId: String, entities: Map<String, Entity>): Double? {
        val baseSlug = plugId.substringAfter('.').lowercase()
        val candidates = listOf(
            "sensor.${baseSlug}_power",
            "sensor.${baseSlug}_current_consumption",
            "sensor.${baseSlug}_wattage",
        )
        for (cid in candidates) {
            val s = entities[cid] ?: continue
            if (!s.available) continue
            val raw = s.state.toDoubleOrNull() ?: continue
            val unit = s.str("unit_of_measurement")?.trim()?.lowercase().orEmpty()
            return if (unit == "kw") raw * 1000.0 else raw
        }
        return entities[plugId]?.double("current_power_w")
    }

    fun evaluateSafetyPlugs(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        assumeAway: Boolean = false,
    ): List<SafetyPlugAlert> {
        val rules = config.entities.renter.safetyPlugs
        if (rules.isEmpty()) return emptyList()
        val people = EntityResolver.people(entities)
        val everyoneAway = assumeAway || (people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) })

        return rules.mapNotNull { rule ->
            val e = entities[rule.entityId] ?: return@mapNotNull null
            if (!e.available || !e.on) return@mapNotNull null
            val watts = readPlugPowerW(rule.entityId, entities)
            val drawing = watts == null || watts >= rule.powerThresholdW
            if (!drawing) return@mapNotNull null

            val minsOn = if (e.lastChanged > 1_000_000_000.0) {
                ((nowMs - (e.lastChanged * 1000.0).toLong()) / 60_000L).coerceAtLeast(0L)
            } else 0L

            val awayHit = rule.shutoffWhenAway && everyoneAway
            val timeHit = rule.maxMinutesOn > 0 && minsOn >= rule.maxMinutesOn
            if (!awayHit && !timeHit) return@mapNotNull null

            val name = rule.label.ifBlank { e.name }
            val wStr = watts?.let { " (${it.roundToInt()} W)" }.orEmpty()
            val reason = when {
                awayHit -> "Left on while away$wStr"
                else -> "On for ${minsOn}m (limit ${rule.maxMinutesOn}m)$wStr"
            }
            SafetyPlugAlert(
                rule = rule,
                displayName = name,
                watts = watts,
                minutesOn = minsOn,
                reason = reason,
                shouldAutoShutoff = rule.autoShutoff,
                shutoffCall = ServiceCallSpec(e.domain, "turn_off", e.id),
            )
        }
    }

    fun computeRunningPlugCosts(
        config: AppConfig,
        entities: Map<String, Entity>,
        hourOfDay: Int,
    ): List<RunningPlugCost> {
        if (!config.entities.renter.showPlugCosts) return emptyList()
        val tariff = config.entities.tariff
        val period = TariffCalculator.currentPeriod(tariff, hourOfDay)
        val out = mutableListOf<RunningPlugCost>()
        for (e in entities.values) {
            if (e.domain != "switch" || !e.available || !e.on) continue
            val w = readPlugPowerW(e.id, entities) ?: continue
            if (w < 40.0) continue
            val cph = TariffCalculator.costPerHour(w, period.ratePerKwh)
            val rateLabel = "${TariffCalculator.formatCents(cph, tariff.currencySymbol)}/hr"
            out += RunningPlugCost(
                entityId = e.id,
                name = e.name,
                watts = w,
                costPerHour = cph,
                rateLabel = rateLabel,
            )
        }
        return out.sortedByDescending { it.watts }
    }

    fun evaluateVirtualThermostats(
        thermostats: List<VirtualThermostatConfig>,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        maxRunMs: Long = 3L * 3_600_000L,
    ): List<VirtualThermostatState> = thermostats.map { vt ->
        val sw = entities[vt.switchEntityId]
        val tempE = entities[vt.tempSensorEntityId]
        val curTemp = tempE?.takeIf { it.available }?.let { it.double("current_temperature") ?: it.state.toDoubleOrNull() }
        val swOn = sw?.available == true && sw.on
        val hyst = vt.hysteresisC.coerceIn(0.2, 2.0)
        val runMs = if (swOn && sw != null && sw.lastChanged > 1_000_000_000.0) {
            (nowMs - (sw.lastChanged * 1000.0).toLong()).coerceAtLeast(0L)
        } else 0L
        val maxRunExceeded = vt.enabled && swOn && maxRunMs > 0L && runMs >= maxRunMs

        val desiredOn: Boolean? = when {
            !vt.enabled -> if (swOn) false else null
            curTemp == null -> if (swOn) false else null
            maxRunExceeded -> false
            vt.mode.equals("cool", true) -> when {
                curTemp >= vt.targetTempC + hyst -> true
                curTemp <= vt.targetTempC - hyst -> false
                else -> swOn
            }
            else -> when {
                curTemp <= vt.targetTempC - hyst -> true
                curTemp >= vt.targetTempC + hyst -> false
                else -> swOn
            }
        }
        val needsChange = desiredOn != null && sw?.available == true && desiredOn != swOn
        val call = if (needsChange) {
            ServiceCallSpec(sw!!.domain, if (desiredOn!!) "turn_on" else "turn_off", sw.id)
        } else null

        val statusText = when {
            !vt.enabled -> "Off"
            curTemp == null -> if (swOn) "Sensor unavailable — turning off" else "Sensor unavailable"
            maxRunExceeded -> "Max run time reached — turning off"
            swOn -> if (vt.mode.equals("cool", true)) "Cooling to ${"%.1f".format(vt.targetTempC)}°" else "Heating to ${"%.1f".format(vt.targetTempC)}°"
            else -> "Holding at ${"%.1f".format(curTemp)}°"
        }

        VirtualThermostatState(
            config = vt,
            currentTempC = curTemp,
            switchOn = swOn,
            isActive = vt.enabled,
            desiredSwitchOn = desiredOn,
            pendingCall = call,
            statusText = statusText,
        )
    }

    /* ------------------------------------------------------------------ */
    /* #9 GUEST & SHORT-STAY WELCOME PACK + STAY GUARDRAILS               */
    /* ------------------------------------------------------------------ */

    data class GuestStayGuardrailResult(
        val isActive: Boolean,
        val isExpired: Boolean,
        val remainingText: String?,
        val clampCalls: List<ServiceCallSpec>,
    )

    private fun escapeWifiQr(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace(":", "\\:")

    /** Builds a standards-compliant Wi-Fi QR code payload (`WIFI:T:WPA;S:...;P:...;;`). */
    fun buildWifiQrString(ssid: String, password: String): String {
        val s = escapeWifiQr(ssid.trim())
        if (s.isBlank()) return ""
        return if (password.isBlank()) {
            "WIFI:T:nopass;S:$s;;"
        } else {
            "WIFI:T:WPA;S:$s;P:${escapeWifiQr(password)};;"
        }
    }

    fun starterHouseGuide(): List<HouseGuideItem> = listOf(
        HouseGuideItem(
            id = "guide_switches",
            title = "Smart Lights & Switches",
            icon = "lightbulb-outline",
            body = "Wall switches stay on — tap any room card on this screen to dim or turn lights off.",
        ),
        HouseGuideItem(
            id = "guide_climate",
            title = "Heating & Cooling",
            icon = "snowflake",
            body = "Use the Climate tab for instant room temperature control. Keep exterior doors closed while running.",
        ),
        HouseGuideItem(
            id = "guide_checkout",
            title = "Check-Out Reminders",
            icon = "check-circle",
            body = "Turn off lights & AC, lock the front door, and leave keys on the entry bench.",
        ),
    )

    fun evaluateGuestStayGuardrails(
        guestStay: GuestStayConfig,
        climates: List<Entity>,
        nowMs: Long = System.currentTimeMillis(),
    ): GuestStayGuardrailResult {
        if (!guestStay.enabled) {
            return GuestStayGuardrailResult(isActive = false, isExpired = false, remainingText = null, clampCalls = emptyList())
        }
        if (guestStay.checkoutAtMs in 1L..nowMs) {
            return GuestStayGuardrailResult(isActive = false, isExpired = true, remainingText = "Ended", clampCalls = emptyList())
        }
        val rem = if (guestStay.checkoutAtMs > nowMs) {
            val hrs = ((guestStay.checkoutAtMs - nowMs) / 3_600_000L).coerceAtLeast(1L)
            if (hrs >= 24L) "${hrs / 24L}d ${hrs % 24L}h left" else "${hrs}h left"
        } else null

        val lo = minOf(guestStay.climateMinC, guestStay.climateMaxC)
        val hi = maxOf(guestStay.climateMinC, guestStay.climateMaxC)
        val calls = climates.mapNotNull { c ->
            if (!c.available || c.state == "off") return@mapNotNull null
            val target = c.double("temperature") ?: return@mapNotNull null
            val clamped = target.coerceIn(lo, hi)
            if (abs(clamped - target) >= 0.4) {
                ServiceCallSpec("climate", "set_temperature", c.id, buildJsonObject { put("temperature", clamped) })
            } else null
        }
        return GuestStayGuardrailResult(isActive = true, isExpired = false, remainingText = rem, clampCalls = calls)
    }

    /* ------------------------------------------------------------------ */
    /* #10 SHARE-HOUSE LAUNDRY QUEUE & GRANNY-FLAT SUB-METER SPLIT        */
    /* ------------------------------------------------------------------ */

    data class SharedApplianceSlot(
        val entityId: String,
        val name: String,
        val stateLabel: String,
        val isRunning: Boolean,
        val isFinishedWaiting: Boolean,
        val claimedBy: String,
        val nextInQueue: String,
        val canPoliteNudge: Boolean,
    )

    data class SubMeterUsage(
        val group: SubMeterGroup,
        val liveWatts: Double,
        val dailyKwh: Double,
        val liveCostPerHour: Double,
        val dailyCost: Double,
        val currencySymbol: String,
    )

    fun evaluateSharedAppliances(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        haBrainState: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot? = null,
    ): List<SharedApplianceSlot> {
        val ec = config.entities
        if (!ec.sharedLiving.enabled) return emptyList()
        val baseClaims = ec.sharedLiving.applianceClaims.associateBy { it.entityId }
        val mergedClaims = HashMap<String, ApplianceClaim>(baseClaims.size + (haBrainState?.applianceClaims?.size ?: 0))
        for ((eid, claim) in baseClaims) {
            val (by, atMs) = com.houseconsole.core.ha.HouseControlProtocol.mergeApplianceClaimState(eid, claim.claimedBy, claim.claimedAtMs, haBrainState)
            mergedClaims[eid] = if (by != claim.claimedBy || atMs != claim.claimedAtMs) claim.copy(claimedBy = by, claimedAtMs = atMs) else claim
        }
        haBrainState?.applianceClaims?.forEach { (eid, entry) ->
            if (eid !in mergedClaims && entry.claimedAtMs > 0L) {
                mergedClaims[eid] = ApplianceClaim(
                    entityId = eid,
                    applianceName = entry.applianceName,
                    claimedBy = entry.claimedBy,
                    claimedAtMs = entry.claimedAtMs,
                )
            }
        }
        val claims = mergedClaims

        val candidateIds = buildList {
            if (ec.washerStatus.isNotBlank() && entities[ec.washerStatus] != null) add(ec.washerStatus to "Washer")
            if (ec.dryerStatus.isNotBlank() && entities[ec.dryerStatus] != null) add(ec.dryerStatus to "Dryer")
            if (ec.dishwasherStatus.isNotBlank() && entities[ec.dishwasherStatus] != null) add(ec.dishwasherStatus to "Dishwasher")
            for (c in ec.sharedLiving.applianceClaims) {
                if (none { it.first == c.entityId } && entities[c.entityId] != null) {
                    add(c.entityId to (c.applianceName.ifBlank { entities[c.entityId]?.name ?: c.entityId }))
                }
            }
        }

        return candidateIds.mapNotNull { (eid, fallbackName) ->
            val e = entities[eid] ?: return@mapNotNull null
            val st = e.state.lowercase()
            val running = st in setOf("running", "run", "on", "washing", "drying", "spin", "rinse", "active")
            val finished = st in setOf("finished", "complete", "completed", "done", "end")
            val finishAgeMin = if (finished && e.lastChanged > 1_000_000_000.0) {
                ((nowMs - (e.lastChanged * 1000.0).toLong()) / 60_000L).coerceAtLeast(0L)
            } else 0L
            val claim = claims[eid]
            val canNudge = finished && finishAgeMin >= 30L &&
                !claim?.claimedBy.isNullOrBlank() &&
                (nowMs - (claim?.nudgedAtMs ?: 0L)) >= 30 * 60_000L

            SharedApplianceSlot(
                entityId = eid,
                name = fallbackName,
                stateLabel = when {
                    running -> "Running"
                    finished -> if (finishAgeMin > 0L) "Done ${finishAgeMin}m ago" else "Done"
                    else -> "Free"
                },
                isRunning = running,
                isFinishedWaiting = finished,
                claimedBy = claim?.claimedBy.orEmpty(),
                nextInQueue = claim?.nextInQueue.orEmpty(),
                canPoliteNudge = canNudge,
            )
        }
    }

    fun computeSubMeterSplits(
        config: AppConfig,
        entities: Map<String, Entity>,
        hourOfDay: Int,
    ): List<SubMeterUsage> {
        val groups = config.entities.sharedLiving.subMeters
        if (groups.isEmpty()) return emptyList()
        val tariff = config.entities.tariff
        val period = TariffCalculator.currentPeriod(tariff, hourOfDay)
        val avgRate = TariffCalculator.effectiveAvgRate(tariff)

        return groups.map { grp ->
            var liveW = 0.0
            var dailyKwh = 0.0
            for (id in grp.entityIds) {
                val e = entities[id] ?: continue
                if (!e.available) continue
                val v = e.state.toDoubleOrNull() ?: continue
                val unit = e.str("unit_of_measurement")?.trim()?.lowercase().orEmpty()
                val dc = e.str("device_class")?.lowercase().orEmpty()
                when {
                    dc == "energy" || unit == "kwh" -> dailyKwh += v.coerceAtLeast(0.0)
                    unit == "wh" -> dailyKwh += (v / 1000.0).coerceAtLeast(0.0)
                    dc == "power" || unit == "w" -> liveW += v.coerceAtLeast(0.0)
                    unit == "kw" -> liveW += (v * 1000.0).coerceAtLeast(0.0)
                }
            }
            SubMeterUsage(
                group = grp,
                liveWatts = liveW,
                dailyKwh = dailyKwh,
                liveCostPerHour = TariffCalculator.costPerHour(liveW, period.ratePerKwh),
                dailyCost = dailyKwh * avgRate,
                currencySymbol = tariff.currencySymbol,
            )
        }
    }
}
