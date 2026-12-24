package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.WeatherFacts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, unit-testable intelligence engine behind House Console's "eyes, ears, and brain":
 *  - Second Pair of Eyes: cross-domain contradiction & oversight detection
 *  - 12-Hour Battery & Tariff Coach + Appliance "$ now vs wait" cost tags
 *  - Calendar + EV + Weather "Leaving Soon" departure brief
 *  - Sleep & Night Audio Etiquette
 *  - Context-morphing Overview card priority (Away-on-Phone, Morning)
 */
object HouseIntelligence {

    /* ------------------------------------------------------------------ */
    /* 1. SECOND PAIR OF EYES — CONTRADICTION & OVERSIGHT DETECTOR        */
    /* ------------------------------------------------------------------ */

    data class OversightAction(
        val label: String,
        val calls: List<ServiceCallSpec>,
    )

    data class OversightAlert(
        val id: String,
        val severity: String, // "warn", "info"
        val icon: String, // "ac_open", "away_on", "laundry", "sun_glare"
        val title: String,
        val detail: String,
        val actions: List<OversightAction> = emptyList(),
    )

    private val INTERIOR_SENSOR_HINTS = listOf(
        "cupboard", "wardrobe", "closet", "pantry", "cabinet", "drawer",
        "fridge", "freezer", "washer", "washing", "dryer", "dishwasher",
        "oven", "microwave", "safe", "mailbox", "letterbox", "rubbish",
        "trash", "linen", "storage", "medicine", "vanity", "shower", "toilet",
    )

    private val EXTERIOR_DOOR_HINTS = listOf(
        "front", "back", "rear", "side", "patio", "balcony", "deck",
        "veranda", "verandah", "alfresco", "sliding", "bifold", "bi-fold",
        "french", "entry", "entrance", "garage", "courtyard", "garden",
        "pool", "outdoor", "outside", "exterior", "external", "terrace",
        "porch", "window", "skylight",
    )

    /**
     * Only treat contact sensors as AC thermal boundaries when they represent windows or
     * clearly exterior doors — never cupboards, wardrobes, appliances, or generic interior doors.
     */
    internal fun isExteriorThermalSensor(e: Entity): Boolean {
        if (e.domain != "binary_sensor") return false
        val dc = e.str("device_class")?.lowercase() ?: return false
        if (dc !in setOf("door", "window", "opening")) return false
        val hay = "${e.id.substringAfter('.')} ${e.name}".lowercase()
        if (INTERIOR_SENSOR_HINTS.any { hay.contains(it) }) return false
        if (dc == "window") return true
        return EXTERIOR_DOOR_HINTS.any { hay.contains(it) }
    }

