package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Centralizes Home Assistant auto-discovery with optional [EntityConfig] overrides.
 * Standard HA domains (weather, people, calendars, locks, alarms, cameras, vacuums, climates)
 * are discovered automatically; specialized integrations (EV, Pool, Appliances, Solar/Battery)
 * use configured entity IDs (with smart fallbacks where safe) and cleanly hide when absent.
 */
object EntityResolver {

    fun homeName(config: AppConfig, entities: Map<String, Entity>): String =
        config.homeName.ifBlank {
            entities["zone.home"]?.name?.takeIf { it.isNotBlank() && !it.equals("Home", ignoreCase = true) }
                ?: "Home Console"
        }

    fun weatherId(config: AppConfig, entities: Map<String, Entity>): String? {
        val explicit = config.entities.weatherEntity.trim()
        if (explicit.isNotBlank() && entities[explicit]?.available == true) return explicit
        if (entities["weather.forecast_home"]?.available == true) return "weather.forecast_home"
        entities.values.firstOrNull { it.domain == "weather" && it.available }?.let { return it.id }
        if (explicit.isNotBlank() && entities[explicit] != null) return explicit
        if (entities["weather.forecast_home"] != null) return "weather.forecast_home"
        return entities.keys.firstOrNull { it.startsWith("weather.") }
    }

    fun weather(config: AppConfig, entities: Map<String, Entity>): Entity? =
        weatherId(config, entities)?.let { entities[it] }

    /** Live outdoor condition, preferring BOM observation sensor when present over forecast weather entity. */
    fun currentWeatherCondition(config: AppConfig, entities: Map<String, Entity>): String? =
        entities["sensor.bom_weather_condition"]?.state?.takeIf { it !in setOf("unknown", "unavailable", "None", "") }
            ?: weather(config, entities)?.state

    /** Formats a raw Home Assistant weather state slug (e.g. `"partlycloudy"`) into human-readable copy. */
    fun formatWeatherCondition(raw: String?): String? = when (raw?.trim()?.lowercase()) {
        "lightning-rainy" -> "Storms"
        "lightning" -> "Thunderstorm"
        "partlycloudy", "partlycloudy-night" -> "Partly cloudy"
        "clear-night" -> "Clear"
        "windy-variant" -> "Windy"
        "exceptional" -> "Severe weather"
        null, "", "unknown", "unavailable", "none" -> null
        else -> raw.trim().replace('-', ' ').replace('_', ' ').replaceFirstChar(Char::uppercase)
    }

    /** Live outdoor temperature as raw HA entity state (in its native unit). */
    fun currentWeatherTemp(config: AppConfig, entities: Map<String, Entity>): Double? =
        entities["sensor.bom_weather_temperature"]?.takeIf { it.available }?.state?.toDoubleOrNull()
            ?: weather(config, entities)?.takeIf { it.available }?.double("temperature")
            ?: entities["sensor.openweathermap_temperature"]?.takeIf { it.available }?.state?.toDoubleOrNull()
            ?: entities["sensor.pirateweather_temperature"]?.takeIf { it.available }?.state?.toDoubleOrNull()
            ?: entities["sensor.tempest_temperature"]?.takeIf { it.available }?.state?.toDoubleOrNull()
            ?: weather(config, entities)?.double("temperature")

    /** Unit string (`°F` / `°C`) of the active outdoor temperature reading, if explicit. */
    fun currentWeatherTempUnit(config: AppConfig, entities: Map<String, Entity>): String? {
        val bom = entities["sensor.bom_weather_temperature"]?.takeIf { it.available && it.state.toDoubleOrNull() != null }
        if (bom != null) return bom.str("unit_of_measurement")
        val wx = weather(config, entities)?.takeIf { it.double("temperature") != null }
        if (wx != null) return wx.str("temperature_unit") ?: wx.str("unit_of_measurement")
        for (id in listOf("sensor.openweathermap_temperature", "sensor.pirateweather_temperature", "sensor.tempest_temperature")) {
            val s = entities[id]?.takeIf { it.available && it.state.toDoubleOrNull() != null }
            if (s != null) return s.str("unit_of_measurement")
        }
        return null
    }

    /** Live outdoor temperature normalized to canonical Celsius regardless of HA's unit_system. */
    fun currentWeatherTempC(config: AppConfig, entities: Map<String, Entity>, haIsFahrenheit: Boolean = false): Double? {
        val raw = currentWeatherTemp(config, entities) ?: return null
        return HouseUnits.tempToC(raw, currentWeatherTempUnit(config, entities), haIsFahrenheit)
    }

