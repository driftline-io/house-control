import Foundation

// ============================================================================
// #1 PREDICTIVE "RIGHT NOW" ACTION ENGINE
// ============================================================================

public enum PredictiveActionEngine {
    public struct ActionLearningEntry: Codable, Equatable, Hashable, Sendable {
        public var tapCount: Int
        public var dismissCount: Int
        public var lastTapMs: Int64
        public var lastDismissMs: Int64
        public var lastTapHourMask: Int

        public init(
            tapCount: Int = 0,
            dismissCount: Int = 0,
            lastTapMs: Int64 = 0,
            lastDismissMs: Int64 = 0,
            lastTapHourMask: Int = 0
        ) {
            self.tapCount = tapCount
            self.dismissCount = dismissCount
            self.lastTapMs = lastTapMs
            self.lastDismissMs = lastDismissMs
            self.lastTapHourMask = lastTapHourMask
        }
    }

    public struct PredictedAction: Equatable, Identifiable, Sendable {
        public let id: String
        public let title: String
        public let subtitle: String
        public let symbol: String
        public let accentHex: UInt32
        public let confidence: Double
        public let calls: [ServiceCallSpec]
        public let undoLabel: String
        public let affectedEntityIds: [String]

        public init(
            id: String,
            title: String,
            subtitle: String,
            symbol: String,
            accentHex: UInt32,
            confidence: Double,
            calls: [ServiceCallSpec],
            undoLabel: String? = nil,
            affectedEntityIds: [String]? = nil
        ) {
            self.id = id
            self.title = title
            self.subtitle = subtitle
            self.symbol = symbol
            self.accentHex = accentHex
            self.confidence = confidence
            self.calls = calls
            self.undoLabel = undoLabel ?? title
            self.affectedEntityIds = affectedEntityIds ?? Array(Set(calls.map(\.entityId)))
        }
    }

    public static func evaluate(
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        currentAreaId: String? = nil,
        learning: [String: ActionLearningEntry] = [:],
        now: Date = Date(),
        calendar: Calendar = .current,
        maxCount: Int = 3
    ) -> [PredictedAction] {
        guard !entities.isEmpty else { return [] }
        guard !EntityResolver.isVacationActive(config: config, entities: entities) else { return [] }
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let hour = calendar.component(.hour, from: now)
        let sun = entities["sun.sun"]
        let isDark = sun?.state == "below_horizon" || (sun?.double("elevation") ?? 5.0) < 2.0 || hour >= 19 || hour < 6
        let areaById = Dictionary(uniqueKeysWithValues: areas.map { ($0.id, $0) })

        func score(_ id: String, _ base: Double) -> Double? {
            guard let learned = learning[id] else { return base }
            let cooldownMs: Int64 = learned.dismissCount >= 2 ? 8 * 3_600_000 : 3 * 3_600_000
            if learned.lastDismissMs > 0 && nowMs - learned.lastDismissMs < cooldownMs { return nil }
            let tapBoost = Double(min(learned.tapCount, 12)) * 0.04
            let hourMatch = (learned.lastTapHourMask & (1 << hour)) != 0 ? 0.14 : 0.0
            let penalty = Double(min(learned.dismissCount, 8)) * 0.08
            return min(max(base + tapBoost + hourMatch - penalty, 0.05), 1.5)
        }

        var out: [PredictedAction] = []

        // 1. Morning Coffee ritual (05:00 - 10:59)
        if (5...10).contains(hour) {
            let coffeeId = config.entities.coffeeSwitch.nilIfBlank ?? entities.values.first(where: {
                $0.domain == "switch" && $0.available &&
                    ($0.id.lowercased().contains("coffee") || $0.id.lowercased().contains("espresso"))
            })?.id
            if let cid = coffeeId, let c = entities[cid], c.available, !c.isOn,
               let sc = score("morning_coffee", 0.90) {
                out.append(PredictedAction(
                    id: "morning_coffee",
                    title: "Turn on \(c.name)",
                    subtitle: "Morning ritual",
                    symbol: "cup.and.saucer.fill",
                    accentHex: 0xD97706,
                    confidence: sc,
                    calls: [ServiceCallSpec(domain: c.domain, service: "turn_on", entityId: c.id)]
                ))
            }
        }

        // 2. Open blinds in the morning (06:00 - 10:59)
        if (6...10).contains(hour) && !isDark {
            let closedBlinds = entities.values.filter { e in
                e.domain == "cover" && e.available && !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                    (e.state == "closed" || (e.int("current_position") ?? 100) <= 15)
            }
            if !closedBlinds.isEmpty, let sc = score("morning_blinds", 0.78) {
                let target = Array(closedBlinds.prefix(6))
                out.append(PredictedAction(
                    id: "morning_blinds",
                    title: "Open \(target.count) Blind\(target.count == 1 ? "" : "s")",
                    subtitle: "Morning daylight",
                    symbol: "blinds.vertical.open",
                    accentHex: 0x0EA5E9,
                    confidence: sc,
                    calls: target.map { ServiceCallSpec(domain: "cover", service: "open_cover", entityId: $0.id) }
                ))
            }
        }

        // 3. Dusk / Sunset warm welcome lights (17:00 - 21:59 when dark)
        if (17...21).contains(hour) && isDark {
            let livingIds = Set(areas.filter {
                let n = $0.name.lowercased()
                return n.contains("living") || n.contains("lounge") || n.contains("kitchen") || n.contains("family")
            }.map(\.id))
            let offLivingLights = entities.values.filter { e in
                e.domain == "light" && e.available && !e.isOn &&
                    e.attrs["entity_id"] == nil &&
                    areaOf[e.id].map { livingIds.contains($0) } == true
            }
            if !offLivingLights.isEmpty, let sc = score("dusk_welcome_lights", 0.84) {
                let target = Array(offLivingLights.prefix(4))
                out.append(PredictedAction(
                    id: "dusk_welcome_lights",
                    title: "Warm Dusk Glow",
                    subtitle: "\(target.count) living light\(target.count == 1 ? "" : "s") at 55%",
                    symbol: "sunset.fill",
                    accentHex: 0xF59E0B,
                    confidence: sc,
                    calls: target.map { l in
                        var payload: JSONObject = ["brightness_pct": .int(55)]
                        let modes = l.strings("supported_color_modes").map { $0.lowercased() }
                        if modes.contains("color_temp") || l.int("min_color_temp_kelvin") != nil {
                            payload["color_temp_kelvin"] = .int(2700)
                        }
                        return ServiceCallSpec(domain: "light", service: "turn_on", entityId: l.id, data: payload)
                    }
                ))
            }
        }

        // 4. Goodnight Sweep (21:00 - 02:59 when lights are on)
        if hour >= 21 || hour <= 2 {
            let lit = entities.values.filter {
                $0.domain == "light" && $0.available && $0.isOn && $0.attrs["entity_id"] == nil
            }
            if lit.count >= 2, let sc = score("goodnight_sweep", 0.92) {
                out.append(PredictedAction(
                    id: "goodnight_sweep",
                    title: "Goodnight Sweep",
                    subtitle: "Turn off \(lit.count) lights",
                    symbol: "moon.stars.fill",
                    accentHex: 0x6366F1,
                    confidence: sc,
                    calls: lit.map { ServiceCallSpec(domain: "light", service: "turn_off", entityId: $0.id) }
                ))
            }
        }

        // 5. Free Solar Surplus EV Boost
        let snap = EnergySnapshot.from(config: config, entities: entities)
        let exportKw = max(snap.exportKw ?? 0.0, 0.0)
        if exportKw >= 2.0 {
            let pluggedCar = config.entities.resolvedEvs().first { ev in
                let plugged = ev.cable.nilIfBlank.flatMap { entities[$0] }?.isOn == true
                let charging = ev.charging.nilIfBlank.flatMap { entities[$0] }?.isOn == true
                return plugged && !charging
            }
            if let car = pluggedCar, !car.charging.isBlank,
               let sc = score("solar_ev_charge", 0.88) {
                out.append(PredictedAction(
                    id: "solar_ev_charge",
                    title: "Charge \(car.name.isBlank ? "EV" : car.name)",
                    subtitle: String(format: "%.1f kW surplus solar", exportKw),
                    symbol: "bolt.car.fill",
                    accentHex: 0x10B981,
                    confidence: sc,
                    calls: [ServiceCallSpec(domain: car.charging.components(separatedBy: ".").first ?? "switch", service: "turn_on", entityId: car.charging)]
                ))
            }
        }

        // 6. Room-Aware Lights Toggle for current area
        if let aid = currentAreaId, let area = areaById[aid] {
            let roomLights = entities.values.filter {
                $0.domain == "light" && $0.available && $0.attrs["entity_id"] == nil && areaOf[$0.id] == aid
            }
            let litCount = roomLights.filter(\.isOn).count
            if !roomLights.isEmpty {
                let turnOn = litCount == 0
                let actId = "room_here_\(aid)_\(turnOn ? "on" : "off")"
                if let sc = score(actId, isDark && turnOn ? 0.80 : 0.70) {
                    let targets = turnOn ? roomLights : roomLights.filter(\.isOn)
                    out.append(PredictedAction(
                        id: actId,
                        title: "\(area.name) Lights \(turnOn ? "On" : "Off")",
                        subtitle: "You're in \(area.name)",
                        symbol: turnOn ? "lightbulb.fill" : "lightbulb.slash",
                        accentHex: 0xF59E0B,
                        confidence: sc,
                        calls: targets.map { ServiceCallSpec(domain: "light", service: turnOn ? "turn_on" : "turn_off", entityId: $0.id) }
                    ))
                }
            }
        }

        return Array(out.sorted { $0.confidence > $1.confidence }.prefix(maxCount))
    }
}

