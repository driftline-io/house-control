import Foundation

/// Cross-platform pure household features shared with Android `HouseholdDFeatures.kt` and `WasteAndBatteryWatch.kt`:
/// Care Log + double-dose protection, Entity provenance ("Why did this happen?"), Privacy visibility audit
/// ("Who can see me"), Lost Phone ring service lookup, Low-Battery Sensor Watch, and calm Wall Moments.
public enum HouseholdDFeatures {

    // MARK: - Why Did This Happen?

    public struct EntityExplanation: Equatable, Sendable {
        public let entityId: String
        public let entityName: String
        public let summary: String
    }

    public static func explainEntityState(
        entityId: String,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> EntityExplanation {
        let e = entities[entityId]
        let name = e?.name ?? entityId
        let state = e?.state ?? "unknown"
        let whenText: String
        if let lc = e?.lastChanged, lc > 1_000_000_000 {
            let dt = Date(timeIntervalSince1970: lc)
            let fmt = DateFormatter()
            fmt.dateFormat = "HH:mm"
            whenText = " at \(fmt.string(from: dt))"
        } else {
            whenText = ""
        }
        return EntityExplanation(
            entityId: entityId,
            entityName: name,
            summary: "\(name) changed to \(state)\(whenText) (manual or Home Assistant automation)."
        )
    }

    // MARK: - Care Log & Double-Dose Warning

    public struct CareLogEntry: Identifiable, Equatable, Sendable {
        public var id: String { "\(title)|\(timestampMs)" }
        public let title: String
        public let actorName: String
        public let timestampMs: Int64
        public let isDue: Bool
    }

    public struct DoubleDoseWarning: Equatable, Sendable {
        public let itemTitle: String
        public let lastActor: String
        public let minutesAgo: Int
    }

    public static func evaluateDoubleDose(
        baton: HouseholdBaton,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        windowMs: Int64 = 4 * 3_600_000
    ) -> DoubleDoseWarning? {
        let lastMs = baton.doneAtMs
        guard lastMs > 0 else { return nil }
        let elapsed = nowMs - lastMs
        guard elapsed >= 0 && elapsed <= windowMs else { return nil }
        let actor = baton.doneBy.isBlank ? "Someone" : baton.doneBy
        return DoubleDoseWarning(
            itemTitle: baton.title,
            lastActor: actor,
            minutesAgo: max(1, Int(elapsed / 60_000))
        )
    }

    public static func buildCareLog(
        batons: [HouseholdBaton],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [CareLogEntry] {
        batons.map { b in
            CareLogEntry(
                title: b.title,
                actorName: b.doneBy.isBlank ? "Not yet logged" : b.doneBy,
                timestampMs: b.doneAtMs,
                isDue: b.doneAtMs <= 0 || (nowMs - b.doneAtMs) >= 12 * 3_600_000
            )
        }.sorted { $0.timestampMs > $1.timestampMs }
    }

    // MARK: - Who Can See Me Privacy Audit

    public struct PrivacyVisibilitySummary: Equatable, Sendable {
        public let locationSharedWith: [String]
        public let externalMapLookupsOn: Bool
        public let isLocationPaused: Bool
        public let aiGatewayOn: Bool
    }

    public static func buildPrivacySummary(
        config: AppConfig,
        entities: [String: Entity],
        selfPersonId: String?,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        aiGatewayOn: Bool = false
    ) -> PrivacyVisibilitySummary {
        let hidden = Set(config.entities.familyLocator.hiddenPersonIds)
        let visibleNames = entities.values
            .filter { $0.domain == "person" && $0.id != selfPersonId && !hidden.contains($0.id) }
            .map(\.name)
            .sorted { $0.localizedCaseInsensitiveCompare($1) == .orderedAscending }
        let pausedUntil = selfPersonId.flatMap { config.entities.familyLocator.pausedMembers[$0] } ?? 0
        return PrivacyVisibilitySummary(
            locationSharedWith: visibleNames,
            externalMapLookupsOn: config.entities.familyLocator.externalMapLookupsEnabled,
            isLocationPaused: pausedUntil > nowMs,
            aiGatewayOn: aiGatewayOn
        )
    }

    // MARK: - Ring Lost Phone Service Lookup

    public static func findNotifyServiceForPerson(
        personId: String,
        personName: String,
        notifyServices: [String],
        entities: [String: Entity]
    ) -> String? {
        let slug = personId.replacingOccurrences(of: "person.", with: "").lowercased()
        let firstWord = personName.trimmingCharacters(in: .whitespacesAndNewlines)
            .split(separator: " ").first.map(String.init)?.lowercased() ?? slug
        let srcName = (entities[personId]?.str("source") ?? "")
            .replacingOccurrences(of: "device_tracker.", with: "").lowercased()
        let candidates = notifyServices
            .map { $0.replacingOccurrences(of: "notify.", with: "") }
            .filter { $0.hasPrefix("mobile_app_") }

        return candidates.first { !srcName.isEmpty && $0.lowercased().contains(srcName) }
            ?? candidates.first { !slug.isEmpty && $0.lowercased().contains(slug) }
            ?? candidates.first { !firstWord.isEmpty && $0.lowercased().contains(firstWord) }
    }

    // MARK: - Low-Battery Device Watch (excludes solar/inverter whole-home batteries)

    public struct DeviceBatteryWatch: Identifiable, Equatable, Sendable {
        public var id: String { entityId }
        public let entityId: String
        public let name: String
        public let percent: Int
        public let isCritical: Bool
    }

    private static let nonDeviceBatteryTokens = [
        "power", "discharge", "charge_today", "charge today", "capacity",
        "solar", "inverter", "powerwall", "home_battery", "home battery",
        "house_battery", "house battery", "grid", "kwh", "watt",
    ]

    public static func scanLowBatteries(
        entities: [String: Entity],
        lowThreshold: Int = 25,
        criticalThreshold: Int = 10
    ) -> [DeviceBatteryWatch] {
        entities.values.compactMap { e -> DeviceBatteryWatch? in
            guard e.domain == "sensor", e.available else { return nil }
            let idLow = e.id.lowercased()
            let nameLow = e.name.lowercased()
            let dc = (e.str("device_class") ?? "").lowercased()
            guard dc == "battery" || idLow.contains("battery") || nameLow.contains("battery") else { return nil }
            if nonDeviceBatteryTokens.contains(where: { idLow.contains($0) || nameLow.contains($0) }) { return nil }
            guard let raw = Double(e.state) else { return nil }
            let pct = Int(raw.rounded())
            guard pct >= 0 && pct <= 100 && pct <= lowThreshold else { return nil }
            return DeviceBatteryWatch(
                entityId: e.id,
                name: e.name,
                percent: pct,
                isCritical: pct <= criticalThreshold
            )
        }
        .sorted { $0.percent == $1.percent ? $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending : $0.percent < $1.percent }
    }

    // MARK: - Calm Wall Moments

    public struct WallMoment: Identifiable, Equatable, Sendable {
        public let id: String
        public let title: String
        public let subtitle: String
        public let symbol: String
    }

    public static func activeWallMoments(
        config: AppConfig,
        entities: [String: Entity],
        hourOfDay: Int,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [WallMoment] {
        var moments: [WallMoment] = []
        let nowSec = Double(nowMs) / 1000.0

        if let p = entities.values.first(where: {
            $0.domain == "person" && $0.state.caseInsensitiveCompare("home") == .orderedSame &&
                $0.lastChanged > 1_000_000_000 && (nowSec - $0.lastChanged) >= 0 && (nowSec - $0.lastChanged) <= 180
        }) {
            moments.append(WallMoment(id: "welcome_\(p.id)", title: "Welcome home, \(p.name)", subtitle: "Arrived just now", symbol: "house.and.flag.fill"))
        }

        if let ev = config.entities.resolvedEvs().first(where: { cfg in
            guard !cfg.location.isBlank, let loc = entities[cfg.location] else { return false }
            return loc.state.caseInsensitiveCompare("home") == .orderedSame &&
                loc.lastChanged > 1_000_000_000 && (nowSec - loc.lastChanged) >= 0 && (nowSec - loc.lastChanged) <= 180
        }) {
            let label = ev.name.isBlank ? "Your EV" : ev.name
            moments.append(WallMoment(id: "ev_home_\(ev.prefix.isBlank ? label : ev.prefix)", title: "\(label) is home", subtitle: "Rolled into the driveway", symbol: "car.fill"))
        }

        if hourOfDay >= 21 || hourOfDay < 5 {
            let locks = entities.values.filter { $0.domain == "lock" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) }
            let allLocked = !locks.isEmpty && locks.allSatisfy { $0.available && $0.state == "locked" }
            let anyLightOn = entities.values.contains { $0.domain == "light" && $0.isOn }
            if allLocked && !anyLightOn {
                moments.append(WallMoment(id: "goodnight_dark", title: "House is settled for the night", subtitle: "All locks locked · lights off", symbol: "moon.stars.fill"))
            }
        }
        return moments
    }
}