    /**
     * Prioritized list of available outdoor temperature entity IDs for 24h history graphs.
     * Skips unavailable sensors (e.g. a broken weather integration) and includes both
     * high-resolution numeric outdoor temperature sensors and available `weather.*` fallbacks.
     */
    fun outdoorTemperatureHistoryIds(config: AppConfig, entities: Map<String, Entity>): List<String> {
        val out = LinkedHashSet<String>()
        fun addSensorIfLive(id: String) {
            val e = entities[id] ?: return
            if (e.available && e.state.toDoubleOrNull() != null) out += id
        }
        addSensorIfLive("sensor.bom_weather_temperature")
        addSensorIfLive("sensor.openweathermap_temperature")
        entities.values
            .filter { e ->
                if (e.domain != "sensor" || !e.available) return@filter false
                if (e.state.toDoubleOrNull() == null) return@filter false
                if (isEvEntity(config, e.id)) return@filter false
                val idLow = e.id.lowercase()
                val nameLow = e.name.lowercase()
                val isTemp = e.str("device_class") == "temperature" || idLow.endsWith("_temperature") || idLow.endsWith("_temp")
                val isOutdoor = listOf("outdoor", "outside", "weather_temp").any { it in idLow || it in nameLow }
                val isDerived = listOf("apparent", "feels", "dew", "min", "max", "forecast", "colour", "color", "kelvin").any { it in idLow || it in nameLow }
                isTemp && isOutdoor && !isDerived
            }
            .sortedBy { it.id }
            .forEach { out += it.id }

        weatherId(config, entities)?.takeIf { entities[it]?.available == true }?.let { out += it }
        entities.values
            .filter { it.domain == "weather" && it.available && it.double("temperature") != null }
            .sortedBy { it.id }
            .forEach { out += it.id }

        return out.take(4)
    }

