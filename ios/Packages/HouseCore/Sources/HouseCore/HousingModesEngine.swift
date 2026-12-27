import Foundation

/// Pure, unit-testable multi-housing & living-modes engine (100% parity with Android `HousingModesEngine.kt`):
///  - #6 Multi-Home & Passive Care-Home Peace-of-Mind monitoring (zero cameras)
///  - #8 Renter & Apartment Smart-Plug Safety Guard, Live `¢/hr` Cost Badges, and Virtual Thermostats
///  - #9 Guest & Short-Stay Welcome Pack (Wi-Fi QR payload + Stay Climate Guardrails & Auto-Expiry)
///  - #10 Share-House & Granny-Flat Laundry Queue + Sub-Meter Cost Split
public enum HousingModesEngine {

    // MARK: - #6 Passive Care-Home Peace of Mind

    public enum CareHomeLevel: String, Equatable, Sendable {
        case normal
        case quietCheck
        case offline
    }

    public struct CareHomeGlance: Equatable, Identifiable, Sendable {
        public var id: String { profileId }
        public var profileId: String
        public var homeName: String
        public var level: CareHomeLevel
        public var headline: String
        public var detail: String
        public var indoorTempC: Double?
        public var lastActivityMs: Int64
        public var checkedAtMs: Int64
    }

