package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.WeatherFacts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId

internal object HouseOversightEngine {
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

    fun isExteriorThermalSensor(e: Entity): Boolean {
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
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<HouseIntelligence.OversightAlert> {
        val alerts = mutableListOf<HouseIntelligence.OversightAlert>()
        val ec = config.entities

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
                alerts += HouseIntelligence.OversightAlert(
                    id = "ac_open:${ac.id}:${door.id}",
                    severity = "warn",
                    icon = "ac_open",
                    title = "${ac.name} fighting open ${door.name}",
                    detail = "${ac.state.replaceFirstChar(Char::uppercase)}ing while ${door.name} has been open for ${mins}m.",
                    actions = listOf(
                        HouseIntelligence.OversightAction(
                            "Turn off ${ac.name}",
                            listOf(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off"))))),
                        ),
                    ),
                )
            } else if (openSkylights.isNotEmpty()) {
                val ac = activeClimates.first()
                val sk = openSkylights.first()
                alerts += HouseIntelligence.OversightAlert(
                    id = "ac_skylight:${ac.id}:${sk.id}",
                    severity = "info",
                    icon = "ac_open",
                    title = "${ac.name} running with ${sk.name} open",
                    detail = "Closing open skylights helps hold indoor temperature and cut AC draw.",
                    actions = listOf(
                        HouseIntelligence.OversightAction("Close ${sk.name}", listOf(ServiceCallSpec("cover", "close_cover", sk.id))),
                        HouseIntelligence.OversightAction("Turn off ${ac.name}", listOf(ServiceCallSpec("climate", "set_hvac_mode", ac.id, JsonObject(mapOf("hvac_mode" to JsonPrimitive("off")))))),
                    ),
                )
            }
        }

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
                alerts += HouseIntelligence.OversightAlert(
                    id = "away_sweep",
                    severity = "warn",
                    icon = "away_on",
                    title = "Everyone's away · ${strayItems.take(2).joinToString(" & ")}",
                    detail = strayItems.joinToString(" · ") + ".",
                    actions = listOf(HouseIntelligence.OversightAction("Lock & Shut Down", calls)),
                )
            }
        }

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
                alerts += HouseIntelligence.OversightAlert(
                    id = "laundry_wet:${washerStatus.lastChanged.toLong()}",
                    severity = "info",
                    icon = "laundry",
                    title = "Washer finished ${ageMin}m ago",
                    detail = "Door hasn't been opened yet — ready to move to the dryer or hang out.",
                )
            }
        }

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
                val homeDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
                val tempDisp = HouseUnits.formatCanonicalTempC(outTemp, unitPrefs, decimals = 0, includeUnit = false)
                alerts += HouseIntelligence.OversightAlert(
                    id = "sun_glare:$homeDate",
                    severity = "info",
                    icon = "sun_glare",
                    title = "Strong sun ($tempDisp) · ${openBlinds.size} blinds wide open",
                    detail = "Lowering blinds to 25% now helps block solar heat gain before evening peak.",
                    actions = listOf(
                        HouseIntelligence.OversightAction(
                            "Lower to 25%",
                            openBlinds.map { ServiceCallSpec("cover", "set_cover_position", it.id, JsonObject(mapOf("position" to JsonPrimitive(25)))) },
                        ),
                    ),
                )
            }
        }

        return alerts
    }

    fun buildHouseSweepCalls(
        entities: Map<String, Entity>,
        config: AppConfig,
        lightIds: List<String>,
        includeClimates: Boolean = false,
    ): Pair<List<Entity>, List<ServiceCallSpec>> {
        val affected = mutableListOf<Entity>()
        val calls = mutableListOf<ServiceCallSpec>()

        EntityResolver.houseLocks(config, entities).filter { it.available && it.state != "locked" }.forEach { l -> affected += l; calls += ServiceCallSpec("lock", "lock", l.id) }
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
}