    fun people(entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { p ->
                if (p.domain != "person") return@filter false
                if (!p.available || p.state.isBlank()) return@filter false
                val src = p.str("source")?.takeIf { it.isNotBlank() }
                val trackers = p.strings("device_trackers")
                if (src == null && trackers.isEmpty()) return@filter false
                if (src != null) {
                    val srcEntity = entities[src]
                    if (srcEntity != null && !srcEntity.available) return@filter false
                }
                true
            }
            .sortedBy { it.name.lowercase() }

    fun calendars(entities: Map<String, Entity>): List<Entity> =
        entities.values.filter { it.domain == "calendar" }.sortedBy { it.name.lowercase() }

    fun isEvEntity(config: AppConfig, entityId: String): Boolean {
        val slug = entityId.substringAfter('.').lowercase()
        for (ev in config.entities.resolvedEvs()) {
            if (entityId == ev.climate || entityId == ev.lock || entityId == ev.batteryLevel || entityId == ev.range ||
                entityId == ev.charging || entityId == ev.power || entityId == ev.cable || entityId == ev.location || entityId == ev.insideTemp
            ) return true
            val prefix = ev.prefix.trim().lowercase()
            if (prefix.isNotBlank() && slug.startsWith(prefix)) return true
        }
        return false
    }

    private const val EV_HOME_RADIUS_METERS = 100.0
    const val EV_DRIVING_SPEED_KMH = 2.0

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))
    }

    private fun evPrefixes(ev: EvConfig, tracker: Entity?): List<String> = buildSet {
        ev.prefix.trim().lowercase().takeIf { it.isNotBlank() }?.let {
            add(if (it.endsWith("_")) it else "${it}_")
            add(it)
        }
        ev.name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').takeIf { it.length >= 2 }?.let {
            add("${it}_")
        }
        val refs = listOfNotNull(tracker?.id, ev.location, ev.batteryLevel, ev.charging, ev.range)
        for (id in refs) {
            val slug = id.substringAfter('.').lowercase()
            for (suffix in listOf("_location_tracker", "_location", "_tracker", "_gps", "_battery_level", "_battery", "_charging", "_range")) {
                if (slug.endsWith(suffix) && slug.length > suffix.length + 1) {
                    add(slug.removeSuffix(suffix) + "_")
                }
            }
        }
    }.toList()

    private fun speedToKmh(raw: Double, unit: String?): Double = when (unit?.trim()?.lowercase()) {
        "mph", "mi/h" -> raw * 1.60934
        "m/s" -> raw * 3.6
        else -> raw
    }

    /** Returns the vehicle's current speed in km/h from sibling `sensor.<ev>_speed` or tracker `speed` attribute. */
    fun evSpeedKmh(ev: EvConfig, entities: Map<String, Entity>): Double? {
        val locId = ev.location.trim()
        val tracker = locId.takeIf { it.isNotBlank() }?.let { entities[it] }
        val prefixes = evPrefixes(ev, tracker)
        for (e in entities.values) {
            if (!e.available || e.domain != "sensor") continue
            val slug = e.id.substringAfter('.').lowercase()
            if (prefixes.none { slug.startsWith(it) }) continue
            if ("speed" !in slug || "limit" in slug || "charge" in slug || "fan" in slug) continue
            val raw = e.state.toDoubleOrNull() ?: continue
            return speedToKmh(raw, e.str("unit_of_measurement"))
        }
        val attrSpeed = tracker?.double("speed")
        if (attrSpeed != null) return speedToKmh(attrSpeed, tracker.str("unit_of_measurement"))
        return null
    }

    /** Returns true when the vehicle's speed exceeds [EV_DRIVING_SPEED_KMH] (2 km/h). */
    fun isEvDriving(ev: EvConfig, entities: Map<String, Entity>): Boolean =
        (evSpeedKmh(ev, entities) ?: 0.0) > EV_DRIVING_SPEED_KMH

    /** Returns true when the vehicle's tracker or sibling shift/speed/driving sensors report that it is moving. */
    fun isEvMoving(ev: EvConfig, tracker: Entity?, entities: Map<String, Entity>): Boolean {
        val kmh = evSpeedKmh(ev, entities)
        if (kmh != null && kmh > EV_DRIVING_SPEED_KMH) return true
        val prefixes = evPrefixes(ev, tracker)
        if (prefixes.isEmpty()) return false
        for (e in entities.values) {
            if (!e.available) continue
            val slug = e.id.substringAfter('.').lowercase()
            if (prefixes.none { slug.startsWith(it) }) continue
            val st = e.state.trim().lowercase()
            when {
                e.domain == "sensor" && ("shift_state" in slug || slug.endsWith("_shift") || slug.endsWith("_gear")) -> {
                    if (st in setOf("d", "drive", "r", "reverse", "n", "neutral")) return true
                }
                e.domain == "binary_sensor" && ("driving" in slug || "moving" in slug || "in_motion" in slug) -> {
                    if (e.on) return true
                }
                e.domain == "binary_sensor" && slug.endsWith("_parked") -> {
                    if (!e.on && st == "off") return true
                }
            }
        }
        return false
    }

    /**
     * Returns true if the EV is currently at home:
     *  - tracker state == "home" (and not actively moving), OR
     *  - not moving and within [EV_HOME_RADIUS_METERS] (100 m) of `zone.home`.
     * Defaults to true only when no location tracker exists for the vehicle at all.
     */
    fun isEvAtHome(ev: EvConfig, entities: Map<String, Entity>): Boolean {
        val locId = ev.location.trim()
        val tracker = locId.takeIf { it.isNotBlank() }?.let { entities[it] }
            ?: ev.prefix.trim().lowercase().takeIf { it.isNotBlank() }?.let { prefix ->
                entities.values.firstOrNull {
                    it.domain == "device_tracker" && it.id.substringAfter('.').lowercase().startsWith(prefix)
                }
            }
        if (tracker == null || !tracker.available) return true
        val moving = isEvMoving(ev, tracker, entities)
        if (tracker.state.equals("home", ignoreCase = true)) return !moving
        if (moving) return false
        val home = homeLatLon(entities) ?: return false
        val carLat = tracker.double("latitude") ?: return false
        val carLon = tracker.double("longitude") ?: return false
        return haversineMeters(home.first, home.second, carLat, carLon) <= EV_HOME_RADIUS_METERS
    }

    /** Returns true if [entityId] belongs to a configured EV that is currently away from home. */
    fun isEvEntityAway(config: AppConfig, entityId: String, entities: Map<String, Entity>): Boolean {
        val slug = entityId.substringAfter('.').lowercase()
        for (ev in config.entities.resolvedEvs()) {
            val matches = entityId == ev.climate || entityId == ev.lock || entityId == ev.batteryLevel || entityId == ev.range ||
                entityId == ev.charging || entityId == ev.power || entityId == ev.cable || entityId == ev.location || entityId == ev.insideTemp ||
                (ev.prefix.trim().lowercase().let { it.isNotBlank() && slug.startsWith(it) })
            if (matches) return !isEvAtHome(ev, entities)
        }
        return false
    }

    fun houseLocks(config: AppConfig, entities: Map<String, Entity>): List<Entity> = SafetyAndTruthHelpers.houseLocks(config, entities)
    fun isGarageOrGateCover(e: Entity): Boolean = SafetyAndTruthHelpers.isGarageOrGateCover(e)
    fun primaryLock(config: AppConfig, entities: Map<String, Entity>): Entity? = houseLocks(config, entities).firstOrNull()

    fun primaryAlarm(entities: Map<String, Entity>): Entity? =
        entities.values.firstOrNull { it.domain == "alarm_control_panel" }

    fun cameras(entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { it.domain == "camera" }
            .sortedWith(compareBy<Entity> {
                val id = it.id.lowercase()
                when {
                    id.contains("doorbell") || id.contains("front_door") -> 0
                    id.contains("front") -> 1
                    else -> 2
                }
            }.thenBy { it.name.lowercase() })

    fun doorbellCamera(config: AppConfig, entities: Map<String, Entity>): Entity? {
        val explicit = config.entities.doorbellCamera.trim()
        if (explicit.isNotBlank() && entities[explicit] != null) return entities[explicit]
        return entities.values.firstOrNull {
            it.domain == "camera" && (it.id.contains("doorbell", ignoreCase = true) || it.id.contains("front_door", ignoreCase = true))
        }
    }

    private val DOORBELL_TRIGGER_EXCLUDE = listOf("motion", "person", "package", "vehicle", "animal", "battery", "connectivity", "tamper", "update", "mute", "night")

    /**
     * Candidate `event.*` and `binary_sensor.*` entities that can fire when a doorbell is pressed,
     * shown in Settings so the user can bind their exact doorbell button/chime sensor.
     */
    fun doorbellTriggerCandidates(entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { e ->
                if (e.domain != "event" && e.domain != "binary_sensor") return@filter false
                val low = "${e.id.lowercase()} ${e.name.lowercase()}"
                val dc = e.str("device_class")?.lowercase().orEmpty()
                if (dc == "doorbell") return@filter true
                val matches = listOf("doorbell", "chime", "ding", "visitor", "ring_button", "door_bell").any { it in low }
                matches && DOORBELL_TRIGGER_EXCLUDE.none { it in low }
            }
            .sortedWith(
                compareBy<Entity> { if (it.domain == "event") 0 else 1 }
                    .thenBy { it.name.lowercase() },
            )

    fun doorbellChimeState(entities: Map<String, Entity>): String? =
        doorbellChimeState(AppConfig(), entities)

    /**
     * Returns a stable ring signature that changes whenever the doorbell is pressed.
     * Supports an explicit configured `doorbellTrigger` (`event.*`, `binary_sensor.*`, etc.),
     * falling back to auto-detected `event.*doorbell*`/`*chime*` or active (`on`) `binary_sensor.*doorbell*`/`*ding*`/`*visitor*`.
     */
    fun doorbellChimeState(config: AppConfig, entities: Map<String, Entity>, nowMs: Long = System.currentTimeMillis()): String? {
        val explicitId = config.entities.doorbellTrigger.trim()
        if (explicitId.isNotBlank()) {
            val e = entities[explicitId] ?: return null
            if (e.state.isBlank() || e.state == "unknown" || e.state == "unavailable" || !SafetyAndTruthHelpers.isFreshDoorbellPress(e, nowMs)) return null
            return if (e.domain == "binary_sensor") (if (e.state == "on") "${e.id}|on|${e.lastChanged}" else null) else "${e.id}|${e.state}|${e.lastChanged}"
        }
        val ev = entities.values.filter { it.domain == "event" && (it.id.contains("doorbell", true) || it.id.contains("chime", true)) && it.state.isNotBlank() && it.state != "unknown" && it.state != "unavailable" && SafetyAndTruthHelpers.isFreshDoorbellPress(it, nowMs) }.maxByOrNull { it.lastChanged }
        if (ev != null) return "${ev.id}|${ev.state}|${ev.lastChanged}"

        val bin = doorbellTriggerCandidates(entities)
            .filter { it.domain == "binary_sensor" && it.state == "on" }
            .maxByOrNull { it.lastChanged }
        return bin?.let { "${it.id}|on|${it.lastChanged}" }
    }

    /** Whether this device should auto-open the live doorbell video call sheet when a ring fires. */
    fun shouldShowDoorbellPopup(
        config: AppConfig,
        isTabletMode: Boolean,
        hasDoorbellCamera: Boolean,
        isRestricted: Boolean,
    ): Boolean {
        if (!hasDoorbellCamera || isRestricted) return false
        if (!config.entities.doorbellPopupEnabled) return false
        if (!isTabletMode && !config.entities.doorbellPopupOnPhones) return false
        return true
    }

    fun broadcastScript(config: AppConfig, entities: Map<String, Entity>): String? {
        val id = config.entities.broadcastScript.trim().ifBlank { "script.broadcast_message" }
        return id.takeIf { entities[it] != null }
    }

    fun doorbellReplyScript(config: AppConfig, entities: Map<String, Entity>): String? {
        val id = config.entities.doorbellReplyScript.trim()
        return id.takeIf { it.isNotBlank() && entities[it] != null }
    }

    fun doorbellSpeaker(config: AppConfig, entities: Map<String, Entity>): Entity? {
        val explicit = config.entities.doorbellSpeaker.trim()
        if (explicit.isNotBlank()) return entities[explicit]?.takeIf { it.available }
        return entities.values.firstOrNull { e ->
            if (e.domain != "media_player" || !e.available || isEvEntity(config, e.id)) return@firstOrNull false
            val low = "${e.id.lowercase()} ${e.name.lowercase()}"
            listOf("doorbell", "porch", "front_door", "front door", "entry").any { it in low }
        }
    }

    fun doorbellLight(config: AppConfig, entities: Map<String, Entity>): Entity? {
        val explicit = config.entities.doorbellLight.trim()
        if (explicit.isNotBlank()) return entities[explicit]?.takeIf { it.available }
        val keywords = listOf("porch", "front_door", "front door", "front_porch", "entry", "verandah", "veranda", "front_light", "front light")
        return entities.values
            .filter { it.domain == "light" && it.available }
            .firstOrNull { e ->
                val low = "${e.id.lowercase()} ${e.name.lowercase()}"
                keywords.any { it in low }
            }
    }

    fun doorbellQuickReplies(config: AppConfig): List<String> =
        config.entities.doorbellQuickReplies.map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { SceneSnapshotter.DEFAULT_DOORBELL_REPLIES }

    private val NON_TTS_PLAYER_PLATFORMS = setOf("androidtv_remote", "webostv", "samsungtv", "sony_bravia_tv")
    private val NATIVE_TTS_PLATFORMS = setOf("cast", "sonos", "esphome", "homepod", "apple_tv", "bose", "heos", "squeezebox", "dlna_dmr", "linkplay", "bluesound")

    private fun normalizeSpeakerKey(raw: String): String = raw
        .lowercase()
        .replace(Regex("\\[[^\\]]*\\]"), " ")
        .replace(Regex("\\s*\\((cast|airplay|dlna|sendspin)\\)\\s*$"), "")
        .replace(Regex("[’'`]"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * Available smart speakers / media players for targeted intercom announcements:
     * deduplicated per physical speaker, strictly preferring native integrations (e.g. Cast, Sonos)
     * over Music Assistant shadow players, excluding pure TV remotes, laptops, browser players,
     * and the duplicate "All speakers" group (already exposed as the dedicated All Speakers target).
     */
    fun intercomSpeakers(
        config: AppConfig,
        entities: Map<String, Entity>,
        platformOf: Map<String, String> = emptyMap(),
        deviceOf: Map<String, HaSocket.Device> = emptyMap(),
        areaOf: Map<String, String> = emptyMap(),
        includeGroups: Boolean = true,
    ): List<Entity> {
        fun isMusicAssistant(e: Entity, plat: String?, dev: HaSocket.Device?): Boolean =
            plat.equals("music_assistant", ignoreCase = true) ||
                e.attrs.containsKey("mass_player_type") ||
                dev?.manufacturer.equals("Music Assistant", ignoreCase = true)

        fun isGroup(e: Entity, dev: HaSocket.Device?): Boolean {
            val model = dev?.model.orEmpty().lowercase()
            val low = "${e.id.lowercase()} ${e.name.lowercase()}"
            return "group" in model || "all_speakers" in e.id.lowercase() || "_group" in e.id.lowercase() || low.endsWith(" group")
        }

        fun isTv(e: Entity, dev: HaSocket.Device?): Boolean {
            val dc = e.str("device_class")?.lowercase()
            val text = "${e.id.lowercase()} ${e.name.lowercase()} ${dev?.model.orEmpty().lowercase()}"
            return dc == "tv" || listOf("tv", "shield", "apple_tv", "roku", "streamer", "oled", "webos", "chromecast").any { it in text }
        }

        fun candidateScore(e: Entity, plat: String?, dev: HaSocket.Device?): Int {
            var s = 0
            val ma = isMusicAssistant(e, plat, dev)
            s += if (!ma) 1000 else -200
            if (plat?.lowercase() in NATIVE_TTS_PLATFORMS) s += 120
            if (areaOf[e.id] != null) s += 40
            if (!Regex("_\\d+$").containsMatchIn(e.id)) s += 20
            val dc = e.str("device_class")?.lowercase()
            val model = dev?.model.orEmpty().lowercase()
            if (dc == "speaker" || listOf("nest mini", "home mini", "google home", "nest hub", "nest audio", "home max", "sonos").any { it in model }) {
                s += 15
            }
            if (isTv(e, dev)) s -= 25
            return s
        }

        val bestByName = LinkedHashMap<String, Pair<Entity, Int>>()
        for (e in entities.values) {
            if (e.domain != "media_player" || !e.available || isEvEntity(config, e.id)) continue
            val plat = platformOf[e.id]?.lowercase()
            val dev = deviceOf[e.id]
            val model = dev?.model.orEmpty().lowercase()
            val idLow = e.id.lowercase()
            val nameLow = e.name.lowercase()
            if ("browser" in idLow || "dashboard display" in model) continue
            if (plat in NON_TTS_PLAYER_PLATFORMS) continue
            if (listOf("macbook", "imac", "laptop", "desktop").any { it in nameLow || it in idLow }) continue
            if (normalizeSpeakerKey(e.name) == "all speakers" || idLow == "media_player.all_speakers" || idLow.startsWith("media_player.all_speakers_")) continue
            if (!includeGroups && isGroup(e, dev)) continue

            val key = normalizeSpeakerKey(e.name.ifBlank { dev?.name.orEmpty() }).ifEmpty { e.id }
            val score = candidateScore(e, plat, dev)
            val prev = bestByName[key]
            if (prev == null || score > prev.second || (score == prev.second && e.id < prev.first.id)) {
                bestByName[key] = e to score
            }
        }

        return bestByName.values
            .map { it.first }
            .sortedWith(
                compareBy<Entity> { e ->
                    val dev = deviceOf[e.id]
                    val dc = e.str("device_class")?.lowercase()
                    val model = dev?.model.orEmpty().lowercase()
                    when {
                        isTv(e, dev) -> 3
                        isGroup(e, dev) -> 2
                        "tablet" in model || "tablet" in e.name.lowercase() -> 1
                        dc == "speaker" || listOf("mini", "home", "hub", "speaker", "audio", "sonos").any { it in model || it in e.name.lowercase() } -> 0
                        else -> 1
                    }
                }.thenBy { it.name.lowercase() },
            )
    }

    /**
     * Picks the primary Home Assistant `tts.*` entity.
     * Note: HA `tts.*` entities report state `"unknown"` until their first call after boot, so only
     * `"unavailable"` is excluded.
     */
    fun primaryTtsEntity(entities: Map<String, Entity>): Entity? =
        entities.values
            .filter { it.domain == "tts" && it.state != "unavailable" }
            .sortedWith(
                compareBy<Entity> { e ->
                    val low = e.id.lowercase()
                    when {
                        "google_ai" in low || "gemini" in low || "openai" in low || "elevenlabs" in low -> 0
                        "cloud" in low || "nabu" in low -> 1
                        "piper" in low -> 2
                        "google" in low -> 3
                        "demo" in low -> 9
                        else -> 5
                    }
                }.thenBy { if (it.state == "unknown") 1 else 0 }
                    .thenBy { it.id.lowercase() },
            )
            .firstOrNull()

    fun parkingWatchId(config: AppConfig, entities: Map<String, Entity>): String? {
        val id = config.entities.parkingWatch.trim().ifBlank { "input_boolean.parking_watch" }
        return id.takeIf { entities[it] != null }
    }

    fun greetingText(config: AppConfig, entities: Map<String, Entity>): String? {
        val id = config.entities.greetingSensor.trim().ifBlank { "sensor.family_greeting" }
        return entities[id]?.str("All")?.takeIf { it.isNotBlank() }
            ?: entities[id]?.state?.takeIf { it.isNotBlank() && it != "unknown" && it != "unavailable" }
    }

    /** Unified home vacation/holiday status from HA helpers, alarm panel, and presence simulator. */
    data class VacationStatus(
        val active: Boolean,
        val title: String,
        val detail: String,
        val toggleEntityId: String? = null,
        val alarmArmedVacation: Boolean = false,
        val simulatorEnabled: Boolean = false,
        val simulatorRunning: Boolean = false,
        val sinceSec: Double? = null,
    )

    private val VACATION_EXACT_IDS = listOf(
        "input_boolean.vacation_mode",
        "input_boolean.holiday_mode",
        "input_boolean.vacation",
        "input_boolean.holiday",
        "binary_sensor.vacation_mode",
        "binary_sensor.holiday_mode",
        "binary_sensor.vacation",
        "binary_sensor.holiday",
    )

    private val VACATION_EXCLUDE_TOKENS = listOf(
        "underfloor", "thermostat", "heater", "boiler", "climate", "hvac",
        "hot_water", "water_heater", "pool", "sprinkler", "irrigation",
        "schedule", "calendar", "public_holiday", "public holiday",
        "school_holiday", "school holiday", "bank_holiday", "bank holiday", "workday",
    )

    private val VACATION_SELECT_STATES = setOf(
        "vacation", "holiday", "on vacation", "on holiday", "on_vacation", "on_holiday",
        "vacation mode", "holiday mode", "extended away", "extended_away",
    )

    private val HOME_MODE_SELECT_TOKENS = listOf(
        "house_mode", "home_mode", "house mode", "home mode", "occupancy_mode", "presence_mode",
    )

    /** Resolves the primary Home Assistant home-level vacation/holiday entity (configured or auto-detected). */
    fun vacationModeEntity(config: AppConfig, entities: Map<String, Entity>): Entity? {
        val explicit = config.entities.vacationModeEntity.trim()
        if (explicit.isNotBlank()) return entities[explicit]
        for (id in VACATION_EXACT_IDS) {
            entities[id]?.let { return it }
        }
        val toggleCandidate = entities.values
            .filter { e ->
                if (e.domain != "input_boolean" && e.domain != "binary_sensor") return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                if (VACATION_EXCLUDE_TOKENS.any { it in slug || it in name }) return@filter false
                "vacation" in slug || "holiday" in slug || "vacation" in name || "holiday" in name
            }
            .sortedWith(
                compareBy<Entity> { if (it.domain == "input_boolean") 0 else 1 }
                    .thenBy { if ("mode" in it.id.lowercase() || "mode" in it.name.lowercase()) 0 else 1 }
                    .thenBy { it.id.lowercase() },
            )
            .firstOrNull()
        if (toggleCandidate != null) return toggleCandidate

        return entities.values
            .filter { e ->
                if (e.domain != "input_select" && e.domain != "select") return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                HOME_MODE_SELECT_TOKENS.any { it in slug || it in name }
            }
            .sortedBy { it.id.lowercase() }
            .firstOrNull()
    }

    /** True when the given HA helper/mode entity is currently signaling vacation or holiday mode. */
    fun isVacationModeEntityActive(entity: Entity): Boolean {
        if (!entity.available) return false
        return when (entity.domain) {
            "input_boolean", "binary_sensor", "switch" -> entity.on
            "input_select", "select" -> entity.state.trim().lowercase() in VACATION_SELECT_STATES
            else -> false
        }
    }

    /** Finds Home Assistant automations related to Vacation / Holiday mode (excluding calendar/public holidays). */
    fun vacationAutomations(entities: Map<String, Entity>): List<Entity> =
        entities.values
            .filter { e ->
                if (e.domain != "automation" || !e.available) return@filter false
                val slug = e.id.substringAfter('.').lowercase()
                val name = e.name.lowercase()
                if (VACATION_EXCLUDE_TOKENS.any { it in slug || it in name }) return@filter false
                "vacation" in slug || "holiday" in slug || "vacation" in name || "holiday" in name
            }
            .sortedBy { it.name.lowercase() }

    /** Evaluates whether the home is currently in Vacation / Holiday mode across HA helpers, alarm, and simulator. */
    fun vacationStatus(
        config: AppConfig,
        entities: Map<String, Entity>,
        simulatorActive: Boolean = false,
        nowSec: Double = System.currentTimeMillis() / 1000.0,
    ): VacationStatus {
        val modeEntity = vacationModeEntity(config, entities)
        val entityActive = modeEntity != null && isVacationModeEntityActive(modeEntity)
        val vacationAlarm = entities.values.firstOrNull {
            it.domain == "alarm_control_panel" && it.state.equals("armed_vacation", ignoreCase = true)
        }
        val alarmVacation = vacationAlarm != null
        val simEnabled = config.entities.vacation.enabled
        val simRunning = simulatorActive
        val anyoneHome = people(entities).any { it.state.equals("home", ignoreCase = true) }
        val active = entityActive || alarmVacation || simRunning || (simEnabled && !anyoneHome)
        if (!active) return VacationStatus(active = false, title = "Vacation Mode", detail = "")

        val activeEntity = modeEntity?.takeIf { entityActive }
        val title = when {
            activeEntity != null && (activeEntity.domain == "input_select" || activeEntity.domain == "select") -> {
                if ("holiday" in activeEntity.state.lowercase()) "Holiday Mode" else "Vacation Mode"
            }
            activeEntity != null -> activeEntity.name.trim().ifBlank { "Vacation Mode" }
            else -> "Vacation Mode"
        }

        val sinceSec = listOfNotNull(
            modeEntity?.takeIf { entityActive && it.lastChanged > 1_000_000_000.0 }?.lastChanged,
            vacationAlarm?.takeIf { it.lastChanged > 1_000_000_000.0 }?.lastChanged,
        ).minOrNull()

        val parts = mutableListOf<String>()
        if (sinceSec != null && nowSec >= sinceSec) {
            val totalMin = ((nowSec - sinceSec) / 60.0).toLong().coerceAtLeast(0L)
            val dur = when {
                totalMin < 1L -> "Just turned on"
                totalMin < 60L -> "Active for ${totalMin}m"
                totalMin < 24L * 60L -> {
                    val h = totalMin / 60L
                    val m = totalMin % 60L
                    if (m == 0L) "Active for ${h}h" else "Active for ${h}h ${m}m"
                }
                else -> {
                    val d = totalMin / (24L * 60L)
                    val h = (totalMin % (24L * 60L)) / 60L
                    if (h == 0L) "Active for ${d}d" else "Active for ${d}d ${h}h"
                }
            }
            parts += dur
        }
        if (alarmVacation) parts += "Alarm armed (Vacation)"
        val dryAcs = entities.values.filter { e ->
            e.domain == "climate" && e.available && e.state.equals("dry", ignoreCase = true) &&
                !isEvEntity(config, e.id) && e.id != config.entities.poolHeater &&
                "underfloor" !in e.id.lowercase()
        }
        if (dryAcs.isNotEmpty()) {
            val temps = dryAcs.mapNotNull { it.double("temperature")?.let { t -> Math.round(t) } }.distinct()
            val tempSuffix = if (temps.size == 1) " ${temps.first()}°" else ""
            parts += "${dryAcs.size} ${if (dryAcs.size == 1) "AC" else "ACs"} on Dry$tempSuffix"
        }
        val haLightsReplayOn = entities["automation.house_console_vacation_lights"]?.on == true
        if (haLightsReplayOn && !anyoneHome) parts += "Replaying evening lights (HA)"
        else if (simRunning) parts += "Replaying evening lights"
        else if (simEnabled || haLightsReplayOn) parts += "Evening light simulator armed"
        if (parts.isEmpty()) parts += "Home is in ${title.lowercase()}"

        val toggleId = modeEntity?.id?.takeIf { entityActive && (modeEntity.domain == "input_boolean" || modeEntity.domain == "switch") }

        return VacationStatus(
            active = true,
            title = title,
            detail = parts.joinToString(" · "),
            toggleEntityId = toggleId,
            alarmArmedVacation = alarmVacation,
            simulatorEnabled = simEnabled,
            simulatorRunning = simRunning,
            sinceSec = sinceSec,
        )
    }

    fun activeVehicles(config: AppConfig, entities: Map<String, Entity>): List<EvConfig> =
        config.entities.resolvedEvs().filter { ev ->
            val bat = ev.batteryLevel.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            val rng = ev.range.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }
            bat != null || rng != null
        }

    fun hasVehicle(config: AppConfig, entities: Map<String, Entity>): Boolean =
        activeVehicles(config, entities).isNotEmpty()

    fun hasPool(config: AppConfig, entities: Map<String, Entity>): Boolean {
        val p = config.entities
        val ids = listOf(p.poolHeater, p.poolWaterTemp, p.poolPump, p.poolLights, p.poolJets, p.poolBubbles, p.poolPh, p.poolOrp, p.poolChlorinator, p.poolVacuum)
        return ids.any { it.isNotBlank() && entities[it] != null }
    }

    fun homeLatLon(entities: Map<String, Entity>): Pair<Double, Double>? {
        val home = entities["zone.home"] ?: return null
        val lat = home.double("latitude") ?: return null
        val lon = home.double("longitude") ?: return null
        return lat to lon
    }

    /** Looks up a configured entity ID if non-blank, otherwise searches by predicate. */
    fun resolveSensor(
        configuredId: String,
        entities: Map<String, Entity>,
        fallback: (() -> Entity?)? = null,
    ): Entity? {
        val clean = configuredId.trim()
        if (clean.isNotBlank()) return entities[clean]
        return fallback?.invoke()
    }
}
