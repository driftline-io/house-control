import Foundation

/// Pure, unit-testable household coordination & safety engine (100% parity with Android `HouseholdLivingEngine.kt`):
///  - #2 Pass the Baton (auto-resetting household micro-states + ADHD nudge snooze)
///  - #3 Pre-Flight Leaving Check & Split-Arrival Choreography
///  - #4 Pet Thermal & Alone-at-Home Safety Guardian
///  - #7 Kids' Visual Morning & Bedtime Launchpad
public enum HouseholdLivingEngine {

    // MARK: - #2 Pass the Baton

    public struct BatonStatus: Equatable, Identifiable, Sendable {
        public var id: String { baton.id }
        public var baton: HouseholdBaton
        public var isDone: Bool
        public var isOverdue: Bool
        public var subtitle: String
        public var autoAlert: String?

        public init(baton: HouseholdBaton, isDone: Bool, isOverdue: Bool, subtitle: String, autoAlert: String? = nil) {
            self.baton = baton
            self.isDone = isDone
            self.isOverdue = isOverdue
            self.subtitle = subtitle
            self.autoAlert = autoAlert
        }
    }

    public static func starterBatons() -> [HouseholdBaton] {
        [
            HouseholdBaton(id: "baton_pet_feed", title: "Feed Pets", icon: "paw", kind: "pet_feed", resetSchedule: "twice_daily", resetHour: 5, secondResetHour: 16, nudgeAfterHour: 19),
            HouseholdBaton(id: "baton_dishwasher", title: "Dishwasher", icon: "dishwasher", kind: "dishwasher", resetSchedule: "manual", statusNote: "Dirty"),
            HouseholdBaton(id: "baton_meds", title: "Daily Meds", icon: "pill", kind: "meds", resetSchedule: "daily", resetHour: 4, nudgeAfterHour: 9),
            HouseholdBaton(id: "baton_bins", title: "Take Bins Out", icon: "delete-outline", kind: "bins", resetSchedule: "weekly", resetHour: 7, weekday: 3, nudgeAfterHour: 19),
            HouseholdBaton(id: "baton_plants", title: "Water Plants", icon: "flower-outline", kind: "plants", resetSchedule: "weekly", resetHour: 7, weekday: 7),
        ]
    }

    public static func currentCycleStartMs(
        _ baton: HouseholdBaton,
        nowMs: Int64,
        timeZone: TimeZone = .current
    ) -> Int64 {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let now = Date(timeIntervalSince1970: Double(nowMs) / 1000.0)
        let h1 = min(max(baton.resetHour, 0), 23)
        let dayStart = cal.startOfDay(for: now)

        switch baton.resetSchedule.lowercased() {
        case "manual":
            return 0
        case "daily":
            guard let todayReset = cal.date(byAdding: .hour, value: h1, to: dayStart) else { return 0 }
            let chosen = now >= todayReset ? todayReset : (cal.date(byAdding: .day, value: -1, to: todayReset) ?? todayReset)
            return Int64(chosen.timeIntervalSince1970 * 1000.0)
        case "twice_daily":
            let h2 = min(max(baton.secondResetHour, 0), 23)
            let lo = min(h1, h2)
            let hi = max(h1, h2)
            guard let tLo = cal.date(byAdding: .hour, value: lo, to: dayStart),
                  let tHi = cal.date(byAdding: .hour, value: hi, to: dayStart) else { return 0 }
            let chosen: Date
            if now >= tHi {
                chosen = tHi
            } else if now >= tLo {
                chosen = tLo
            } else {
                chosen = cal.date(byAdding: .day, value: -1, to: tHi) ?? tHi
            }
            return Int64(chosen.timeIntervalSince1970 * 1000.0)
        case "weekly":
            // Convert ISO weekday (1=Mon..7=Sun) to Foundation weekday (1=Sun..7=Sat)
            let iso = min(max(baton.weekday, 1), 7)
            let targetFoundationDow = iso == 7 ? 1 : (iso + 1)
            var d = dayStart
            for _ in 0..<7 {
                if cal.component(.weekday, from: d) == targetFoundationDow { break }
                d = cal.date(byAdding: .day, value: -1, to: d) ?? d
            }
            var reset = cal.date(byAdding: .hour, value: h1, to: d) ?? d
            if now < reset {
                reset = cal.date(byAdding: .day, value: -7, to: reset) ?? reset
            }
            return Int64(reset.timeIntervalSince1970 * 1000.0)
        default:
            return 0
        }
    }

