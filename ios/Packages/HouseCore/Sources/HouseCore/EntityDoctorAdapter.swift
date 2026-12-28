import Foundation

/// Maps `EntityConfig` references into `EntityHealthDoctor` scans on iOS/macOS and applies
/// explicit, user-confirmed `EntityDoctorPatch` repairs without ever mutating config automatically.
public enum EntityDoctorAdapter {
    public static func collectRefs(_ cfg: EntityConfig) -> [EntityDoctorRefSpec] {
        var out: [EntityDoctorRefSpec] = []
        func addRef(_ key: String, _ label: String, _ cat: String, _ id: String, _ domains: Set<String> = []) {
            if !id.isBlank {
                out.append(EntityDoctorRefSpec(slotKey: key, slotLabel: label, category: cat, entityId: id, allowedDomains: domains))
            }
        }
        // Energy
        addRef("field:pvPower", "Solar PV Power", "Energy", cfg.pvPower, ["sensor"])
        addRef("field:pv1Power", "PV String 1", "Energy", cfg.pv1Power, ["sensor"])
        addRef("field:pv2Power", "PV String 2", "Energy", cfg.pv2Power, ["sensor"])
        addRef("field:loadPower", "Home Load Power", "Energy", cfg.loadPower, ["sensor"])
        addRef("field:batteryPower", "Battery Power", "Energy", cfg.batteryPower, ["sensor"])
        addRef("field:gridImportPower", "Grid Import Power", "Energy", cfg.gridImportPower, ["sensor"])
        addRef("field:gridExportPower", "Grid Export Power", "Energy", cfg.gridExportPower, ["sensor"])
        addRef("field:batterySoc", "Battery SoC", "Energy", cfg.batterySoc, ["sensor"])
        addRef("field:dailyPv", "Daily Solar", "Energy", cfg.dailyPv, ["sensor"])
        addRef("field:dailyGridImport", "Daily Grid Import", "Energy", cfg.dailyGridImport, ["sensor"])
        addRef("field:dailyGridExport", "Daily Grid Export", "Energy", cfg.dailyGridExport, ["sensor"])
        addRef("field:dailyLoad", "Daily Home Load", "Energy", cfg.dailyLoad, ["sensor"])
        // Weather & Security & Appliances
        addRef("field:weatherEntity", "Weather Entity", "Weather", cfg.weatherEntity, ["weather"])
        addRef("field:aqiEntity", "Air Quality Sensor", "Weather", cfg.aqiEntity, ["sensor"])
        addRef("field:doorbellCamera", "Doorbell Camera", "Security", cfg.doorbellCamera, ["camera"])
        addRef("field:doorbellTrigger", "Doorbell Trigger", "Security", cfg.doorbellTrigger, ["binary_sensor", "sensor"])
        addRef("field:doorbellLight", "Porch Light", "Security", cfg.doorbellLight, ["light", "switch"])
        addRef("field:doorbellSpeaker", "Doorbell Speaker", "Security", cfg.doorbellSpeaker, ["media_player"])
        addRef("field:doorbellOpenerEntity", "Doorbell Opener", "Security", cfg.doorbellOpenerEntity, ["lock", "cover", "switch"])
        addRef("field:washerPower", "Washer Power", "Appliances", cfg.washerPower, ["sensor"])
        addRef("field:dryerRunning", "Dryer Running", "Appliances", cfg.dryerRunning, ["input_boolean", "binary_sensor"])
        addRef("field:dishwasherState", "Dishwasher State", "Appliances", cfg.dishwasherState, ["sensor"])
        addRef("field:vacationModeEntity", "Vacation Mode", "Automation", cfg.vacationModeEntity, ["input_boolean", "switch"])
        addRef("field:petSunsetLight", "Pet Guardian Sunset Light", "Pet Guardian", cfg.petGuardian.sunsetLightEntityId, ["light", "switch"])
        addRef("field:petCamera", "Pet Guardian Camera", "Pet Guardian", cfg.petGuardian.petCameraId, ["camera"])
        addRef("field:focusOfficePlug", "Focus Mode Office Plug", "Life Modes", cfg.lifeEventModes.focusOfficePlugId, ["switch"])
        addRef("field:focusOnAirLight", "Focus Mode On-Air Light", "Life Modes", cfg.lifeEventModes.focusOnAirLightId, ["light", "switch"])
        addRef("field:movieMediaPlayer", "Movie Dim Media Player", "Choreography", cfg.choreography.movieMediaPlayerId, ["media_player"])
        addRef("field:tvPipCamera", "TV Doorbell PiP Camera", "Choreography", cfg.choreography.tvPipCameraEntityId, ["camera"])
        for (idx, tid) in cfg.choreography.tvPipTriggerEntityIds.enumerated() {
            addRef("choreoTrig:\(idx)", "TV PiP Trigger", "Choreography", tid, ["binary_sensor", "event"])
        }
        for b in cfg.batons.batons where !b.autoSensorEntityId.isBlank {
            addRef("batonSensor:\(b.id)", "Baton '\(b.title)' sensor", "Pass the Baton", b.autoSensorEntityId)
        }
        for (idx, lid) in cfg.departureArrival.pathwayLightIds.enumerated() {
            addRef("departPathway:\(idx)", "Late Arrival Pathway Light", "Departure & Arrival", lid, ["light", "switch"])
        }
        for (idx, lid) in cfg.departureArrival.welcomeLightIds.enumerated() {
            addRef("departWelcome:\(idx)", "Welcome Home Light", "Departure & Arrival", lid, ["light", "switch"])
        }
        for (idx, claim) in cfg.sharedLiving.applianceClaims.enumerated() {
            let label = claim.applianceName.isBlank ? claim.entityId : claim.applianceName
            addRef("claim:\(idx)", "Shared Appliance '\(label)'", "Shared Living", claim.entityId)
        }
        for sm in cfg.sharedLiving.subMeters {
            for (idx, eid) in sm.entityIds.enumerated() {
                addRef("submeter:\(sm.id):\(idx)", "Sub-Meter '\(sm.name)'", "Shared Living", eid, ["sensor"])
            }
        }
        // EVs
        for (idx, ev) in cfg.resolvedEvs().enumerated() {
            let evTitle = ev.name.isBlank ? "EV \(idx + 1)" : ev.name
            addRef("ev:\(idx):batteryLevel", "\(evTitle) Battery", "Vehicles", ev.batteryLevel, ["sensor"])
            addRef("ev:\(idx):range", "\(evTitle) Range", "Vehicles", ev.range, ["sensor"])
            addRef("ev:\(idx):charging", "\(evTitle) Charging", "Vehicles", ev.charging, ["binary_sensor", "sensor"])
            addRef("ev:\(idx):location", "\(evTitle) Location", "Vehicles", ev.location, ["device_tracker"])
            addRef("ev:\(idx):climate", "\(evTitle) Climate", "Vehicles", ev.climate, ["climate"])
        }
        // Rules & Living
        for fl in cfg.flows {
            if !fl.actionEntityId.isBlank { addRef("flow:\(fl.id):action", "Flow '\(fl.name)' action", "Automations", fl.actionEntityId) }
            if !fl.triggerEntityId.isBlank { addRef("flow:\(fl.id):trigger", "Flow '\(fl.name)' trigger", "Automations", fl.triggerEntityId) }
        }
        for p in cfg.promises {
            let nm = p.label.isBlank ? p.entityId : p.label
            addRef("promise:\(p.id)", "Promise '\(nm)'", "Promises", p.entityId)
        }
        for vt in cfg.renter.virtualThermostats {
            addRef("vtherm:\(vt.id):sensor", "Thermostat '\(vt.name)' temp", "Thermostats", vt.tempSensorEntityId, ["sensor"])
            addRef("vtherm:\(vt.id):switch", "Thermostat '\(vt.name)' switch", "Thermostats", vt.switchEntityId, ["switch", "input_boolean"])
        }
        for (idx, plug) in cfg.renter.safetyPlugs.enumerated() {
            let nm = plug.label.isBlank ? plug.entityId : plug.label
            addRef("plug:\(idx)", "Safety Plug '\(nm)'", "Safety", plug.entityId, ["switch", "sensor"])
        }
        for fav in cfg.pinnedFavorites {
            addRef("fav:\(fav)", "Pinned Favorite", "Overview", fav)
        }
        for kr in cfg.kidRoutines {
            if !kr.rewardEntityId.isBlank { addRef("kidreward:\(kr.id)", "Kid Reward '\(kr.name)'", "Family", kr.rewardEntityId) }
            for st in kr.steps where !st.autoEntityId.isBlank {
                addRef("kidstep:\(kr.id):\(st.id)", "Kid step '\(st.title)'", "Family", st.autoEntityId)
            }
        }
        return out
    }