    fun detectOversights(
        entities: Map<String, Entity>,
        config: AppConfig,
        weather: WeatherFacts?,
        areaOf: Map<String, String> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        labelsOf: Map<String, Set<String>> = emptyMap(),
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): List<OversightAlert> {
        val alerts = mutableListOf<OversightAlert>()
        val ec = config.entities

        // 1A. AC running while an exterior door/window sensor or skylight/rain cover is open
        val activeClimates = entities.values.filter { e ->
            e.domain == "climate" &&
                e.available &&
                e.state in setOf("cool", "heat", "heat_cool", "auto", "dry") &&
                !EntityResolver.isEvEntity(config, e.id) &&
                e.id != ec.poolHeater
        }
        if (activeClimates.isNotEmpty()) {
            val openSensors = entities.values.filter { e ->
                isExteriorThermalSensor(e) &&
                    e.on &&
                    (nowMs - (e.lastChanged * 1000.0).toLong()) >= 10 * 60_000L
            }
            val openSkylights = ec.rainCovers.mapNotNull { entities[it] }.filter {
                it.state in setOf("open", "opening") && (it.int("current_position") ?: 100) >= 25
            }
            val acRoomMatch = activeClimates.firstNotNullOfOrNull { ac ->
                val acArea = areaOf[ac.id]
                val openInRoom = openSensors.firstOrNull { s -> acArea != null && areaOf[s.id] == acArea }
                if (openInRoom != null) ac to openInRoom else null
            }
            if (acRoomMatch != null) {
                val (ac, door) = acRoomMatch
                val mins = ((nowMs - (door.lastChanged * 1000.0).toLong()) / 60_000L).coerceAtLeast(10)
                alerts += OversightAlert(
                    id = "ac_open:${ac.id}:${door.id}",
                    severity = "warn",
                    icon = "ac_open",
                    title = "${ac.name} fighting open ${door.name}",
                    detail = "${ac.state.replaceFirstChar(Char::uppercase)}ing while ${door.name} has been open for ${mins}m.",
                    actions = listOf(
                        OversightAction(
                            "Turn off ${ac.name}",
                            listOf(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))),
                        ),
                    ),
                )
            } else if (openSkylights.isNotEmpty()) {
                val ac = activeClimates.first()
                val sk = openSkylights.first()
                alerts += OversightAlert(
                    id = "ac_skylight:${ac.id}:${sk.id}",
                    severity = "info",
                    icon = "ac_open",
                    title = "${ac.name} running with ${sk.name} open",
                    detail = "Closing open skylights helps hold indoor temperature and cut AC draw.",
                    actions = listOf(
                        OversightAction("Close ${sk.name}", listOf(ServiceCallSpec("cover", "close_cover", sk.id))),
                        OversightAction("Turn off ${ac.name}", listOf(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off")))))),
                    ),
                )
            }
        }

        // 1B. Everyone Away for >= 10 min, yet lights/AC/lock left active
        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) }
        val minAwayMs = if (everyoneAway) people.minOf { nowMs - (it.lastChanged * 1000.0).toLong() } else 0L
        if (everyoneAway && minAwayMs >= 10 * 60_000L) {
            val litLights = entities.values.filter { it.domain == "light" && it.on && it.available }
            val lock = EntityResolver.primaryLock(config, entities)?.takeIf { it.available && it.state != "locked" }
            val coffeeOn = ec.coffeeSwitch.takeIf { it.isNotBlank() }?.let { entities[it] }?.takeIf { it.on }
            val strayItems = buildList {
                if (lock != null) add("${lock.name} unlocked")
                if (activeClimates.isNotEmpty()) add("${activeClimates.size} AC on")
                if (litLights.isNotEmpty()) add("${litLights.size} light${if (litLights.size == 1) "" else "s"} on")
                if (coffeeOn != null) add("Coffee machine on")
            }
            if (strayItems.isNotEmpty()) {
                val calls = buildList {
                    lock?.let { add(ServiceCallSpec("lock", "lock", it.id)) }
                    litLights.forEach { add(ServiceCallSpec("light", "turn_off", it.id)) }
                    activeClimates.forEach { add(ServiceCallSpec("climate", "set_hvac_mode", it.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))) }
                    coffeeOn?.let { add(ServiceCallSpec(it.domain, "turn_off", it.id)) }
                }
                alerts += OversightAlert(
                    id = "away_sweep",
                    severity = "warn",
                    icon = "away_on",
                    title = "Everyone's away · ${strayItems.take(2).joinToString(" & ")}",
                    detail = strayItems.joinToString(" · ") + ".",
                    actions = listOf(OversightAction("Lock & Shut Down", calls)),
                )
            }
        }

        // 1C. Forgotten wet laundry (washer finished >= 40m ago, door still closed, dryer not running)
        val washerStatus = ec.washerStatus.takeIf { it.isNotBlank() }?.let { entities[it] }
        val washerDoor = ec.washerDoor.takeIf { it.isNotBlank() }?.let { entities[it] }
        val dryerRunning = ec.dryerRunning.takeIf { it.isNotBlank() }?.let { entities[it] }
        if (washerStatus != null) {
            val st = washerStatus.state.lowercase()
            val finished = st in setOf("finished", "complete", "completed", "done", "end")
            val ageMin = ((nowMs - (washerStatus.lastChanged * 1000.0).toLong()) / 60_000L)
            val doorClosed = washerDoor == null || !washerDoor.on
            val dryerIdle = dryerRunning == null || !dryerRunning.on
            if (finished && ageMin in 40..360 && doorClosed && dryerIdle) {
                alerts += OversightAlert(
                    id = "laundry_wet:${washerStatus.lastChanged.toLong()}",
                    severity = "info",
                    icon = "laundry",
                    title = "Washer finished ${ageMin}m ago",
                    detail = "Door hasn't been opened yet — ready to move to the dryer or hang out.",
                )
            }
        }

        // 1D. Sun-glare blind suggestion (afternoon hot sun + open blinds)
        val sun = entities["sun.sun"]
        val elev = sun?.double("elevation") ?: 0.0
        val az = sun?.double("azimuth") ?: 0.0
        val unitPrefs = ResolvedUnitPrefs.resolve(config)
        val outTemp = EntityResolver.currentWeatherTempC(config, entities) ?: 0.0
        val uv = ec.uvEntity.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() } ?: 0.0
        val hotSun = elev in 15.0..65.0 && (az >= 240.0 || az <= 90.0) && (outTemp >= 27.0 || uv >= 6.0) && (weather?.rainSoon != true)
        if (hotSun) {
            val allOpenBlinds = entities.values.filter { e ->
                e.domain == "cover" &&
                    e.available &&
                    !EntityResolver.isEvEntity(config, e.id) &&
                    e.str("device_class") !in setOf("garage", "gate", "door") &&
                    !e.id.contains("garage") &&
                    (e.int("current_position") ?: 0) >= 65 &&
                    e.id !in ec.rainCovers
            }
            val labeledShade = allOpenBlinds.filter { b ->
                val lbls = labelsOf[b.id].orEmpty()
                "shade" in lbls || "west" in lbls || "sun" in lbls
            }
            val openBlinds = if (labeledShade.isNotEmpty()) labeledShade else allOpenBlinds
            if (openBlinds.size >= (if (labeledShade.isNotEmpty()) 1 else 2)) {
                val homeDate = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                val tempDisp = HouseUnits.formatCanonicalTempC(outTemp, unitPrefs, decimals = 0, includeUnit = false)
                alerts += OversightAlert(
                    id = "sun_glare:$homeDate",
                    severity = "info",
                    icon = "sun_glare",
                    title = "Strong sun ($tempDisp) · ${openBlinds.size} blinds wide open",
                    detail = "Lowering blinds to 25% now helps block solar heat gain before evening peak.",
                    actions = listOf(
                        OversightAction(
                            "Lower to 25%",
                            openBlinds.map { ServiceCallSpec("cover", "set_cover_position", it.id, JsonObject(mapOf("position" to JsonPrimitive(25)))) },
                        ),
                    ),
                )
            }
        }

        return alerts
    }

    /* ------------------------------------------------------------------ */
    /* 2. 12-HOUR BATTERY & TARIFF COACH + APPLIANCE COST TAGS            */
    /* ------------------------------------------------------------------ */

    data class BatteryCoachResult(
        val coversPeak: Boolean,
        val headline: String,
        val detail: String,
        val projectedEndOfPeakSoc: Int,
        val runsDryHour: Int?, // 0..23 if battery hits <= 5% before end of peak
        val estimatedPeakGridCost: Double,
        val nextFreeWindowHour: Int?,
        val currencySymbol: String,
    )

    private fun num(entities: Map<String, Entity>, id: String): Double? =
        id.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }

    private fun kwOf(entities: Map<String, Entity>, id: String): Double? {
        val e = id.takeIf { it.isNotBlank() }?.let { entities[it] } ?: return null
        val v = e.state.toDoubleOrNull() ?: return null
        val unit = e.str("unit_of_measurement")?.lowercase().orEmpty()
        return if (unit == "w" || unit == "watts") v / 1000.0 else v
    }

    fun computeBatteryCoach(
        entities: Map<String, Entity>,
        config: AppConfig,
        now: ZonedDateTime,
        extraLoadKwh: Double = 0.0,
    ): BatteryCoachResult? {
        val ec = config.entities
        val soc = num(entities, ec.batterySoc) ?: EnergyNow(entities).soc ?: return null
        val tariff = ec.tariff
        val capKwh = num(entities, ec.batteryCapacity) ?: EnergyNow(entities).capacity ?: 13.5
        val curLoadKw = (kwOf(entities, ec.loadPower) ?: EnergyNow(entities).loadKw ?: 1.1).coerceIn(0.35, 8.0)
        val remainingSolarKwh = (num(entities, ec.forecastRemaining.ifBlank { "sensor.energy_production_today_remaining" }) ?: 0.0).coerceAtLeast(0.0)
        val curHour = now.hour

        // Determine peak end hour (from custom import windows or legacy peakEndHour, defaulting to 23)
        val peakEndHour = tariff.importWindows
            .maxByOrNull { it.ratePerKwh }
            ?.endHour
            ?.takeIf { it in 18..24 }
            ?: tariff.peakEndHour.coerceIn(18, 24)

        val hoursUntilPeakEnd = ((peakEndHour - curHour).let { if (it <= 0) 24 + it else it }).coerceIn(1, 18)
        // Distribute remaining solar over remaining daylight hours (up to 18:00)
        val daylightHoursLeft = (18 - curHour).coerceAtLeast(0)

        var kwh = (soc / 100.0) * capKwh - extraLoadKwh
        val reserveKwh = capKwh * 0.05
        var runsDryHour: Int? = null
        var peakGridCost = 0.0

        for (step in 0 until hoursUntilPeakEnd) {
            val h = (curHour + step) % 24
            val solarThisHour = if (daylightHoursLeft > 0 && step < daylightHoursLeft) remainingSolarKwh / daylightHoursLeft else 0.0
            // Evening draw tends to be slightly higher 17:00-21:00 if currently midday idle
            val estLoad = if (h in 17..21) maxOf(curLoadKw, 1.35) else curLoadKw
            val rate = TariffCalculator.currentPeriod(tariff, h).ratePerKwh
            val net = solarThisHour - estLoad
            if (rate <= 0.0001) {
                // Free import window: house runs on free grid & solar charges battery!
                kwh = (kwh + solarThisHour).coerceAtMost(capKwh)
            } else {
                kwh += net
                if (kwh > capKwh) kwh = capKwh
                if (kwh < reserveKwh) {
                    val gridNeeded = reserveKwh - kwh
                    kwh = reserveKwh
                    if (runsDryHour == null) runsDryHour = h
                    peakGridCost += gridNeeded * rate
                }
            }
        }

        val endSoc = ((kwh / capKwh) * 100.0).roundToInt().coerceIn(0, 100)
        val nextFree = (0 until 24).firstOrNull { off ->
            val h = (curHour + off) % 24
            TariffCalculator.currentPeriod(tariff, h).ratePerKwh <= 0.0001
        }?.let { (curHour + it) % 24 }

        val sym = tariff.currencySymbol
        val coversPeak = runsDryHour == null
        val headline = when {
            coversPeak -> "Battery covers peak · ~$endSoc% at ${fmtHour(peakEndHour)}"
            runsDryHour != null -> "Battery runs low ~${fmtHour(runsDryHour)} (~$sym${"%.2f".format(peakGridCost)} grid)"
            else -> "Battery covers peak · ~$endSoc% at ${fmtHour(peakEndHour)}"
        }
        val detail = when {
            coversPeak && nextFree != null -> "Projected $endSoc% left after peak. Free ${sym}0.00 window at ${fmtHour(nextFree)} is ideal for heavy loads."
            coversPeak -> "Plenty of stored energy + ${"%.1f".format(remainingSolarKwh)} kWh forecast solar to ride through ${fmtHour(peakEndHour)}."
            nextFree != null -> "Consider shifting heavy loads or topping up during your ${sym}0.00 window at ${fmtHour(nextFree)}."
            else -> "Trimming 1 kW of evening load saves ~$sym${"%.2f".format(peakGridCost.coerceAtMost(2.50))} during peak rates."
        }

        return BatteryCoachResult(
            coversPeak = coversPeak,
            headline = headline,
            detail = detail,
            projectedEndOfPeakSoc = endSoc,
            runsDryHour = runsDryHour,
            estimatedPeakGridCost = peakGridCost,
            nextFreeWindowHour = nextFree,
            currencySymbol = sym,
        )
    }

    /** Returns a compact cost hint pill for an appliance cycle, e.g. "~$0.95 now · $0.00 at 10am" or "Free now ✓". */
    fun applianceCostHint(
        kwhPerCycle: Double,
        config: AppConfig,
        entities: Map<String, Entity>,
        now: ZonedDateTime,
    ): Pair<String, Boolean>? {
        val tariff = config.entities.tariff
        if (!tariff.enabled) return null
        val sym = tariff.currencySymbol
        val curHour = now.hour
        val ec = config.entities
        val solarKw = kwOf(entities, ec.pvPower) ?: 0.0
        val loadKw = kwOf(entities, ec.loadPower) ?: 0.0
        val socVal = num(entities, ec.batterySoc) ?: 0.0
        val solarSurplusKw = (solarKw - loadKw).coerceAtLeast(0.0)
        val curRate = TariffCalculator.currentPeriod(tariff, curHour).ratePerKwh

        if (curRate <= 0.0001) return "${sym}0.00 free window now ✓" to true
        if (solarSurplusKw >= 1.5 && socVal >= 80.0) return "Free solar surplus now ✓" to true

        val nowCost = kwhPerCycle * curRate
        var bestHour = curHour
        var bestRate = curRate
        for (off in 1..16) {
            val h = (curHour + off) % 24
            val r = TariffCalculator.currentPeriod(tariff, h).ratePerKwh
            if (r < bestRate - 0.02) {
                bestRate = r
                bestHour = h
            }
        }
        val bestCost = kwhPerCycle * bestRate
        return if (bestHour != curHour && nowCost - bestCost >= 0.15) {
            "~$sym${"%.2f".format(nowCost)} now · $sym${"%.2f".format(bestCost)} at ${fmtHour(bestHour)}" to false
        } else {
            "~$sym${"%.2f".format(nowCost)} / cycle" to (nowCost <= 0.30)
        }
    }

    /* ------------------------------------------------------------------ */
    /* 3. CALENDAR + EV + WEATHER "LEAVING SOON" BRIEF                    */
    /* ------------------------------------------------------------------ */

    data class LeavingSoonBrief(
        val eventTitle: String,
        val startsInMinutes: Int,
        val highlights: List<String>,
        val actions: List<OversightAction>,
        val location: String = "",
    )

    private val PLACEHOLDER_LOCATIONS = setOf("none", "null", "n a", "na", "tbd", "tba", "nil", "unknown")

    private val VIRTUAL_LOCATION_EXACT = setOf(
        "zoom", "zoom meeting", "zoom call", "google meet", "meet",
        "teams", "microsoft teams", "teams meeting", "webex", "facetime",
        "online", "virtual", "remote", "phone", "phone call", "video call", "call",
    )

    private val VIRTUAL_LOCATION_DOMAINS = listOf(
        "zoom.us", "meet.google.com", "teams.microsoft.com", "teams.live.com",
        "webex.com", "whereby.com", "gotomeeting.com", "facetime.apple.com",
    )

    private val HOME_LABELS = setOf(
        "home", "at home", "house", "at house", "the house", "at the house",
        "my house", "our house", "my place", "our place", "here", "residence",
        "home office", "my home", "our home",
    )

    private val DOMESTIC_SPACES = setOf(
        "pool", "backyard", "front yard", "yard", "garden", "garage", "driveway",
        "patio", "deck", "balcony", "veranda", "verandah", "porch", "kitchen",
        "living room", "lounge", "study", "office", "bedroom", "laundry",
        "roof", "attic", "basement", "shed", "courtyard", "alfresco",
    )

    private val STREET_ABBREVS = mapOf(
        "street" to "st",
        "avenue" to "ave", "av" to "ave",
        "road" to "rd",
        "drive" to "dr", "drv" to "dr",
        "lane" to "ln",
        "place" to "pl",
        "court" to "ct", "crt" to "ct",
        "crescent" to "cr", "cres" to "cr",
        "parade" to "pde",
        "terrace" to "tce", "ter" to "tce",
        "boulevard" to "blvd",
        "close" to "cl",
        "circuit" to "cct",
        "highway" to "hwy",
        "grove" to "gr", "grv" to "gr",
        "parkway" to "pkwy",
        "esplanade" to "esp",
        "square" to "sq",
        "north" to "n", "south" to "s", "east" to "e", "west" to "w",
    )

    private val UNIT_PREFIX_RE = Regex("^(?:(?:unit|apt|apartment|flat|suite|ste|lot|level|lvl|room|rm)\\s+[a-z0-9-]+\\s*,?\\s*|[a-z]?\\d+[a-z]?\\s*/\\s*)")
    private val UNIT_ONLY_RE = Regex("^(?:unit|apt|apartment|flat|suite|ste|lot|level|lvl|room|rm)\\s+[a-z0-9-]+$")
    private val STREET_RANGE_RE = Regex("^(\\d+)\\s*-\\s*(\\d+)\\s+(.+)$")

    private fun normalizeLabel(s: String): String =
        s.lowercase().replace(Regex("[\\s,;:()\\[\\]/\\\\._-]+"), " ").trim()

    private fun canonicalizeAddress(s: String): String =
        s.replace('\r', ',').replace('\n', ',').lowercase()
            .replace(Regex("[^a-z0-9,\\s/-]"), " ")
            .split(",")
            .map { seg ->
                seg.trim().split(Regex("\\s+"))
                    .filter { it.isNotEmpty() }
                    .joinToString(" ") { tok -> STREET_ABBREVS[tok] ?: tok }
            }
            .filter { it.isNotEmpty() }
            .joinToString(", ")

    /** Extracts canonical street-number + street-name keys (e.g. "42 maple ave") from an address string. */
    private fun streetKeysFromAddress(address: String): Set<String> {
        val canon = canonicalizeAddress(address)
        if (canon.isBlank()) return emptySet()
        val segments = canon.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val streetSeg = segments.firstOrNull { seg ->
            !UNIT_ONLY_RE.matches(seg) && seg.any(Char::isDigit) && seg.count(Char::isLetter) >= 3
        } ?: return emptySet()

        val keys = linkedSetOf<String>()
        fun addCandidate(raw: String) {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            val tokens = cleaned.split(" ").filter { it.isNotEmpty() }
            if (tokens.size >= 2 && tokens.first().any(Char::isDigit) && cleaned.count(Char::isLetter) >= 3) {
                keys += cleaned
            }
        }
        addCandidate(streetSeg)
        val stripped = streetSeg.replace(UNIT_PREFIX_RE, "").trim()
        if (stripped != streetSeg) addCandidate(stripped)
        return keys
    }

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    /** Collects home street addresses automatically from at-home HA Companion `*_geocoded_location` sensors. */
    private fun homeAddressesFromEntities(entities: Map<String, Entity>): List<String> {
        val homeCoords = EntityResolver.homeLatLon(entities)
        val out = mutableListOf<String>()
        for (e in entities.values) {
            if (e.domain != "sensor" || !e.available || !e.id.endsWith("_geocoded_location")) continue
            val locArr = e.attrs["Location"] as? JsonArray
            val sLat = (locArr?.getOrNull(0) as? JsonPrimitive)?.doubleOrNull
            val sLon = (locArr?.getOrNull(1) as? JsonPrimitive)?.doubleOrNull
            val isAtHome = when {
                homeCoords != null && sLat != null && sLon != null ->
                    haversineMeters(homeCoords.first, homeCoords.second, sLat, sLon) <= 150.0
                else -> {
                    val dev = e.id.removePrefix("sensor.").removeSuffix("_geocoded_location")
                    val trackerId = "device_tracker.$dev"
                    entities[trackerId]?.state.equals("home", ignoreCase = true) ||
                        entities.values.any { p ->
                            p.domain == "person" && p.state.equals("home", ignoreCase = true) &&
                                (p.str("source") == trackerId || trackerId in p.strings("device_trackers"))
                        }
                }
            }
            if (!isAtHome) continue
            e.state.trim().takeIf { it.isNotEmpty() }?.let { out += it }
            e.str("Address Line")?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            e.str("Name")?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            val sub = e.str("Sub Thoroughfare")?.trim().orEmpty()
            val th = e.str("Thoroughfare")?.trim().orEmpty()
            if (sub.isNotEmpty() && th.isNotEmpty()) out += "$sub $th"
        }
        return out
    }

    private fun matchesStreetKey(canonLoc: String, streetKey: String): Boolean {
        val exactRe = Regex("(?<![a-z0-9])${Regex.escape(streetKey)}(?![a-z0-9])")
        if (exactRe.containsMatchIn(canonLoc)) return true
        // Support reverse-geocoded ranges like "40-44 maple ave" matching "42 maple ave"
        val m = STREET_RANGE_RE.matchEntire(streetKey) ?: return false
        val lo = m.groupValues[1].toIntOrNull() ?: return false
        val hi = m.groupValues[2].toIntOrNull() ?: return false
        val rest = m.groupValues[3]
        if (hi - lo !in 1..20) return false
        return (lo..hi).any { n ->
            Regex("(?<![a-z0-9])$n\\s+${Regex.escape(rest)}(?![a-z0-9])").containsMatchIn(canonLoc)
        }
    }

    /**
     * Returns true only when [location] names a real physical destination away from the house
     * (rejecting blank, placeholder, online/video-call links, generic "Home"/room labels, the
     * configured/HA home name, HA area names, and the house's street address).
     */
    fun isAwayEventLocation(
        location: String,
        entities: Map<String, Entity>,
        config: AppConfig,
        homeAddresses: Collection<String> = emptyList(),
        areaNames: Collection<String> = emptyList(),
    ): Boolean {
        val raw = location.trim()
        if (raw.isEmpty()) return false
        val lower = raw.lowercase()
        val clean = normalizeLabel(raw)
        if (clean.isEmpty() || clean in PLACEHOLDER_LOCATIONS) return false

        // Skip virtual / online / phone-only meetings
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.") || lower.startsWith("tel:")) return false
        if (VIRTUAL_LOCATION_DOMAINS.any { it in lower }) return false
        if (clean in VIRTUAL_LOCATION_EXACT) return false

        // Skip explicit "home" / "house" labels and punctuated sub-locations ("Home - Pool", "At home, deck")
        if (clean in HOME_LABELS) return false
        if (clean.startsWith("at home ")) return false
        if (Regex("^(?:home|house|our house|my house|the house)\\s*[,:\\-(/]").containsMatchIn(lower)) return false

        // Skip exact domestic spaces or HA room/area names (exact match so e.g. "City Aquatic Pool" still passes)
        if (clean in DOMESTIC_SPACES) return false
        if (areaNames.any { a -> val na = normalizeLabel(a); na.length >= 3 && clean == na }) return false

        // Skip configured home name and zone.home friendly name
        val homeNames = listOfNotNull(
            config.homeName.trim().takeIf { it.isNotEmpty() },
            entities["zone.home"]?.name?.trim()?.takeIf { it.isNotEmpty() },
        ).map(::normalizeLabel).filter { it.length >= 3 && it !in setOf("home console", "home assistant") }
        if (homeNames.any { hn -> clean == hn || clean.startsWith("$hn ") }) return false

        // Skip locations matching the house's street address (from reverse-geocoded zone.home or at-home sensors)
        val allHomeAddresses = (homeAddresses + homeAddressesFromEntities(entities)).map { it.trim() }.filter { it.isNotEmpty() }
        if (allHomeAddresses.isNotEmpty()) {
            val canonLoc = canonicalizeAddress(raw)
            for (addr in allHomeAddresses) {
                val canonHome = canonicalizeAddress(addr)
                if (canonHome.isNotEmpty() && canonLoc == canonHome) return false
                for (key in streetKeysFromAddress(addr)) {
                    if (matchesStreetKey(canonLoc, key)) return false
                }
            }
        }
        return true
    }

    fun leavingSoonBrief(
        events: List<Event>,
        entities: Map<String, Entity>,
        config: AppConfig,
        weather: WeatherFacts?,
        now: ZonedDateTime,
        homeAddresses: Collection<String> = emptyList(),
        areaNames: Collection<String> = emptyList(),
    ): LeavingSoonBrief? {
        val upcoming = events
            .filter { !it.allDay && isAwayEventLocation(it.location, entities, config, homeAddresses, areaNames) }
            .mapNotNull { ev ->
                val mins = java.time.Duration.between(now, ev.start).toMinutes().toInt()
                if (mins in 5..55) ev to mins else null
            }
            .minByOrNull { it.second } ?: return null

        val (ev, mins) = upcoming
        val highlights = mutableListOf<String>()
        val actions = mutableListOf<OversightAction>()

        val evCfg = EntityResolver.activeVehicles(config, entities).firstOrNull()
        if (evCfg != null) {
            val soc = evCfg.batteryLevel.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull()?.roundToInt() }
            val range = evCfg.range.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull()?.roundToInt() }
            val cabin = evCfg.insideTemp.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            val carName = evCfg.name.ifBlank { "EV" }
            if (soc != null) {
                val rangeStr = range?.let { " ($it km)" } ?: ""
                highlights += "$carName at $soc%$rangeStr"
            }
            if (cabin != null && (cabin >= 29.0 || cabin <= 11.0) && evCfg.climate.isNotBlank()) {
                val carClimate = entities[evCfg.climate]
                if (carClimate != null && carClimate.state == "off") {
                    val label = if (cabin >= 29.0) "Pre-cool $carName (${cabin.roundToInt()}°)" else "Pre-heat $carName (${cabin.roundToInt()}°)"
                    actions += OversightAction(
                        label,
                        listOf(ServiceCallSpec("climate", "turn_on", carClimate.id)),
                    )
                }
            }
        }

        if (weather?.rainSoon == true) {
            highlights += "Rain forecast while you're out"
            val openRain = config.entities.rainCovers.mapNotNull { entities[it] }.filter { it.state in setOf("open", "opening") }
            if (openRain.isNotEmpty()) {
                actions += OversightAction(
                    "Close ${openRain.size} skylight${if (openRain.size == 1) "" else "s"}",
                    openRain.map { ServiceCallSpec("cover", "close_cover", it.id) },
                )
            }
        }

        if (highlights.isEmpty() && actions.isEmpty()) return null
        return LeavingSoonBrief(
            eventTitle = ev.summary,
            startsInMinutes = mins,
            highlights = highlights,
            actions = actions,
            location = ev.location.trim(),
        )
    }

    /* ------------------------------------------------------------------ */
    /* 4. AUDIO ETIQUETTE & CONTEXT-MORPHING OVERVIEW                     */
    /* ------------------------------------------------------------------ */

    data class AudioEtiquette(
        val quietHours: Boolean,
        val activeSleepHolds: Int,
        val label: String?,
    )

    fun audioEtiquette(entities: Map<String, Entity>, now: ZonedDateTime): AudioEtiquette {
        val quiet = now.hour >= 21 || now.hour < 7
        val holds = entities.values.count {
            it.domain == "input_boolean" && it.on && ("sleep_hold" in it.id.lowercase() || "sleep_mode" in it.id.lowercase())
        }
        val label = when {
            holds > 0 && quiet -> "Quiet hours · $holds sleep hold active"
            holds > 0 -> "$holds bedroom sleep hold active"
            quiet -> "Quiet hours (night volume)"
            else -> null
        }
        return AudioEtiquette(quiet, holds, label)
    }

    /** When viewing on a phone while everyone is away, floats security/EV/climate/power cards to the top. */
    fun contextAdjustedOrder(
        baseKeys: List<String>,
        entities: Map<String, Entity>,
        isTablet: Boolean,
    ): Pair<List<String>, Boolean> {
        if (isTablet) return baseKeys to false
        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) }
        if (!everyoneAway) return baseKeys to false
        val priority = listOf("favorites", "security", "vehicle", "power", "house_3d")
        val top = priority.filter { it in baseKeys }
        val rest = baseKeys.filterNot { it in top }
        return (top + rest) to true
    }

    /** Context-aware morphing across phone and tablet: prioritizes Away or Time-of-Day cards gently. */
    fun smartContextOrder(
        baseKeys: List<String>,
        entities: Map<String, Entity>,
        hourOfDay: Int,
    ): Pair<List<String>, String?> {
        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) }
        if (everyoneAway) {
            val priority = listOf("predictive_actions", "favorites", "security", "vehicle", "power", "house_3d")
            val top = priority.filter { it in baseKeys }
            return (top + baseKeys.filterNot { it in top }) to "Away Mode"
        }
        val (priority, label) = when (hourOfDay) {
            in 5..9 -> listOf("predictive_actions", "day_plan", "agenda", "kid_routines", "vehicle", "power") to "Morning"
            in 10..15 -> listOf("predictive_actions", "power", "shared_appliances", "favorites", "right_now") to "Midday"
            in 16..20 -> listOf("predictive_actions", "scenes", "now_playing", "fridge_board", "right_now") to "Evening"
            else -> listOf("bedtime", "security", "promises", "right_now", "predictive_actions") to "Night"
        }
        val top = priority.filter { it in baseKeys }
        return (top + baseKeys.filterNot { it in top }) to label
    }

    /** Builds a 1-tap "Lock Up / Heading Out" sweep of all open security/energy items. */
    fun buildHouseSweepCalls(
        entities: Map<String, Entity>,
        config: AppConfig,
        lightIds: List<String>,
        includeClimates: Boolean = false,
    ): Pair<List<Entity>, List<ServiceCallSpec>> {
        val affected = mutableListOf<Entity>()
        val calls = mutableListOf<ServiceCallSpec>()

        EntityResolver.primaryLock(config, entities)?.takeIf { it.available && it.state != "locked" }?.let { l ->
            affected += l
            calls += ServiceCallSpec("lock", "lock", l.id)
        }
        lightIds.distinct().mapNotNull { entities[it] }.filter { it.on && it.available }.forEach { l ->
            affected += l
            calls += ServiceCallSpec("light", "turn_off", l.id)
        }
        entities.values.filter {
            it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.state in setOf("open", "opening")
        }.forEach { c ->
            affected += c
            calls += ServiceCallSpec("cover", "close_cover", c.id)
        }
        entities.values.filter {
            it.domain == "media_player" && it.state == "playing" && !EntityResolver.isEvEntity(config, it.id)
        }.forEach { m ->
            calls += ServiceCallSpec("media_player", "media_pause", m.id)
        }
        if (includeClimates) {
            entities.values.filter {
                it.domain == "climate" && it.available && it.state != "off" && !EntityResolver.isEvEntity(config, it.id) && it.id != config.entities.poolHeater
            }.forEach { ac ->
                affected += ac
                calls += ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))
            }
        }
        return affected to calls
    }

    /** Evaluates whether a [HousePromise] is ready to fire right now. */
    fun isPromiseDue(
        p: HousePromise,
        entities: Map<String, Entity>,
        nowMs: Long,
    ): Boolean = when (p.triggerKind) {
        "at_time" -> p.triggerAtMs in 1..nowMs
        "sunset" -> {
            val sun = entities["sun.sun"]
            sun != null && (sun.state == "below_horizon" || (sun.double("elevation") ?: 10.0) <= 0.0) && (nowMs - p.createdAt >= 60_000L)
        }
        "everyone_away" -> {
            val people = EntityResolver.people(entities)
            people.isNotEmpty() && people.all { !it.state.equals("home", ignoreCase = true) } && (nowMs - p.createdAt >= 30_000L)
        }
        "entity_state" -> {
            val target = entities[p.triggerConditionEntity]
            target != null &&
                target.state.equals(p.triggerConditionState, ignoreCase = true) &&
                (target.lastChanged * 1000.0).toLong() >= p.createdAt
        }
        else -> false
    }

    fun fmtHour(hour: Int): String {
        val h = ((hour % 24) + 24) % 24
        return when {
            h == 0 -> "12am"
            h < 12 -> "${h}am"
            h == 12 -> "12pm"
            else -> "${h - 12}pm"
        }
    }
}