// ============================================================================
// #3 SITUATIONAL LIFE-EVENT MODES ENGINE
// ============================================================================

public enum LifeEventModesEngine {
    public static let kindNap = "nap"
    public static let kindHosting = "hosting"
    public static let kindSickDay = "sick_day"
    public static let kindStormOutage = "storm_outage"
    public static let kindFocusCall = "focus_call"

    public struct ModeActivationPlan: Equatable, Sendable {
        public let mode: ActiveLifeEventMode
        public let applyCalls: [ServiceCallSpec]
        public let summary: String
    }

    public struct LoadShedCandidate: Equatable, Identifiable, Sendable {
        public var id: String { entityId }
        public let entityId: String
        public let name: String
        public let domain: String
        public let estimatedWatts: Double
        public let extraHoursGained: Double
        public let shutoffCall: ServiceCallSpec
    }

    public struct StormSurvivalStatus: Equatable, Sendable {
        public let gridOutageDetected: Bool
        public let modeArmed: Bool
        public let batterySocPct: Double?
        public let storedKwh: Double?
        public let currentLoadWatts: Double?
        public let survivalHours: Double?
        public let loadShedCandidates: [LoadShedCandidate]
        public let totalSheddableWatts: Double
        public let survivalHoursAfterShed: Double?
    }

    public static func defaultDurationMinutes(kind: String) -> Int {
        switch kind {
        case kindNap: return 90
        case kindHosting: return 240
        case kindSickDay: return 360
        case kindFocusCall: return 60
        case kindStormOutage: return 240
        default: return 120
        }
    }

