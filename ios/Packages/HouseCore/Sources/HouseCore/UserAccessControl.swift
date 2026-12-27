import Foundation

/// Household role derived from tamper-proof Home Assistant Labels (`adult` / `parent` / `child` / `kid`).
public enum PersonRole: String, Codable, Equatable, Hashable, Sendable {
    case adult = "ADULT"
    case child = "CHILD"
    case unspecified = "UNSPECIFIED"
}

/// Admin-managed per-user access policy synced via Home Assistant Lovelace storage.
/// 100% JSON parity with Android `UserAccessPolicy` in `AppConfig.kt`.
public struct UserAccessPolicy: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var userId: String
    public var displayName: String
    public var enabled: Bool
    public var allowedTabs: [String]
    public var allowedAreaIds: [String]
    public var allowedEntitiesByArea: [String: [String]]
    public var uiMode: String
    public var hideExactGps: Bool
    public var expiresAtMs: Int64

    public var id: String { userId.isEmpty ? displayName : userId }

    public init(
        userId: String = "",
        displayName: String = "",
        enabled: Bool = true,
        allowedTabs: [String] = [],
        allowedAreaIds: [String] = [],
        allowedEntitiesByArea: [String: [String]] = [:],
        uiMode: String = "",
        hideExactGps: Bool = false,
        expiresAtMs: Int64 = 0
    ) {
        self.userId = userId
        self.displayName = displayName
        self.enabled = enabled
        self.allowedTabs = allowedTabs
        self.allowedAreaIds = allowedAreaIds
        self.allowedEntitiesByArea = allowedEntitiesByArea
        self.uiMode = uiMode
        self.hideExactGps = hideExactGps
        self.expiresAtMs = expiresAtMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        userId = try c.decodeIfPresent(String.self, forKey: .userId) ?? ""
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName) ?? ""
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        allowedTabs = try c.decodeIfPresent([String].self, forKey: .allowedTabs) ?? []
        allowedAreaIds = try c.decodeIfPresent([String].self, forKey: .allowedAreaIds) ?? []
        allowedEntitiesByArea = try c.decodeIfPresent([String: [String]].self, forKey: .allowedEntitiesByArea) ?? [:]
        uiMode = try c.decodeIfPresent(String.self, forKey: .uiMode) ?? ""
        hideExactGps = try c.decodeIfPresent(Bool.self, forKey: .hideExactGps) ?? false
        expiresAtMs = try c.decodeIfPresent(Int64.self, forKey: .expiresAtMs) ?? 0
    }
}

/// Pure per-user access control engine (100% parity with Android `UserAccessControl.kt`).
/// Home Assistant admins always retain unrestricted access so an admin can never lock themselves out.
public enum UserAccessControl {
    public static let unassignedAreaKey = "_unassigned"

    public static let adultLabels: Set<String> = ["adult", "adults", "parent", "parents"]
    public static let childLabels: Set<String> = ["child", "children", "kid", "kids"]

    public static let restrictedControllableDomains: Set<String> = [
        "light", "switch", "climate", "cover", "fan", "media_player",
        "lock", "camera", "alarm_control_panel", "vacuum", "scene", "script",
        "button", "number", "select", "input_boolean",
        "automation", "valve", "siren", "humidifier", "water_heater",
        "remote", "lawn_mower", "group", "notify", "timer", "counter", "todo",
        "input_select", "input_number", "input_button", "input_text", "input_datetime",
    ]

    public static let sharedHouseholdDomains: Set<String> = [
        "person", "zone", "calendar", "weather", "sun",
    ]

    public static let expiredGuestAreaKey = "__expired_guest_pass__"

