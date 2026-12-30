import Foundation

/// Canonical 8-Space navigation & sub-view RBAC migration shared with Android `:core-ha`
/// and `shared-contracts/fixtures/core_contracts.json`.
public enum SpaceMigration {
    public static let spaceHome = "Overview"
    public static let spaceRooms = "Areas"
    public static let spaceFamily = "Family"
    public static let spaceSecurity = "Security"
    public static let spaceWeather = "Weather"
    public static let spaceEnergy = "Energy"
    public static let spaceCars = "Cars"
    public static let spaceManage = "Devices"

    public static let canonicalSpaces: [String] = [
        spaceHome,
        spaceRooms,
        spaceFamily,
        spaceSecurity,
        spaceWeather,
        spaceEnergy,
        spaceCars,
        spaceManage,
    ]

    public static let subviewOverview = "overview"
    public static let subviewRooms = "rooms"
    public static let subviewLights = "lights"
    public static let subviewCovers = "covers"
    public static let subviewFamily = "family"
    public static let subviewCalendar = "calendar"
    public static let subviewSecurity = "security"
    public static let subviewHomeToday = "home_today"
    public static let subviewNetwork = "network"
    public static let subviewClimate = "climate"
    public static let subviewWeather = "weather"
    public static let subviewEnergy = "energy"
    public static let subviewCars = "cars"
    public static let subviewDevices = "devices"
    public static let subviewMedia = "media"
    public static let subviewFlows = "flows"

    public static let subViewsBySpace: [String: [String]] = [
        spaceHome: [subviewOverview],
        spaceRooms: [subviewRooms, subviewLights, subviewCovers, subviewClimate],
        spaceFamily: [subviewFamily, subviewCalendar],
        spaceSecurity: [subviewSecurity, subviewHomeToday, subviewNetwork],
        spaceWeather: [subviewWeather],
        spaceEnergy: [subviewEnergy],
        spaceCars: [subviewCars],
        spaceManage: [subviewDevices, subviewMedia, subviewFlows],
    ]

    private static let spaceByLegacyKey: [String: String] = [
        "overview": spaceHome,
        "home": spaceHome,
        "areas": spaceRooms,
        "rooms": spaceRooms,
        "lights": spaceRooms,
        "covers": spaceRooms,
        "blinds": spaceRooms,
        "family": spaceFamily,
        "calendar": spaceFamily,
        "security": spaceSecurity,
        "cameras": spaceSecurity,
        "home_today": spaceSecurity,
        "network": spaceSecurity,
        "climate": spaceRooms,
        "weather": spaceWeather,
        "energy": spaceEnergy,
        "cars": spaceCars,
        "vehicles": spaceCars,
        "devices": spaceManage,
        "appliances": spaceManage,
        "media": spaceManage,
        "flows": spaceManage,
        "automations": spaceManage,
        "manage": spaceManage,
    ]

    private static let defaultSpaceGrantSubViews: [String: Set<String>] = [
        spaceHome: [subviewOverview],
        spaceRooms: [subviewRooms, subviewLights, subviewCovers, subviewClimate],
        spaceFamily: [subviewFamily, subviewCalendar],
        spaceSecurity: [subviewSecurity, subviewHomeToday],
        spaceWeather: [subviewWeather],
        spaceEnergy: [subviewEnergy],
        spaceCars: [subviewCars],
        spaceManage: [subviewDevices, subviewMedia, subviewFlows],
    ]

    private static let strictLegacySubViews: [String: Set<String>] = [
        "overview": [subviewOverview],
        "home": [subviewOverview],
        "areas": [subviewRooms, subviewLights, subviewCovers],
        "rooms": [subviewRooms, subviewLights, subviewCovers],
        "lights": [subviewLights],
        "covers": [subviewCovers],
        "blinds": [subviewCovers],
        "family": [subviewFamily],
        "calendar": [subviewCalendar],
        "security": [subviewSecurity, subviewHomeToday],
        "cameras": [subviewSecurity],
        "home_today": [subviewHomeToday],
        "network": [subviewNetwork],
        "climate": [subviewClimate],
        "weather": [subviewWeather],
        "energy": [subviewEnergy],
        "cars": [subviewCars],
        "vehicles": [subviewCars],
        "devices": [subviewDevices],
        "appliances": [subviewDevices],
        "media": [subviewMedia],
        "flows": [subviewFlows],
        "automations": [subviewFlows],
        "manage": [subviewDevices, subviewMedia, subviewFlows],
    ]