    public static func activeModes(config: AppConfig, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> [ActiveLifeEventMode] {
        config.entities.lifeEventModes.activeModes.filter { $0.untilMs == 0 || $0.untilMs > nowMs }
    }

    public static func expiredModes(config: AppConfig, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> [ActiveLifeEventMode] {
        config.entities.lifeEventModes.activeModes.filter { $0.untilMs > 0 && $0.untilMs <= nowMs }
    }

    public static func mutedAreaIds(config: AppConfig, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Set<String> {
        Set(activeModes(config: config, nowMs: nowMs).filter { $0.muteRoomTts && !$0.areaId.isBlank }.map(\.areaId))
    }

    public static func shouldHidePrivateAreasOnWall(config: AppConfig, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        activeModes(config: config, nowMs: nowMs).contains { $0.kind == kindHosting && $0.hidePrivateAreasOnWall }
    }

    public static func isNapOrQuietModeActive(config: AppConfig, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        activeModes(config: config, nowMs: nowMs).contains { $0.kind == kindNap || $0.kind == kindSickDay }
    }

    public static func buildRestoreCalls(mode: ActiveLifeEventMode) -> [ServiceCallSpec] {
        SceneSnapshotter.buildRestoreCalls(mode.restoreStates)
    }

    public static func buildActivationPlan(
        kind: String,
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        areaId: String = "",
        personName: String = "",
        durationMinutes: Int? = nil,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> ModeActivationPlan {
        let mins = durationMinutes ?? defaultDurationMinutes(kind: kind)
        let areaName = areas.first(where: { $0.id == areaId })?.name ?? ""
        let untilMs: Int64 = mins > 0 ? nowMs + Int64(mins) * 60_000 : 0
        let id = areaId.isBlank ? kind : "\(kind)_\(areaId)"

        var touched: [Entity] = []
        var calls: [ServiceCallSpec] = []
        let roomEnts = entities.values.filter { !areaId.isBlank && areaOf[$0.id] == areaId }

        switch kind {
        case kindNap:
            for l in roomEnts where l.domain == "light" && l.available && l.isOn && l.attrs["entity_id"] == nil {
                touched.append(l)
                calls.append(ServiceCallSpec(domain: "light", service: "turn_off", entityId: l.id))
            }
            for c in roomEnts where c.domain == "cover" && c.available && !EntityResolver.isEvEntity(config: config, entityId: c.id) {
                touched.append(c)
                calls.append(ServiceCallSpec(domain: "cover", service: "close_cover", entityId: c.id))
            }
        case kindHosting:
            let socialAreaIds = Set(areas.filter { a in
                let n = a.name.lowercased()
                return n.contains("living") || n.contains("dining") || n.contains("kitchen") || n.contains("patio") || n.contains("entry")
            }.map(\.id))
            for l in entities.values where l.domain == "light" && l.available && l.attrs["entity_id"] == nil && areaOf[l.id].map({ socialAreaIds.contains($0) }) == true {
                touched.append(l)
                var payload: JSONObject = ["brightness_pct": .int(72)]
                let modes = l.strings("supported_color_modes").map { $0.lowercased() }
                if modes.contains("color_temp") || l.int("min_color_temp_kelvin") != nil {
                    payload["color_temp_kelvin"] = .int(2700)
                }
                calls.append(ServiceCallSpec(domain: "light", service: "turn_on", entityId: l.id, data: payload))
            }
        case kindSickDay:
            for l in roomEnts where l.domain == "light" && l.available && l.isOn && l.attrs["entity_id"] == nil {
                touched.append(l)
                calls.append(ServiceCallSpec(domain: "light", service: "turn_on", entityId: l.id, data: ["brightness_pct": .int(22)]))
            }
            for cl in roomEnts where cl.domain == "climate" && cl.available {
                touched.append(cl)
                calls.append(ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: cl.id, data: ["temperature": .double(22.5)]))
            }
        case kindFocusCall:
            for l in roomEnts where l.domain == "light" && l.available && l.attrs["entity_id"] == nil {
                touched.append(l)
                var payload: JSONObject = ["brightness_pct": .int(90)]
                let modes = l.strings("supported_color_modes").map { $0.lowercased() }
                if modes.contains("color_temp") || l.int("min_color_temp_kelvin") != nil {
                    payload["color_temp_kelvin"] = .int(4200)
                }
                calls.append(ServiceCallSpec(domain: "light", service: "turn_on", entityId: l.id, data: payload))
            }
        case kindStormOutage:
            let storm = evaluateStormSurvival(config: config, entities: entities, nowMs: nowMs)
            for cand in storm.loadShedCandidates {
                if let e = entities[cand.entityId] { touched.append(e) }
                calls.append(cand.shutoffCall)
            }
        default:
            break
        }

        let label: String = switch kind {
        case kindNap: areaName.isBlank ? "Nap Mode" : "Nap · \(areaName)"
        case kindHosting: "Hosting Mode"
        case kindSickDay: areaName.isBlank ? "Rest & Sick Day" : "Rest · \(areaName)"
        case kindFocusCall: areaName.isBlank ? "Focus / On a Call" : "Focus · \(areaName)"
        case kindStormOutage: "Storm Survival"
        default: "House Mode"
        }

        let mode = ActiveLifeEventMode(
            id: id,
            kind: kind,
            label: label,
            areaId: areaId,
            areaName: areaName,
            personName: personName,
            startedAtMs: nowMs,
            untilMs: untilMs,
            muteRoomTts: kind == kindNap || kind == kindSickDay || kind == kindFocusCall,
            hidePrivateAreasOnWall: kind == kindHosting,
            restoreStates: SceneSnapshotter.captureAll(touched)
        )
        return ModeActivationPlan(mode: mode, applyCalls: calls, summary: "\(label) active")
    }

    public static func evaluateStormSurvival(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> StormSurvivalStatus {
        let modeArmed = activeModes(config: config, nowMs: nowMs).contains { $0.kind == kindStormOutage }
        let snap = EnergySnapshot.from(config: config, entities: entities)
        let soc = snap.soc
        let capKwh = config.entities.batteryCapacity.nilIfBlank
            .flatMap { entities[$0] }
            .flatMap { Double($0.state) } ?? 13.5
        let storedKwh = soc.map { capKwh * max(min($0, 100), 0) / 100.0 }
        let loadWatts = snap.loadKw.map { max($0 * 1000.0, 0.0) }
        let gridOutage = entities.values.contains { e in
            let idLow = e.id.lowercased()
            let stLow = e.state.lowercased()
            return (idLow.contains("grid_status") || idLow.contains("off_grid") || idLow.contains("island")) &&
                (stLow == "off" || stLow == "on" && idLow.contains("off_grid") || stLow.contains("island") || stLow.contains("outage"))
        }

        let survivalHours: Double? = if let kwh = storedKwh, let w = loadWatts, w >= 50.0 {
            (kwh * 1000.0) / w
        } else {
            nil
        }

        var cands: [LoadShedCandidate] = []
        for e in entities.values where e.available {
            let low = "\(e.id.lowercased()) \(e.name.lowercased())"
            if e.domain == "climate" && e.state != "off" && !EntityResolver.isEvEntity(config: config, entityId: e.id) {
                let estW = 1600.0
                cands.append(LoadShedCandidate(
                    entityId: e.id,
                    name: e.name,
                    domain: e.domain,
                    estimatedWatts: estW,
                    extraHoursGained: extraHours(storedKwh: storedKwh, loadWatts: loadWatts, shedW: estW),
                    shutoffCall: ServiceCallSpec(domain: "climate", service: "turn_off", entityId: e.id)
                ))
            } else if e.domain == "switch" && e.isOn && (low.contains("ev") || low.contains("charger") || low.contains("pool") || low.contains("heater") || low.contains("dryer")) {
                let estW = (low.contains("ev") || low.contains("charger")) ? 3600.0 : (low.contains("pool") ? 1400.0 : 1200.0)
                cands.append(LoadShedCandidate(
                    entityId: e.id,
                    name: e.name,
                    domain: e.domain,
                    estimatedWatts: estW,
                    extraHoursGained: extraHours(storedKwh: storedKwh, loadWatts: loadWatts, shedW: estW),
                    shutoffCall: ServiceCallSpec(domain: "switch", service: "turn_off", entityId: e.id)
                ))
            }
        }
        cands.sort { $0.estimatedWatts > $1.estimatedWatts }
        let shedWatts = cands.reduce(0.0) { $0 + $1.estimatedWatts }
        let afterHours: Double? = if let kwh = storedKwh, let w = loadWatts {
            (kwh * 1000.0) / max(w - shedWatts, 180.0)
        } else {
            nil
        }

        return StormSurvivalStatus(
            gridOutageDetected: gridOutage,
            modeArmed: modeArmed,
            batterySocPct: soc,
            storedKwh: storedKwh,
            currentLoadWatts: loadWatts,
            survivalHours: survivalHours,
            loadShedCandidates: cands,
            totalSheddableWatts: shedWatts,
            survivalHoursAfterShed: afterHours
        )
    }

    private static func extraHours(storedKwh: Double?, loadWatts: Double?, shedW: Double) -> Double {
        guard let kwh = storedKwh, let w = loadWatts, w >= 100.0 else { return 0 }
        let nowH = (kwh * 1000.0) / w
        let nextH = (kwh * 1000.0) / max(w - shedW, 180.0)
        return max(nextH - nowH, 0)
    }

    public static func formatDurationHours(_ hours: Double) -> String {
        let totalMins = max(Int((hours * 60.0).rounded()), 1)
        let h = totalMins / 60
        let m = totalMins % 60
        return h > 0 ? "\(h)h \(m)m" : "\(m)m"
    }
}

// ============================================================================
// #4 CROSS-DEVICE CHOREOGRAPHY (AUDIO HANDOFF + DOORBELL PIP TRIGGER)
// ============================================================================

public enum ChoreographyEngine {
    public struct AudioHandoffPlan: Equatable, Sendable {
        public let sourceId: String
        public let sourceName: String
        public let targetId: String
        public let targetName: String
        public let mediaTitle: String
        public let calls: [ServiceCallSpec]
    }

    public static func discoverHandoffTargets(entities: [String: Entity], excludeId: String) -> [Entity] {
        entities.values
            .filter { $0.domain == "media_player" && $0.available && $0.id != excludeId }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    public static func buildAudioHandoff(source: Entity, target: Entity) -> AudioHandoffPlan? {
        guard source.id != target.id, target.available else { return nil }
        var calls: [ServiceCallSpec] = []
        let title = source.str("media_title")?.nilIfBlank ?? source.name
        let contentId = source.str("media_content_id")?.nilIfBlank
        let contentType = source.str("media_content_type")?.nilIfBlank ?? "music"
        let hasGroupAttr = source.attrs["group_members"] != nil && target.attrs["group_members"] != nil

        if hasGroupAttr {
            calls.append(ServiceCallSpec(
                domain: "media_player",
                service: "join",
                entityId: source.id,
                data: ["group_members": .array([.string(target.id)])]
            ))
            calls.append(ServiceCallSpec(domain: "media_player", service: "unjoin", entityId: source.id))
        } else if let cid = contentId {
            calls.append(ServiceCallSpec(
                domain: "media_player",
                service: "play_media",
                entityId: target.id,
                data: ["media_content_id": .string(cid), "media_content_type": .string(contentType)]
            ))
            calls.append(ServiceCallSpec(domain: "media_player", service: "media_pause", entityId: source.id))
        } else {
            calls.append(ServiceCallSpec(domain: "media_player", service: "media_play", entityId: target.id))
            calls.append(ServiceCallSpec(domain: "media_player", service: "media_pause", entityId: source.id))
        }
        return AudioHandoffPlan(
            sourceId: source.id,
            sourceName: source.name,
            targetId: target.id,
            targetName: target.name,
            mediaTitle: title,
            calls: calls
        )
    }
}

// ============================================================================
// #6 AUTO-CALM AMBIENT CONTEXT RESOLVER
// ============================================================================

public enum ContextualAmbientResolver {
    public static func resolveMode(
        hour: Int,
        rawCondition: String?,
        isNight: Bool,
        energyAvailable: Bool,
        solarKw: Double?
    ) -> String {
        let low = (rawCondition ?? "").lowercased()
        let badWeather = low.contains("rain") || low.contains("pouring") || low.contains("lightning") || low.contains("hail") || low.contains("snow")
        if badWeather { return "clock" }
        if !isNight && (10...16).contains(hour) && energyAvailable && (solarKw == nil || (solarKw ?? 0) >= 0.3) {
            return "energy"
        }
        return "clock"
    }
}

// ============================================================================
// #8A PHOTO-TO-ROOM MOOD PAINTER ENGINE
// ============================================================================

public enum MoodPainterEngine {
    public struct RgbColor: Equatable, Hashable, Sendable {
        public let r: Int
        public let g: Int
        public let b: Int
        public init(r: Int, g: Int, b: Int) {
            self.r = min(max(r, 0), 255)
            self.g = min(max(g, 0), 255)
            self.b = min(max(b, 0), 255)
        }
    }

    public struct MoodPalette: Equatable, Identifiable, Sendable {
        public let id: String
        public let name: String
        public let tagline: String
        public let primaryRgb: RgbColor
        public let accentRgb: RgbColor
        public let kelvin: Int
        public let brightnessPct: Int
        public let suggestedCoverPct: Int?
    }

    public static let presets: [MoodPalette] = [
        MoodPalette(id: "golden_hour", name: "Golden Hour", tagline: "Warm apricot sun & cozy glow", primaryRgb: RgbColor(r: 255, g: 164, b: 84), accentRgb: RgbColor(r: 245, g: 112, b: 66), kelvin: 2500, brightnessPct: 68, suggestedCoverPct: 45),
        MoodPalette(id: "tokyo_rain", name: "Tokyo Rain", tagline: "Electric cyan & magenta accents", primaryRgb: RgbColor(r: 56, g: 189, b: 248), accentRgb: RgbColor(r: 236, g: 72, b: 153), kelvin: 3400, brightnessPct: 52, suggestedCoverPct: 0),
        MoodPalette(id: "nordic_morning", name: "Nordic Morning", tagline: "Crisp daylight & clean focus", primaryRgb: RgbColor(r: 224, g: 242, b: 254), accentRgb: RgbColor(r: 186, g: 230, b: 253), kelvin: 4800, brightnessPct: 92, suggestedCoverPct: 100),
        MoodPalette(id: "amber_hearth", name: "Amber Hearth", tagline: "Candlelit fireside unwind", primaryRgb: RgbColor(r: 255, g: 140, b: 50), accentRgb: RgbColor(r: 217, g: 78, b: 31), kelvin: 2200, brightnessPct: 38, suggestedCoverPct: 0),
        MoodPalette(id: "ocean_breeze", name: "Ocean Breeze", tagline: "Calm coastal turquoise & mist", primaryRgb: RgbColor(r: 20, g: 184, b: 166), accentRgb: RgbColor(r: 59, g: 130, b: 246), kelvin: 3800, brightnessPct: 64, suggestedCoverPct: 70),
        MoodPalette(id: "cinema_velvet", name: "Cinema Velvet", tagline: "Deep indigo bias glow", primaryRgb: RgbColor(r: 99, g: 102, b: 241), accentRgb: RgbColor(r: 168, g: 85, b: 247), kelvin: 2400, brightnessPct: 22, suggestedCoverPct: 0),
    ]

    public static func extractPaletteFromRgbaBytes(
        _ bytes: [UInt8],
        name: String = "Your Photo"
    ) -> MoodPalette {
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        var count = 0.0
        var bestSat = -1.0
        var bestAccent = RgbColor(r: 245, g: 158, b: 11)
        var i = 0
        let stride = max(4, (bytes.count / (4 * 400)) * 4)
        while i + 3 < bytes.count {
            let r = Int(bytes[i])
            let g = Int(bytes[i + 1])
            let b = Int(bytes[i + 2])
            let maxC = max(r, max(g, b))
            let minC = min(r, min(g, b))
            if maxC > 24 && minC < 240 {
                rSum += Double(r)
                gSum += Double(g)
                bSum += Double(b)
                count += 1
                let sat = maxC > 0 ? Double(maxC - minC) / Double(maxC) : 0
                if sat > bestSat && maxC > 70 {
                    bestSat = sat
                    bestAccent = RgbColor(r: r, g: g, b: b)
                }
            }
            i += stride
        }
        let primary: RgbColor = count > 0
            ? RgbColor(r: Int((rSum / count).rounded()), g: Int((gSum / count).rounded()), b: Int((bSum / count).rounded()))
            : RgbColor(r: 255, g: 180, b: 110)
        let warmth = Double(primary.r - primary.b) / 255.0
        let kelvin = Int(min(max(3200.0 - warmth * 1200.0, 2200.0), 5000.0))
        return MoodPalette(
            id: "photo_\(primary.r)_\(primary.g)_\(primary.b)",
            name: name,
            tagline: "Extracted from your photo",
            primaryRgb: primary,
            accentRgb: bestAccent,
            kelvin: kelvin,
            brightnessPct: 62,
            suggestedCoverPct: nil
        )
    }

    public static func buildRoomPaintCalls(
        palette: MoodPalette,
        lights: [Entity],
        covers: [Entity] = [],
        includeCovers: Bool = false
    ) -> [ServiceCallSpec] {
        var calls: [ServiceCallSpec] = []
        let rgbModes: Set<String> = ["rgb", "rgbw", "rgbww", "hs", "xy"]
        let sortedLights = lights.filter { $0.domain == "light" && $0.available && $0.attrs["entity_id"] == nil }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }

        for (idx, light) in sortedLights.enumerated() {
            let modes = Set(light.strings("supported_color_modes").map { $0.lowercased() })
            var payload: JSONObject = ["brightness_pct": .int(Int64(palette.brightnessPct)), "transition": .int(2)]
            if !modes.isDisjoint(with: rgbModes) {
                let rgb = idx % 2 == 0 ? palette.primaryRgb : palette.accentRgb
                payload["rgb_color"] = .array([.int(Int64(rgb.r)), .int(Int64(rgb.g)), .int(Int64(rgb.b))])
            } else if modes.contains("color_temp") || light.int("min_color_temp_kelvin") != nil {
                let minK = light.int("min_color_temp_kelvin") ?? 2200
                let maxK = light.int("max_color_temp_kelvin") ?? 6500
                payload["color_temp_kelvin"] = .int(Int64(min(max(palette.kelvin, minK), maxK)))
            }
            calls.append(ServiceCallSpec(domain: "light", service: "turn_on", entityId: light.id, data: payload))
        }

        if includeCovers, let pos = palette.suggestedCoverPct {
            for cover in covers where cover.domain == "cover" && cover.available {
                calls.append(ServiceCallSpec(
                    domain: "cover",
                    service: "set_cover_position",
                    entityId: cover.id,
                    data: ["position": .int(Int64(min(max(pos, 0), 100)))]
                ))
            }
        }
        return calls
    }
}

// ============================================================================
// #8B COMPOUND NATURAL CONCIERGE & WHISPER-AWARE NIGHT MODE
// ============================================================================

public enum CompoundConciergeEngine {
    public enum StepKind: Equatable, Sendable {
        case climateOverride(entityId: String, overrideKind: String, durationMinutes: Int)
        case timedPromise(HousePromise)
        case shoppingAdd(todoEntityId: String, itemText: String)
        case timer(label: String, durationSec: Int)
        case moodPaint(areaName: String, palette: MoodPainterEngine.MoodPalette, calls: [ServiceCallSpec])
        case directService(calls: [ServiceCallSpec])
    }

    public struct ConciergeStep: Equatable, Identifiable, Sendable {
        public let id: String
        public let badge: String
        public let title: String
        public let detail: String
        public let kind: StepKind
    }

    public struct CompoundPlan: Equatable, Sendable {
        public let rawQuery: String
        public let steps: [ConciergeStep]
        public let whisperRecommended: Bool
    }

    public static func shouldWhisperNow(
        config: AppConfig,
        entities: [String: Entity],
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> Bool {
        guard config.entities.whisperNightMode else { return false }
        let hour = calendar.component(.hour, from: now)
        let quietClock = hour >= 22 || hour < 7
        let napOrSick = LifeEventModesEngine.isNapOrQuietModeActive(config: config, nowMs: Int64(now.timeIntervalSince1970 * 1000))
        let hasSleepHold = entities.values.contains {
            $0.domain == "input_boolean" && $0.isOn &&
                ($0.id.lowercased().contains("sleep_hold") || $0.id.lowercased().contains("sleep_mode"))
        }
        return quietClock || napOrSick || hasSleepHold
    }

    public static func parse(
        query: String,
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        now: Date = Date()
    ) -> CompoundPlan {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let whisper = shouldWhisperNow(config: config, entities: entities, now: now)
        guard !trimmed.isEmpty else { return CompoundPlan(rawQuery: trimmed, steps: [], whisperRecommended: whisper) }

        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let normalized = trimmed
            .replacingOccurrences(of: " and ", with: "|", options: .caseInsensitive)
            .replacingOccurrences(of: " then ", with: "|", options: .caseInsensitive)
            .replacingOccurrences(of: ",", with: "|")
            .replacingOccurrences(of: ";", with: "|")
        let clauses = normalized.split(separator: "|").map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { $0.count >= 3 }

        var steps: [ConciergeStep] = []
        for (idx, clause) in clauses.enumerated() {
            if let step = parseClause(idx: idx, clause: clause, config: config, entities: entities, areas: areas, areaOf: areaOf, nowMs: nowMs) {
                steps.append(step)
            }
        }
        return CompoundPlan(rawQuery: trimmed, steps: steps, whisperRecommended: whisper)
    }

    private static func parseClause(
        idx: Int,
        clause: String,
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        nowMs: Int64
    ) -> ConciergeStep? {
        let low = clause.lowercased()

        // 1. Shopping list add ("add milk to shopping list")
        if low.hasPrefix("add ") && (low.contains("shopping") || low.contains("grocer") || low.contains("list")) {
            let todoEnt = resolveShoppingTodo(board: config.entities.fridgeBoard, entities: entities)
            if let todo = todoEnt {
                let item = clause
                    .replacingOccurrences(of: #"(?i)^add\s+"#, with: "", options: .regularExpression)
                    .replacingOccurrences(of: #"(?i)\s+(?:to\s+(?:the\s+)?)?(?:shopping|grocer\w*|to-?do|list).*$"#, with: "", options: .regularExpression)
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !item.isEmpty {
                    return ConciergeStep(
                        id: "shop_\(idx)",
                        badge: "SHOPPING",
                        title: "Add \"\(item)\"",
                        detail: "To \(todo.name)",
                        kind: .shoppingAdd(todoEntityId: todo.id, itemText: item)
                    )
                }
            }
        }

        // 2. Timer ("set a 10 min timer" / "timer 15m")
        if low.contains("timer") {
            if let mins = extractMinutes(from: low) {
                return ConciergeStep(
                    id: "timer_\(idx)",
                    badge: "TIMER",
                    title: "Start \(mins)m timer",
                    detail: "Synced household timer",
                    kind: .timer(label: "\(mins)m Timer", durationSec: mins * 60)
                )
            }
        }

        // 3. Climate heat/cool boost ("warm/heat/cool living room for 30 min")
        if low.contains("heat") || low.contains("warm") || low.contains("cool") || low.contains("ac") {
            let matchedArea = areas.first { low.contains($0.name.lowercased()) }
            let climate = entities.values.first { e in
                e.domain == "climate" && e.available && !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                    (matchedArea.map { areaOf[e.id] == $0.id || e.name.lowercased().contains($0.name.lowercased()) } ?? true)
            }
            if let cl = climate {
                let mins = extractMinutes(from: low) ?? 30
                let kind = (low.contains("cool") || low.contains("cold")) ? "cool" : "boost"
                return ConciergeStep(
                    id: "clim_\(idx)",
                    badge: "CLIMATE",
                    title: "\(kind == "cool" ? "Cool" : "Warm") \(cl.name)",
                    detail: "For \(mins) min then auto-restore",
                    kind: .climateOverride(entityId: cl.id, overrideKind: kind, durationMinutes: mins)
                )
            }
        }

        // 4. Mood Paint ("paint living room golden hour")
        if let palette = MoodPainterEngine.presets.first(where: { low.contains($0.name.lowercased()) }) {
            let area = areas.first { low.contains($0.name.lowercased()) }
            let roomLights = entities.values.filter { e in
                e.domain == "light" && e.available && e.attrs["entity_id"] == nil &&
                    (area.map { areaOf[e.id] == $0.id } ?? true)
            }
            let calls = MoodPainterEngine.buildRoomPaintCalls(palette: palette, lights: roomLights)
            if !calls.isEmpty {
                let label = area?.name ?? "Room"
                return ConciergeStep(
                    id: "mood_\(idx)",
                    badge: "MOOD",
                    title: "Paint \(label) · \(palette.name)",
                    detail: "\(calls.count) light\(calls.count == 1 ? "" : "s")",
                    kind: .moodPaint(areaName: label, palette: palette, calls: calls)
                )
            }
        }

        // 5. Delayed Promise ("turn off patio lights in 20 min")
        if low.contains(" in "), let mins = extractMinutes(from: low) {
            let turnOff = low.contains("off") || low.contains("close")
            let targetArea = areas.first { low.contains($0.name.lowercased()) }
            let targetEntity = entities.values.first { e in
                (e.domain == "light" || e.domain == "switch" || e.domain == "cover") && e.available &&
                    (low.contains(e.name.lowercased()) || targetArea.map { areaOf[e.id] == $0.id } == true)
            }
            if let ent = targetEntity {
                let svc = ent.domain == "cover" ? (turnOff ? "close_cover" : "open_cover") : (turnOff ? "turn_off" : "turn_on")
                let promise = HousePromise(
                    id: "pr_\(nowMs)_\(idx)",
                    label: "\(turnOff ? "Turn off" : "Turn on") \(ent.name) in \(mins)m",
                    entityId: ent.id,
                    domain: ent.domain,
                    service: svc,
                    triggerKind: "at_time",
                    triggerAtMs: nowMs + Int64(mins) * 60_000,
                    createdAt: nowMs
                )
                return ConciergeStep(
                    id: "prom_\(idx)",
                    badge: "PROMISE",
                    title: promise.label,
                    detail: "Scheduled automatically",
                    kind: .timedPromise(promise)
                )
            }
        }

        // 6. Direct room lights/covers control ("turn off kitchen lights", "close bedroom blinds")
        let isOff = low.contains("off") || low.contains("close") || low.contains("shut")
        let isOn = low.contains("on") || low.contains("open") || low.contains("dim")
        if isOff || isOn {
            if let area = areas.first(where: { low.contains($0.name.lowercased()) }) {
                if low.contains("blind") || low.contains("cover") || low.contains("curtain") {
                    let covers = entities.values.filter { $0.domain == "cover" && $0.available && areaOf[$0.id] == area.id }
                    if !covers.isEmpty {
                        let svc = isOff ? "close_cover" : "open_cover"
                        return ConciergeStep(
                            id: "dir_\(idx)",
                            badge: "CONTROL",
                            title: "\(isOff ? "Close" : "Open") \(area.name) blinds",
                            detail: "\(covers.count) cover\(covers.count == 1 ? "" : "s")",
                            kind: .directService(calls: covers.map { ServiceCallSpec(domain: "cover", service: svc, entityId: $0.id) })
                        )
                    }
                } else {
                    let lights = entities.values.filter { $0.domain == "light" && $0.available && $0.attrs["entity_id"] == nil && areaOf[$0.id] == area.id }
                    if !lights.isEmpty {
                        let dim = low.contains("dim")
                        let calls = lights.map {
                            ServiceCallSpec(
                                domain: "light",
                                service: (isOff && !dim) ? "turn_off" : "turn_on",
                                entityId: $0.id,
                                data: dim ? ["brightness_pct": .int(25)] : [:]
                            )
                        }
                        return ConciergeStep(
                            id: "dir_\(idx)",
                            badge: "CONTROL",
                            title: "\(dim ? "Dim" : (isOff ? "Turn off" : "Turn on")) \(area.name) lights",
                            detail: "\(lights.count) light\(lights.count == 1 ? "" : "s")",
                            kind: .directService(calls: calls)
                        )
                    }
                }
            }
        }
        return nil
    }

    public static func resolveShoppingTodo(board: FridgeBoardConfig, entities: [String: Entity]) -> Entity? {
        if let id = board.todoEntityId.nilIfBlank, let ent = entities[id], ent.available {
            return ent
        }
        let todos = entities.values.filter { $0.domain == "todo" && $0.available }
        return todos.first(where: {
            let low = "\($0.id.lowercased()) \($0.name.lowercased())"
            return low.contains("shop") || low.contains("grocer") || low.contains("market") || low.contains("kitchen")
        }) ?? todos.first
    }

    private static func extractMinutes(from text: String) -> Int? {
        guard let regex = try? NSRegularExpression(pattern: #"(\d+)\s*(m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\b"#, options: .caseInsensitive) else {
            return nil
        }
        let ns = text as NSString
        guard let match = regex.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              let val = Int(ns.substring(with: match.range(at: 1))) else {
            return nil
        }
        let unit = ns.substring(with: match.range(at: 2)).lowercased()
        return unit.hasPrefix("h") ? val * 60 : val
    }
}

// ============================================================================
// #9 SPATIAL DATA LENSES ENGINE
// ============================================================================

public enum SpatialLens: String, CaseIterable, Identifiable, Sendable {
    case standard
    case thermalMould
    case power
    case presence
    case audio

    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .standard: return "Standard"
        case .thermalMould: return "Thermal & Mould"
        case .power: return "Live Power"
        case .presence: return "Presence"
        case .audio: return "Spatial Audio"
        }
    }

    public var symbol: String {
        switch self {
        case .standard: return "square.grid.2x2"
        case .thermalMould: return "thermometer.medium"
        case .power: return "bolt.fill"
        case .presence: return "figure.walk"
        case .audio: return "hifispeaker.2.fill"
        }
    }
}

public struct AreaLensSnapshot: Equatable, Sendable {
    public let areaId: String
    public let lens: SpatialLens
    public let badgeText: String
    public let subText: String
    public let intensity: Double
    /// 0 = neutral, 1 = cool/info, 2 = warm/amber, 3 = alert/hot, 4 = audio/violet, 5 = active/green
    public let tone: Int
    public let watts: Double
    public let roomSpeakerId: String?
    public let activeSourceSpeakerId: String?
    public let canReceiveAudioHandoff: Bool
}

public enum SpatialLensEngine {
    private static let motionClasses: Set<String> = ["motion", "occupancy", "presence"]
    private static let perimeterClasses: Set<String> = ["door", "window", "opening", "garage_door"]

    public static func evaluateAreas(
        lens: SpatialLens,
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        nowSec: Double = Date().timeIntervalSince1970
    ) -> [String: AreaLensSnapshot] {
        var byArea: [String: [Entity]] = [:]
        for (eid, aid) in areaOf {
            guard let e = entities[eid], e.available else { continue }
            byArea[aid, default: []].append(e)
        }
        let mouldByArea: [String: ClimateIntelligence.RoomMouldRisk] = lens == .thermalMould
            ? Dictionary(uniqueKeysWithValues: ClimateIntelligence.assessRoomMouldRisks(config: config, entities: entities, areas: areas, areaOf: areaOf).map { ($0.areaId, $0) })
            : [:]
        let activePlayer = lens == .audio
            ? entities.values.first(where: { $0.domain == "media_player" && $0.available && $0.state.lowercased() == "playing" })
            : nil
        let activePlayerAreaId = activePlayer.flatMap { areaOf[$0.id] }

        var result: [String: AreaLensSnapshot] = [:]
        for area in areas {
            let ents = byArea[area.id] ?? []
            switch lens {
            case .standard:
                let lights = ents.filter { $0.domain == "light" }
                let onCount = lights.filter(\.isOn).count
                result[area.id] = AreaLensSnapshot(
                    areaId: area.id, lens: lens,
                    badgeText: lights.isEmpty ? "" : "\(onCount)/\(lights.count)",
                    subText: lights.isEmpty ? "Ready" : (onCount == 0 ? "Lights off" : "\(onCount) of \(lights.count) on"),
                    intensity: lights.isEmpty ? 0 : Double(onCount) / Double(lights.count),
                    tone: onCount > 0 ? 2 : 0,
                    watts: 0, roomSpeakerId: nil, activeSourceSpeakerId: nil, canReceiveAudioHandoff: false
                )
            case .thermalMould:
                let mould = mouldByArea[area.id]
                let temp = mould?.tempC ?? ents.first(where: { $0.domain == "climate" })?.double("current_temperature")
                    ?? ents.first(where: { $0.domain == "sensor" && $0.str("device_class")?.lowercased() == "temperature" }).flatMap { Double($0.state) }
                let hum = mould?.humidityPct ?? ents.first(where: { $0.domain == "climate" })?.double("current_humidity")
                    ?? ents.first(where: { $0.domain == "sensor" && $0.str("device_class")?.lowercased() == "humidity" }).flatMap { Double($0.state) }
                let tone: Int = if mould?.severity == .high { 3 }
                    else if mould?.severity == .watch { 2 }
                    else if let t = temp { t >= 27 ? 3 : (t >= 24.5 ? 2 : (t <= 18.5 ? 1 : 5)) }
                    else { 0 }
                let badge: String = {
                    var parts: [String] = []
                    if let t = temp { parts.append("\(Int(t.rounded()))°") }
                    if mould?.severity == .high { parts.append("Mould Risk") }
                    else if let h = hum { parts.append("\(Int(h.rounded()))%") }
                    return parts.isEmpty ? "No sensor" : parts.joined(separator: " · ")
                }()
                let sub: String = if let m = mould, m.severity == .high {
                    "\(Int(m.humidityPct.rounded()))% RH · \(m.reason)"
                } else if let t = temp, let h = hum {
                    "\(t < 18.5 ? "Cool" : (t <= 24.5 ? "Comfortable" : "Warm")) · \(Int(h.rounded()))% RH"
                } else if temp != nil {
                    "Temperature tracked"
                } else {
                    "No climate sensor"
                }
                result[area.id] = AreaLensSnapshot(
                    areaId: area.id, lens: lens, badgeText: badge, subText: sub,
                    intensity: mould?.severity == .high ? 0.95 : (temp.map { min(max(($0 - 15.0) / 16.0, 0.12), 1.0) } ?? 0),
                    tone: tone, watts: 0, roomSpeakerId: nil, activeSourceSpeakerId: nil, canReceiveAudioHandoff: false
                )
            case .power:
                var totalW = 0.0
                var topName: String?
                var topW = 0.0
                for e in ents where e.domain == "sensor" {
                    let dc = e.str("device_class")?.lowercased()
                    let unit = e.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                    guard dc == "power" || unit == "w" || unit == "kw", let raw = Double(e.state) else { continue }
                    let w = unit == "kw" ? raw * 1000.0 : raw
                    guard w > 0.5 else { continue }
                    totalW += w
                    if w > topW { topW = w; topName = e.name }
                }
                let badge = totalW >= 1000 ? String(format: "%.1f kW", totalW / 1000.0) : (totalW >= 5 ? "\(Int(totalW.rounded())) W" : "Idle")
                let sub = topName.map { "Top: \($0) (\(Int(topW.rounded()))W)" } ?? "No metered load"
                let tone = totalW >= 1200 ? 3 : (totalW >= 250 ? 2 : (totalW >= 10 ? 5 : 0))
                result[area.id] = AreaLensSnapshot(
                    areaId: area.id, lens: lens, badgeText: badge, subText: sub,
                    intensity: min(max(totalW / 2000.0, 0), 1), tone: tone,
                    watts: totalW, roomSpeakerId: nil, activeSourceSpeakerId: nil, canReceiveAudioHandoff: false
                )
            case .presence:
                let motion = ents.filter { $0.domain == "binary_sensor" && motionClasses.contains($0.str("device_class")?.lowercased() ?? "") }
                let activeNow = motion.contains(where: \.isOn)
                let recentMin = motion.compactMap { s -> Int? in
                    if s.isOn { return 0 }
                    guard s.lastChanged > 0 else { return nil }
                    let m = max(Int((nowSec - s.lastChanged) / 60.0), 1)
                    return m <= 60 ? m : nil
                }.min()
                let openCount = ents.filter {
                    ($0.domain == "binary_sensor" && perimeterClasses.contains($0.str("device_class")?.lowercased() ?? "") && $0.isOn) ||
                        ($0.domain == "cover" && ($0.state == "open" || $0.state == "opening"))
                }.count
                let unlocked = ents.filter { $0.domain == "lock" && $0.state != "locked" }.count
                let badge = unlocked > 0 ? "\(unlocked) unlocked" : (activeNow ? "Occupied" : (openCount > 0 ? "\(openCount) open" : (recentMin.map { "\($0)m ago" } ?? "Quiet")))
                let sub = activeNow ? "Motion active" : (unlocked > 0 ? "Unlocked door" : (openCount > 0 ? "\(openCount) door/blind open" : (recentMin.map { "Activity \($0)m ago" } ?? "Quiet")))
                let tone = unlocked > 0 ? 3 : (activeNow ? 5 : (openCount > 0 ? 2 : (recentMin != nil ? 1 : 0)))
                result[area.id] = AreaLensSnapshot(
                    areaId: area.id, lens: lens, badgeText: badge, subText: sub,
                    intensity: (activeNow || unlocked > 0) ? 1.0 : (openCount > 0 ? 0.65 : 0.0),
                    tone: tone, watts: 0, roomSpeakerId: nil, activeSourceSpeakerId: nil, canReceiveAudioHandoff: false
                )
            case .audio:
                let players = ents.filter { $0.domain == "media_player" }
                let playingHere = players.first { $0.state.lowercased() == "playing" }
                let speaker = playingHere ?? players.first { ($0.str("device_class")?.lowercased() ?? "") != "tv" } ?? players.first
                let canThrow = playingHere == nil && speaker != nil && activePlayer != nil && speaker?.id != activePlayer?.id && area.id != activePlayerAreaId
                result[area.id] = AreaLensSnapshot(
                    areaId: area.id, lens: lens,
                    badgeText: playingHere != nil ? "Playing" : (canThrow ? "Throw Here" : (speaker != nil ? "Ready" : "No speaker")),
                    subText: playingHere?.str("media_title")?.nilIfBlank ?? (canThrow ? "Tap to hand off audio here" : (speaker?.name ?? "No speaker in room")),
                    intensity: playingHere != nil ? 1.0 : (canThrow ? 0.55 : 0.0),
                    tone: playingHere != nil ? 4 : (canThrow ? 1 : 0),
                    watts: 0,
                    roomSpeakerId: speaker?.id,
                    activeSourceSpeakerId: activePlayer?.id,
                    canReceiveAudioHandoff: canThrow
                )
            }
        }
        return result
    }
}