    public static func scan(
        config: EntityConfig,
        entities: [String: Entity],
        areaOf: [String: String],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> EntityHealthDoctorReport {
        var snaps: [String: EntityDoctorEntitySnapshot] = [:]
        snaps.reserveCapacity(entities.count)
        for (id, e) in entities {
            snaps[id] = EntityDoctorEntitySnapshot(
                id: id,
                name: EntityHealthDoctor.redactText(e.name),
                domain: e.domain,
                state: e.state,
                lastChangedEpochSec: e.lastChanged,
                areaId: areaOf[id]
            )
        }
        return EntityHealthDoctor.scan(refs: collectRefs(config), entities: snaps, nowMs: nowMs)
    }

    public static func applyPatch(config: EntityConfig, patch: EntityDoctorPatch) -> EntityConfig {
        let toId = patch.toEntityId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !toId.isEmpty else { return config }
        var copy = config
        let k = patch.slotKey
        if k.hasPrefix("field:") {
            switch String(k.dropFirst("field:".count)) {
            case "pvPower": copy.pvPower = toId
            case "pv1Power": copy.pv1Power = toId
            case "pv2Power": copy.pv2Power = toId
            case "loadPower": copy.loadPower = toId
            case "batteryPower": copy.batteryPower = toId
            case "gridImportPower": copy.gridImportPower = toId
            case "gridExportPower": copy.gridExportPower = toId
            case "batterySoc": copy.batterySoc = toId
            case "dailyPv": copy.dailyPv = toId
            case "dailyGridImport": copy.dailyGridImport = toId
            case "dailyGridExport": copy.dailyGridExport = toId
            case "dailyLoad": copy.dailyLoad = toId
            case "weatherEntity": copy.weatherEntity = toId
            case "aqiEntity": copy.aqiEntity = toId
            case "doorbellCamera": copy.doorbellCamera = toId
            case "doorbellTrigger": copy.doorbellTrigger = toId
            case "doorbellLight": copy.doorbellLight = toId
            case "doorbellSpeaker": copy.doorbellSpeaker = toId
            case "doorbellOpenerEntity": copy.doorbellOpenerEntity = toId
            case "washerPower": copy.washerPower = toId
            case "dryerRunning": copy.dryerRunning = toId
            case "dishwasherState": copy.dishwasherState = toId
            case "vacationModeEntity": copy.vacationModeEntity = toId
            case "petSunsetLight": copy.petGuardian.sunsetLightEntityId = toId
            case "petCamera": copy.petGuardian.petCameraId = toId
            case "focusOfficePlug": copy.lifeEventModes.focusOfficePlugId = toId
            case "focusOnAirLight": copy.lifeEventModes.focusOnAirLightId = toId
            case "movieMediaPlayer": copy.choreography.movieMediaPlayerId = toId
            case "tvPipCamera": copy.choreography.tvPipCameraEntityId = toId
            default: break
            }
            return copy
        }
        if k.hasPrefix("choreoTrig:") {
            if let idx = Int(k.dropFirst("choreoTrig:".count)), copy.choreography.tvPipTriggerEntityIds.indices.contains(idx) {
                copy.choreography.tvPipTriggerEntityIds[idx] = toId
            }
            return copy
        }
        if k.hasPrefix("batonSensor:") {
            let bid = String(k.dropFirst("batonSensor:".count))
            copy.batons.batons = copy.batons.batons.map { b in
                guard b.id == bid else { return b }
                var next = b
                next.autoSensorEntityId = toId
                return next
            }
            return copy
        }
        if k.hasPrefix("departPathway:") {
            if let idx = Int(k.dropFirst("departPathway:".count)), copy.departureArrival.pathwayLightIds.indices.contains(idx) {
                copy.departureArrival.pathwayLightIds[idx] = toId
            }
            return copy
        }
        if k.hasPrefix("departWelcome:") {
            if let idx = Int(k.dropFirst("departWelcome:".count)), copy.departureArrival.welcomeLightIds.indices.contains(idx) {
                copy.departureArrival.welcomeLightIds[idx] = toId
            }
            return copy
        }
        if k.hasPrefix("claim:") {
            if let idx = Int(k.dropFirst("claim:".count)), copy.sharedLiving.applianceClaims.indices.contains(idx) {
                copy.sharedLiving.applianceClaims[idx].entityId = toId
            }
            return copy
        }
        if k.hasPrefix("submeter:") {
            let rest = String(k.dropFirst("submeter:".count))
            if let sep = rest.lastIndex(of: ":"), let idx = Int(rest[rest.index(after: sep)...]) {
                let smId = String(rest[..<sep])
                copy.sharedLiving.subMeters = copy.sharedLiving.subMeters.map { sm in
                    guard sm.id == smId, sm.entityIds.indices.contains(idx) else { return sm }
                    var next = sm
                    next.entityIds[idx] = toId
                    return next
                }
            }
            return copy
        }
        if k.hasPrefix("ev:") {
            let parts = k.split(separator: ":").map(String.init)
            guard parts.count >= 3, let idx = Int(parts[1]) else { return copy }
            var evs = copy.resolvedEvs()
            guard evs.indices.contains(idx) else { return copy }
            switch parts[2] {
            case "batteryLevel": evs[idx].batteryLevel = toId
            case "range": evs[idx].range = toId
            case "charging": evs[idx].charging = toId
            case "location": evs[idx].location = toId
            case "climate": evs[idx].climate = toId
            default: break
            }
            return copy.withEvs(evs)
        }
        if k.hasPrefix("flow:") {
            let rest = String(k.dropFirst("flow:".count))
            guard let sep = rest.lastIndex(of: ":") else { return copy }
            let fid = String(rest[..<sep])
            let which = String(rest[rest.index(after: sep)...])
            copy.flows = copy.flows.map { fl in
                guard fl.id == fid else { return fl }
                var next = fl
                if which == "action" { next.actionEntityId = toId }
                else if which == "trigger" { next.triggerEntityId = toId }
                return next
            }
            return copy
        }
        if k.hasPrefix("promise:") {
            let pid = String(k.dropFirst("promise:".count))
            copy.promises = copy.promises.map { p in
                guard p.id == pid else { return p }
                var next = p
                next.entityId = toId
                return next
            }
            return copy
        }
        if k.hasPrefix("vtherm:") {
            let rest = String(k.dropFirst("vtherm:".count))
            guard let sep = rest.lastIndex(of: ":") else { return copy }
            let vid = String(rest[..<sep])
            let which = String(rest[rest.index(after: sep)...])
            copy.renter.virtualThermostats = copy.renter.virtualThermostats.map { vt in
                guard vt.id == vid else { return vt }
                var next = vt
                if which == "sensor" { next.tempSensorEntityId = toId }
                else if which == "switch" { next.switchEntityId = toId }
                return next
            }
            return copy
        }
        if k.hasPrefix("plug:") {
            if let idx = Int(k.dropFirst("plug:".count)), copy.renter.safetyPlugs.indices.contains(idx) {
                copy.renter.safetyPlugs[idx].entityId = toId
            }
            return copy
        }
        if k.hasPrefix("fav:") {
            let oldFav = String(k.dropFirst("fav:".count))
            var seen = Set<String>()
            copy.pinnedFavorites = copy.pinnedFavorites
                .map { $0 == oldFav ? toId : $0 }
                .filter { seen.insert($0).inserted }
            return copy
        }
        if k.hasPrefix("kidreward:") {
            let rid = String(k.dropFirst("kidreward:".count))
            copy.kidRoutines = copy.kidRoutines.map { kr in
                guard kr.id == rid else { return kr }
                var next = kr
                next.rewardEntityId = toId
                return next
            }
            return copy
        }
        if k.hasPrefix("kidstep:") {
            let rest = String(k.dropFirst("kidstep:".count))
            guard let sep = rest.firstIndex(of: ":") else { return copy }
            let rid = String(rest[..<sep])
            let sid = String(rest[rest.index(after: sep)...])
            copy.kidRoutines = copy.kidRoutines.map { kr in
                guard kr.id == rid else { return kr }
                var next = kr
                next.steps = kr.steps.map { st in
                    guard st.id == sid else { return st }
                    var s = st
                    s.autoEntityId = toId
                    return s
                }
                return next
            }
            return copy
        }
        return copy
    }
}
