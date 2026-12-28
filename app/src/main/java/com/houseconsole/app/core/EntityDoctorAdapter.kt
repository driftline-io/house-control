package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.EntityHealthDoctor

/**
 * Maps `EntityConfig` references into `EntityHealthDoctor` scans and applies explicit,
 * user-confirmed `DoctorPatch` repairs without ever mutating config automatically.
 */
object EntityDoctorAdapter {

    fun collectRefs(cfg: EntityConfig): List<EntityHealthDoctor.DoctorRefSpec> = buildList {
        fun addRef(key: String, label: String, cat: String, id: String, vararg domains: String) {
            if (id.isNotBlank()) add(EntityHealthDoctor.DoctorRefSpec(key, label, cat, id, domains.toSet()))
        }
        // Energy
        addRef("field:pvPower", "Solar PV Power", "Energy", cfg.pvPower, "sensor")
        addRef("field:pv1Power", "PV String 1", "Energy", cfg.pv1Power, "sensor")
        addRef("field:pv2Power", "PV String 2", "Energy", cfg.pv2Power, "sensor")
        addRef("field:loadPower", "Home Load Power", "Energy", cfg.loadPower, "sensor")
        addRef("field:batteryPower", "Battery Power", "Energy", cfg.batteryPower, "sensor")
        addRef("field:gridImportPower", "Grid Import Power", "Energy", cfg.gridImportPower, "sensor")
        addRef("field:gridExportPower", "Grid Export Power", "Energy", cfg.gridExportPower, "sensor")
        addRef("field:batterySoc", "Battery SoC", "Energy", cfg.batterySoc, "sensor")
        addRef("field:dailyPv", "Daily Solar", "Energy", cfg.dailyPv, "sensor")
        addRef("field:dailyGridImport", "Daily Grid Import", "Energy", cfg.dailyGridImport, "sensor")
        addRef("field:dailyGridExport", "Daily Grid Export", "Energy", cfg.dailyGridExport, "sensor")
        addRef("field:dailyLoad", "Daily Home Load", "Energy", cfg.dailyLoad, "sensor")
        // Weather & Security & Home
        addRef("field:weatherEntity", "Weather Entity", "Weather", cfg.weatherEntity, "weather")
        addRef("field:aqiEntity", "Air Quality Sensor", "Weather", cfg.aqiEntity, "sensor")
        addRef("field:doorbellCamera", "Doorbell Camera", "Security", cfg.doorbellCamera, "camera")
        addRef("field:doorbellTrigger", "Doorbell Trigger", "Security", cfg.doorbellTrigger, "binary_sensor", "sensor")
        addRef("field:doorbellLight", "Porch Light", "Security", cfg.doorbellLight, "light", "switch")
        addRef("field:doorbellSpeaker", "Doorbell Speaker", "Security", cfg.doorbellSpeaker, "media_player")
        addRef("field:doorbellOpenerEntity", "Doorbell Opener", "Security", cfg.doorbellOpenerEntity, "lock", "cover", "switch")
        addRef("field:washerPower", "Washer Power", "Appliances", cfg.washerPower, "sensor")
        addRef("field:dryerRunning", "Dryer Running", "Appliances", cfg.dryerRunning, "input_boolean", "binary_sensor")
        addRef("field:dishwasherState", "Dishwasher State", "Appliances", cfg.dishwasherState, "sensor")
        addRef("field:vacationModeEntity", "Vacation Mode", "Automation", cfg.vacationModeEntity, "input_boolean", "switch")
        addRef("field:petSunsetLight", "Pet Guardian Sunset Light", "Pet Guardian", cfg.petGuardian.sunsetLightEntityId, "light", "switch")
        addRef("field:petCamera", "Pet Guardian Camera", "Pet Guardian", cfg.petGuardian.petCameraId, "camera")
        addRef("field:focusOfficePlug", "Focus Mode Office Plug", "Life Modes", cfg.lifeEventModes.focusOfficePlugId, "switch")
        addRef("field:focusOnAirLight", "Focus Mode On-Air Light", "Life Modes", cfg.lifeEventModes.focusOnAirLightId, "light", "switch")
        addRef("field:movieMediaPlayer", "Movie Dim Media Player", "Choreography", cfg.choreography.movieMediaPlayerId, "media_player")
        addRef("field:tvPipCamera", "TV Doorbell PiP Camera", "Choreography", cfg.choreography.tvPipCameraEntityId, "camera")
        cfg.choreography.tvPipTriggerEntityIds.forEachIndexed { idx, tid ->
            addRef("choreoTrig:$idx", "TV PiP Trigger", "Choreography", tid, "binary_sensor", "event")
        }
        cfg.batons.batons.forEach { b ->
            if (b.autoSensorEntityId.isNotBlank()) addRef("batonSensor:${b.id}", "Baton '${b.title}' sensor", "Pass the Baton", b.autoSensorEntityId)
        }
        cfg.departureArrival.pathwayLightIds.forEachIndexed { idx, lid ->
            addRef("departPathway:$idx", "Late Arrival Pathway Light", "Departure & Arrival", lid, "light", "switch")
        }
        cfg.departureArrival.welcomeLightIds.forEachIndexed { idx, lid ->
            addRef("departWelcome:$idx", "Welcome Home Light", "Departure & Arrival", lid, "light", "switch")
        }
        cfg.sharedLiving.applianceClaims.forEachIndexed { idx, claim ->
            val label = claim.applianceName.ifBlank { claim.entityId }
            addRef("claim:$idx", "Shared Appliance '$label'", "Shared Living", claim.entityId)
        }
        cfg.sharedLiving.subMeters.forEach { sm ->
            sm.entityIds.forEachIndexed { idx, eid ->
                addRef("submeter:${sm.id}:$idx", "Sub-Meter '${sm.name}'", "Shared Living", eid, "sensor")
            }
        }
        // EVs
        cfg.resolvedEvs().forEachIndexed { idx, ev ->
            val evTitle = ev.name.ifBlank { "EV ${idx + 1}" }
            addRef("ev:$idx:batteryLevel", "$evTitle Battery", "Vehicles", ev.batteryLevel, "sensor")
            addRef("ev:$idx:range", "$evTitle Range", "Vehicles", ev.range, "sensor")
            addRef("ev:$idx:charging", "$evTitle Charging", "Vehicles", ev.charging, "binary_sensor", "sensor")
            addRef("ev:$idx:location", "$evTitle Location", "Vehicles", ev.location, "device_tracker")
            addRef("ev:$idx:climate", "$evTitle Climate", "Vehicles", ev.climate, "climate")
        }
        // Rules & Living
        cfg.flows.forEach { fl ->
            addRef("flow:${fl.id}:action", "Flow '${fl.name}' action", "Automations", fl.actionEntityId)
            if (fl.triggerEntityId.isNotBlank()) addRef("flow:${fl.id}:trigger", "Flow '${fl.name}' trigger", "Automations", fl.triggerEntityId)
        }
        cfg.promises.forEach { p ->
            addRef("promise:${p.id}", "Promise '${p.label.ifBlank { p.entityId }}'", "Promises", p.entityId)
        }
        cfg.renter.virtualThermostats.forEach { vt ->
            addRef("vtherm:${vt.id}:sensor", "Thermostat '${vt.name}' temp", "Thermostats", vt.tempSensorEntityId, "sensor")
            addRef("vtherm:${vt.id}:switch", "Thermostat '${vt.name}' switch", "Thermostats", vt.switchEntityId, "switch", "input_boolean")
        }
        cfg.renter.safetyPlugs.forEachIndexed { idx, plug ->
            addRef("plug:$idx", "Safety Plug '${plug.label.ifBlank { plug.entityId }}'", "Safety", plug.entityId, "switch", "sensor")
        }
        cfg.pinnedFavorites.forEach { fav ->
            addRef("fav:$fav", "Pinned Favorite", "Overview", fav)
        }
        cfg.kidRoutines.forEach { kr ->
            if (kr.rewardEntityId.isNotBlank()) addRef("kidreward:${kr.id}", "Kid Reward '${kr.name}'", "Family", kr.rewardEntityId)
            kr.steps.forEach { st ->
                if (st.autoEntityId.isNotBlank()) addRef("kidstep:${kr.id}:${st.id}", "Kid step '${st.title}'", "Family", st.autoEntityId)
            }
        }
    }