    public static func evaluateCareHomeSnapshot(
        profile: HomeProfile,
        states: [Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        timeZone: TimeZone = .current
    ) -> CareHomeGlance {
        let homeTitle = profile.name.isBlank ? "Care Home" : profile.name
        guard !states.isEmpty else {
            return CareHomeGlance(
                profileId: profile.id, homeName: homeTitle, level: .offline,
                headline: "\(homeTitle) · unreachable",
                detail: "Couldn't reach Home Assistant snapshot.",
                indoorTempC: nil, lastActivityMs: 0, checkedAtMs: nowMs
            )
        }
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let now = Date(timeIntervalSince1970: Double(nowMs) / 1000.0)
        let todayStartMs = Int64(cal.startOfDay(for: now).timeIntervalSince1970 * 1000.0)
        let nowHour = cal.component(.hour, from: now)

        let keywords = profile.careActivityKeywords.isEmpty
            ? ["kitchen", "kettle", "fridge", "living", "hall", "motion", "door"]
            : profile.careActivityKeywords.map { $0.lowercased() }
        let activityDomains: Set<String> = ["binary_sensor", "light", "switch", "media_player", "climate"]

        let relevant = states.filter { e in
            guard e.available, activityDomains.contains(e.domain), e.lastChanged > 1_000_000_000.0 else { return false }
            let hay = "\(e.slug) \(e.name)".lowercased()
            return keywords.contains { hay.contains($0) }
        }
        let latest = relevant.max { $0.lastChanged < $1.lastChanged }
        let lastMs = latest.map { Int64($0.lastChanged * 1000.0) } ?? 0

        let byId = Dictionary(uniqueKeysWithValues: states.map { ($0.id, $0) })
        let indoorTemp: Double? = {
            if !profile.careTempEntityId.isBlank, let e = byId[profile.careTempEntityId] {
                return e.double("current_temperature") ?? Double(e.state)
            }
            if let ct = states.first(where: { $0.domain == "climate" && $0.available && $0.double("current_temperature") != nil })?.double("current_temperature") {
                return ct
            }
            return states.first(where: { e in
                e.domain == "sensor" && e.available && e.str("device_class") == "temperature" &&
                    !e.id.lowercased().contains("outdoor") && !e.id.lowercased().contains("outside") &&
                    (Double(e.state).map { $0 >= 5 && $0 <= 45 } ?? false)
            }).flatMap { Double($0.state) }
        }()

        let tempTag = indoorTemp.map { "\(Int($0.rounded()))°" }
        let activeToday = lastMs >= todayStartMs
        let hoursSince = lastMs > 0 ? Double(nowMs - lastMs) / 3_600_000.0 : 999.0
        let expectedBy = min(max(profile.careExpectedByHour, 5), 22)
        let quietAlert = (!activeToday && nowHour >= expectedBy) || (nowHour >= 9 && nowHour <= 21 && hoursSince >= 10.0)
        let actClock = lastMs > 0 ? ClimateIntelligence.formatClockHm(epochMs: lastMs, timeZone: timeZone) : nil

        if quietAlert {
            let parts = [
                latest.map { "Last seen: \($0.name) at \(actClock ?? "earlier")" } ?? "No morning activity detected yet",
                tempTag,
            ].compactMap { $0 }
            return CareHomeGlance(
                profileId: profile.id, homeName: homeTitle, level: .quietCheck,
                headline: "\(homeTitle) · Quiet morning",
                detail: parts.joined(separator: " · "),
                indoorTempC: indoorTemp, lastActivityMs: lastMs, checkedAtMs: nowMs
            )
        }
        let actDesc = (latest != nil && actClock != nil) ? "\(latest!.name) \(actClock!)" : "All normal"
        let headParts = [homeTitle, actDesc, tempTag].compactMap { $0 }
        return CareHomeGlance(
            profileId: profile.id, homeName: homeTitle, level: .normal,
            headline: headParts.joined(separator: " · "),
            detail: "Passive routine check normal (no cameras used).",
            indoorTempC: indoorTemp, lastActivityMs: lastMs, checkedAtMs: nowMs
        )
    }

    // MARK: - #8 Renter & Apartment: Safety Plugs, Live ¢/hr, Virtual Thermostats

    public struct SafetyPlugAlert: Equatable, Identifiable, Sendable {
        public var id: String { rule.entityId }
        public var rule: SafetyPlugRule
        public var displayName: String
        public var watts: Double?
        public var minutesOn: Int64
        public var reason: String
        public var shouldAutoShutoff: Bool
        public var shutoffCall: ServiceCallSpec
    }

    public struct RunningPlugCost: Equatable, Identifiable, Sendable {
        public var id: String { entityId }
        public var entityId: String
        public var name: String
        public var watts: Double
        public var costPerHour: Double
        public var rateLabel: String
    }

    public struct VirtualThermostatState: Equatable, Identifiable, Sendable {
        public var id: String { config.id }
        public var config: VirtualThermostatConfig
        public var currentTempC: Double?
        public var switchOn: Bool
        public var isActive: Bool
        public var desiredSwitchOn: Bool?
        public var pendingCall: ServiceCallSpec?
        public var statusText: String
    }

    private static func readPlugPowerW(_ plugId: String, entities: [String: Entity]) -> Double? {
        let baseSlug = plugId.split(separator: ".", maxSplits: 1).last.map(String.init)?.lowercased() ?? plugId.lowercased()
        let candidates = ["sensor.\(baseSlug)_power", "sensor.\(baseSlug)_current_consumption", "sensor.\(baseSlug)_wattage"]
        for cid in candidates {
            guard let s = entities[cid], s.available, let raw = Double(s.state) else { continue }
            let unit = s.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
            return unit == "kw" ? raw * 1000.0 : raw
        }
        return entities[plugId]?.double("current_power_w")
    }

    public static func evaluateSafetyPlugs(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        assumeAway: Bool = false
    ) -> [SafetyPlugAlert] {
        let rules = config.entities.renter.safetyPlugs
        guard !rules.isEmpty else { return [] }
        let people = EntityResolver.people(entities: entities)
        let everyoneAway = assumeAway || (!people.isEmpty && people.allSatisfy { $0.state.caseInsensitiveCompare("home") != .orderedSame })

        return rules.compactMap { rule in
            guard let e = entities[rule.entityId], e.available, e.isOn else { return nil }
            let watts = readPlugPowerW(rule.entityId, entities: entities)
            if let watts, watts < rule.powerThresholdW { return nil }

            let minsOn: Int64 = e.lastChanged > 1_000_000_000.0
                ? max(0, (nowMs - Int64(e.lastChanged * 1000.0)) / 60_000)
                : 0
            let awayHit = rule.shutoffWhenAway && everyoneAway
            let timeHit = rule.maxMinutesOn > 0 && minsOn >= Int64(rule.maxMinutesOn)
            guard awayHit || timeHit else { return nil }

            let name = rule.label.isBlank ? e.name : rule.label
            let wStr = watts.map { " (\(Int($0.rounded())) W)" } ?? ""
            let reason = awayHit ? "Left on while away\(wStr)" : "On for \(minsOn)m (limit \(rule.maxMinutesOn)m)\(wStr)"
            return SafetyPlugAlert(
                rule: rule, displayName: name, watts: watts, minutesOn: minsOn,
                reason: reason, shouldAutoShutoff: rule.autoShutoff,
                shutoffCall: ServiceCallSpec(domain: e.domain, service: "turn_off", entityId: e.id)
            )
        }
    }

    public static func computeRunningPlugCosts(
        config: AppConfig,
        entities: [String: Entity],
        hourOfDay: Int
    ) -> [RunningPlugCost] {
        guard config.entities.renter.showPlugCosts else { return [] }
        let tariff = config.entities.tariff
        let period = TariffCalculator.currentPeriod(tariff, hourOfDay: hourOfDay)
        var out: [RunningPlugCost] = []
        for e in entities.values where e.domain == "switch" && e.available && e.isOn {
            guard let w = readPlugPowerW(e.id, entities: entities), w >= 40.0 else { continue }
            let cph = TariffCalculator.costPerHour(watts: w, ratePerKwh: period.ratePerKwh)
            out.append(RunningPlugCost(
                entityId: e.id, name: e.name, watts: w, costPerHour: cph,
                rateLabel: "\(TariffCalculator.formatCents(cph, symbol: tariff.currencySymbol))/hr"
            ))
        }
        return out.sorted { $0.watts > $1.watts }
    }

    public static func evaluateVirtualThermostats(
        _ thermostats: [VirtualThermostatConfig],
        entities: [String: Entity]
    ) -> [VirtualThermostatState] {
        thermostats.map { vt in
            let sw = entities[vt.switchEntityId]
            let tempE = entities[vt.tempSensorEntityId]
            let curTemp: Double? = (tempE?.available == true) ? (tempE?.double("current_temperature") ?? tempE.flatMap { Double($0.state) }) : nil
            let swOn = sw?.available == true && sw?.isOn == true
            let hyst = min(max(vt.hysteresisC, 0.2), 2.0)

            let desiredOn: Bool?
            if !vt.enabled {
                desiredOn = swOn ? false : nil
            } else if let curTemp {
                if vt.mode.caseInsensitiveCompare("cool") == .orderedSame {
                    if curTemp >= vt.targetTempC + hyst { desiredOn = true }
                    else if curTemp <= vt.targetTempC - hyst { desiredOn = false }
                    else { desiredOn = swOn }
                } else {
                    if curTemp <= vt.targetTempC - hyst { desiredOn = true }
                    else if curTemp >= vt.targetTempC + hyst { desiredOn = false }
                    else { desiredOn = swOn }
                }
            } else {
                desiredOn = nil
            }

            let call: ServiceCallSpec?
            if let desiredOn, let sw, sw.available, desiredOn != swOn {
                call = ServiceCallSpec(domain: sw.domain, service: desiredOn ? "turn_on" : "turn_off", entityId: sw.id)
            } else {
                call = nil
            }

            let statusText: String
            if !vt.enabled {
                statusText = "Off"
            } else if let curTemp {
                if swOn {
                    statusText = vt.mode.caseInsensitiveCompare("cool") == .orderedSame
                        ? String(format: "Cooling to %.1f°", vt.targetTempC)
                        : String(format: "Heating to %.1f°", vt.targetTempC)
                } else {
                    statusText = String(format: "Holding at %.1f°", curTemp)
                }
            } else {
                statusText = "Sensor unavailable"
            }

            return VirtualThermostatState(
                config: vt, currentTempC: curTemp, switchOn: swOn, isActive: vt.enabled,
                desiredSwitchOn: desiredOn, pendingCall: call, statusText: statusText
            )
        }
    }

    // MARK: - #9 Guest & Short-Stay Welcome Pack + Stay Guardrails

    public struct GuestStayGuardrailResult: Equatable, Sendable {
        public var isActive: Bool
        public var isExpired: Bool
        public var remainingText: String?
        public var clampCalls: [ServiceCallSpec]
    }

    private static func escapeWifiQr(_ raw: String) -> String {
        raw.replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: ";", with: "\\;")
            .replacingOccurrences(of: ",", with: "\\,")
            .replacingOccurrences(of: ":", with: "\\:")
    }