    public static func resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Bool,
        policies: [UserAccessPolicy],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> UserAccessPolicy? {
        if isAdmin { return nil }
        let uid = (userId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let uname = (userName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if uid.isEmpty && uname.isEmpty { return nil }
        let matched = policies.first { $0.enabled && !uid.isEmpty && $0.userId.caseInsensitiveCompare(uid) == .orderedSame }
            ?? policies.first { $0.enabled && $0.userId.isEmpty && !uname.isEmpty && $0.displayName.caseInsensitiveCompare(uname) == .orderedSame }
        guard var policy = matched else { return nil }
        if policy.expiresAtMs > 0 && nowMs >= policy.expiresAtMs {
            policy.allowedTabs = []
            policy.allowedAreaIds = [expiredGuestAreaKey]
            policy.allowedEntitiesByArea = [expiredGuestAreaKey: []]
            return policy
        }
        return hasAnyRestriction(policy) ? policy : nil
    }

    public static func isExpiredPolicy(
        _ policy: UserAccessPolicy?,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> Bool {
        guard let policy else { return false }
        return (policy.expiresAtMs > 0 && nowMs >= policy.expiresAtMs) || policy.allowedAreaIds.contains(expiredGuestAreaKey)
    }

    public static func hasAnyRestriction(_ policy: UserAccessPolicy) -> Bool {
        !policy.allowedTabs.isEmpty
            || !policy.allowedAreaIds.isEmpty
            || policy.allowedEntitiesByArea.values.contains { !$0.isEmpty }
            || !policy.uiMode.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || policy.hideExactGps
            || policy.expiresAtMs > 0
    }

    public static func effectiveUiMode(deviceMode: String, policy: UserAccessPolicy?) -> String {
        let polMode = policy?.uiMode.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let raw = polMode.isEmpty ? deviceMode.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() : polMode
        switch raw {
        case AppConfig.uiModeSimple, AppConfig.uiModeSenior: return raw
        default: return AppConfig.uiModeStandard
        }
    }

    public static func shouldHideExactGps(policy: UserAccessPolicy?) -> Bool {
        policy?.hideExactGps == true
    }

    public static func isTabNameAllowed(_ tabName: String, policy: UserAccessPolicy?) -> Bool {
        guard let policy, !policy.allowedTabs.isEmpty else { return true }
        let wanted = tabName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return policy.allowedTabs.contains { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == wanted }
    }

    public static func isAreaAllowed(_ areaId: String, policy: UserAccessPolicy?) -> Bool {
        guard let policy, !policy.allowedAreaIds.isEmpty else { return true }
        return policy.allowedAreaIds.contains(areaId)
    }

    public static func filterAreas(_ areas: [Area], policy: UserAccessPolicy?) -> [Area] {
        guard let policy, !policy.allowedAreaIds.isEmpty else { return areas }
        let allowed = Set(policy.allowedAreaIds)
        return areas.filter { allowed.contains($0.id) }
    }

    public static func personLinkedTrackers(in entities: [String: Entity]) -> Set<String> {
        var out: Set<String> = []
        for e in entities.values where e.domain == "person" {
            if let src = e.str("source"), !src.isBlank {
                out.insert(src)
            }
            if let list = e.attrs["device_trackers"]?.arrayValue {
                for el in list {
                    if let s = el.stringValue, !s.isBlank {
                        out.insert(s)
                    }
                }
            }
        }
        return out
    }

    public static func isEntityAllowed(
        _ entity: Entity,
        areaOf: [String: String],
        policy: UserAccessPolicy?,
        personTrackerIds: Set<String> = []
    ) -> Bool {
        guard let policy else { return true }
        let hasAreaRules = !policy.allowedAreaIds.isEmpty
        let hasEntityRules = policy.allowedEntitiesByArea.values.contains { !$0.isEmpty }
        let hasTabRules = !policy.allowedTabs.isEmpty
        if !hasAreaRules && !hasEntityRules && !hasTabRules { return true }

        let tabsLow = Set(policy.allowedTabs.map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() })
        let securityTabAllowed = !hasTabRules || tabsLow.contains("security") || tabsLow.contains("cameras")
        let energyTabAllowed = !hasTabRules || tabsLow.contains("energy") || tabsLow.contains("vehicles") || tabsLow.contains("cars") || tabsLow.contains("overview")
        let anyControlTab = !hasTabRules || tabsLow.contains(where: {
            ["overview", "areas", "lights", "climate", "covers", "media", "devices", "appliances", "security", "energy", "vehicles", "cars", "network"].contains($0)
        })

        if let areaId = areaOf[entity.id] {
            if hasAreaRules && !policy.allowedAreaIds.contains(areaId) { return false }
            let allowInArea = policy.allowedEntitiesByArea[areaId] ?? []
            if !allowInArea.isEmpty {
                return allowInArea.contains(entity.id)
            }
            if ["lock", "alarm_control_panel", "siren", "camera"].contains(entity.domain) && !securityTabAllowed {
                return false
            }
            if !anyControlTab && restrictedControllableDomains.contains(entity.domain) {
                return false
            }
            return true
        }

        // Unassigned entities (areaId == nil): deny-by-default whenever any restriction is active
        let unassignedAllow = policy.allowedEntitiesByArea[unassignedAreaKey] ?? []
        if unassignedAllow.contains(entity.id) { return true }
        if sharedHouseholdDomains.contains(entity.domain) { return true }
        if entity.id.hasPrefix("sensor.house_console_") && entity.id.hasSuffix("_location") { return true }
        if entity.domain == "device_tracker" {
            return personTrackerIds.contains(entity.id)
        }
        if restrictedControllableDomains.contains(entity.domain) {
            if !hasAreaRules && !hasEntityRules && anyControlTab {
                if ["lock", "alarm_control_panel", "siren", "camera"].contains(entity.domain) {
                    return securityTabAllowed
                }
                return isDomainAllowedByTabs(entity.domain, tabsLow: tabsLow)
            }
            return false
        }
        if entity.domain == "sensor" {
            let idLow = entity.id.lowercased()
            let dc = entity.str("device_class")?.lowercased() ?? ""
            if !energyTabAllowed && (["power", "energy", "current", "voltage", "monetary"].contains(dc) ||
                idLow.contains("solar") || idLow.contains("battery_power") || idLow.contains("grid_") || idLow.contains("tariff")) {
                return false
            }
            if idLow.contains("pin") || idLow.contains("password") || idLow.contains("code") {
                return false
            }
            return true
        }
        return false
    }

    private static func isDomainAllowedByTabs(_ domain: String, tabsLow: Set<String>) -> Bool {
        if tabsLow.contains("overview") || tabsLow.contains("areas") { return true }
        switch domain {
        case "light": return tabsLow.contains("lights")
        case "climate", "humidifier": return tabsLow.contains("climate")
        case "cover", "fan": return tabsLow.contains("covers") || tabsLow.contains("climate")
        case "media_player", "remote": return tabsLow.contains("media")
        case "switch", "vacuum", "water_heater": return tabsLow.contains("devices") || tabsLow.contains("appliances")
        case "lock", "camera", "alarm_control_panel", "siren": return tabsLow.contains("security") || tabsLow.contains("cameras")
        default: return false
        }
    }

    public static func filterEntities(
        _ entities: [String: Entity],
        areaOf: [String: String],
        policy: UserAccessPolicy?
    ) -> [String: Entity] {
        guard let policy else { return entities }
        let hasAreaRules = !policy.allowedAreaIds.isEmpty
        let hasEntityRules = policy.allowedEntitiesByArea.values.contains { !$0.isEmpty }
        let hasTabRules = !policy.allowedTabs.isEmpty
        if !hasAreaRules && !hasEntityRules && !hasTabRules { return entities }
        let trackers = personLinkedTrackers(in: entities)
        return entities.filter { isEntityAllowed($0.value, areaOf: areaOf, policy: policy, personTrackerIds: trackers) }
    }

    public static func resolvePersonRole(
        personId: String?,
        labelsOf: [String: Set<String>],
        entities: [String: Entity] = [:]
    ) -> PersonRole {
        guard let personId, !personId.isBlank else { return .unspecified }
        let trackerId = entities[personId]?.str("source")?.nilIfBlank
        var tokens: Set<String> = []
        if let own = labelsOf[personId] {
            for l in own { tokens.insert(l.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()) }
        }
        if let trackerId, let tLabels = labelsOf[trackerId] {
            for l in tLabels { tokens.insert(l.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()) }
        }
        if tokens.contains(where: { childLabels.contains($0) }) { return .child }
        if tokens.contains(where: { adultLabels.contains($0) }) { return .adult }
        return .unspecified
    }

    public static func canPauseLocation(
        isAdmin: Bool,
        personRole: PersonRole,
        hasActiveRestriction: Bool = false,
        isGuest: Bool = false
    ) -> Bool {
        if isGuest || hasActiveRestriction || personRole == .child { return false }
        return true
    }

    public static func isForcedKidMode(_ personRole: PersonRole) -> Bool {
        personRole == .child
    }

    public static func summarize(_ policy: UserAccessPolicy?) -> String {
        guard let policy, policy.enabled, hasAnyRestriction(policy) else { return "Full access" }
        var parts: [String] = []
        if !policy.allowedTabs.isEmpty {
            let n = policy.allowedTabs.count
            parts.append("\(n) \(n == 1 ? "tab" : "tabs")")
        } else {
            parts.append("All tabs")
        }
        if !policy.allowedAreaIds.isEmpty {
            let n = policy.allowedAreaIds.count
            parts.append("\(n) \(n == 1 ? "area" : "areas")")
        } else {
            parts.append("All areas")
        }
        let devCount = policy.allowedEntitiesByArea.values.reduce(0) { $0 + $1.count }
        if devCount > 0 {
            parts.append("\(devCount) \(devCount == 1 ? "device" : "devices")")
        }
        return parts.joined(separator: " · ")
    }
}