    public static func migrateTabKey(_ raw: String?) -> String? {
        guard let clean = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !clean.isEmpty else {
            return nil
        }
        return spaceByLegacyKey[clean]
    }

    public static func defaultSubViewForKey(_ raw: String?) -> String? {
        guard let clean = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), !clean.isEmpty else {
            return nil
        }
        switch clean {
        case "overview", "home": return subviewOverview
        case "areas", "rooms": return subviewRooms
        case "lights": return subviewLights
        case "covers", "blinds": return subviewCovers
        case "family": return subviewFamily
        case "calendar": return subviewCalendar
        case "security", "cameras": return subviewSecurity
        case "home_today": return subviewHomeToday
        case "network": return subviewNetwork
        case "climate": return subviewClimate
        case "weather": return subviewWeather
        case "energy": return subviewEnergy
        case "cars", "vehicles": return subviewCars
        case "devices", "appliances", "manage": return subviewDevices
        case "media": return subviewMedia
        case "flows", "automations": return subviewFlows
        default: return nil
        }
    }

    public static func migrateAllowedSpaces(_ allowedTabs: [String]) -> Set<String> {
        guard !allowedTabs.isEmpty else { return Set(canonicalSpaces) }
        let mapped = Set(allowedTabs.compactMap(migrateTabKey))
        return mapped.isEmpty ? [spaceHome] : mapped
    }

    public static func resolveAllowedSubViews(
        allowedTabs: [String],
        allowedSubViews: [String] = [],
        schemaVersion: Int = 1
    ) -> Set<String> {
        let allSubViews = Set(subViewsBySpace.values.flatMap { $0 })
        if allowedTabs.isEmpty && allowedSubViews.isEmpty { return allSubViews }

        let cleanSubViews = Set(
            allowedSubViews
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
                .filter { allSubViews.contains($0) }
        )
        let validSpaces = Set(allowedTabs.compactMap(migrateTabKey))
        if !allowedTabs.isEmpty && validSpaces.isEmpty {
            return []
        }

        if !cleanSubViews.isEmpty {
            if validSpaces.isEmpty { return cleanSubViews }
            var effectiveValidSpaces = validSpaces
            if allowedTabs.contains(where: { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "climate" }) &&
                cleanSubViews.contains(subviewWeather) {
                effectiveValidSpaces.insert(spaceWeather)
            }
            if allowedTabs.contains(where: { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "energy" }) &&
                cleanSubViews.contains(subviewCars) {
                effectiveValidSpaces.insert(spaceCars)
            }
            return cleanSubViews.filter { sv in
                guard let owner = subViewsBySpace.first(where: { $0.value.contains(sv) })?.key else { return false }
                return effectiveValidSpaces.contains(owner)
            }
        }

        var out: Set<String> = []
        let spaceTokens: Set<String> = ["family", "security", "energy", "cars", "vehicles", "devices", "weather", "areas"]
        for raw in allowedTabs {
            let low = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if schemaVersion >= 2, spaceTokens.contains(low), let space = migrateTabKey(low) {
                out.formUnion(defaultSpaceGrantSubViews[space] ?? [])
            } else {
                out.formUnion(strictLegacySubViews[low] ?? [])
            }
        }
        return out
    }

    public static func migrateOrder(_ savedOrder: [String]) -> [String] {
        var out: [String] = []
        var seen: Set<String> = []
        for raw in savedOrder {
            if let key = migrateTabKey(raw), seen.insert(key).inserted {
                out.append(key)
            }
        }
        for canonical in canonicalSpaces where seen.insert(canonical).inserted {
            out.append(canonical)
        }
        return out
    }
}