    public static func buildWifiQrString(ssid: String, password: String) -> String {
        let s = escapeWifiQr(ssid.trimmingCharacters(in: .whitespacesAndNewlines))
        guard !s.isEmpty else { return "" }
        if password.isBlank { return "WIFI:T:nopass;S:\(s);;" }
        return "WIFI:T:WPA;S:\(s);P:\(escapeWifiQr(password));;"
    }

    public static func starterHouseGuide() -> [HouseGuideItem] {
        [
            HouseGuideItem(id: "guide_switches", title: "Smart Lights & Switches", icon: "lightbulb", body: "Wall switches stay on — tap any room card on this screen to dim or turn lights off."),
            HouseGuideItem(id: "guide_climate", title: "Heating & Cooling", icon: "snowflake", body: "Use the Climate tab for instant room temperature control. Keep exterior doors closed while running."),
            HouseGuideItem(id: "guide_checkout", title: "Check-Out Reminders", icon: "checkmark.circle", body: "Turn off lights & AC, lock the front door, and leave keys on the entry bench."),
        ]
    }

    public static func evaluateGuestStayGuardrails(
        _ guestStay: GuestStayConfig,
        climates: [Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> GuestStayGuardrailResult {
        guard guestStay.enabled else {
            return GuestStayGuardrailResult(isActive: false, isExpired: false, remainingText: nil, clampCalls: [])
        }
        if guestStay.checkoutAtMs > 0 && guestStay.checkoutAtMs <= nowMs {
            return GuestStayGuardrailResult(isActive: false, isExpired: true, remainingText: "Ended", clampCalls: [])
        }
        let rem: String? = guestStay.checkoutAtMs > nowMs ? {
            let hrs = max(1, (guestStay.checkoutAtMs - nowMs) / 3_600_000)
            return hrs >= 24 ? "\(hrs / 24)d \(hrs % 24)h left" : "\(hrs)h left"
        }() : nil

        let lo = min(guestStay.climateMinC, guestStay.climateMaxC)
        let hi = max(guestStay.climateMinC, guestStay.climateMaxC)
        let calls: [ServiceCallSpec] = climates.compactMap { c in
            guard c.available, c.state != "off", let target = c.double("temperature") else { return nil }
            let clamped = min(max(target, lo), hi)
            guard abs(clamped - target) >= 0.4 else { return nil }
            return ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: c.id, data: ["temperature": .double(clamped)])
        }
        return GuestStayGuardrailResult(isActive: true, isExpired: false, remainingText: rem, clampCalls: calls)
    }

    // MARK: - #10 Share-House Laundry Queue & Sub-Meter Split

    public struct SharedApplianceSlot: Equatable, Identifiable, Sendable {
        public var id: String { entityId }
        public var entityId: String
        public var name: String
        public var stateLabel: String
        public var isRunning: Bool
        public var isFinishedWaiting: Bool
        public var claimedBy: String
        public var nextInQueue: String
        public var canPoliteNudge: Bool
    }

    public struct SubMeterUsage: Equatable, Identifiable, Sendable {
        public var id: String { group.id }
        public var group: SubMeterGroup
        public var liveWatts: Double
        public var dailyKwh: Double
        public var liveCostPerHour: Double
        public var dailyCost: Double
        public var currencySymbol: String
    }

    public static func evaluateSharedAppliances(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        haBrainState: HouseControlProtocol.StateSnapshot? = nil
    ) -> [SharedApplianceSlot] {
        let ec = config.entities
        guard ec.sharedLiving.enabled else { return [] }
        var claims = Dictionary(uniqueKeysWithValues: ec.sharedLiving.applianceClaims.map { ($0.entityId, $0) })
        for (eid, var claim) in claims {
            let (by, atMs) = HouseControlProtocol.mergeApplianceClaimState(
                entityId: eid,
                localClaimedBy: claim.claimedBy,
                localClaimedAtMs: claim.claimedAtMs,
                snapshot: haBrainState
            )
            if by != claim.claimedBy || atMs != claim.claimedAtMs {
                claim.claimedBy = by
                claim.claimedAtMs = atMs
                claims[eid] = claim
            }
        }
        if let brainClaims = haBrainState?.applianceClaims {
            for (eid, entry) in brainClaims where claims[eid] == nil && entry.claimedAtMs > 0 {
                claims[eid] = ApplianceClaim(
                    entityId: eid,
                    applianceName: entry.applianceName,
                    claimedBy: entry.claimedBy,
                    claimedAtMs: entry.claimedAtMs
                )
            }
        }

        var candidates: [(String, String)] = []
        if !ec.washerStatus.isBlank, entities[ec.washerStatus] != nil { candidates.append((ec.washerStatus, "Washer")) }
        if !ec.dryerStatus.isBlank, entities[ec.dryerStatus] != nil { candidates.append((ec.dryerStatus, "Dryer")) }
        if !ec.dishwasherStatus.isBlank, entities[ec.dishwasherStatus] != nil { candidates.append((ec.dishwasherStatus, "Dishwasher")) }
        for c in ec.sharedLiving.applianceClaims where !candidates.contains(where: { $0.0 == c.entityId }) {
            if let e = entities[c.entityId] {
                candidates.append((c.entityId, c.applianceName.isBlank ? e.name : c.applianceName))
            }
        }

        let runningSet: Set<String> = ["running", "run", "on", "washing", "drying", "spin", "rinse", "active"]
        let finishedSet: Set<String> = ["finished", "complete", "completed", "done", "end"]

        return candidates.compactMap { (eid, fallbackName) in
            guard let e = entities[eid] else { return nil }
            let st = e.state.lowercased()
            let running = runningSet.contains(st)
            let finished = finishedSet.contains(st)
            let finishAgeMin: Int64 = (finished && e.lastChanged > 1_000_000_000.0)
                ? max(0, (nowMs - Int64(e.lastChanged * 1000.0)) / 60_000)
                : 0
            let claim = claims[eid]
            let canNudge = finished && finishAgeMin >= 30 && !(claim?.claimedBy.isBlank ?? true) &&
                (nowMs - (claim?.nudgedAtMs ?? 0)) >= 30 * 60_000

            let stateLabel = running ? "Running" : finished ? (finishAgeMin > 0 ? "Done \(finishAgeMin)m ago" : "Done") : "Free"
            return SharedApplianceSlot(
                entityId: eid, name: fallbackName, stateLabel: stateLabel,
                isRunning: running, isFinishedWaiting: finished,
                claimedBy: claim?.claimedBy ?? "", nextInQueue: claim?.nextInQueue ?? "",
                canPoliteNudge: canNudge
            )
        }
    }

    public static func computeSubMeterSplits(
        config: AppConfig,
        entities: [String: Entity],
        hourOfDay: Int
    ) -> [SubMeterUsage] {
        let groups = config.entities.sharedLiving.subMeters
        guard !groups.isEmpty else { return [] }
        let tariff = config.entities.tariff
        let period = TariffCalculator.currentPeriod(tariff, hourOfDay: hourOfDay)
        let avgRate = TariffCalculator.effectiveAvgRate(tariff)

        return groups.map { grp in
            var liveW = 0.0
            var dailyKwh = 0.0
            for id in grp.entityIds {
                guard let e = entities[id], e.available, let v = Double(e.state) else { continue }
                let unit = e.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
                let dc = e.str("device_class")?.lowercased() ?? ""
                if dc == "energy" || unit == "kwh" { dailyKwh += max(0, v) }
                else if unit == "wh" { dailyKwh += max(0, v / 1000.0) }
                else if dc == "power" || unit == "w" { liveW += max(0, v) }
                else if unit == "kw" { liveW += max(0, v * 1000.0) }
            }
            return SubMeterUsage(
                group: grp, liveWatts: liveW, dailyKwh: dailyKwh,
                liveCostPerHour: TariffCalculator.costPerHour(watts: liveW, ratePerKwh: period.ratePerKwh),
                dailyCost: dailyKwh * avgRate, currencySymbol: tariff.currencySymbol
            )
        }
    }
}