    fun scan(
        config: EntityConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        nowMs: Long = System.currentTimeMillis(),
    ): EntityHealthDoctor.HealthDoctorReport {
        val snaps = entities.mapValues { (id, e) ->
            EntityHealthDoctor.DoctorEntitySnapshot(
                id = id,
                name = TelemetryRedactor.redact(e.name, 80),
                domain = e.domain,
                state = e.state,
                lastChangedEpochSec = e.lastChanged,
                areaId = areaOf[id],
            )
        }
        return EntityHealthDoctor.scan(
            refs = collectRefs(config),
            entities = snaps,
            nowMs = nowMs,
        )
    }

    fun applyPatch(config: EntityConfig, patch: EntityHealthDoctor.DoctorPatch): EntityConfig {
        val toId = patch.toEntityId.trim()
        if (toId.isEmpty()) return config
        val k = patch.slotKey
        return when {
            k.startsWith("field:") -> when (k.removePrefix("field:")) {
                "pvPower" -> config.copy(pvPower = toId)
                "pv1Power" -> config.copy(pv1Power = toId)
                "pv2Power" -> config.copy(pv2Power = toId)
                "loadPower" -> config.copy(loadPower = toId)
                "batteryPower" -> config.copy(batteryPower = toId)
                "gridImportPower" -> config.copy(gridImportPower = toId)
                "gridExportPower" -> config.copy(gridExportPower = toId)
                "batterySoc" -> config.copy(batterySoc = toId)
                "dailyPv" -> config.copy(dailyPv = toId)
                "dailyGridImport" -> config.copy(dailyGridImport = toId)
                "dailyGridExport" -> config.copy(dailyGridExport = toId)
                "dailyLoad" -> config.copy(dailyLoad = toId)
                "weatherEntity" -> config.copy(weatherEntity = toId)
                "aqiEntity" -> config.copy(aqiEntity = toId)
                "doorbellCamera" -> config.copy(doorbellCamera = toId)
                "doorbellTrigger" -> config.copy(doorbellTrigger = toId)
                "doorbellLight" -> config.copy(doorbellLight = toId)
                "doorbellSpeaker" -> config.copy(doorbellSpeaker = toId)
                "doorbellOpenerEntity" -> config.copy(doorbellOpenerEntity = toId)
                "washerPower" -> config.copy(washerPower = toId)
                "dryerRunning" -> config.copy(dryerRunning = toId)
                "dishwasherState" -> config.copy(dishwasherState = toId)
                "vacationModeEntity" -> config.copy(vacationModeEntity = toId)
                "petSunsetLight" -> config.copy(petGuardian = config.petGuardian.copy(sunsetLightEntityId = toId))
                "petCamera" -> config.copy(petGuardian = config.petGuardian.copy(petCameraId = toId))
                "focusOfficePlug" -> config.copy(lifeEventModes = config.lifeEventModes.copy(focusOfficePlugId = toId))
                "focusOnAirLight" -> config.copy(lifeEventModes = config.lifeEventModes.copy(focusOnAirLightId = toId))
                "movieMediaPlayer" -> config.copy(choreography = config.choreography.copy(movieMediaPlayerId = toId))
                "tvPipCamera" -> config.copy(choreography = config.choreography.copy(tvPipCameraEntityId = toId))
                else -> config
            }
            k.startsWith("choreoTrig:") -> {
                val idx = k.removePrefix("choreoTrig:").toIntOrNull() ?: return config
                if (idx !in config.choreography.tvPipTriggerEntityIds.indices) return config
                val next = config.choreography.tvPipTriggerEntityIds.toMutableList()
                next[idx] = toId
                config.copy(choreography = config.choreography.copy(tvPipTriggerEntityIds = next))
            }
            k.startsWith("batonSensor:") -> {
                val bid = k.removePrefix("batonSensor:")
                config.copy(batons = config.batons.copy(batons = config.batons.batons.map { b -> if (b.id == bid) b.copy(autoSensorEntityId = toId) else b }))
            }
            k.startsWith("departPathway:") -> {
                val idx = k.removePrefix("departPathway:").toIntOrNull() ?: return config
                if (idx !in config.departureArrival.pathwayLightIds.indices) return config
                val next = config.departureArrival.pathwayLightIds.toMutableList()
                next[idx] = toId
                config.copy(departureArrival = config.departureArrival.copy(pathwayLightIds = next))
            }
            k.startsWith("departWelcome:") -> {
                val idx = k.removePrefix("departWelcome:").toIntOrNull() ?: return config
                if (idx !in config.departureArrival.welcomeLightIds.indices) return config
                val next = config.departureArrival.welcomeLightIds.toMutableList()
                next[idx] = toId
                config.copy(departureArrival = config.departureArrival.copy(welcomeLightIds = next))
            }
            k.startsWith("claim:") -> {
                val idx = k.removePrefix("claim:").toIntOrNull() ?: return config
                if (idx !in config.sharedLiving.applianceClaims.indices) return config
                val next = config.sharedLiving.applianceClaims.toMutableList()
                next[idx] = next[idx].copy(entityId = toId)
                config.copy(sharedLiving = config.sharedLiving.copy(applianceClaims = next))
            }
            k.startsWith("submeter:") -> {
                val rest = k.removePrefix("submeter:")
                val smId = rest.substringBeforeLast(':')
                val idx = rest.substringAfterLast(':').toIntOrNull() ?: return config
                config.copy(
                    sharedLiving = config.sharedLiving.copy(
                        subMeters = config.sharedLiving.subMeters.map { sm ->
                            if (sm.id != smId || idx !in sm.entityIds.indices) sm
                            else {
                                val nextIds = sm.entityIds.toMutableList()
                                nextIds[idx] = toId
                                sm.copy(entityIds = nextIds)
                            }
                        },
                    ),
                )
            }
            k.startsWith("ev:") -> {
                val parts = k.split(':')
                val idx = parts.getOrNull(1)?.toIntOrNull() ?: return config
                val field = parts.getOrNull(2) ?: return config
                val evs = config.resolvedEvs().toMutableList()
                if (idx !in evs.indices) return config
                val cur = evs[idx]
                evs[idx] = when (field) {
                    "batteryLevel" -> cur.copy(batteryLevel = toId)
                    "range" -> cur.copy(range = toId)
                    "charging" -> cur.copy(charging = toId)
                    "location" -> cur.copy(location = toId)
                    "climate" -> cur.copy(climate = toId)
                    else -> cur
                }
                config.withEvs(evs)
            }
            k.startsWith("flow:") -> {
                val rest = k.removePrefix("flow:")
                val fid = rest.substringBeforeLast(':')
                val which = rest.substringAfterLast(':')
                config.copy(
                    flows = config.flows.map { fl ->
                        if (fl.id != fid) fl
                        else if (which == "action") fl.copy(actionEntityId = toId)
                        else if (which == "trigger") fl.copy(triggerEntityId = toId)
                        else fl
                    },
                )
            }
            k.startsWith("promise:") -> {
                val pid = k.removePrefix("promise:")
                config.copy(promises = config.promises.map { p -> if (p.id == pid) p.copy(entityId = toId) else p })
            }
            k.startsWith("vtherm:") -> {
                val rest = k.removePrefix("vtherm:")
                val vid = rest.substringBeforeLast(':')
                val which = rest.substringAfterLast(':')
                config.copy(
                    renter = config.renter.copy(
                        virtualThermostats = config.renter.virtualThermostats.map { vt ->
                            if (vt.id != vid) vt
                            else if (which == "sensor") vt.copy(tempSensorEntityId = toId)
                            else if (which == "switch") vt.copy(switchEntityId = toId)
                            else vt
                        },
                    ),
                )
            }
            k.startsWith("plug:") -> {
                val idx = k.removePrefix("plug:").toIntOrNull() ?: return config
                if (idx !in config.renter.safetyPlugs.indices) return config
                val nextPlugs = config.renter.safetyPlugs.toMutableList()
                nextPlugs[idx] = nextPlugs[idx].copy(entityId = toId)
                config.copy(renter = config.renter.copy(safetyPlugs = nextPlugs))
            }
            k.startsWith("fav:") -> {
                val oldFav = k.removePrefix("fav:")
                config.copy(pinnedFavorites = config.pinnedFavorites.map { if (it == oldFav) toId else it }.distinct())
            }
            k.startsWith("kidreward:") -> {
                val rid = k.removePrefix("kidreward:")
                config.copy(kidRoutines = config.kidRoutines.map { kr -> if (kr.id == rid) kr.copy(rewardEntityId = toId) else kr })
            }
            k.startsWith("kidstep:") -> {
                val rest = k.removePrefix("kidstep:")
                val rid = rest.substringBefore(':')
                val sid = rest.substringAfter(':')
                config.copy(
                    kidRoutines = config.kidRoutines.map { kr ->
                        if (kr.id != rid) kr
                        else kr.copy(steps = kr.steps.map { st -> if (st.id == sid) st.copy(autoEntityId = toId) else st })
                    },
                )
            }
            else -> config
        }
    }
}