    public static func evaluateBatons(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        timeZone: TimeZone = .current,
        haBrainState: HouseControlProtocol.StateSnapshot? = nil
    ) -> [BatonStatus] {
        let bc = config.entities.batons
        guard !bc.batons.isEmpty else { return [] }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let now = Date(timeIntervalSince1970: Double(nowMs) / 1000.0)
        let nowHour = cal.component(.hour, from: now)
        let foundationDow = cal.component(.weekday, from: now)
        let isoDow = foundationDow == 1 ? 7 : (foundationDow - 1)
        let snoozed = bc.nudgesSnoozedUntilMs > nowMs

        return bc.batons.map { rawBaton in
            let (mergedDoneAtMs, mergedDoneBy) = HouseControlProtocol.mergeBatonState(
                batonId: rawBaton.id,
                localDoneAtMs: rawBaton.doneAtMs,
                localDoneBy: rawBaton.doneBy,
                snapshot: haBrainState
            )
            var b = rawBaton
            b.doneAtMs = mergedDoneAtMs
            b.doneBy = mergedDoneBy
            let cycleStart = currentCycleStartMs(b, nowMs: nowMs, timeZone: timeZone)
            let sensor: Entity? = {
                if !b.autoSensorEntityId.isBlank { return entities[b.autoSensorEntityId] }
                if b.kind == "dishwasher", !config.entities.dishwasherStatus.isBlank {
                    return entities[config.entities.dishwasherStatus]
                }
                return nil
            }()

            var autoAlert: String? = nil
            var sensorDone = false
            if b.kind == "dishwasher", let sensor, sensor.available {
                let st = sensor.state.lowercased()
                let lcMs = Int64(sensor.lastChanged * 1000.0)
                if ["finished", "complete", "completed", "done", "end"].contains(st) && lcMs > b.doneAtMs {
                    autoAlert = "Clean — ready to unload"
                }
            } else if let sensor, sensor.available, !b.autoTriggerState.isBlank {
                let lcMs = Int64(sensor.lastChanged * 1000.0)
                if sensor.state.caseInsensitiveCompare(b.autoTriggerState) == .orderedSame && (cycleStart == 0 || lcMs >= cycleStart) {
                    sensorDone = true
                }
            }

            let manualDone: Bool = b.resetSchedule == "manual"
                ? (b.doneAtMs > 0 && autoAlert == nil)
                : (b.doneAtMs >= cycleStart && b.doneAtMs > 0)
            let isDone = (manualDone || sensorDone) && autoAlert == nil
            let isOverdue = !isDone && !snoozed && (
                autoAlert != nil || (
                    b.nudgeAfterHour >= 1 && b.nudgeAfterHour <= 23 && nowHour >= b.nudgeAfterHour &&
                        (b.resetSchedule != "weekly" || b.weekday == isoDow)
                )
            )

            let subtitle: String
            if let autoAlert {
                subtitle = autoAlert
            } else if isDone {
                let whenHm = b.doneAtMs > 0 ? ClimateIntelligence.formatClockHm(epochMs: b.doneAtMs, timeZone: timeZone) : "Today"
                let who = (sensorDone && !manualDone) ? "Sensor" : (b.doneBy.isBlank ? "Done" : b.doneBy)
                subtitle = "\(who) · \(whenHm)"
            } else if b.resetSchedule == "twice_daily" {
                subtitle = nowHour >= b.secondResetHour ? "Evening pending" : "Morning pending"
            } else if !b.statusNote.isBlank {
                subtitle = b.statusNote
            } else {
                subtitle = "Tap when done"
            }

            return BatonStatus(baton: b, isDone: isDone, isOverdue: isOverdue, subtitle: subtitle, autoAlert: autoAlert)
        }
    }

