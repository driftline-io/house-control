import Foundation

/// Cross-platform iOS Sign-Out Scope Manifest mirroring Android `SignOutScopeManifest.kt`.
/// Enumerates every household UserDefaults key, Application Support cache path, and
/// retained device-only UI preference so sign-out never leaves stale household data behind.
public enum SignOutScopeManifest {
    public enum Scope: String, Sendable {
        case sessionOrHousehold
        case deviceUI
    }

    public struct KeyEntry: Equatable, Sendable {
        public let key: String
        public let scope: Scope
        public init(_ key: String, _ scope: Scope) {
            self.key = key
            self.scope = scope
        }
    }

    public static let keyTable: [KeyEntry] = [
        KeyEntry("house_console.local_alarms.json", .sessionOrHousehold),
        KeyEntry("house_console.ha_brain_cache.json", .sessionOrHousehold),
        KeyEntry("house_console.family_messages.json", .sessionOrHousehold),
        KeyEntry("house_console.intercom_history.json", .sessionOrHousehold),
        KeyEntry("house_console.overview_layout.json", .sessionOrHousehold),
        KeyEntry("house_console.entity_recency.json", .sessionOrHousehold),
        KeyEntry("house_console.weather_cache.json", .sessionOrHousehold),
        KeyEntry("house_console.widget_snapshot.json", .sessionOrHousehold),
        KeyEntry("house_console.mould_dismissed.json", .sessionOrHousehold),
        KeyEntry("house_console.home_dossier.json", .sessionOrHousehold),
        KeyEntry("house_console.floorplan_meta.json", .sessionOrHousehold),
        KeyEntry("house_console.tls_pins.json", .sessionOrHousehold),
        KeyEntry("house_console.appearance_mode", .deviceUI),
        KeyEntry("house_console.motion_level", .deviceUI),
        KeyEntry("house_console.menu_order.json", .deviceUI),
    ]

    public static let appSupportPathsToDelete: [String] = [
        "home-plan.json",
        "3d-models",
        "ha-cache.json",
        "watch-ha-cache.json",
        "floorplan-proposal.json",
        "family-gps-buffer.json",
        "assistant_memory.json",
        "home_dossier.json",
    ]

    public static func keysToWipe() -> [String] {
        keyTable.filter { $0.scope == .sessionOrHousehold }.map(\.key)
    }

    public static func retainedDeviceUIKeys() -> Set<String> {
        Set(keyTable.filter { $0.scope == .deviceUI }.map(\.key))
    }

    @discardableResult
    public static func sweep(
        store: KeyValueStore,
        appSupportDir: URL? = nil,
        fileManager: FileManager = .default
    ) -> Int {
        var cleared = 0
        for key in keysToWipe() {
            store.set(nil, forKey: key)
            cleared += 1
        }
        if let dir = appSupportDir {
            for rel in appSupportPathsToDelete {
                let target = dir.appendingPathComponent(rel)
                if fileManager.fileExists(atPath: target.path) {
                    try? fileManager.removeItem(at: target)
                    cleared += 1
                }
            }
        }
        return cleared
    }
}