    public static func toggleBaton(
        _ baton: HouseholdBaton,
        currentlyDone: Bool,
        actorName: String,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> HouseholdBaton {
        var copy = baton
        if currentlyDone {
            copy.doneAtMs = 0
            copy.doneBy = ""
        } else {
            copy.doneAtMs = nowMs
            copy.doneBy = actorName.isBlank ? "Home" : actorName
        }
        return copy
    }

    // MARK: - #3 Pre-Flight Leaving Check & Split-Arrival

    public struct PreFlightItem: Equatable, Identifiable, Sendable {
        public var id: String
        public var severity: String
        public var icon: String
        public var title: String
        public var detail: String
        public var fixLabel: String?
        public var fixCalls: [ServiceCallSpec]

        public init(id: String, severity: String, icon: String, title: String, detail: String, fixLabel: String? = nil, fixCalls: [ServiceCallSpec] = []) {
            self.id = id
            self.severity = severity
            self.icon = icon
            self.title = title
            self.detail = detail
            self.fixLabel = fixLabel
            self.fixCalls = fixCalls
        }
    }

    public struct PreFlightReport: Equatable, Sendable {
        public var items: [PreFlightItem]
        public var allFixCalls: [ServiceCallSpec]
        public var affectedEntities: [Entity]
        public var headline: String
        public var allClear: Bool { items.isEmpty }
    }

    private static let interiorHints = [
        "cupboard", "wardrobe", "closet", "pantry", "cabinet", "drawer", "fridge", "freezer",
        "washer", "dryer", "dishwasher", "oven", "microwave", "safe", "mailbox", "shower", "toilet",
    ]
    private static let exteriorHints = [
        "front", "back", "rear", "side", "patio", "balcony", "deck", "veranda", "alfresco",
        "sliding", "bifold", "entry", "entrance", "garage", "courtyard", "garden", "pool",
        "outdoor", "outside", "exterior", "porch", "window", "skylight",
    ]

    private static func isExteriorContact(_ e: Entity) -> Bool {
        guard e.domain == "binary_sensor", let dc = e.str("device_class")?.lowercased(),
              ["door", "window", "opening"].contains(dc) else { return false }
        let hay = "\(e.slug) \(e.name)".lowercased()
        if interiorHints.contains(where: { hay.contains($0) }) { return false }
        if dc == "window" { return true }
        return exteriorHints.contains(where: { hay.contains($0) })
    }

    public static func evaluatePreFlightCheck(
        config: AppConfig,
        entities: [String: Entity],
        rainSoon: Bool = false,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> PreFlightReport {
        let da = config.entities.departureArrival
        var items: [PreFlightItem] = []
        var allFixCalls: [ServiceCallSpec] = []
        var affectedIds: [String] = []
        var seen = Set<String>()
        func track(_ id: String) { if seen.insert(id).inserted { affectedIds.append(id) } }

        let unlocked = entities.values.filter { $0.domain == "lock" && $0.available && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.state != "locked" }
        if !unlocked.isEmpty {
            let calls = unlocked.map { ServiceCallSpec(domain: "lock", service: "lock", entityId: $0.id) }
            unlocked.forEach { track($0.id) }
            allFixCalls += calls
            items.append(PreFlightItem(
                id: "pf_locks", severity: "warn", icon: "lock.open.fill",
                title: "\(unlocked.count) \(unlocked.count == 1 ? "lock" : "locks") unlocked",
                detail: unlocked.map(\.name).joined(separator: ", "),
                fixLabel: "Lock", fixCalls: calls
            ))
        }

        if da.checkOpenDoors {
            let garages = entities.values.filter { e in
                e.domain == "cover" && e.available && !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                    (["garage", "gate"].contains(e.str("device_class")?.lowercased() ?? "") || e.id.lowercased().contains("garage")) &&
                    ["open", "opening"].contains(e.state.lowercased())
            }
            if !garages.isEmpty {
                let calls = garages.map { ServiceCallSpec(domain: "cover", service: "close_cover", entityId: $0.id) }
                garages.forEach { track($0.id) }
                allFixCalls += calls
                items.append(PreFlightItem(
                    id: "pf_garage", severity: "warn", icon: "door.garage.open",
                    title: "\(garages[0].name) is open",
                    detail: garages.count > 1 ? "+\(garages.count - 1) more entry covers open" : "Close before leaving",
                    fixLabel: "Close", fixCalls: calls
                ))
            }
            let openContacts = entities.values.filter { isExteriorContact($0) && $0.isOn }
            if !openContacts.isEmpty {
                items.append(PreFlightItem(
                    id: "pf_contacts", severity: "warn", icon: "door.left.hand.open",
                    title: "\(openContacts.count) exterior \(openContacts.count == 1 ? "door/window" : "doors/windows") open",
                    detail: openContacts.prefix(3).map(\.name).joined(separator: ", ")
                ))
            }
        }

        if da.checkSafetyPlugs {
            let hotPlugs = HousingModesEngine.evaluateSafetyPlugs(config: config, entities: entities, nowMs: nowMs, assumeAway: true)
            if !hotPlugs.isEmpty {
                let calls = hotPlugs.map(\.shutoffCall)
                hotPlugs.forEach { track($0.rule.entityId) }
                allFixCalls += calls
                items.append(PreFlightItem(
                    id: "pf_plugs", severity: "warn", icon: "powerplug.fill",
                    title: "\(hotPlugs.count) heat/safety \(hotPlugs.count == 1 ? "plug" : "plugs") still on",
                    detail: hotPlugs.map(\.displayName).joined(separator: ", "),
                    fixLabel: "Turn Off", fixCalls: calls
                ))
            }
        }

        let petSafeSkip = config.entities.petGuardian.enabled &&
            (config.entities.petGuardian.manualArmed || config.entities.petGuardian.autoArmWhenAway)
        let guestSkip = config.entities.guestStay.enabled && config.entities.guestStay.suppressAwayAutomations &&
            (config.entities.guestStay.checkoutAtMs == 0 || config.entities.guestStay.checkoutAtMs > nowMs)

        if da.checkActiveClimate && !petSafeSkip && !guestSkip {
            let running = ClimateIntelligence.homeClimates(config: config, entities: entities).filter { $0.state != "off" }
            if !running.isEmpty {
                let calls = running.map { ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: $0.id, data: ["hvac_mode": .string("off")]) }
                running.forEach { track($0.id) }
                allFixCalls += calls
                items.append(PreFlightItem(
                    id: "pf_climate", severity: "info", icon: "snowflake",
                    title: "\(running.count) climate \(running.count == 1 ? "zone" : "zones") running",
                    detail: running.prefix(3).map(\.name).joined(separator: ", "),
                    fixLabel: "All Off", fixCalls: calls
                ))
            }
        }

        let litLights = entities.values.filter { $0.domain == "light" && $0.available && $0.isOn && $0.attrs["entity_id"] == nil }
        if !litLights.isEmpty && !guestSkip {
            let calls = litLights.map { ServiceCallSpec(domain: "light", service: "turn_off", entityId: $0.id) }
            litLights.forEach { track($0.id) }
            allFixCalls += calls
            items.append(PreFlightItem(
                id: "pf_lights", severity: "info", icon: "lightbulb.fill",
                title: "\(litLights.count) \(litLights.count == 1 ? "light" : "lights") still on",
                detail: litLights.prefix(3).map(\.name).joined(separator: ", "),
                fixLabel: "Lights Off", fixCalls: calls
            ))
        }

        if da.checkRainForecast && rainSoon {
            items.append(PreFlightItem(
                id: "pf_rain", severity: "info", icon: "cloud.rain.fill",
                title: "Rain expected soon",
                detail: "Grab an umbrella or rain jacket before heading out."
            ))
        }

        if da.checkEvRange {
            for ev in EntityResolver.activeVehicles(config: config, entities: entities) where EntityResolver.isEvAtHome(ev, entities: entities) {
                if let rngStr = ev.range.nilIfBlank.flatMap({ entities[$0]?.state }), let rng = Double(rngStr), rng < Double(da.minEvRangeKm) {
                    items.append(PreFlightItem(
                        id: "pf_ev:\(ev.name)", severity: "info", icon: "bolt.car.fill",
                        title: "\(ev.name.isBlank ? "EV" : ev.name) range is \(Int(rng.rounded())) km",
                        detail: "Below your \(da.minEvRangeKm) km pre-flight threshold."
                    ))
                }
            }
        }

        let affected = affectedIds.compactMap { entities[$0] }
        let headline = items.isEmpty ? "All clear — ready to leave"
            : allFixCalls.isEmpty ? "\(items.count) travel \(items.count == 1 ? "note" : "notes")"
            : "\(items.count) \(items.count == 1 ? "item" : "items") to check before leaving"
        return PreFlightReport(items: items, allFixCalls: allFixCalls, affectedEntities: affected, headline: headline)
    }

    public struct ArrivalPlan: Equatable, Sendable {
        public var label: String
        public var isQuietLateArrival: Bool
        public var calls: [ServiceCallSpec]
    }

    public static func isHourInWrapWindow(_ hour: Int, startHour: Int, endHour: Int) -> Bool {
        let h = ((hour % 24) + 24) % 24
        let s = min(max(startHour, 0), 23)
        let e = min(max(endHour, 0), 23)
        return s < e ? (h >= s && h < e) : (h >= s || h < e)
    }

    public static func buildArrivalChoreography(
        config: AppConfig,
        entities: [String: Entity],
        isFirstHome: Bool,
        hourOfDay: Int
    ) -> ArrivalPlan {
        let da = config.entities.departureArrival
        let quietMode = isHourInWrapWindow(hourOfDay, startHour: da.lateArrivalStartHour, endHour: da.lateArrivalEndHour) || !isFirstHome
        let explicit = (quietMode ? da.pathwayLightIds : da.welcomeLightIds).filter { entities[$0]?.available == true }
        let chosen: [String]
        if !explicit.isEmpty {
            chosen = explicit
        } else {
            let hints = quietMode ? ["hall", "entry", "foyer", "porch", "corridor", "stair", "path"] : ["entry", "hall", "living", "kitchen", "porch"]
            chosen = entities.values
                .filter { e in
                    e.domain == "light" && e.available && e.attrs["entity_id"] == nil &&
                        hints.contains { e.id.lowercased().contains($0) || e.name.lowercased().contains($0) }
                }
                .prefix(quietMode ? 3 : 4)
                .map(\.id)
        }
        let pct: Int64 = quietMode ? 15 : 65
        let calls = chosen.map { ServiceCallSpec(domain: "light", service: "turn_on", entityId: $0, data: ["brightness_pct": .int(pct)]) }
        return ArrivalPlan(label: quietMode ? "Quiet Late-Arrival Pathway (15%)" : "Welcome Home Lights", isQuietLateArrival: quietMode, calls: calls)
    }

    // MARK: - #4 Pet Thermal & Alone-at-Home Safety Guardian

    public enum PetAlertState: String, Equatable, Sendable {
        case safe
        case tooHot
        case tooCold
        case needsSunsetLight
    }

    public struct PetGuardianStatus: Equatable, Sendable {
        public var armed: Bool
        public var everyoneAway: Bool
        public var petNames: String
        public var indoorTempC: Double?
        public var alertState: PetAlertState
        public var headline: String
        public var detail: String
        public var recoveryLabel: String?
        public var recoveryCalls: [ServiceCallSpec]
        public var sunsetLightCall: ServiceCallSpec?
        public var cameraEntityId: String?
    }

    public static func evaluatePetGuardian(
        config: AppConfig,
        entities: [String: Entity],
        areaOf: [String: String]
    ) -> PetGuardianStatus? {
        let pg = config.entities.petGuardian
        guard pg.enabled else { return nil }
        let people = EntityResolver.people(entities: entities)
        let everyoneAway = !people.isEmpty && people.allSatisfy { $0.state.caseInsensitiveCompare("home") != .orderedSame }
        let armed = pg.manualArmed || (pg.autoArmWhenAway && everyoneAway)

        let indoorClimates = ClimateIntelligence.homeClimates(config: config, entities: entities)
        let areaTemps: [Double] = pg.petAreaId.isBlank ? [] : entities.values.compactMap { e in
            guard e.available, areaOf[e.id] == pg.petAreaId else { return nil }
            if e.domain == "climate" { return e.double("current_temperature") }
            if e.domain == "sensor", e.str("device_class") == "temperature" { return Double(e.state) }
            return nil
        }
        let temps: [Double] = {
            if !areaTemps.isEmpty { return areaTemps }
            let fromClimates = indoorClimates.compactMap { $0.double("current_temperature") }.filter { $0 >= 0 && $0 <= 50 }
            if !fromClimates.isEmpty { return fromClimates }
            let excluded = ["outdoor", "outside", "exterior", "weather", "battery", "cpu", "pool"]
            return entities.values.compactMap { e -> Double? in
                guard e.available, e.domain == "sensor", e.str("device_class") == "temperature" else { return nil }
                let low = (e.id + " " + e.name).lowercased()
                guard !excluded.contains(where: { low.contains($0) }) else { return nil }
                guard let v = Double(e.state), v >= 0 && v <= 50 else { return nil }
                return v
            }
        }()
        let maxTemp = temps.max()
        let minTemp = temps.min()
        let shownTemp = maxTemp ?? minTemp

        let petNames = pg.petNames.isBlank ? "Pets" : pg.petNames
        let cameraId = pg.petCameraId.nilIfBlank.flatMap { entities[$0]?.available == true ? $0 : nil }
            ?? entities.values.first { e in
                e.domain == "camera" && e.available &&
                    ["pet", "living", "indoor", "lounge", "kitchen"].contains { e.id.lowercased().contains($0) || e.name.lowercased().contains($0) }
            }?.id

        let sun = entities["sun.sun"]
        let sunDown = (sun?.state.lowercased() == "below_horizon") || ((sun?.double("elevation") ?? 5.0) < -1.0)
        let sunsetLight = pg.sunsetLightEntityId.nilIfBlank.flatMap { entities[$0] }
        let sunsetCall: ServiceCallSpec? = (armed && sunDown && sunsetLight?.available == true && sunsetLight?.isOn == false)
            ? ServiceCallSpec(domain: sunsetLight!.domain, service: "turn_on", entityId: sunsetLight!.id)
            : nil

        if armed, let maxTemp, maxTemp >= pg.maxSafeTempC {
            let calls = indoorClimates.filter { ClimateIntelligence.supportsMode($0, mode: "cool") }.flatMap { c in
                ClimateIntelligence.buildApplyCalls(entityId: c.id, targetMode: "cool", targetTemp: pg.recoveryCoolTargetC, currentState: c.state, currentTemp: c.double("temperature"))
            }
            return PetGuardianStatus(
                armed: true, everyoneAway: everyoneAway, petNames: petNames, indoorTempC: maxTemp,
                alertState: .tooHot,
                headline: "\(petNames) alert · \(String(format: "%.1f", maxTemp))° indoors!",
                detail: "Above \(Int(pg.maxSafeTempC.rounded()))° safe limit while home is unattended.",
                recoveryLabel: calls.isEmpty ? nil : "Cool to \(Int(pg.recoveryCoolTargetC.rounded()))°",
                recoveryCalls: calls, sunsetLightCall: sunsetCall, cameraEntityId: cameraId
            )
        }
        if armed, let minTemp, minTemp <= pg.minSafeTempC {
            let calls = indoorClimates.filter { ClimateIntelligence.supportsMode($0, mode: "heat") }.flatMap { c in
                ClimateIntelligence.buildApplyCalls(entityId: c.id, targetMode: "heat", targetTemp: pg.recoveryHeatTargetC, currentState: c.state, currentTemp: c.double("temperature"))
            }
            return PetGuardianStatus(
                armed: true, everyoneAway: everyoneAway, petNames: petNames, indoorTempC: minTemp,
                alertState: .tooCold,
                headline: "\(petNames) alert · \(String(format: "%.1f", minTemp))° indoors!",
                detail: "Below \(Int(pg.minSafeTempC.rounded()))° safe limit while home is unattended.",
                recoveryLabel: calls.isEmpty ? nil : "Heat to \(Int(pg.recoveryHeatTargetC.rounded()))°",
                recoveryCalls: calls, sunsetLightCall: sunsetCall, cameraEntityId: cameraId
            )
        }
        if let sunsetCall, let sunsetLight {
            let tStr = shownTemp.map { String(format: "%.1f° safe · ", $0) } ?? ""
            return PetGuardianStatus(
                armed: true, everyoneAway: everyoneAway, petNames: petNames, indoorTempC: shownTemp,
                alertState: .needsSunsetLight,
                headline: "Sun down · \(petNames) home alone",
                detail: "\(tStr)Turn on \(sunsetLight.name) so they aren't in the dark.",
                recoveryLabel: "Lamp On", recoveryCalls: [sunsetCall], sunsetLightCall: sunsetCall, cameraEntityId: cameraId
            )
        }
        return PetGuardianStatus(
            armed: armed, everyoneAway: everyoneAway, petNames: petNames, indoorTempC: shownTemp,
            alertState: .safe,
            headline: armed ? "\(petNames) safe · \(shownTemp.map { String(format: "%.1f°", $0) } ?? "monitoring")" : "Pet Guardian standby",
            detail: armed ? "Safe band \(Int(pg.minSafeTempC.rounded()))°–\(Int(pg.maxSafeTempC.rounded()))° · active while away." : "Auto-arms when everyone leaves home.",
            recoveryLabel: nil, recoveryCalls: [], sunsetLightCall: nil, cameraEntityId: cameraId
        )
    }

    // MARK: - #7 Kids' Visual Morning & Bedtime Launchpad

    public struct KidStepStatus: Equatable, Identifiable, Sendable {
        public var id: String { step.id }
        public var step: KidRoutineStep
        public var isDone: Bool
        public var autoTicked: Bool
    }

    public struct KidRoutineStatus: Equatable, Identifiable, Sendable {
        public var id: String { routine.id }
        public var routine: KidRoutine
        public var steps: [KidStepStatus]
        public var doneCount: Int
        public var totalCount: Int
        public var minutesToTarget: Int
        public var isActiveWindow: Bool
        public var allDone: Bool
        public var weatherHint: String?
        public var todayIso: String

        public var progress: Double { totalCount == 0 ? 0 : Double(doneCount) / Double(totalCount) }
    }

    public static func starterKidMorningRoutine() -> KidRoutine {
        KidRoutine(
            id: "kid_morning", name: "Morning Launch", kind: "morning",
            windowStartHhMm: "06:30", targetTimeHhMm: "08:15", weekdays: [1, 2, 3, 4, 5],
            steps: [
                KidRoutineStep(id: "ks_dress", title: "Get dressed", icon: "tshirt.fill"),
                KidRoutineStep(id: "ks_teeth", title: "Brush teeth", icon: "sparkles"),
                KidRoutineStep(id: "ks_bag", title: "Pack school bag", icon: "backpack.fill"),
                KidRoutineStep(id: "ks_lights", title: "Bedroom light off", icon: "lightbulb.slash"),
            ],
            rewardTitle: "Ready on time!"
        )
    }

    public static func starterKidBedtimeRoutine() -> KidRoutine {
        KidRoutine(
            id: "kid_bedtime", name: "Bedtime Wind-Down", kind: "bedtime",
            windowStartHhMm: "19:00", targetTimeHhMm: "20:30", weekdays: [1, 2, 3, 4, 5, 6, 7],
            steps: [
                KidRoutineStep(id: "kb_pjs", title: "Pyjamas on", icon: "moon.stars.fill"),
                KidRoutineStep(id: "kb_teeth", title: "Brush teeth", icon: "sparkles"),
                KidRoutineStep(id: "kb_tidy", title: "Tidy floor", icon: "checkmark.circle"),
                KidRoutineStep(id: "kb_read", title: "Reading time", icon: "book.fill"),
            ],
            rewardTitle: "Bedtime star!"
        )
    }

    private static func parseHhMmMinutes(_ raw: String, fallback: Int) -> Int {
        let parts = raw.trimmingCharacters(in: .whitespacesAndNewlines).split(separator: ":")
        guard parts.count == 2, let h = Int(parts[0]), let m = Int(parts[1]) else { return fallback }
        return min(max(h, 0), 23) * 60 + min(max(m, 0), 59)
    }

    public static func evaluateKidRoutines(
        _ routines: [KidRoutine],
        entities: [String: Entity],
        rainSoon: Bool = false,
        outsideTempC: Double? = nil,
        currentUserId: String? = nil,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        timeZone: TimeZone = .current
    ) -> [KidRoutineStatus] {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let d = Date(timeIntervalSince1970: Double(nowMs) / 1000.0)
        let c = cal.dateComponents([.year, .month, .day, .hour, .minute, .weekday], from: d)
        let todayIso = String(format: "%04d-%02d-%02d", c.year ?? 2026, c.month ?? 1, c.day ?? 1)
        let nowMin = (c.hour ?? 8) * 60 + (c.minute ?? 0)
        let fDow = c.weekday ?? 2
        let isoDow = fDow == 1 ? 7 : (fDow - 1)

        return routines.filter(\.enabled).compactMap { r in
            if !r.assignedUserIds.isEmpty, let uid = currentUserId, !uid.isBlank, !r.assignedUserIds.contains(uid) {
                return nil
            }
            let startMin = parseHhMmMinutes(r.windowStartHhMm, fallback: 7 * 60)
            let targetMin = parseHhMmMinutes(r.targetTimeHhMm, fallback: 8 * 60 + 15)
            let endMin = min(targetMin + 30, 24 * 60 - 1)
            let inDay = r.weekdays.isEmpty || r.weekdays.contains(isoDow)
            let inWindow = inDay && nowMin >= startMin && nowMin <= endMin

            let stepStatuses = r.steps.map { step in
                let autoHit = !step.autoEntityId.isBlank && entities[step.autoEntityId].map { e in
                    e.available && e.state.caseInsensitiveCompare(step.autoTargetState) == .orderedSame
                } == true
                let manualDone = step.doneDateIso == todayIso
                return KidStepStatus(step: step, isDone: manualDone || autoHit, autoTicked: autoHit && !manualDone)
            }
            let doneCount = stepStatuses.filter(\.isDone).count
            let weatherHint: String? = {
                guard r.kind == "morning" else { return nil }
                if rainSoon { return "Pack a rain jacket" }
                if let out = outsideTempC, out <= 16.0 { return "Grab a warm jumper (\(Int(out.rounded()))°)" }
                if let out = outsideTempC, out >= 29.0 { return "Pack a hat & water (\(Int(out.rounded()))°)" }
                return nil
            }()

            return KidRoutineStatus(
                routine: r, steps: stepStatuses, doneCount: doneCount, totalCount: stepStatuses.count,
                minutesToTarget: max(0, targetMin - nowMin), isActiveWindow: inWindow,
                allDone: !stepStatuses.isEmpty && doneCount == stepStatuses.count,
                weatherHint: weatherHint, todayIso: todayIso
            )
        }
    }

    public static func toggleKidStep(_ routine: KidRoutine, stepId: String, todayIso: String) -> KidRoutine {
        var copy = routine
        copy.steps = routine.steps.map { s in
            guard s.id == stepId else { return s }
            var sc = s
            sc.doneDateIso = s.doneDateIso == todayIso ? "" : todayIso
            return sc
        }
        let allDoneNow = !copy.steps.isEmpty && copy.steps.allSatisfy { $0.doneDateIso == todayIso }
        if allDoneNow && routine.lastCompletedDateIso != todayIso {
            copy.streakDays += 1
            copy.lastCompletedDateIso = todayIso
        }
        return copy
    }
}
